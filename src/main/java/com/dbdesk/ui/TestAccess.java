package com.dbdesk.ui;

import java.util.List;
import java.util.Locale;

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

    public static int match(String name, String entered) {
        return SqlCompletionProvider.match(name, "", entered, entered.toLowerCase(Locale.ROOT), false);
    }
}