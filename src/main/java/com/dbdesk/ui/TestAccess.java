package com.dbdesk.ui;

import java.util.List;

/** 자체 시험(SelfTest)에서 패키지 안 기능을 부르기 위한 창구. */
public final class TestAccess {
    private TestAccess() {
    }

    public static List<String> identAt(String text, int caret) {
        return ObjectInfoPopup.identAt(text, caret);
    }

    /** 열 선택(줄 l1~l2, 칸 c1~c2)을 만든 뒤 키를 차례로 누르고, 남은 상태와 본문을 돌려준다. "abc" 같은 한 글자는 입력. */
    public static String columnEdit(String text, int l1, int c1, int l2, int c2, String... keys) {
        SqlEditor ed = new SqlEditor(5, 40);
        ed.setText(text);
        ed.setCaretPosition(0);
        for (int i = 0; i < l1; i++) ed.setCaretPosition(ed.getText().indexOf('\n', ed.getCaretPosition()) + 1);
        ed.setCaretPosition(ed.getCaretPosition() + c1);
        ed.extendBlock(l2 - l1, c2 - c1);
        for (String k : keys) {
            if (k.length() == 1) {
                ed.processKeyEvent(new java.awt.event.KeyEvent(ed, java.awt.event.KeyEvent.KEY_TYPED, 0, 0,
                        java.awt.event.KeyEvent.VK_UNDEFINED, k.charAt(0)));
            } else {
                javax.swing.KeyStroke s = javax.swing.KeyStroke.getKeyStroke(k);
                int mods = s.getModifiers() & (java.awt.event.InputEvent.SHIFT_DOWN_MASK | java.awt.event.InputEvent.CTRL_DOWN_MASK);
                ed.processKeyEvent(new java.awt.event.KeyEvent(ed, java.awt.event.KeyEvent.KEY_PRESSED, 0, mods,
                        s.getKeyCode(), java.awt.event.KeyEvent.CHAR_UNDEFINED));
            }
        }
        return (ed.isBlockActive() ? "열|" : "끝|") + ed.getText().replace('\n', '/');
    }

    /** 글자 from~to 를 선택하고 주석 단축키를 times 번 누른 뒤의 본문 (줄바꿈은 /) 과 선택된 글. */
    public static String comment(String text, int from, int to, com.dbdesk.core.DbType t, int times) {
        SqlEditor ed = new SqlEditor(5, 40);
        ed.setText(text);
        ed.select(from, to);
        for (int i = 0; i < times; i++) ed.toggleComment(com.dbdesk.core.SqlComments.lineMarker(t));
        String sel = ed.getSelectedText();
        return (ed.getText() + (sel == null ? "" : " [" + sel + "]")).replace('\n', '/');
    }

    /** n 줄짜리 목록을 두 번 채우는 동안 줄을 그려 본 횟수. 줄 수에 비례해 늘면 큰 목록에서 화면이 멈춘다. */
    public static int listFillCost(int n) {
        int[] count = new int[1];
        javax.swing.JList<Integer> list = new javax.swing.JList<>();
        list.setCellRenderer((l, v, i, sel, foc) -> {
            count[0]++;
            return new javax.swing.JLabel("<html>" + v + "</html>");
        });
        List<Integer> items = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) items.add(i);
        for (int k = 0; k < 2; k++) {
            Ui.fillList(list, items, String::valueOf);
            list.getPreferredSize();
        }
        return count[0];
    }

    /**
     * 탭 a, b, c, d, e 중 하나를 fromX 에서 toX 로 끌어 놓은 뒤의 순서. x 는 탭 번호 + 탭 안의 위치(0~1).
     * 보고 있는 탭에는 * 를, 그 탭이 창에서 떨어졌다 붙었으면 끝에 ! 를 붙인다.
     */
    public static String tabDrag(int selected, double fromX, double toX, int dy) {
        DragTabbedPane t = new DragTabbedPane();
        t.setTabLayoutPolicy(javax.swing.JTabbedPane.SCROLL_TAB_LAYOUT);
        boolean[] removed = new boolean[1];
        for (String s : "a b c d e".split(" ")) t.addTab(s, new javax.swing.JPanel());
        t.setSelectedIndex(selected);
        t.setSize(900, 200);
        t.doLayout();
        java.awt.Component sel = t.getSelectedComponent();
        t.addContainerListener(new java.awt.event.ContainerAdapter() {
            @Override
            public void componentRemoved(java.awt.event.ContainerEvent e) {
                if (e.getChild() == sel) removed[0] = true;
            }
        });
        java.awt.Point a = tabPoint(t, fromX);
        java.awt.Point b = tabPoint(t, toX);
        mouse(t, java.awt.event.MouseEvent.MOUSE_PRESSED, a.x, a.y);
        mouse(t, java.awt.event.MouseEvent.MOUSE_DRAGGED, (a.x + b.x) / 2, a.y);
        mouse(t, java.awt.event.MouseEvent.MOUSE_DRAGGED, b.x, b.y + dy);
        mouse(t, java.awt.event.MouseEvent.MOUSE_RELEASED, b.x, b.y + dy);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.getTabCount(); i++) sb.append(t.getComponentAt(i) == t.getSelectedComponent() ? "*" : "").append(t.getTitleAt(i));
        return sb + (removed[0] ? "!" : "");
    }

    /** F2 정보 창의 표에서 (r1,c1) 셀부터 (r2,c2) 셀까지 끌고 복사했을 때 나가는 글. 탭은 >, 줄바꿈은 / 로. */
    public static String infoCopy(int r1, int c1, int r2, int c2) {
        List<com.dbdesk.core.ColumnInfo> cols = java.util.Arrays.asList(
                new com.dbdesk.core.ColumnInfo("ID", "INT", 0, 0, false, true, "번호"),
                new com.dbdesk.core.ColumnInfo("NAME", "VARCHAR", 50, 0, true, false, "이름\n(한글)"),
                new com.dbdesk.core.ColumnInfo("AMT", "NUMBER", 10, 2, true, false, ""));
        ObjectInfoPopup.Model m = new ObjectInfoPopup.Model(cols);
        javax.swing.JTable t = ObjectInfoPopup.columnTable(m, new javax.swing.table.TableRowSorter<>(m), n -> { });
        t.changeSelection(r1, c1, false, false); // 누르기
        if (r1 != r2 || c1 != c2) t.changeSelection(r2, c2, false, true); // 끌기
        return ObjectInfoPopup.selectedText(t).replace('\t', '>').replace('\n', '/');
    }

    /** exe 용 .ico 에 든 그림들: "폭:비트맵 폭" 목록. 파일 길이가 맞지 않으면 끝에 ! 를 붙인다. */
    public static String icon() throws java.io.IOException {
        byte[] b = AppIcon.ico();
        java.nio.ByteBuffer d = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        StringBuilder sb = new StringBuilder();
        int end = 0;
        for (int i = 0; i < d.getShort(4); i++) {
            int e = 6 + 16 * i;
            int at = d.getInt(e + 12);
            end = at + d.getInt(e + 8);
            boolean png = (b[at] & 0xff) == 0x89;
            sb.append(i > 0 ? " " : "").append(b[e] & 0xff).append(':').append(png ? "png" : String.valueOf(d.getInt(at + 4)));
        }
        return sb + (end == b.length ? "" : "!");
    }

    /** CSV 저장 창에 text 를 적었을 때 쓰게 될 파일. 못 쓰는 경로면 "!". dir 은 적은 경로가 이미 있는 폴더인지. */
    public static String savePath(String text, boolean dir) {
        try {
            java.nio.file.Path p = SavePathDialog.parse(text, java.nio.file.Paths.get("C:\\data"));
            return SavePathDialog.target(p, dir || SavePathDialog.endsWithSeparator(text), "부서.csv").toString();
        } catch (IllegalArgumentException e) {
            return "!";
        }
    }

    public static String safeName(String s) {
        return SavePathDialog.safeName(s);
    }

    private static java.awt.Point tabPoint(javax.swing.JTabbedPane t, double x) {
        java.awt.Rectangle r = t.getBoundsAt((int) x);
        return new java.awt.Point(r.x + (int) (r.width * (x - (int) x)), r.y + r.height / 2);
    }

    private static void mouse(java.awt.Component c, int id, int x, int y) {
        int mods = id == java.awt.event.MouseEvent.MOUSE_RELEASED ? 0 : java.awt.event.InputEvent.BUTTON1_DOWN_MASK;
        c.dispatchEvent(new java.awt.event.MouseEvent(c, id, System.currentTimeMillis(), mods, x, y, 1, false,
                id == java.awt.event.MouseEvent.MOUSE_DRAGGED ? 0 : java.awt.event.MouseEvent.BUTTON1));
    }

    public static int match(String name, String entered) {
        return match(name, "", entered);
    }

    /** 자동완성에서 이 이름(코멘트)이 나오는지: 0 안 나옴, 클수록 위. */
    public static int match(String name, String comment, String entered) {
        return new SqlCompletionProvider.Matcher(entered, entered.chars().anyMatch(c -> c > 127)).rank(name, comment);
    }
}