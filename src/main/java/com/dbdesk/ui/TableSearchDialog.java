package com.dbdesk.ui;

import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.MetaService;
import com.dbdesk.core.NameMatch;
import com.dbdesk.core.TableInfo;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 테이블 찾기 (Ctrl+N): 이름 또는 코멘트로 찾는다. */
public class TableSearchDialog extends JDialog {
    private static final String ALL = "(모든 스키마)";
    private final MainFrame frame;
    private final ConnectionInfo ci;
    private final MetaService meta;
    private final JTextField field = new JTextField(36);
    private final JComboBox<String> schemaBox = new JComboBox<>();
    private final JList<TableInfo> list = new JList<>();
    private final JLabel info = new JLabel(" ");
    private List<TableInfo> tables = Collections.emptyList();
    private boolean updating;

    static void show(MainFrame frame, ConnectionInfo ci) {
        if (ci == null) {
            JOptionPane.showMessageDialog(frame, "접속을 먼저 선택하세요.");
            return;
        }
        if (!Ui.ensurePassword(frame, ci)) return;
        new TableSearchDialog(frame, ci).setVisible(true);
    }

    private TableSearchDialog(MainFrame frame, ConnectionInfo ci) {
        super(frame, "테이블 찾기 - " + ci.name, ModalityType.MODELESS);
        this.frame = frame;
        this.ci = ci;
        this.meta = frame.meta(ci);

        field.putClientProperty("JTextField.placeholderText", "테이블 이름 또는 코멘트 (예: EMP, 사원)");
        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refill(); }
            public void removeUpdate(DocumentEvent e) { refill(); }
            public void changedUpdate(DocumentEvent e) { refill(); }
        });
        Ui.key(field, "DOWN", "down", () -> move(1));
        Ui.key(field, "UP", "up", () -> move(-1));
        field.addActionListener(e -> openData());
        schemaBox.addActionListener(e -> {
            if (!updating) loadTables();
        });

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean foc) {
                super.getListCellRendererComponent(l, v, i, sel, foc);
                TableInfo t = (TableInfo) v;
                String g = Ui.hex(sel ? getForeground() : Ui.gray());
                setIcon(t.isView() ? Icons.VIEW : Icons.TABLE);
                setText("<html>" + Ui.html(t.name) + "&nbsp;&nbsp;<span style='color:" + g + "'>" + Ui.html(t.comment)
                        + (ALL.equals(schemaBox.getSelectedItem()) ? "&nbsp;&nbsp;· " + Ui.html(t.schema) : "") + "</span></html>");
                return this;
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) openData();
            }
        });
        Ui.key(list, "ENTER", "open", this::openData);

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        top.add(field, BorderLayout.CENTER);
        top.add(schemaBox, BorderLayout.EAST);

        JPanel south = new JPanel(new BorderLayout());
        south.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
        info.setForeground(Ui.gray());
        south.add(info, BorderLayout.WEST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(btn("데이터 보기", this::openData));
        buttons.add(btn("SELECT 만들기", () -> act(t -> frame.insertSelect(ci, t))));
        buttons.add(btn("DDL", () -> act(t -> frame.showDdl(ci, t))));
        buttons.add(btn("트리에서 찾기", () -> act(t -> frame.revealTable(ci, t))));
        buttons.add(btn("이름 넣기", () -> act(t -> frame.insertIntoConsole(ci, t.name))));
        south.add(buttons, BorderLayout.EAST);

        getContentPane().add(top, BorderLayout.NORTH);
        getContentPane().add(new JScrollPane(list), BorderLayout.CENTER);
        getContentPane().add(south, BorderLayout.SOUTH);
        Ui.key(getRootPane(), "ESCAPE", "close", this::dispose);
        setSize(760, 520);
        setLocationRelativeTo(frame);

        ConsolePanel c = frame.activeConsole();
        String preferred = c != null && c.info.id.equals(ci.id) ? c.currentSchema() : null;
        info.setText("스키마 읽는 중 ...");
        Ui.bg(() -> new Object[]{meta.schemas(), meta.currentSchema()}, r -> {
            @SuppressWarnings("unchecked") List<String> schemas = (List<String>) r[0];
            String cur = preferred != null && !preferred.isEmpty() ? preferred : (String) r[1];
            updating = true;
            schemaBox.addItem(ALL);
            for (String s : schemas) schemaBox.addItem(s);
            schemaBox.setSelectedItem(cur);
            updating = false;
            loadTables();
        }, err -> info.setText("오류: " + Ui.message(err)));
    }

    private static JButton btn(String text, Runnable r) {
        JButton b = new JButton(text);
        b.setFocusable(false);
        b.addActionListener(e -> r.run());
        return b;
    }

    private void loadTables() {
        Object sel = schemaBox.getSelectedItem();
        String schema = sel == null || ALL.equals(sel) ? null : sel.toString();
        info.setText("테이블 읽는 중 ...");
        Ui.bg(() -> meta.tables(schema), l -> {
            tables = l;
            refill();
        }, err -> info.setText("오류: " + Ui.message(err)));
    }

    private void refill() {
        NameMatch q = new NameMatch(field.getText());
        List<TableInfo> prefix = new ArrayList<>();
        List<TableInfo> loose = new ArrayList<>(); // _ 를 빼고 보면 시작하는 것
        List<TableInfo> contains = new ArrayList<>();
        for (TableInfo t : tables) {
            int rank = q.name(t.name);
            if (rank == NameMatch.STARTS) prefix.add(t);
            else if (rank == NameMatch.STARTS_LOOSE) loose.add(t);
            else if (q.matches(t.name, t.comment)) contains.add(t);
        }
        prefix.addAll(loose);
        int max = 1000;
        List<TableInfo> shown = new ArrayList<>(prefix.subList(0, Math.min(max, prefix.size())));
        shown.addAll(contains.subList(0, Math.min(max - shown.size(), contains.size())));
        Ui.fillList(list, shown, t -> t.name + "   " + t.comment + "   · " + t.schema);
        int total = prefix.size() + contains.size();
        info.setText(total + "개" + (total > max ? " (앞 " + max + "개 표시)" : "") + " / 전체 " + tables.size());
    }

    private void move(int d) {
        int n = list.getModel().getSize();
        if (n == 0) return;
        int i = Math.max(0, Math.min(n - 1, list.getSelectedIndex() + d));
        list.setSelectedIndex(i);
        list.ensureIndexIsVisible(i);
    }

    private interface Act {
        void run(TableInfo t);
    }

    private void act(Act a) {
        TableInfo t = list.getSelectedValue();
        if (t == null) return;
        dispose();
        a.run(t);
    }

    private void openData() {
        act(t -> frame.showTableData(ci, t));
    }
}
