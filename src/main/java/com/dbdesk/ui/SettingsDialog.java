package com.dbdesk.ui;

import com.dbdesk.core.Settings;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;

/** 설정 창. */
public class SettingsDialog extends JDialog {

    /** tab: 0 일반, 1 단축키. */
    static void show(MainFrame frame, int tab) {
        new SettingsDialog(frame, tab).setVisible(true);
    }

    private SettingsDialog(MainFrame frame, int tab) {
        super(frame, "설정", true);
        JCheckBox dark = new JCheckBox("다크 테마", Settings.dark);
        JComboBox<String> font = new JComboBox<>();
        font.addItem("Monospaced");
        for (String f : GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()) font.addItem(f);
        font.setSelectedItem(Settings.editorFont);
        JSpinner size = new JSpinner(new SpinnerNumberModel(Settings.editorFontSize, 9, 32, 1));
        JSpinner page = new JSpinner(new SpinnerNumberModel(Settings.pageSize, 50, 100000, 100));
        JCheckBox blank = new JCheckBox("빈 줄을 문장 구분으로 사용 (세미콜론으로 끝낸 문장은 빈 줄이 있어도 이어짐)", Settings.blankLineDelimiter);
        JCheckBox noWhere = new JCheckBox("WHERE 없는 UPDATE/DELETE 실행 전에 확인", Settings.confirmNoWhere);

        JCheckBox check = new JCheckBox("입력 중 SQL 오류 표시 (빨간 밑줄)", Settings.sqlCheck);

        String[] hintValues = {Settings.HINTS_STATEMENT, Settings.HINTS_LINE, Settings.HINTS_OFF};
        JComboBox<String> hints = new JComboBox<>(new String[]{"커서가 있는 문장", "커서가 있는 줄만", "끄기"});
        hints.setToolTipText("SQL 오른쪽에 필드와 테이블 코멘트를 보여 줍니다. 글에는 들어가지 않습니다.");
        hints.setSelectedIndex(Math.max(0, java.util.Arrays.asList(hintValues).indexOf(Settings.fieldHints)));

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(12, 14, 6, 14));
        int r = 0;
        row(form, r++, "테마", dark);
        row(form, r++, "에디터 글꼴", font);
        row(form, r++, "", hint("한글이 깨져 보이면 D2Coding, 나눔고딕코딩 또는 Monospaced 를 고르세요."));
        row(form, r++, "글꼴 크기", size);
        row(form, r++, "한 번에 가져올 행", page);
        row(form, r++, "필드 코멘트 보기", hints);
        row(form, r++, "", blank);
        row(form, r++, "", noWhere);
        row(form, r++, "", check);

        JButton ok = new JButton("확인");
        JButton cancel = new JButton("취소");
        KeymapPanel keys = new KeymapPanel();
        ok.addActionListener(e -> {
            String conflict = keys.conflicts();
            if (conflict != null && !Ui.confirm(this, "단축키", "같은 키를 쓰는 기능이 있습니다. 이 경우 한 가지만 동작합니다.\n\n"
                    + conflict + "\n그래도 저장할까요?")) return;
            keys.apply();
            boolean themeChanged = dark.isSelected() != Settings.dark;
            Settings.dark = dark.isSelected();
            Settings.editorFont = (String) font.getSelectedItem();
            Settings.editorFontSize = (Integer) size.getValue();
            Settings.pageSize = (Integer) page.getValue();
            Settings.blankLineDelimiter = blank.isSelected();
            Settings.confirmNoWhere = noWhere.isSelected();
            Settings.sqlCheck = check.isSelected();
            Settings.fieldHints = hintValues[hints.getSelectedIndex()];
            Settings.save();
            dispose();
            frame.applySettings(themeChanged);
        });
        cancel.addActionListener(e -> dispose());
        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 8));
        south.add(ok);
        south.add(cancel);

        javax.swing.JTabbedPane tabs = new javax.swing.JTabbedPane();
        JPanel general = new JPanel(new BorderLayout());
        general.add(form, BorderLayout.NORTH);
        tabs.addTab("일반", general);
        tabs.addTab("단축키", keys);
        tabs.setSelectedIndex(tab);
        getContentPane().add(tabs, BorderLayout.CENTER);
        getContentPane().add(south, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(ok);
        Ui.key(getRootPane(), "ESCAPE", "close", this::dispose);
        pack();
        setLocationRelativeTo(frame);
    }

    private static JLabel hint(String s) {
        JLabel l = new JLabel(s);
        l.setForeground(Ui.gray());
        return l;
    }

    private static void row(JPanel p, int r, String label, JComponent c) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridy = r;
        g.gridx = 0;
        g.anchor = GridBagConstraints.WEST;
        g.insets = new Insets(4, 0, 4, 12);
        p.add(new JLabel(label), g);
        g.gridx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        g.insets = new Insets(4, 0, 4, 0);
        p.add(c, g);
    }
}
