package com.dbdesk.ui;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rtextarea.RTextScrollPane;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.util.function.Consumer;

/** 긴 값, DDL 보기 창. */
public class TextViewDialog extends JDialog {

    public static void show(Component parent, String title, String text, boolean sql, Consumer<String> insert) {
        Window w = parent instanceof Window ? (Window) parent : javax.swing.SwingUtilities.getWindowAncestor(parent);
        new TextViewDialog(w, title, text, sql, insert).setVisible(true);
    }

    private TextViewDialog(Window owner, String title, String text, boolean sql, Consumer<String> insert) {
        super(owner, title, ModalityType.MODELESS);
        RSyntaxTextArea ta = new RSyntaxTextArea(text);
        ta.setSyntaxEditingStyle(sql ? SyntaxConstants.SYNTAX_STYLE_SQL : SyntaxConstants.SYNTAX_STYLE_NONE);
        ta.setEditable(true);
        ta.setCodeFoldingEnabled(false);
        ta.setCaretPosition(0);
        RTextScrollPane sp = new RTextScrollPane(ta);
        sp.setLineNumbersEnabled(sql);
        sp.setBorder(BorderFactory.createEmptyBorder());
        Themes.styleEditor(ta);

        JCheckBox wrap = new JCheckBox("줄 바꿈", !sql);
        ta.setLineWrap(!sql);
        wrap.addActionListener(e -> ta.setLineWrap(wrap.isSelected()));

        JPanel south = new JPanel(new BorderLayout());
        south.setBorder(BorderFactory.createEmptyBorder(6, 10, 8, 10));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.add(wrap);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton copy = new JButton("복사");
        copy.addActionListener(e -> Ui.copy(ta.getText()));
        right.add(copy);
        if (insert != null) {
            JButton ins = new JButton("콘솔에 삽입");
            ins.addActionListener(e -> {
                insert.accept(ta.getText());
                dispose();
            });
            right.add(ins);
        }
        JButton close = new JButton("닫기");
        close.addActionListener(e -> dispose());
        right.add(close);
        south.add(left, BorderLayout.WEST);
        south.add(right, BorderLayout.EAST);

        getContentPane().add(sp, BorderLayout.CENTER);
        getContentPane().add(south, BorderLayout.SOUTH);
        Ui.key(getRootPane(), "ESCAPE", "close", this::dispose);
        setSize(new Dimension(760, 520));
        setLocationRelativeTo(owner);
    }
}
