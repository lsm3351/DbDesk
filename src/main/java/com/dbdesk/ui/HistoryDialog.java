package com.dbdesk.ui;

import com.dbdesk.core.History;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rtextarea.RTextScrollPane;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 실행 기록 창. */
public class HistoryDialog extends JDialog {
    private final MainFrame frame;
    private final ConsolePanel console;
    private final List<History.Entry> all = History.newestFirst();
    private final JList<History.Entry> list = new JList<>();
    private final JTextField filter = new JTextField(30);
    private final JCheckBox onlyThis = new JCheckBox("현재 접속만");
    private final RSyntaxTextArea preview = new RSyntaxTextArea(8, 60);

    static void show(MainFrame frame, ConsolePanel console) {
        new HistoryDialog(frame, console).setVisible(true);
    }

    private HistoryDialog(MainFrame frame, ConsolePanel console) {
        super(frame, "실행 기록", ModalityType.MODELESS);
        this.frame = frame;
        this.console = console;
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss");

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foc) {
                super.getListCellRendererComponent(l, v, i, sel, foc);
                History.Entry e = (History.Entry) v;
                String g = Ui.hex(sel ? getForeground() : Ui.gray());
                String sql = oneLine(e);
                String st = e.status.equals("오류") ? "<span style='color:" + Ui.hex(Ui.danger()) + "'>오류</span>" : Ui.html(e.status);
                setText("<html><span style='color:" + g + "'>" + fmt.format(new Date(e.time)) + " · " + Ui.html(e.conn)
                        + " · " + e.ms + "ms · </span>" + st + "<br>" + Ui.html(sql) + "</html>");
                return this;
            }
        });
        list.addListSelectionListener(e -> {
            History.Entry en = list.getSelectedValue();
            preview.setText(en == null ? "" : en.sql);
            preview.setCaretPosition(0);
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) insert();
            }
        });
        Ui.key(list, "ENTER", "insert", this::insert);

        preview.setSyntaxEditingStyle(SyntaxConstants.SYNTAX_STYLE_SQL);
        SqlColors.install(preview, () -> com.dbdesk.core.DbType.H2); // 어느 DB 의 SQL 이든 무난하게
        preview.setEditable(false);
        Themes.styleEditor(preview);

        filter.putClientProperty("JTextField.placeholderText", "SQL 또는 접속 이름으로 찾기");
        filter.putClientProperty("JTextField.showClearButton", true);
        filter.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refill(); }
            public void removeUpdate(DocumentEvent e) { refill(); }
            public void changedUpdate(DocumentEvent e) { refill(); }
        });
        Ui.key(filter, "DOWN", "down", () -> {
            list.requestFocusInWindow();
            if (list.getSelectedIndex() < 0 && list.getModel().getSize() > 0) list.setSelectedIndex(0);
        });
        onlyThis.setSelected(console != null);
        onlyThis.setEnabled(console != null);
        onlyThis.addActionListener(e -> refill());

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        top.add(filter, BorderLayout.CENTER);
        top.add(onlyThis, BorderLayout.EAST);

        RTextScrollPane previewScroll = new RTextScrollPane(preview);
        Themes.styleEditor(preview);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(list), previewScroll);
        split.setResizeWeight(0.65);
        split.setBorder(BorderFactory.createEmptyBorder());

        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6));
        JButton ins = new JButton("콘솔에 넣기");
        ins.addActionListener(e -> insert());
        JButton copy = new JButton("복사");
        copy.addActionListener(e -> {
            History.Entry en = list.getSelectedValue();
            if (en != null) Ui.copy(en.sql);
        });
        JButton close = new JButton("닫기");
        close.addActionListener(e -> dispose());
        south.add(ins);
        south.add(copy);
        south.add(close);

        getContentPane().add(top, BorderLayout.NORTH);
        getContentPane().add(split, BorderLayout.CENTER);
        getContentPane().add(south, BorderLayout.SOUTH);
        Ui.key(getRootPane(), "ESCAPE", "close", this::dispose);
        refill();
        setSize(900, 640);
        setLocationRelativeTo(frame);
    }

    private void refill() {
        List<History.Entry> shown = new ArrayList<>();
        String q = filter.getText().trim().toLowerCase(Locale.ROOT);
        String conn = onlyThis.isSelected() && console != null ? console.info.name : null;
        for (History.Entry e : all) {
            if (conn != null && !conn.equals(e.conn)) continue;
            if (!q.isEmpty() && !e.sql.toLowerCase(Locale.ROOT).contains(q) && !e.conn.toLowerCase(Locale.ROOT).contains(q)) continue;
            shown.add(e);
            if (shown.size() >= 2000) break;
        }
        Ui.fillList(list, shown, HistoryDialog::oneLine);
    }

    private static String oneLine(History.Entry e) {
        String sql = (e.sql.length() > 1000 ? e.sql.substring(0, 1000) : e.sql).replaceAll("\\s+", " ");
        return sql.length() > 150 ? sql.substring(0, 150) + "…" : sql;
    }

    private void insert() {
        History.Entry e = list.getSelectedValue();
        if (e == null) return;
        ConsolePanel c = console != null ? console : frame.activeConsole();
        if (c == null) {
            Ui.copy(e.sql);
            frame.status("열린 콘솔이 없어 클립보드에 복사했습니다.");
        } else {
            c.insertText(e.sql.endsWith(";") ? e.sql : e.sql + ";");
        }
        dispose();
    }
}
