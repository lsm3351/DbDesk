package com.dbdesk;

import com.dbdesk.core.Settings;
import com.dbdesk.ui.MainFrame;
import com.dbdesk.ui.Themes;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/** DbDesk 시작점. */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        // FlatLaf 네이티브 라이브러리(dll)는 반입 문제로 빼 두었으므로 찾지 않게 한다
        System.setProperty("flatlaf.useNativeLibrary", "false");
        System.setProperty("sun.java2d.uiScale.enabled", "true");
        Settings.load();
        com.dbdesk.ui.Keymap.load();
        SwingUtilities.invokeLater(() -> {
            try {
                Themes.apply(Settings.dark);
                new MainFrame().setVisible(true);
            } catch (Throwable t) {
                t.printStackTrace();
                JOptionPane.showMessageDialog(null, "시작 실패: " + t, "DbDesk", JOptionPane.ERROR_MESSAGE);
                System.exit(1);
            }
        });
    }
}
