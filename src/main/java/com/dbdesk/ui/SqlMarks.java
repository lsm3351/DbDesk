package com.dbdesk.ui;

import com.dbdesk.core.DbType;
import com.dbdesk.core.Settings;
import com.dbdesk.core.SqlChecker;
import com.dbdesk.core.SqlSplitter;
import org.fife.ui.rsyntaxtextarea.SquiggleUnderlineHighlightPainter;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.ToolTipManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Highlighter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 에디터의 빨간 물결 밑줄. 입력을 잠깐 멈추면 뒤에서 검사해 표시하고, 실행 오류가 난 자리도 표시한다.
 * 마우스를 올리면 무엇이 틀렸는지 보여 준다. 화면 스레드에서만 부른다.
 */
final class SqlMarks {
    /** 입력을 멈추고 이만큼 지나면 검사한다. */
    private static final int DELAY = 600;
    /** 치고 있던 단어까지 검사하기 전에 더 기다리는 시간. */
    private static final int WORD_DELAY = 1500;
    /** 이보다 긴 글은 입력 중에 검사하지 않는다. */
    private static final int MAX_TEXT = 1_000_000;

    /** 검사에 필요한 것 (검사를 시작할 때 화면 스레드에서 정한다). */
    interface Source {
        DbType type();

        /** 이름 찾기. 인자는 모르는 이름을 DB 에 물어도 되는지 (커서가 있는 문장만). null 을 돌려주면 이름은 보지 않는다. */
        Function<Boolean, SqlChecker.Names> names();
    }

    private static final class Mark {
        final Object tag;
        final String message;
        /** 실행 오류 표시면 그 문장의 범위. 문장을 고치면 지운다. */
        final Object stmt;

        Mark(Object tag, String message, Object stmt) {
            this.tag = tag;
            this.message = message;
            this.stmt = stmt;
        }

        int start() {
            return ((Highlighter.Highlight) tag).getStartOffset();
        }

        int end() {
            return ((Highlighter.Highlight) tag).getEndOffset();
        }
    }

    private final SqlEditor editor;
    private final Source source;
    private final List<Mark> live = new ArrayList<>();
    private final List<Mark> errors = new ArrayList<>();
    /** 실행에 성공한 문장들. 맞는 SQL 이므로 다시 표시하지 않는다. */
    private final Map<String, Boolean> proven = new LinkedHashMap<String, Boolean>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> e) {
            return size() > 300;
        }
    };
    private final Timer timer = new Timer(DELAY, e -> check());
    private int version;
    private boolean running;
    private boolean again;
    /** 다음 검사에서는 치고 있던 단어도 본다. */
    private boolean withWord;
    private int stmtStart = -1;
    private int stmtEnd = -1;
    private boolean closed;

    SqlMarks(SqlEditor editor, Source source) {
        this.editor = editor;
        this.source = source;
        timer.setRepeats(false);
        ToolTipManager.sharedInstance().registerComponent(editor);
        editor.setMarks(this);
        editor.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                edited(e.getOffset(), e.getOffset() + e.getLength());
            }

            public void removeUpdate(DocumentEvent e) {
                edited(e.getOffset(), e.getOffset());
            }

            public void changedUpdate(DocumentEvent e) { }
        });
        editor.addCaretListener(e -> {
            int p = e.getDot();
            // 다른 문장으로 옮기면 그 문장의 이름도 확인한다
            if (stmtStart >= 0 && (p < stmtStart || p > stmtEnd) && !timer.isRunning()) schedule(DELAY);
        });
    }

    void close() {
        closed = true;
        timer.stop();
    }

    private void schedule(int ms) {
        if (closed) return;
        timer.setInitialDelay(ms);
        timer.restart();
    }

    /** 이름을 새로 읽었을 때: 다시 검사하되, 치고 있는 단어는 그대로 기다린다. */
    void loaded() {
        if (!timer.isRunning()) schedule(50);
    }

    /** 곧 다시 검사한다 (접속, 스키마, 설정이 바뀌었거나 문장을 실행함). */
    void refresh() {
        withWord = true;
        schedule(50);
    }

    /** 접속이나 스키마가 바뀌면 전에 성공한 문장도 다시 봐야 한다. */
    void forget() {
        proven.clear();
        refresh();
    }

    void failed(String sql) {
        proven.remove(sql);
    }

    void succeeded(String sql) {
        proven.put(sql, true);
        refresh();
    }

    private void edited(int from, int to) {
        version++;
        withWord = false;
        // 고치고 있는 곳의 표시는 바로 지운다
        for (Mark m : new ArrayList<>(live)) if (from <= m.end() && to >= m.start()) remove(live, m);
        for (Mark m : new ArrayList<>(errors)) {
            Highlighter.Highlight h = (Highlighter.Highlight) m.stmt;
            if (from <= h.getEndOffset() && to >= h.getStartOffset()) removeError(m);
        }
        schedule(DELAY);
    }

    // ------------------------------------------------------------------ 검사

    private void check() {
        if (closed) return;
        if (running) {
            again = true;
            return;
        }
        String text = Settings.sqlCheck ? editor.getText() : "";
        if (text.length() > MAX_TEXT) text = "";
        if (text.isBlank()) {
            show(Collections.emptyList());
            return;
        }
        String src = text;
        int v = version;
        int caret = editor.getCaretPosition();
        boolean word = withWord;
        DbType t = source.type();
        List<String> known = new ArrayList<>(proven.keySet());
        boolean blank = Settings.blankLineDelimiter;
        Function<Boolean, SqlChecker.Names> names = source.names();
        running = true;
        Ui.bg(() -> {
            List<SqlSplitter.Stmt> stmts = SqlSplitter.split(src, t, blank);
            SqlSplitter.Stmt cur = SqlSplitter.at(stmts, src, caret);
            java.util.Set<String> ok = new java.util.HashSet<>(known);
            return new Object[]{cur, SqlChecker.check(src, stmts, t, ok, s -> names.apply(s == cur))};
        }, r -> {
            running = false;
            if (closed) return;
            SqlSplitter.Stmt cur = (SqlSplitter.Stmt) r[0];
            stmtStart = cur == null ? -1 : cur.start;
            stmtEnd = cur == null ? -1 : cur.end;
            if (v == version) {
                @SuppressWarnings("unchecked") List<SqlChecker.Problem> l = (List<SqlChecker.Problem>) r[1];
                List<SqlChecker.Problem> now = new ArrayList<>();
                boolean typing = false;
                for (SqlChecker.Problem p : l) {
                    if (!word && !p.open && caret >= p.start && caret <= p.end) typing = true; // 아직 치고 있는 단어
                    else now.add(p);
                }
                show(now);
                if (typing) {
                    withWord = true;
                    schedule(WORD_DELAY);
                }
            }
            if (again) {
                again = false;
                if (!timer.isRunning()) schedule(DELAY);
            }
        }, err -> running = false);
    }

    private void show(List<SqlChecker.Problem> l) {
        clear(live);
        for (SqlChecker.Problem p : l) {
            boolean dup = false; // 같은 자리에 실행 오류가 이미 표시돼 있으면 그쪽(DB 의 메시지)을 남긴다
            for (Mark m : errors) if (p.start < m.end() && p.end > m.start()) dup = true;
            if (!dup) add(live, p.start, p.end, p.message, null);
        }
    }

    // ------------------------------------------------------------------ 실행 오류

    /** 실행할 때: 이전 실행의 오류 표시를 지운다. */
    void clearErrors() {
        for (Mark m : new ArrayList<>(errors)) removeError(m);
    }

    /** 실행 오류가 난 자리를 표시하고 커서를 옮긴다. stmtFrom, stmtTo 는 그 문장의 범위. */
    void error(int start, int end, String message, int stmtFrom, int stmtTo) {
        try {
            Object range = editor.getHighlighter().addHighlight(stmtFrom, stmtTo, INVISIBLE);
            if (!add(errors, start, end, message, range)) {
                editor.getHighlighter().removeHighlight(range);
                return;
            }
            for (Mark m : new ArrayList<>(live)) if (start < m.end() && end > m.start()) remove(live, m);
            editor.setCaretPosition(start);
        } catch (BadLocationException | IllegalArgumentException ignored) {
            // 그 사이 글이 바뀜
        }
    }

    private static final Highlighter.HighlightPainter INVISIBLE = (g, p0, p1, bounds, c) -> { };

    private void removeError(Mark m) {
        editor.getHighlighter().removeHighlight(m.stmt);
        remove(errors, m);
    }

    // ------------------------------------------------------------------ 밑줄

    private boolean add(List<Mark> to, int start, int end, String message, Object stmt) {
        int len = editor.getDocument().getLength();
        if (start < 0 || end > len || start >= end) return false;
        try {
            Object tag = editor.getHighlighter().addHighlight(start, end, new SquiggleUnderlineHighlightPainter(Ui.danger()));
            to.add(new Mark(tag, message, stmt));
            return true;
        } catch (BadLocationException e) {
            return false;
        }
    }

    private void remove(List<Mark> from, Mark m) {
        editor.getHighlighter().removeHighlight(m.tag);
        from.remove(m);
    }

    private void clear(List<Mark> l) {
        for (Mark m : l) editor.getHighlighter().removeHighlight(m.tag);
        l.clear();
    }

    /** offset 자리의 설명. 없으면 null. */
    String messageAt(int offset) {
        for (List<Mark> l : java.util.Arrays.asList(errors, live)) {
            for (Mark m : l) if (offset >= m.start() && offset <= m.end()) return m.message;
        }
        return null;
    }

    /** 표시한 곳들 (시험용): "글자: 설명". */
    List<String> list() {
        List<String> out = new ArrayList<>();
        for (List<Mark> l : java.util.Arrays.asList(errors, live)) {
            for (Mark m : l) out.add(editor.getText().substring(m.start(), m.end()) + ": " + m.message);
        }
        return out;
    }

    /** 테마가 바뀌면 색을 다시 고른다. */
    void recolor() {
        for (List<Mark> l : java.util.Arrays.asList(errors, live)) {
            for (Mark m : l) ((org.fife.ui.rtextarea.ChangeableHighlightPainter) ((Highlighter.Highlight) m.tag).getPainter()).setPaint(Ui.danger());
        }
        SwingUtilities.invokeLater(editor::repaint);
    }
}
