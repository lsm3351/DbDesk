package com.dbdesk.ui;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;

import javax.swing.SwingUtilities;
import javax.swing.KeyStroke;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Highlighter;
import javax.swing.text.JTextComponent;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.text.AttributedCharacterIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * SQL 에디터. RSyntaxTextArea 에 열(블록) 편집과 줄 편집(복제/삭제/이동)을 더한다.
 *
 * <p>열 편집: Alt+마우스 끌기, 가운데 버튼 끌기, 또는 열 편집 모드(Alt+Shift+Insert)에서 그냥 끌기/Shift+방향키.
 * 열을 잡은 뒤 방향키를 누르면 여러 줄의 캐럿이 함께 움직인다. Esc 나 클릭으로 끝낸다.
 * Ctrl(+Shift)+좌우는 줄마다 자기 단어만큼 움직이므로 줄마다 칸이 달라질 수 있다.
 * 선택된 사각형의 모든 줄에 같은 글자가 입력·삭제되고, 복사/붙여넣기도 사각형 단위로 된다.</p>
 */
public class SqlEditor extends RSyntaxTextArea {

    private boolean columnMode;          // 켜 두면 그냥 끌어도 열 선택
    private boolean block;               // 열 선택 중
    private boolean dragging;
    private boolean altMouse;            // Alt 를 누른 채 마우스를 썼음 (Alt 를 뗄 때 메뉴가 열리지 않게)
    private int anchorLine, anchorCol, caretLine, caretCol;
    /** 줄마다 칸이 다른 열 선택: 줄 → {고정 칸, 캐럿 칸}. null 이면 사각형 (anchorCol, caretCol). */
    private Map<Integer, int[]> ragged;
    private Object blockTag;
    private Runnable modeListener = () -> { };
    private SqlMarks marks;
    private FieldHints hints;
    private boolean composing;           // 입력기가 글자를 조합하는 중

    public SqlEditor(int rows, int cols) {
        super(rows, cols);
        enableEvents(java.awt.AWTEvent.MOUSE_EVENT_MASK | java.awt.AWTEvent.MOUSE_MOTION_EVENT_MASK
                | java.awt.AWTEvent.KEY_EVENT_MASK | java.awt.AWTEvent.INPUT_METHOD_EVENT_MASK);
    }

    void setHints(FieldHints h) {
        hints = h;
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (hints != null) hints.paint((Graphics2D) g);
    }

    void setMarks(SqlMarks m) {
        marks = m;
    }

    /** 빨간 밑줄 위에 마우스를 올리면 무엇이 틀렸는지 보여 준다. */
    @Override
    public String getToolTipText(MouseEvent e) {
        String msg = null;
        try {
            int p = marks == null ? -1 : viewToModel2D(e.getPoint());
            Rectangle2D r = p < 0 ? null : modelToView2D(p);
            if (r != null && Math.abs(e.getX() - r.getX()) <= charWidth() * 2) msg = marks.messageAt(p); // 줄 끝 오른쪽 빈 곳은 빼고
        } catch (BadLocationException ignored) {
            // 무시
        }
        if (msg == null && hints != null) msg = hints.tip(e);
        if (msg == null) return super.getToolTipText(e);
        String s = msg.replace("&", "&amp;").replace("<", "&lt;").replace("\n", "<br>");
        return msg.length() > 90 ? "<html><div width='520'>" + s + "</div></html>" : "<html>" + s + "</html>";
    }

    // ------------------------------------------------------------------ 상태

    public boolean isColumnMode() {
        return columnMode;
    }

    public void setColumnMode(boolean on) {
        columnMode = on;
        if (!on) exitBlock();
        else if (!block && getSelectionStart() != getSelectionEnd()) selectionToBlock();
        modeListener.run();
    }

    /** 보통 선택을 같은 시작/끝의 사각형으로 바꾼다. */
    private void selectionToBlock() {
        try {
            int dot = getCaret().getDot();
            int mark = getCaret().getMark();
            int ml = getLineOfOffset(mark);
            int mc = mark - getLineStartOffset(ml);
            int dl = getLineOfOffset(dot);
            int dc = dot - getLineStartOffset(dl);
            startBlock(ml, mc);
            moveCaret(dl, dc);
        } catch (BadLocationException ignored) {
            // 무시
        }
    }

    public void toggleColumnMode() {
        setColumnMode(!columnMode);
    }

    public boolean isBlockActive() {
        return block;
    }

    public void setModeListener(Runnable r) {
        modeListener = r == null ? () -> { } : r;
    }

    private int top() {
        return Math.min(anchorLine, caretLine);
    }

    private int bottom() {
        return Math.max(anchorLine, caretLine);
    }

    private int left() {
        return Math.min(anchorCol, caretCol);
    }

    private int right() {
        return Math.max(anchorCol, caretCol);
    }

    private int left(int line) {
        int[] p = ragged == null ? null : ragged.get(line);
        return p == null ? left() : Math.min(p[0], p[1]);
    }

    private int right(int line) {
        int[] p = ragged == null ? null : ragged.get(line);
        return p == null ? right() : Math.max(p[0], p[1]);
    }

    private int caretColOf(int line) {
        int[] p = ragged == null ? null : ragged.get(line);
        return p == null ? caretCol : p[1];
    }

    private boolean hasBlockSelection() {
        for (int line = top(); line <= bottom(); line++) if (left(line) != right(line)) return true;
        return false;
    }

    /** 줄마다 칸을 따로 두기 시작한다. */
    private void toRagged() {
        if (ragged != null) return;
        ragged = new HashMap<>();
        for (int line = top(); line <= bottom(); line++) {
            int len = lineLen(line);
            ragged.put(line, new int[]{Math.min(anchorCol, len), Math.min(caretCol, len)});
        }
        syncRagged();
    }

    /** 범위 밖 줄을 버리고, 대표 칸(anchorCol, caretCol)을 캐럿 줄에 맞춘다. */
    private void syncRagged() {
        if (ragged == null) return;
        ragged.keySet().removeIf(l -> l < top() || l > bottom());
        int[] p = ragged.get(caretLine);
        if (p != null) {
            anchorCol = p[0];
            caretCol = p[1];
        }
    }

    /** 편집 뒤: 각 줄의 캐럿을 cols 칸으로 모은다 (선택 없음). */
    private void collapseTo(java.util.function.IntUnaryOperator cols) {
        if (ragged == null) {
            anchorCol = caretCol = cols.applyAsInt(caretLine);
        } else {
            for (Map.Entry<Integer, int[]> e : ragged.entrySet()) {
                int c = cols.applyAsInt(e.getKey());
                e.setValue(new int[]{c, c});
            }
            syncRagged();
        }
        repaint();
    }

    /** 캐럿을 줄마다 옮긴다. extend 면 선택을 늘리고, 아니면 선택 없이 옮긴다. */
    private void moveEach(java.util.function.IntBinaryOperator target, boolean extend) {
        toRagged();
        for (Map.Entry<Integer, int[]> e : ragged.entrySet()) {
            int line = e.getKey();
            int c = clamp(target.applyAsInt(line, e.getValue()[1]), 0, lineLen(line));
            e.setValue(new int[]{extend ? e.getValue()[0] : c, c});
        }
        syncRagged();
        moveCaret(caretLine, caretCol);
    }

    /** 줄 안에서 다음/이전 단어 경계 칸. 오른쪽은 단어 끝, 왼쪽은 단어 처음. */
    private int wordCol(int line, int col, int dir) {
        String s;
        try {
            s = getText(getLineStartOffset(line), lineLen(line));
        } catch (BadLocationException e) {
            return col;
        }
        int i = clamp(col, 0, s.length());
        if (dir > 0) {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
            if (i < s.length()) {
                int k = charKind(s.charAt(i));
                while (i < s.length() && charKind(s.charAt(i)) == k) i++;
            }
        } else {
            while (i > 0 && Character.isWhitespace(s.charAt(i - 1))) i--;
            if (i > 0) {
                int k = charKind(s.charAt(i - 1));
                while (i > 0 && charKind(s.charAt(i - 1)) == k) i--;
            }
        }
        return i;
    }

    private static int charKind(char c) {
        if (Character.isWhitespace(c)) return 0;
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' ? 1 : 2;
    }

    /** 열 선택의 캐럿 쪽 줄을 dLine 만큼 옮겨 선택 줄 수를 바꾼다. */
    private void extendLines(int dLine) {
        int from = caretLine;
        int to = clamp(caretLine + dLine, 0, getLineCount() - 1);
        if (ragged != null) {
            int[] src = ragged.get(from);
            for (int l = Math.min(from, to); l <= Math.max(from, to); l++) {
                int len = lineLen(l);
                if (!ragged.containsKey(l)) ragged.put(l, new int[]{Math.min(src[0], len), Math.min(src[1], len)});
            }
        }
        caretLine = to;
        syncRagged();
        moveCaret(caretLine, caretCol);
    }

    /** 열 선택이 없으면 지금 선택(또는 캐럿)에서 시작한다. */
    private void ensureBlock() {
        if (block) return;
        if (getSelectionStart() != getSelectionEnd()) {
            selectionToBlock();
        } else {
            int[] lc = caretLineCol();
            startBlock(lc[0], lc[1]);
        }
    }

    private void startBlock(int line, int col) {
        ragged = null;
        anchorLine = caretLine = line;
        anchorCol = caretCol = col;
        if (!block) {
            block = true;
            try {
                blockTag = getHighlighter().addHighlight(0, 0, new BlockPainter());
            } catch (BadLocationException ignored) {
                // 없음
            }
        }
        select(getCaretPosition(), getCaretPosition());
        getCaret().setVisible(false);
        modeListener.run();
        repaint();
    }

    /** 열 선택을 끝낸다. 실제 캐럿은 사각형의 캐럿 위치로 간다. */
    public void exitBlock() {
        if (!block) return;
        block = false;
        ragged = null;
        dragging = false;
        if (blockTag != null) getHighlighter().removeHighlight(blockTag);
        blockTag = null;
        try {
            setCaretPosition(offsetOf(caretLine, caretCol));
        } catch (IllegalArgumentException ignored) {
            // 무시
        }
        getCaret().setVisible(true);
        modeListener.run();
        repaint();
    }

    private void moveCaret(int line, int col) {
        caretLine = clamp(line, 0, getLineCount() - 1);
        caretCol = Math.max(0, col);
        try {
            int off = offsetOf(caretLine, caretCol);
            Rectangle2D r = modelToView2D(off);
            if (r != null) scrollRectToVisible(r.getBounds());
        } catch (BadLocationException ignored) {
            // 무시
        }
        repaint();
    }

    /** 사각형 전체를 위/아래로 한 줄 옮긴다. 문서 끝에 닿으면 그대로 둔다. */
    private void shiftBlock(int dLine) {
        if (top() + dLine < 0 || bottom() + dLine > getLineCount() - 1) return;
        if (ragged != null) {
            Map<Integer, int[]> moved = new HashMap<>();
            for (Map.Entry<Integer, int[]> e : ragged.entrySet()) {
                int line = e.getKey() + dLine;
                int c = Math.min(e.getValue()[1], lineLen(line));
                moved.put(line, new int[]{c, c});
            }
            ragged = moved;
        }
        anchorLine += dLine;
        caretLine += dLine;
        anchorCol = caretCol;
        syncRagged();
        moveCaret(caretLine, caretCol);
    }

    private static int clamp(int v, int a, int b) {
        return Math.max(a, Math.min(b, v));
    }

    // ------------------------------------------------------------------ 줄 / 칸 계산

    private int lineLen(int line) {
        try {
            int s = getLineStartOffset(line);
            int e = getLineEndOffset(line);
            if (e > s && getDocument().getText(e - 1, 1).equals("\n")) e--;
            return e - s;
        } catch (BadLocationException e) {
            return 0;
        }
    }

    /** 줄의 col 칸 위치 오프셋 (줄 끝을 넘으면 줄 끝). */
    private int offsetOf(int line, int col) {
        try {
            return getLineStartOffset(line) + Math.min(col, lineLen(line));
        } catch (BadLocationException e) {
            return getDocument().getLength();
        }
    }

    private int charWidth() {
        return Math.max(1, getFontMetrics(getFont()).charWidth('m'));
    }

    /** 줄/칸의 화면 x. 줄 끝을 넘는 칸은 빈칸 너비로 계산한다. */
    private int xOf(int line, int col) {
        try {
            int len = lineLen(line);
            int s = getLineStartOffset(line);
            Rectangle2D r = modelToView2D(s + Math.min(col, len));
            double x = r == null ? 0 : r.getX();
            if (col > len) x += (double) (col - len) * charWidth();
            return (int) Math.round(x);
        } catch (BadLocationException e) {
            return 0;
        }
    }

    /** 화면 좌표 → {줄, 칸}. 줄 끝 오른쪽은 빈칸으로 계산한다. */
    private int[] lineColAt(Point p) {
        int off = viewToModel2D(p);
        if (off < 0) off = 0;
        try {
            int line = getLineOfOffset(off);
            int s = getLineStartOffset(line);
            int len = lineLen(line);
            int col = off - s;
            Rectangle2D end = modelToView2D(s + len);
            if (end != null && p.x > end.getX() + charWidth() / 2.0) {
                col = len + (int) Math.round((p.x - end.getX()) / charWidth());
            }
            return new int[]{line, Math.max(0, col)};
        } catch (BadLocationException e) {
            return new int[]{0, 0};
        }
    }

    private int[] caretLineCol() {
        try {
            int off = getCaretPosition();
            int line = getLineOfOffset(off);
            return new int[]{line, off - getLineStartOffset(line)};
        } catch (BadLocationException e) {
            return new int[]{0, 0};
        }
    }

    // ------------------------------------------------------------------ 열 편집

    /** Shift+Alt+방향키: 열 선택 늘리기 (선택이 없으면 캐럿에서 시작). */
    public void extendBlock(int dLine, int dCol) {
        ensureBlock();
        if (dLine != 0) extendLines(dLine);
        if (dCol != 0) {
            if (ragged != null) moveEach((line, c) -> c + dCol, true);
            else moveCaret(caretLine, caretCol + dCol);
        }
    }

    /** 사각형 각 줄의 [l, r) 를 지우고 그 자리에 text 를 넣는다 (아래 줄부터). */
    private void replaceBlock(List<String> texts) {
        int t = top();
        int b = bottom();
        Document doc = getDocument();
        beginAtomicEdit();
        try {
            for (int line = b; line >= t; line--) {
                String text = texts.size() == 1 ? texts.get(0) : line - t < texts.size() ? texts.get(line - t) : "";
                int l = left(line);
                int r = right(line);
                int len = lineLen(line);
                int s = getLineStartOffset(line);
                int a = Math.min(l, len);
                int e = Math.min(r, len);
                if (e > a) doc.remove(s + a, e - a);
                if (text.isEmpty()) continue;
                StringBuilder pad = new StringBuilder();
                for (int i = len; i < l; i++) pad.append(' ');
                doc.insertString(s + a, pad + text, null);
            }
        } catch (BadLocationException ignored) {
            // 무시
        } finally {
            endAtomicEdit();
        }
    }

    private void blockType(String s) {
        List<String> one = new ArrayList<>();
        one.add(s);
        replaceBlock(one);
        collapseTo(line -> left(line) + s.length());
    }

    private void blockBackspace() {
        if (hasBlockSelection()) {
            blockType("");
            return;
        }
        if (ragged == null && left() == 0) return;
        Document doc = getDocument();
        beginAtomicEdit();
        try {
            for (int line = bottom(); line >= top(); line--) {
                int c = left(line);
                if (c > 0 && lineLen(line) >= c) doc.remove(getLineStartOffset(line) + c - 1, 1);
            }
        } catch (BadLocationException ignored) {
            // 무시
        } finally {
            endAtomicEdit();
        }
        collapseTo(line -> Math.max(0, left(line) - 1));
    }

    private void blockDelete() {
        if (hasBlockSelection()) {
            blockType("");
            return;
        }
        Document doc = getDocument();
        beginAtomicEdit();
        try {
            for (int line = bottom(); line >= top(); line--) {
                int c = left(line);
                if (lineLen(line) > c) doc.remove(getLineStartOffset(line) + c, 1);
            }
        } catch (BadLocationException ignored) {
            // 무시
        } finally {
            endAtomicEdit();
        }
        repaint();
    }

    /** 사각형 안의 글자 (줄마다 한 줄). */
    public String blockText() {
        StringBuilder sb = new StringBuilder();
        for (int line = top(); line <= bottom(); line++) {
            int len = lineLen(line);
            int a = Math.min(left(line), len);
            int e = Math.min(right(line), len);
            try {
                if (line > top()) sb.append('\n');
                sb.append(getText(getLineStartOffset(line) + a, e - a));
            } catch (BadLocationException ignored) {
                // 무시
            }
        }
        return sb.toString();
    }

    @Override
    public void copy() {
        if (!block) {
            super.copy();
            return;
        }
        if (!hasBlockSelection()) return;
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(blockText()), null);
    }

    @Override
    public void cut() {
        if (!block) {
            super.cut();
            return;
        }
        if (!isEditable() || !hasBlockSelection()) return;
        copy();
        blockType("");
    }

    @Override
    public void paste() {
        if (!block) {
            super.paste();
            return;
        }
        if (!isEditable()) return;
        String text;
        try {
            text = (String) Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
        } catch (Exception e) {
            return;
        }
        if (text == null) return;
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if (lines.length > 1 && lines[lines.length - 1].isEmpty()) {
            String[] l2 = new String[lines.length - 1];
            System.arraycopy(lines, 0, l2, 0, l2.length);
            lines = l2;
        }
        if (lines.length == 1) {
            blockType(lines[0]);
            return;
        }
        // 여러 줄: 줄 수가 사각형보다 많으면 아래로 늘린다 (문서 끝까지)
        if (lines.length > bottom() - top() + 1) {
            int newBottom = Math.min(getLineCount() - 1, top() + lines.length - 1);
            if (ragged != null) {
                int[] src = ragged.get(bottom());
                for (int line = bottom() + 1; line <= newBottom; line++) {
                    int c = Math.min(Math.min(src[0], src[1]), lineLen(line));
                    ragged.put(line, new int[]{c, c});
                }
            }
            if (anchorLine >= caretLine) anchorLine = newBottom; else caretLine = newBottom;
        }
        int t = top();
        List<String> list = new ArrayList<>();
        for (String s : lines) list.add(s);
        replaceBlock(list);
        if (ragged == null) {
            int l = left();
            anchorCol = caretCol = l + lines[Math.min(lines.length, bottom() - top() + 1) - 1].length();
            repaint();
        } else {
            collapseTo(line -> left(line) + (line - t < list.size() ? list.get(line - t).length() : 0));
        }
    }

    @Override
    protected void processKeyEvent(KeyEvent e) {
        // Alt+끌기 뒤에 Alt 를 떼면 메뉴바가 선택돼 방향키가 메뉴로 가므로 막는다
        if (altMouse && e.getID() == KeyEvent.KEY_RELEASED && e.getKeyCode() == KeyEvent.VK_ALT) {
            altMouse = false;
            e.consume();
            return;
        }
        if (block && handleBlockKey(e)) {
            e.consume();
            return;
        }
        int shiftCtrl = InputEvent.SHIFT_DOWN_MASK | InputEvent.CTRL_DOWN_MASK;
        if (!block && columnMode && e.getID() == KeyEvent.KEY_PRESSED && e.getModifiersEx() == shiftCtrl
                && (e.getKeyCode() == KeyEvent.VK_LEFT || e.getKeyCode() == KeyEvent.VK_RIGHT)) {
            ensureBlock();
            handleBlockKey(e);
            e.consume();
            return;
        }
        if (!block && columnMode && e.getID() == KeyEvent.KEY_PRESSED && e.getModifiersEx() == InputEvent.SHIFT_DOWN_MASK) {
            int dl = e.getKeyCode() == KeyEvent.VK_UP ? -1 : e.getKeyCode() == KeyEvent.VK_DOWN ? 1 : 0;
            int dc = e.getKeyCode() == KeyEvent.VK_LEFT ? -1 : e.getKeyCode() == KeyEvent.VK_RIGHT ? 1 : 0;
            if (dl != 0 || dc != 0) {
                extendBlock(dl, dc);
                e.consume();
                return;
            }
        }
        super.processKeyEvent(e);
    }

    /** 열 선택 중의 키 처리. true 면 여기서 끝. */
    private boolean handleBlockKey(KeyEvent e) {
        int mods = e.getModifiersEx() & (InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK
                | InputEvent.SHIFT_DOWN_MASK | InputEvent.META_DOWN_MASK);
        boolean ctrlOrAlt = (mods & (InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK | InputEvent.META_DOWN_MASK)) != 0;
        if (e.getID() == KeyEvent.KEY_TYPED) {
            char c = e.getKeyChar();
            if (c == KeyEvent.CHAR_UNDEFINED || c < 32 || c == 127) return c == '\b' || c == 127; // 백스페이스/Del 의 typed 는 버림
            if (ctrlOrAlt && !((mods & InputEvent.CTRL_DOWN_MASK) != 0 && (mods & InputEvent.ALT_DOWN_MASK) != 0)) return false;
            if (!isEditable()) return true;
            blockType(String.valueOf(c));
            return true;
        }
        if (e.getID() != KeyEvent.KEY_PRESSED) return false;
        int k = e.getKeyCode();
        if (k == KeyEvent.VK_SHIFT || k == KeyEvent.VK_CONTROL || k == KeyEvent.VK_ALT || k == KeyEvent.VK_META
                || k == KeyEvent.VK_ALT_GRAPH) return false;
        KeyStroke ks = KeyStroke.getKeyStrokeForEvent(e);
        // 열 선택 늘리기 키는 단축키 처리로 넘긴다
        if (ks.equals(Keymap.get(Keymap.COL_UP)) || ks.equals(Keymap.get(Keymap.COL_DOWN))
                || ks.equals(Keymap.get(Keymap.COL_LEFT)) || ks.equals(Keymap.get(Keymap.COL_RIGHT))
                || ks.equals(Keymap.get(Keymap.COL_MODE))) return false;
        if (mods == 0 || mods == InputEvent.SHIFT_DOWN_MASK) {
            boolean shift = mods == InputEvent.SHIFT_DOWN_MASK;
            switch (k) {
                case KeyEvent.VK_ESCAPE:
                    exitBlock();
                    return true;
                case KeyEvent.VK_BACK_SPACE:
                    if (isEditable()) blockBackspace();
                    return true;
                case KeyEvent.VK_DELETE:
                    if (isEditable()) blockDelete();
                    return true;
                case KeyEvent.VK_LEFT:
                case KeyEvent.VK_RIGHT: {
                    int d = k == KeyEvent.VK_LEFT ? -1 : 1;
                    if (shift) extendBlock(0, d);
                    else if (ragged != null) {
                        boolean sel = hasBlockSelection();
                        collapseTo(line -> sel ? (d < 0 ? left(line) : right(line))
                                : clamp(left(line) + d, 0, lineLen(line)));
                        if (anchorLine == caretLine) exitBlock();
                        else moveCaret(caretLine, caretCol);
                    } else {
                        int c = Math.max(0, (d < 0 ? left() : right()) + (left() == right() ? d : 0));
                        anchorCol = caretCol = c;
                        if (anchorLine == caretLine) exitBlock(); // 한 줄뿐이면 보통 캐럿으로
                        else moveCaret(caretLine, c);
                    }
                    return true;
                }
                case KeyEvent.VK_UP:
                case KeyEvent.VK_DOWN:
                    if (shift) {
                        extendLines(k == KeyEvent.VK_UP ? -1 : 1);
                        return true;
                    }
                    if (anchorLine == caretLine) { // 한 줄뿐이면 보통 캐럿 이동
                        exitBlock();
                        return false;
                    }
                    shiftBlock(k == KeyEvent.VK_UP ? -1 : 1);
                    return true;
                case KeyEvent.VK_HOME:
                    if (ragged != null) moveEach((line, c) -> 0, shift);
                    else if (shift) moveCaret(caretLine, 0); else {
                        anchorCol = caretCol = 0;
                        repaint();
                    }
                    return true;
                case KeyEvent.VK_END: {
                    if (ragged != null) {
                        moveEach((line, c) -> lineLen(line), shift);
                        return true;
                    }
                    int max = 0;
                    for (int line = top(); line <= bottom(); line++) max = Math.max(max, lineLen(line));
                    if (shift) moveCaret(caretLine, max); else {
                        anchorCol = caretCol = max;
                        repaint();
                    }
                    return true;
                }
                case KeyEvent.VK_TAB:
                    if (!isEditable()) return true;
                    int ts = getTabSize();
                    StringBuilder sp = new StringBuilder();
                    for (int i = left() % ts; i < ts; i++) sp.append(' ');
                    blockType(sp.toString());
                    return true;
                case KeyEvent.VK_ENTER:
                    exitBlock();
                    return false;
                default:
                    return false; // 글자 키는 KEY_TYPED 에서 처리
            }
        }
        boolean ctrl = mods == InputEvent.CTRL_DOWN_MASK;
        boolean ctrlShift = mods == (InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK);
        if (ctrl || ctrlShift) {
            switch (k) {
                case KeyEvent.VK_LEFT:
                case KeyEvent.VK_RIGHT: { // 줄마다 단어 단위
                    int d = k == KeyEvent.VK_LEFT ? -1 : 1;
                    moveEach((line, c) -> wordCol(line, c, d), ctrlShift);
                    return true;
                }
                case KeyEvent.VK_UP:
                case KeyEvent.VK_DOWN:
                    if (ctrlShift) extendLines(k == KeyEvent.VK_UP ? -1 : 1);
                    return ctrlShift; // Ctrl+위/아래는 화면만 스크롤
                case KeyEvent.VK_HOME:
                case KeyEvent.VK_END:
                    if (ctrlShift) {
                        extendLines(k == KeyEvent.VK_HOME ? -getLineCount() : getLineCount());
                        return true;
                    }
                    break;
                default:
                    break;
            }
        }
        // 복사/잘라내기/붙여넣기는 copy()/cut()/paste() 재정의로 처리된다
        if (ks.equals(KeyStroke.getKeyStroke("ctrl C")) || ks.equals(KeyStroke.getKeyStroke("ctrl X"))
                || ks.equals(KeyStroke.getKeyStroke("ctrl V")) || ks.equals(KeyStroke.getKeyStroke("ctrl INSERT"))
                || ks.equals(KeyStroke.getKeyStroke("shift INSERT")) || ks.equals(KeyStroke.getKeyStroke("shift DELETE"))) {
            return false;
        }
        // 그 밖의 단축키(실행, 실행 취소 등)는 열 선택을 끝내고 원래대로 처리
        exitBlock();
        return false;
    }

    /** 한글 등을 조합하던 중이면 그 글자를 확정하게 하고 true. 확정된 글자는 다음 이벤트로 들어온다. */
    boolean finishComposing() {
        java.awt.im.InputContext ic = composing ? getInputContext() : null;
        if (ic == null) return false;
        ic.endComposition();
        return true;
    }

    @Override
    protected void processInputMethodEvent(InputMethodEvent e) {
        if (e.getID() == InputMethodEvent.INPUT_METHOD_TEXT_CHANGED) {
            AttributedCharacterIterator t = e.getText();
            composing = t != null && t.getEndIndex() - t.getBeginIndex() > e.getCommittedCharacterCount();
        }
        if (block && e.getID() == InputMethodEvent.INPUT_METHOD_TEXT_CHANGED) {
            // 한글 등 입력기: 조합이 끝난 글자만 사각형에 넣는다
            int committed = e.getCommittedCharacterCount();
            AttributedCharacterIterator it = e.getText();
            if (committed > 0 && it != null && isEditable()) {
                StringBuilder sb = new StringBuilder();
                char c = it.first();
                for (int i = 0; i < committed && c != AttributedCharacterIterator.DONE; i++, c = it.next()) sb.append(c);
                blockType(sb.toString());
            }
            e.consume();
            return;
        }
        super.processInputMethodEvent(e);
    }

    @Override
    protected void processMouseEvent(MouseEvent e) {
        boolean left = SwingUtilities.isLeftMouseButton(e);
        boolean middle = SwingUtilities.isMiddleMouseButton(e);
        if (e.getID() == MouseEvent.MOUSE_PRESSED && !e.isPopupTrigger()) {
            boolean alt = (e.getModifiersEx() & InputEvent.ALT_DOWN_MASK) != 0;
            altMouse = alt && left;
            // Shift(+Ctrl)+클릭/끌기: 새로 시작하지 않고 지금 열 선택을 거기까지 늘린다
            boolean shiftClick = left && (block || columnMode) && (e.getModifiersEx() & InputEvent.SHIFT_DOWN_MASK) != 0;
            if (shiftClick || (left && (alt || columnMode) && e.getClickCount() == 1) || middle) {
                requestFocusInWindow();
                int[] lc = lineColAt(e.getPoint());
                if (shiftClick) extendTo(lc[0], lc[1]);
                else startBlock(lc[0], lc[1]);
                dragging = true;
                e.consume();
                return;
            }
            if (block) exitBlock();
        } else if (e.getID() == MouseEvent.MOUSE_RELEASED && dragging) {
            dragging = false;
            if (anchorLine == caretLine && anchorCol == caretCol) {
                // 끌지 않고 클릭만 했으면 보통 캐럿으로
                int line = caretLine;
                int col = caretCol;
                exitBlock();
                setCaretPosition(offsetOf(line, col));
            }
            e.consume();
            return;
        } else if (dragging && (e.getID() == MouseEvent.MOUSE_CLICKED)) {
            e.consume();
            return;
        }
        super.processMouseEvent(e);
    }

    /** 마우스 위치까지 사각형으로 늘린다. */
    private void extendTo(int line, int col) {
        ensureBlock();
        if (ragged != null) {
            anchorCol = ragged.get(anchorLine)[0];
            ragged = null;
        }
        moveCaret(line, col);
    }

    @Override
    protected void processMouseMotionEvent(MouseEvent e) {
        if (dragging && e.getID() == MouseEvent.MOUSE_DRAGGED) {
            int[] lc = lineColAt(e.getPoint());
            extendTo(lc[0], lc[1]);
            e.consume();
            return;
        }
        super.processMouseMotionEvent(e);
    }

    /** 열 선택 사각형과 줄마다의 캐럿을 그린다. */
    private final class BlockPainter implements Highlighter.HighlightPainter {
        @Override
        public void paint(Graphics g, int p0, int p1, Shape bounds, JTextComponent c) {
            if (!block) return;
            Graphics2D g2 = (Graphics2D) g;
            Color sel = getSelectionColor();
            Color caret = getCaretColor();
            int lh = getLineHeight();
            Rectangle clip = g.getClipBounds();
            for (int line = top(); line <= bottom(); line++) {
                int y;
                try {
                    Rectangle2D r = modelToView2D(getLineStartOffset(line));
                    if (r == null) continue;
                    y = (int) r.getY();
                } catch (BadLocationException ex) {
                    continue;
                }
                if (clip != null && (y > clip.y + clip.height || y + lh < clip.y)) continue;
                int x1 = xOf(line, left(line));
                int x2 = xOf(line, right(line));
                if (x2 > x1) {
                    g2.setColor(sel);
                    g2.fillRect(x1, y, x2 - x1, lh);
                }
                g2.setColor(caret);
                int cx = xOf(line, caretColOf(line));
                g2.fillRect(cx, y, 2, lh);
            }
        }
    }

    // ------------------------------------------------------------------ 줄 편집

    /** 선택이 걸친 줄 범위 {첫 줄, 끝 줄}. 선택 끝이 줄 맨 앞이면 그 줄은 뺀다. */
    private int[] selectedLines() throws BadLocationException {
        int s = getSelectionStart();
        int e = getSelectionEnd();
        int l1 = getLineOfOffset(s);
        int l2 = getLineOfOffset(e);
        if (e > s && l2 > l1 && e == getLineStartOffset(l2)) l2--;
        return new int[]{l1, l2};
    }

    /**
     * 줄 주석 켜기/끄기 (선택이 걸친 모든 줄). 모두 주석이면 풀고, 아니면 줄 맨 앞에 marker 를 붙인다.
     * 풀 때는 --, # 어느 쪽이든 뗀다.
     */
    public void toggleComment(String marker) {
        exitBlock();
        try {
            int[] ln = selectedLines();
            List<Integer> lines = new ArrayList<>();
            boolean all = true;
            for (int l = ln[0]; l <= ln[1]; l++) {
                String s = lineText(l);
                if (s.isBlank()) continue;
                lines.add(l);
                String t = s.stripLeading();
                all &= t.startsWith("--") || t.startsWith("#");
            }
            if (lines.isEmpty()) { // 빈 줄 하나면 거기서 주석을 쓰기 시작한다
                insert(marker, getLineStartOffset(ln[0]));
                setCaretPosition(getLineStartOffset(ln[0]) + marker.length());
                return;
            }
            boolean selected = getSelectionStart() != getSelectionEnd();
            boolean fromLineStart = selected && getSelectionStart() == getLineStartOffset(ln[0]);
            javax.swing.text.Position from = getDocument().createPosition(getSelectionStart());
            javax.swing.text.Position to = getDocument().createPosition(getSelectionEnd());
            beginAtomicEdit();
            try {
                for (int l : lines) {
                    int at = getLineStartOffset(l);
                    if (all) {
                        String s = lineText(l);
                        int a = s.length() - s.stripLeading().length();
                        int b = a + (s.charAt(a) == '#' ? 1 : 2);
                        if (b < s.length() && s.charAt(b) == ' ') b++;
                        getDocument().remove(at + a, b - a);
                    } else {
                        getDocument().insertString(at, marker, null);
                    }
                }
            } finally {
                endAtomicEdit();
            }
            if (selected) select(fromLineStart ? getLineStartOffset(ln[0]) : from.getOffset(), to.getOffset()); // 붙인 표시까지 선택에 들어가게
            else setCaretPosition(to.getOffset());
        } catch (BadLocationException ignored) {
            // 무시
        }
    }

    private String lineText(int line) throws BadLocationException {
        int a = getLineStartOffset(line);
        String s = getText(a, getLineEndOffset(line) - a);
        return s.endsWith("\n") ? s.substring(0, s.length() - 1) : s;
    }

    /** 줄 복제. 한 줄 안의 선택이면 선택한 글자만 바로 뒤에 복제한다. */
    public void duplicateLines() {
        exitBlock();
        try {
            int s = getSelectionStart();
            int e = getSelectionEnd();
            if (e > s && getLineOfOffset(s) == getLineOfOffset(e)) {
                String t = getText(s, e - s);
                getDocument().insertString(e, t, null);
                select(e, e + t.length());
                return;
            }
            int[] ln = selectedLines();
            int a = getLineStartOffset(ln[0]);
            int b = getLineEndOffset(ln[1]);
            String text = getText(a, b - a);
            int caretRel = getCaretPosition() - a;
            boolean lastLine = !text.endsWith("\n");
            beginAtomicEdit();
            try {
                if (lastLine) {
                    getDocument().insertString(b, "\n" + text, null);
                } else {
                    getDocument().insertString(b, text, null);
                }
            } finally {
                endAtomicEdit();
            }
            int newStart = lastLine ? b + 1 : b;
            if (e > s) select(newStart + (s - a), newStart + (e - a)); else setCaretPosition(newStart + caretRel);
        } catch (BadLocationException ignored) {
            // 무시
        }
    }

    /** 줄 삭제 (선택이 걸친 모든 줄). */
    public void deleteLines() {
        exitBlock();
        try {
            int[] ln = selectedLines();
            int a = getLineStartOffset(ln[0]);
            int b = getLineEndOffset(ln[1]);
            int col = getCaretPosition() - getLineStartOffset(getLineOfOffset(getCaretPosition()));
            boolean endsWithNewline = b > a && getText(b - 1, 1).equals("\n");
            if (!endsWithNewline && a > 0) a--; // 마지막 줄이면 앞 줄의 줄바꿈을 지운다
            getDocument().remove(a, b - a);
            int line = Math.min(ln[0], getLineCount() - 1);
            setCaretPosition(getLineStartOffset(line) + Math.min(col, lineLen(line)));
        } catch (BadLocationException ignored) {
            // 무시
        }
    }

    /** 줄 위/아래로 이동 (선택이 걸친 줄 전체). */
    public void moveLines(int dir) {
        exitBlock();
        try {
            int[] ln = selectedLines();
            if (dir < 0 && ln[0] == 0) return;
            if (dir > 0 && ln[1] >= getLineCount() - 1) return;
            int selS = getSelectionStart();
            int selE = getSelectionEnd();
            int a = getLineStartOffset(ln[0]);
            int b = getLineEndOffset(ln[1]);
            String block = getText(a, b - a);
            if (!block.endsWith("\n")) block += "\n";
            beginAtomicEdit();
            int shift;
            try {
                if (dir < 0) {
                    int pa = getLineStartOffset(ln[0] - 1);
                    String prev = getText(pa, a - pa);
                    String rest = getText(a, b - a);
                    boolean last = !rest.endsWith("\n");
                    getDocument().remove(pa, b - pa);
                    String moved = last ? rest + "\n" + prev.substring(0, prev.length() - 1) : rest + prev;
                    getDocument().insertString(pa, moved, null);
                    shift = -(a - pa);
                } else {
                    int nb = getLineEndOffset(ln[1] + 1);
                    String next = getText(b, nb - b);
                    String cur = getText(a, b - a);
                    boolean last = !next.endsWith("\n");
                    getDocument().remove(a, nb - a);
                    String moved = last ? next + "\n" + cur.substring(0, cur.length() - 1) : next + cur;
                    getDocument().insertString(a, moved, null);
                    shift = last ? next.length() + 1 : next.length();
                }
            } finally {
                endAtomicEdit();
            }
            int len = getDocument().getLength();
            if (selE > selS) select(clamp(selS + shift, 0, len), clamp(selE + shift, 0, len));
            else setCaretPosition(clamp(selS + shift, 0, len));
        } catch (BadLocationException ignored) {
            // 무시
        }
    }
}
