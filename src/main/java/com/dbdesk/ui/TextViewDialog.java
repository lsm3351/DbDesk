package com.dbdesk.ui;

import com.dbdesk.core.JsonFormat;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.Token;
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

/** 긴 값, DDL 보기 창. 값이 JSON 이면 들여쓰기해서 보여 준다. */
public class TextViewDialog extends JDialog {

    /** sql: 보여 줄 글이 SQL 이면 그 DB 종류, 아니면 null. */
    public static void show(Component parent, String title, String text, com.dbdesk.core.DbType sql, Consumer<String> insert) {
        Window w = parent instanceof Window ? (Window) parent : javax.swing.SwingUtilities.getWindowAncestor(parent);
        new TextViewDialog(w, title, text, sql, insert).setVisible(true);
    }

    private TextViewDialog(Window owner, String title, String text, com.dbdesk.core.DbType db, Consumer<String> insert) {
        super(owner, title, ModalityType.MODELESS);
        boolean sql = db != null;
        String pretty = sql ? null : JsonFormat.format(text);
        boolean json = pretty != null;
        RSyntaxTextArea ta = new RSyntaxTextArea(json ? pretty : text);
        ta.setSyntaxEditingStyle(sql ? SyntaxConstants.SYNTAX_STYLE_SQL
                : json ? SyntaxConstants.SYNTAX_STYLE_JSON : SyntaxConstants.SYNTAX_STYLE_NONE);
        ta.setEditable(true);
        ta.setCodeFoldingEnabled(json); // JSON 은 { } [ ] 단위로 접을 수 있다
        ta.setCaretPosition(0);
        RTextScrollPane sp = new RTextScrollPane(ta);
        sp.setLineNumbersEnabled(sql || json);
        sp.setFoldIndicatorEnabled(json);
        if (json) sp.getGutter().setExpandedFoldRenderStrategy(org.fife.ui.rtextarea.ExpandedFoldRenderStrategy.ALWAYS); // 접기 화살표를 늘 보이게
        sp.setBorder(BorderFactory.createEmptyBorder());
        Themes.styleEditor(ta);
        if (sql) SqlColors.install(ta, () -> db);
        if (json) ta.getFoldManager().reparse(); // 기다리지 않고 바로 접을 수 있게
        // 키가 숫자 값과 같은 색이 되지 않게
        if (json) ta.getSyntaxScheme().getStyle(Token.VARIABLE).foreground = ta.getSyntaxScheme().getStyle(Token.FUNCTION).foreground;

        JCheckBox wrap = new JCheckBox("줄 바꿈", !sql && !json);
        ta.setLineWrap(wrap.isSelected());
        wrap.addActionListener(e -> ta.setLineWrap(wrap.isSelected()));

        JPanel south = new JPanel(new BorderLayout());
        south.setBorder(BorderFactory.createEmptyBorder(6, 10, 8, 10));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.add(wrap);
        if (json) {
            JCheckBox fmt = new JCheckBox("JSON 정렬", true);
            fmt.setToolTipText("끄면 DB 에 저장된 원문 그대로 보여 줍니다");
            fmt.addActionListener(e -> {
                boolean on = fmt.isSelected();
                ta.setText(on ? pretty : text);
                ta.setCaretPosition(0);
                ta.getFoldManager().reparse();
                wrap.setSelected(!on); // 원문은 대개 한 줄이라 줄 바꿈을 켠다
                ta.setLineWrap(!on);
            });
            left.add(fmt);
        }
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
