package com.dbdesk.ui;

import com.dbdesk.core.DbType;
import com.dbdesk.core.Settings;
import com.dbdesk.core.SqlHints;
import com.dbdesk.core.SqlSplitter;

import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Position;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 커서가 있는 문장의 줄 오른쪽에 필드와 테이블 코멘트를 "// 코멘트" 로 그린다. 글에는 넣지 않으므로 저장, 복사, 실행에 들어가지 않는다.
 * 화면 스레드에서만 부른다.
 */
final class FieldHints {
    /** 커서를 옮기거나 입력을 멈추고 이만큼 지나면 다시 찾는다. */
    private static final int DELAY = 300;
    private static final int MAX_TEXT = 1_000_000;
    private static final int MAX_SHOWN = 300;

    private static final class Row {
        final Position line;
        final String text;

        Row(Position line, String text) {
            this.line = line;
            this.text = text;
        }
    }

    private final SqlEditor editor;
    private final Supplier<DbType> type;
    /** 이름 찾기 (찾기 시작할 때 화면 스레드에서 부른다). 아직 접속할 수 없으면 null. */
    private final Supplier<SqlHints.Lookup> lookup;
    private final Timer timer = new Timer(DELAY, e -> find());

    private List<Row> rows = Collections.emptyList();
    private int version;
    private boolean stale = true;
    private boolean running;
    private int from = -1;
    private int to = -1;
    private boolean closed;

    FieldHints(SqlEditor editor, Supplier<DbType> type, Supplier<SqlHints.Lookup> lookup) {
        this.editor = editor;
        this.type = type;
        this.lookup = lookup;
        timer.setRepeats(false);
        editor.setHints(this);
        editor.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { edited(); }
            public void removeUpdate(DocumentEvent e) { edited(); }
            public void changedUpdate(DocumentEvent e) { }
        });
        editor.addCaretListener(e -> {
            if (lineOnly()) editor.repaint();
            int p = e.getDot();
            if (stale || p < from || p > to) schedule();
        });
    }

    private static boolean lineOnly() {
        return Settings.fieldHints.equals(Settings.HINTS_LINE);
    }

    private static boolean off() {
        return Settings.fieldHints.equals(Settings.HINTS_OFF);
    }

    void close() {
        closed = true;
        timer.stop();
    }

    /** 다시 찾는다 (접속, 스키마, 설정이 바뀌었거나 테이블 정보를 새로 읽음). */
    void refresh() {
        stale = true;
        schedule();
    }

    private void edited() {
        version++;
        stale = true;
        schedule();
    }

    private void schedule() {
        if (!closed) timer.restart();
    }

    private void find() {
        if (closed) return;
        if (running) {
            schedule();
            return;
        }
        SqlHints.Lookup l = off() || editor.getDocument().getLength() > MAX_TEXT ? null : lookup.get();
        if (l == null) {
            show(Collections.emptyMap());
            return;
        }
        String text = editor.getText();
        int caret = editor.getCaretPosition();
        int v = version;
        DbType t = type.get();
        boolean blank = Settings.blankLineDelimiter;
        running = true;
        stale = false;
        Ui.bg(() -> {
            SqlSplitter.Stmt s = SqlSplitter.at(SqlSplitter.split(text, t, blank), text, caret);
            return new Object[]{s, s == null ? Collections.emptyMap() : SqlHints.byLine(text, SqlHints.find(s, t, l))};
        }, r -> {
            running = false;
            if (v != version || closed) return; // 그 사이 고쳤으면 다시 찾는 중
            SqlSplitter.Stmt s = (SqlSplitter.Stmt) r[0];
            from = s == null ? -1 : s.start;
            to = s == null ? -1 : s.end;
            @SuppressWarnings("unchecked") Map<Integer, String> m = (Map<Integer, String>) r[1];
            show(m);
        }, err -> running = false);
    }

    private void show(Map<Integer, String> m) {
        List<Row> l = new ArrayList<>();
        for (Map.Entry<Integer, String> e : m.entrySet()) {
            if (l.size() >= MAX_SHOWN) break;
            try {
                // 줄 둘째 글자에 건다. 글 맨 앞(0)에 건 위치는 그 앞에 글을 넣어도 따라 움직이지 않는다
                l.add(new Row(editor.getDocument().createPosition(e.getKey() + 1), e.getValue()));
            } catch (BadLocationException ignored) {
                // 그 사이 글이 바뀜
            }
        }
        if (l.isEmpty() && rows.isEmpty()) return;
        rows = l;
        editor.repaint();
    }

    // ------------------------------------------------------------------ 그리기

    /** 그릴 줄 하나: 글이 끝나는 자리와 줄의 위쪽. */
    private static final class Place {
        final Row row;
        final int end;
        final int y;
        int x;

        Place(Row row, int end, int y) {
            this.row = row;
            this.end = end;
            this.y = y;
        }
    }

    /** 코멘트가 놓일 자리. 줄마다 글 길이가 다르므로 한 줄로 맞추되, 너무 긴 줄은 그 줄 글 바로 뒤에 둔다. */
    private List<Place> places() {
        List<Place> out = new ArrayList<>();
        int gap = editor.getFontMetrics(editor.getFont()).charWidth(' ') * 3;
        int limit = editor.getVisibleRect().width * 55 / 100;
        int column = 0;
        try {
            int caretLine = editor.getLineOfOffset(editor.getCaretPosition());
            for (Row r : rows) {
                int line = editor.getLineOfOffset(r.line.getOffset());
                if (lineOnly() && line != caretLine) continue;
                int e = editor.getLineEndOffset(line);
                if (line < editor.getLineCount() - 1) e--;
                Rectangle2D b = editor.modelToView2D(e);
                if (b == null) continue;
                Place p = new Place(r, (int) b.getX(), (int) b.getY());
                if (p.end <= limit) column = Math.max(column, p.end);
                out.add(p);
            }
        } catch (BadLocationException ignored) {
            // 그 사이 글이 바뀜
        }
        for (Place p : out) p.x = Math.max(column, p.end) + gap;
        return out;
    }

    void paint(Graphics2D g0) {
        if (rows.isEmpty() || off()) return;
        Graphics2D g = (Graphics2D) g0.create();
        try {
            Map<?, ?> smooth = (Map<?, ?>) Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
            if (smooth != null) g.addRenderingHints(smooth);
            else g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(editor.getFont().deriveFont(Font.ITALIC));
            g.setColor(Themes.hintColor());
            Rectangle clip = g.getClipBounds();
            int h = editor.getLineHeight();
            for (Place p : places()) {
                if (clip != null && (p.y > clip.y + clip.height || p.y + h < clip.y)) continue;
                g.drawString("// " + p.row.text, p.x, p.y + editor.getMaxAscent());
            }
        } finally {
            g.dispose();
        }
    }

    /** 마우스가 코멘트 위에 있으면 그 글 (창 밖으로 잘린 긴 코멘트를 보려고). 아니면 null. */
    String tip(MouseEvent e) {
        if (rows.isEmpty() || off()) return null;
        int h = editor.getLineHeight();
        FontMetrics fm = editor.getFontMetrics(editor.getFont().deriveFont(Font.ITALIC));
        for (Place p : places()) {
            if (e.getY() >= p.y && e.getY() < p.y + h && e.getX() >= p.x && e.getX() <= p.x + fm.stringWidth("// " + p.row.text)) return p.row.text;
        }
        return null;
    }

    /** 지금 보이는 것 (시험용): "줄번호: 글". */
    List<String> list() {
        List<String> out = new ArrayList<>();
        if (off()) return out;
        for (Place p : places()) {
            try {
                out.add((editor.getLineOfOffset(p.row.line.getOffset()) + 1) + ": " + p.row.text);
            } catch (BadLocationException ignored) {
                // 무시
            }
        }
        return out;
    }
}
