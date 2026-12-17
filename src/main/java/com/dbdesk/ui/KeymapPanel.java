package com.dbdesk.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 설정 창의 "단축키" 탭: 목록, 찾기, 바꾸기, 지우기, 기본값. */
class KeymapPanel extends JPanel {
    private final Map<String, String> work = Keymap.snapshot(); // id → KeyStroke 문자열 ("" = 없음)
    private final List<Keymap.Def> rows = new ArrayList<>();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final JTextField filter = new JTextField();
    private final JLabel warn = new JLabel(" ");

    KeymapPanel() {
        super(new BorderLayout(0, 6));
        setBorder(BorderFactory.createEmptyBorder(10, 12, 4, 12));
        filter.putClientProperty("JTextField.placeholderText", "기능 이름이나 키로 찾기 (예: 정렬, Ctrl+D)");
        filter.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refilter(); }
            public void removeUpdate(DocumentEvent e) { refilter(); }
            public void changedUpdate(DocumentEvent e) { refilter(); }
        });

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(70);
        table.getColumnModel().getColumn(1).setPreferredWidth(330);
        table.getColumnModel().getColumn(2).setPreferredWidth(160);
        table.getColumnModel().getColumn(2).setCellRenderer(new KeyRenderer());
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) change();
            }
        });
        Ui.key(table, "ENTER", "change", this::change);
        Ui.key(table, "DELETE", "clear", this::clear);
        JScrollPane sp = new JScrollPane(table);
        sp.setPreferredSize(new Dimension(600, 380));

        JButton change = new JButton("바꾸기...");
        JButton clear = new JButton("지우기");
        JButton reset = new JButton("기본값");
        JButton resetAll = new JButton("모두 기본값");
        change.addActionListener(e -> change());
        clear.addActionListener(e -> clear());
        reset.addActionListener(e -> {
            Keymap.Def d = selected();
            if (d != null) set(d, Keymap.defaultString(d.id));
        });
        resetAll.addActionListener(e -> {
            if (!Ui.confirm(this, "단축키", "모든 단축키를 기본값으로 되돌릴까요?")) return;
            for (Keymap.Def d : Keymap.defs()) work.put(d.id, Keymap.defaultString(d.id));
            changed();
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.add(change);
        buttons.add(clear);
        buttons.add(reset);
        buttons.add(resetAll);
        warn.setForeground(Ui.danger());

        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.add(buttons, BorderLayout.NORTH);
        JLabel hint = new JLabel("더블클릭 또는 Enter 로 바꾸기 · 키 칸이 빨간색이면 같은 키를 쓰는 기능이 있습니다.");
        hint.setForeground(Ui.gray());
        south.add(hint, BorderLayout.CENTER);
        south.add(warn, BorderLayout.SOUTH);

        add(filter, BorderLayout.NORTH);
        add(sp, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);
        refilter();
    }

    /** 확인을 눌렀을 때. */
    void apply() {
        Keymap.apply(work);
    }

    /** 같은 키를 두 기능 이상이 쓰는지 (설명 글, 없으면 null). */
    String conflicts() {
        StringBuilder sb = new StringBuilder();
        List<String> seen = new ArrayList<>();
        for (Keymap.Def a : Keymap.defs()) {
            String k = work.get(a.id);
            if (k.isEmpty() || seen.contains(k)) continue;
            List<String> names = new ArrayList<>();
            for (Keymap.Def b : Keymap.defs()) if (k.equals(work.get(b.id))) names.add(b.label);
            if (names.size() > 1) {
                seen.add(k);
                sb.append("• ").append(Keymap.display(KeyStroke.getKeyStroke(k))).append(": ").append(String.join(", ", names)).append('\n');
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private boolean isConflict(Keymap.Def d) {
        String k = work.get(d.id);
        if (k.isEmpty()) return false;
        for (Keymap.Def b : Keymap.defs()) if (b != d && k.equals(work.get(b.id))) return true;
        return false;
    }

    private Keymap.Def selected() {
        int r = table.getSelectedRow();
        return r < 0 ? null : rows.get(r);
    }

    private void set(Keymap.Def d, String key) {
        work.put(d.id, key);
        changed();
    }

    private void changed() {
        model.fireTableDataChanged();
        String c = conflicts();
        warn.setText(c == null ? " " : "같은 키 사용: " + c.replace('\n', ' ').replace("• ", ""));
    }

    private void clear() {
        Keymap.Def d = selected();
        if (d != null) set(d, "");
    }

    private void change() {
        Keymap.Def d = selected();
        if (d == null) return;
        int row = table.getSelectedRow();
        String k = KeyCaptureDialog.capture(SwingUtilities.getWindowAncestor(this), d.label, work.get(d.id));
        if (k == null) return;
        set(d, k);
        if (row < table.getRowCount()) table.setRowSelectionInterval(row, row);
    }

    private void refilter() {
        String q = filter.getText().trim().toLowerCase(Locale.ROOT);
        rows.clear();
        for (Keymap.Def d : Keymap.defs()) {
            String key = Keymap.display(KeyStroke.getKeyStroke(work.get(d.id)));
            if (q.isEmpty() || d.label.toLowerCase(Locale.ROOT).contains(q) || d.group.toLowerCase(Locale.ROOT).contains(q)
                    || key.toLowerCase(Locale.ROOT).replace(" ", "").contains(q.replace(" ", ""))) rows.add(d);
        }
        model.fireTableDataChanged();
    }

    private final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int c) {
            return c == 0 ? "분류" : c == 1 ? "기능" : "단축키";
        }

        @Override
        public Object getValueAt(int r, int c) {
            Keymap.Def d = rows.get(r);
            if (c == 0) return d.group;
            if (c == 1) return d.label;
            String k = work.get(d.id);
            return k.isEmpty() ? "" : Keymap.display(KeyStroke.getKeyStroke(k));
        }
    }

    private final class KeyRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int r, int c) {
            setForeground(null);
            super.getTableCellRendererComponent(t, v, sel, focus, r, c);
            Keymap.Def d = rows.get(r);
            boolean changed = !work.get(d.id).equals(Keymap.defaultString(d.id));
            setFont(getFont().deriveFont(changed ? Font.BOLD : Font.PLAIN));
            if (isConflict(d)) setForeground(Ui.danger());
            else if (String.valueOf(v).isEmpty() && !sel) {
                setForeground(Ui.gray());
                setText("(없음)");
            }
            return this;
        }
    }

    // ------------------------------------------------------------------ 키 입력 받기

    /** 새 단축키를 눌러서 받는 작은 창. */
    static final class KeyCaptureDialog extends JDialog {
        private String result;
        private KeyStroke pressed;
        private final JLabel keyLabel = new JLabel(" ", SwingConstants.CENTER);

        private KeyCaptureDialog(Window owner, String label, String current) {
            super(owner, "단축키 바꾸기", ModalityType.APPLICATION_MODAL);
            JLabel title = new JLabel("<html><b>" + Ui.html(label) + "</b><br>새 단축키를 누르세요. (Esc, Enter, Tab 도 지정할 수 있습니다)</html>");
            keyLabel.setFont(keyLabel.getFont().deriveFont(Font.BOLD, keyLabel.getFont().getSize2D() + 6f));
            keyLabel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(Ui.gray()), BorderFactory.createEmptyBorder(14, 10, 14, 10)));
            pressed = current == null || current.isEmpty() ? null : KeyStroke.getKeyStroke(current);
            keyLabel.setText(pressed == null ? "(없음)" : Keymap.display(pressed));

            JPanel capture = new JPanel(new BorderLayout(0, 10));
            capture.setBorder(BorderFactory.createEmptyBorder(12, 14, 6, 14));
            capture.add(title, BorderLayout.NORTH);
            capture.add(keyLabel, BorderLayout.CENTER);
            capture.setFocusable(true);
            capture.setFocusTraversalKeysEnabled(false);
            capture.addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    int k = e.getKeyCode();
                    e.consume();
                    if (k == KeyEvent.VK_SHIFT || k == KeyEvent.VK_CONTROL || k == KeyEvent.VK_ALT || k == KeyEvent.VK_META
                            || k == KeyEvent.VK_ALT_GRAPH || k == KeyEvent.VK_UNDEFINED || k == KeyEvent.VK_WINDOWS
                            || k == KeyEvent.VK_CAPS_LOCK || k == KeyEvent.VK_KANA || k == KeyEvent.VK_KANJI || k == KeyEvent.VK_INPUT_METHOD_ON_OFF) return;
                    pressed = KeyStroke.getKeyStroke(k, e.getModifiersEx());
                    keyLabel.setText(Keymap.display(pressed));
                }

                @Override
                public void keyReleased(KeyEvent e) {
                    e.consume();
                }

                @Override
                public void keyTyped(KeyEvent e) {
                    e.consume();
                }
            });

            JButton ok = noFocus(new JButton("확인"));
            JButton none = noFocus(new JButton("없음으로"));
            JButton cancel = noFocus(new JButton("취소"));
            ok.addActionListener(e -> {
                result = pressed == null ? "" : pressed.toString();
                dispose();
            });
            none.addActionListener(e -> {
                result = "";
                dispose();
            });
            cancel.addActionListener(e -> dispose());
            JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 8));
            south.add(ok);
            south.add(none);
            south.add(cancel);
            getContentPane().add(capture, BorderLayout.CENTER);
            getContentPane().add(south, BorderLayout.SOUTH);
            pack();
            setMinimumSize(new Dimension(380, getHeight()));
            setResizable(false);
            setLocationRelativeTo(owner);
            addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowOpened(java.awt.event.WindowEvent e) {
                    capture.requestFocusInWindow();
                }
            });
        }

        private static <T extends JComponent> T noFocus(T c) {
            c.setFocusable(false);
            return c;
        }

        /** 새 키 문자열 ("" = 없음), 취소하면 null. */
        static String capture(Window owner, String label, String current) {
            KeyCaptureDialog d = new KeyCaptureDialog(owner, label, current);
            d.setVisible(true);
            return d.result;
        }
    }
}
