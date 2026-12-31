package com.dbdesk.ui;

import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.DbType;
import com.dbdesk.core.MetaService;
import com.dbdesk.core.SqlTables;
import com.dbdesk.core.TableInfo;

import javax.swing.AbstractAction;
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
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsConfiguration;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/** F2: 커서 위치의 테이블/컬럼 정보 (스키마, 코멘트, 컬럼 목록) 를 띄우는 작은 창. */
final class ObjectInfoPopup {

    /** 찾은 결과: 테이블과 그 컬럼들, 그리고 커서가 컬럼 위였다면 그 컬럼 이름. */
    static final class Found {
        final TableInfo table;
        final List<ColumnInfo> columns;
        final String column;

        Found(TableInfo table, List<ColumnInfo> columns, String column) {
            this.table = table;
            this.columns = columns;
            this.column = column;
        }
    }

    private ObjectInfoPopup() {
    }

    // ------------------------------------------------------------------ 커서 위치 이름

    /**
     * 커서가 놓인 이름과 그 앞의 점(.)으로 이어진 이름들. "e.en|ame" → [e, ename], "e|.ename" → [e],
     * "hr.emp.sal" 의 sal 위 → [hr, emp, sal]. 따옴표는 뗀다.
     */
    static List<String> identAt(String text, int caret) {
        List<String> parts = new ArrayList<>();
        int n = text.length();
        if (caret > n) caret = n;
        int end = caret;
        while (end < n && identChar(text.charAt(end))) end++;
        // 커서가 이름 바로 뒤에 있는 경우도 받아 준다
        int start = end;
        // 따옴표 이름이 커서에 걸친 경우: 닫는 따옴표까지
        if (end < n && (text.charAt(end) == '"' || text.charAt(end) == '`')) {
            int open = lastQuoteBefore(text, end, text.charAt(end));
            if (open >= 0 && open < caret) {
                end++;
                start = end;
            }
        }
        int i = start;
        while (i > 0) {
            char c = text.charAt(i - 1);
            if (c == '"' || c == '`') {
                int open = lastQuoteBefore(text, i - 1, c);
                if (open < 0) break;
                parts.add(0, text.substring(open + 1, i - 1));
                i = open;
            } else if (identChar(c)) {
                int st = i;
                while (st > 0 && identChar(text.charAt(st - 1))) st--;
                parts.add(0, text.substring(st, i));
                i = st;
            } else {
                break;
            }
            if (i > 0 && text.charAt(i - 1) == '.') i--;
            else break;
        }
        parts.removeIf(String::isEmpty);
        // 숫자만이면 이름이 아니다
        if (parts.size() == 1 && parts.get(0).chars().allMatch(Character::isDigit)) parts.clear();
        return parts;
    }

    private static int lastQuoteBefore(String s, int pos, char q) {
        return pos <= 0 ? -1 : s.lastIndexOf(q, pos - 1);
    }

    private static boolean identChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }

    // ------------------------------------------------------------------ 이름 → 테이블/컬럼

    /** 백그라운드에서 부른다 (메타 정보를 DB 에서 읽을 수 있음). 못 찾으면 null. */
    static Found resolve(MetaService meta, DbType db, String cur, List<SqlTables.TableRef> refs, List<String> parts)
            throws SQLException {
        if (parts.isEmpty()) return null;
        if (parts.size() >= 3) {
            String sc = parts.get(parts.size() - 3);
            TableInfo t = findTable(meta, db, schemaOf(meta, db, sc), parts.get(parts.size() - 2));
            if (t != null) return withColumn(meta, t, parts.get(parts.size() - 1));
        }
        if (parts.size() >= 2) {
            String a = parts.get(parts.size() - 2);
            String b = parts.get(parts.size() - 1);
            // 별칭/테이블.컬럼
            TableInfo t = refTable(meta, db, cur, refs, a);
            if (t != null) {
                Found f = withColumn(meta, t, b);
                if (f.column != null) return f;
            }
            // 스키마.테이블
            String sc = findSchema(meta, a);
            if (sc != null) {
                TableInfo st = findTable(meta, db, sc, b);
                if (st != null) return new Found(st, meta.columns(st.schema, st.name), null);
            }
            // 현재 스키마 테이블.컬럼
            TableInfo ct = findTable(meta, db, cur, a);
            if (ct != null) return withColumn(meta, ct, b);
            if (t != null) return withColumn(meta, t, b);
            return null;
        }
        String x = parts.get(0);
        TableInfo t = refTable(meta, db, cur, refs, x);
        if (t == null) t = findTable(meta, db, cur, x);
        if (t != null) return new Found(t, meta.columns(t.schema, t.name), null);
        // 이 문장 테이블들의 컬럼
        for (SqlTables.TableRef r : refs) {
            TableInfo rt = tableOfRef(meta, db, cur, r);
            if (rt == null) continue;
            Found f = withColumn(meta, rt, x);
            if (f.column != null) return f;
        }
        return null;
    }

    private static Found withColumn(MetaService meta, TableInfo t, String col) throws SQLException {
        List<ColumnInfo> cols = meta.columns(t.schema, t.name);
        for (ColumnInfo c : cols) if (c.name.equalsIgnoreCase(col)) return new Found(t, cols, c.name);
        return new Found(t, cols, null);
    }

    private static TableInfo refTable(MetaService meta, DbType db, String cur, List<SqlTables.TableRef> refs, String q)
            throws SQLException {
        for (SqlTables.TableRef r : refs) {
            if (r.alias != null && r.alias.equalsIgnoreCase(q)) return tableOfRef(meta, db, cur, r);
        }
        for (SqlTables.TableRef r : refs) {
            if (r.name.equalsIgnoreCase(q)) return tableOfRef(meta, db, cur, r);
        }
        return null;
    }

    static TableInfo tableOfRef(MetaService meta, DbType db, String cur, SqlTables.TableRef r) throws SQLException {
        String sc = r.schema == null ? cur : schemaOf(meta, db, r.schema);
        return findTable(meta, db, sc, r.name);
    }

    private static String findSchema(MetaService meta, String typed) throws SQLException {
        for (String s : meta.schemas()) if (s.equalsIgnoreCase(typed)) return s;
        return null;
    }

    private static String schemaOf(MetaService meta, DbType db, String typed) throws SQLException {
        String s = findSchema(meta, typed);
        return s != null ? s : db.normalize(typed, false);
    }

    static TableInfo findTable(MetaService meta, DbType db, String schema, String name) throws SQLException {
        if (schema == null || schema.isEmpty() || name == null) return null;
        TableInfo loose = null;
        for (TableInfo t : meta.tables(schema)) {
            if (t.name.equals(name)) return t;
            if (loose == null && t.name.equalsIgnoreCase(name)) loose = t;
        }
        if (loose != null) return loose;
        String[] syn = meta.resolveSynonym(schema, db.normalize(name, false));
        if (syn != null && !(syn[0].equals(schema) && syn[1].equalsIgnoreCase(name))) {
            for (TableInfo t : meta.tables(syn[0])) if (t.name.equalsIgnoreCase(syn[1])) return t;
        }
        return null;
    }

    // ------------------------------------------------------------------ 창

    static void show(ConsolePanel console, JTextComponent editor, Found f) {
        Window owner = SwingUtilities.getWindowAncestor(editor);
        JDialog d = new JDialog(owner);
        d.setUndecorated(true);
        d.setFocusableWindowState(true);
        JPanel root = new JPanel(new BorderLayout(0, 6));
        Color line = UIManager.getColor("Component.borderColor");
        root.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(line == null ? Color.GRAY : line),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)));

        // ---- 머리: 스키마.테이블, 종류, 코멘트
        TableInfo t = f.table;
        String gray = Ui.hex(Ui.gray());
        StringBuilder pk = new StringBuilder();
        for (ColumnInfo c : f.columns) if (c.pk) pk.append(pk.length() == 0 ? "" : ", ").append(c.name);
        StringBuilder h = new StringBuilder("<html><span style='font-size:110%'><b>")
                .append(Ui.html(t.schema)).append(".").append(Ui.html(t.name)).append("</b></span>")
                .append(" &nbsp;<span style='color:").append(gray).append("'>").append(t.isView() ? "뷰" : "테이블").append("</span>");
        if (!t.comment.isEmpty()) h.append(" &nbsp;").append(Ui.html(t.comment));
        h.append("<br><span style='color:").append(gray).append("'>컬럼 ").append(f.columns.size()).append("개");
        if (pk.length() > 0) h.append(" &nbsp;·&nbsp; PK: ").append(Ui.html(pk.toString()));
        h.append("</span>");
        ColumnInfo focus = null;
        if (f.column != null) for (ColumnInfo c : f.columns) if (c.name.equals(f.column)) focus = c;
        if (focus != null) {
            h.append("<br><b>").append(Ui.html(focus.name)).append("</b> &nbsp;").append(Ui.html(focus.typeDisplay()))
                    .append(" &nbsp;").append(focus.pk ? "PK" : focus.nullable ? "NULL 허용" : "NOT NULL");
            if (!focus.comment.isEmpty()) h.append(" &nbsp;—&nbsp; ").append(Ui.html(focus.comment));
        }
        h.append("</html>");
        JLabel head = new JLabel(h.toString(), (t.isView() ? Icons.VIEW : Icons.TABLE), JLabel.LEFT);
        head.setVerticalAlignment(JLabel.TOP);
        head.setVerticalTextPosition(JLabel.TOP);

        // ---- 컬럼 표
        Model model = new Model(f.columns);
        TableRowSorter<Model> sorter = new TableRowSorter<>(model);
        JTable table = columnTable(model, sorter, n -> console.frame.status("셀 " + n + "개를 복사했습니다."));
        JScrollPane sp = new JScrollPane(table);
        int rowH = table.getRowHeight();
        int visibleRows = Math.max(3, Math.min(f.columns.size(), 14));
        sp.setPreferredSize(new Dimension(760, table.getTableHeader().getPreferredSize().height + rowH * visibleRows + 4));

        // ---- 찾기 칸 + 버튼
        JTextField filter = new JTextField();
        filter.putClientProperty("JTextField.placeholderText", "컬럼 이름/코멘트로 거르기 (↑↓ 이동, Esc 닫기)");
        filter.getDocument().addDocumentListener(new DocumentListener() {
            private void apply() {
                String q = filter.getText().trim().toLowerCase(Locale.ROOT);
                sorter.setRowFilter(q.isEmpty() ? null : new javax.swing.RowFilter<Model, Integer>() {
                    @Override
                    public boolean include(Entry<? extends Model, ? extends Integer> e) {
                        ColumnInfo c = model.cols.get(e.getIdentifier());
                        return c.name.toLowerCase(Locale.ROOT).contains(q) || c.comment.toLowerCase(Locale.ROOT).contains(q);
                    }
                });
                if (table.getRowCount() > 0) selectCell(table, 0);
            }

            public void insertUpdate(DocumentEvent e) { apply(); }
            public void removeUpdate(DocumentEvent e) { apply(); }
            public void changedUpdate(DocumentEvent e) { }
        });
        JButton copyNames = new JButton("컬럼 이름 복사");
        copyNames.setToolTipText("여러 줄을 선택했으면 그 컬럼만, 아니면 전체를 , 로 이어 복사");
        copyNames.addActionListener(e -> {
            int[] rows = table.getSelectedRows();
            StringBuilder sb = new StringBuilder();
            if (rows.length <= 1) {
                for (ColumnInfo c : f.columns) sb.append(sb.length() == 0 ? "" : ", ").append(c.name);
            } else {
                for (int r : rows) sb.append(sb.length() == 0 ? "" : ", ").append(model.cols.get(table.convertRowIndexToModel(r)).name);
            }
            Ui.copy(sb.toString());
            console.frame.status("복사했습니다: " + (sb.length() > 80 ? sb.substring(0, 80) + " ..." : sb));
        });
        JButton ddl = new JButton("DDL");
        ddl.addActionListener(e -> {
            d.dispose();
            console.frame.showDdl(console.info, t);
        });
        JButton close = new JButton("닫기");
        close.addActionListener(e -> d.dispose());
        JPanel south = new JPanel(new BorderLayout(6, 0));
        south.add(filter, BorderLayout.CENTER);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        btns.add(copyNames);
        btns.add(ddl);
        btns.add(close);
        south.add(btns, BorderLayout.EAST);

        root.add(head, BorderLayout.NORTH);
        root.add(sp, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        d.setContentPane(root);
        // 제목 줄이 없는 창이라 머리와 빈 곳을 잡아 옮긴다 (표에서 끄는 것은 셀 선택)
        head.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        head.setToolTipText("끌어서 창 옮기기");
        moveBy(d, head, root, south, btns);

        // ---- 키: Esc 닫기, ↑↓ 는 표 이동
        JComponent rp = d.getRootPane();
        rp.registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        rp.registerKeyboardAction(e -> d.dispose(), Keymap.get(Keymap.INFO) == null ? KeyStroke.getKeyStroke("F2") : Keymap.get(Keymap.INFO),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        filter.registerKeyboardAction(e -> moveSel(table, 1), KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), JComponent.WHEN_FOCUSED);
        filter.registerKeyboardAction(e -> moveSel(table, -1), KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), JComponent.WHEN_FOCUSED);
        filter.getActionMap().put(DefaultEditorKit.copyAction, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) { // 찾기 칸에서 고른 글자가 없으면 표에서 선택한 셀을
                if (filter.getSelectionStart() != filter.getSelectionEnd()) filter.copy();
                else TransferHandler.getCopyAction().actionPerformed(new ActionEvent(table, ActionEvent.ACTION_PERFORMED, "copy"));
            }
        });
        // 표의 F2 는 원래 '셀 편집' 이라 창 닫기까지 오지 않는다
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("F2"), "none");
        d.addWindowListener(new WindowAdapter() {
            @Override
            public void windowDeactivated(WindowEvent e) {
                d.dispose();
            }

            @Override
            public void windowClosed(WindowEvent e) {
                editor.requestFocusInWindow();
            }
        });

        d.pack();
        // 커서 줄 바로 아래 (화면 밖이면 위로)
        Point at = new Point(0, 0);
        try {
            Rectangle r = editor.modelToView2D(editor.getCaretPosition()).getBounds();
            at = new Point(r.x, r.y + r.height + 2);
            SwingUtilities.convertPointToScreen(at, editor);
            GraphicsConfiguration gc = editor.getGraphicsConfiguration();
            Rectangle scr = gc == null ? new Rectangle(0, 0, 4000, 4000) : gc.getBounds();
            if (at.y + d.getHeight() > scr.y + scr.height) {
                Point top = new Point(r.x, r.y);
                SwingUtilities.convertPointToScreen(top, editor);
                at.y = Math.max(scr.y, top.y - d.getHeight() - 2);
            }
            if (at.x + d.getWidth() > scr.x + scr.width) at.x = Math.max(scr.x, scr.x + scr.width - d.getWidth());
        } catch (Exception ignored) {
            // 기본 위치
        }
        d.setLocation(at);

        // 커서가 컬럼 위였으면 그 컬럼 이름 선택
        int sel = 0;
        if (focus != null) sel = f.columns.indexOf(focus);
        if (table.getRowCount() > 0) {
            int vr = table.convertRowIndexToView(Math.max(0, sel));
            selectCell(table, vr);
        }
        d.setVisible(true);
        filter.requestFocusInWindow();
    }

    /** handles 를 마우스로 끌면 창이 따라 움직인다. */
    private static void moveBy(Window w, JComponent... handles) {
        MouseAdapter m = new MouseAdapter() {
            private Point grab; // 창 왼쪽 위에서 잡은 곳까지

            @Override
            public void mousePressed(MouseEvent e) {
                grab = SwingUtilities.isLeftMouseButton(e) ? new Point(e.getXOnScreen() - w.getX(), e.getYOnScreen() - w.getY()) : null;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (grab != null) w.setLocation(e.getXOnScreen() - grab.x, e.getYOnScreen() - grab.y);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                grab = null;
            }
        };
        for (JComponent h : handles) {
            h.addMouseListener(m);
            h.addMouseMotionListener(m);
        }
    }

    private static void moveSel(JTable t, int dir) {
        int n = t.getRowCount();
        if (n == 0) return;
        int r = Math.max(0, Math.min(n - 1, t.getSelectedRow() + dir));
        selectCell(t, r);
    }

    /** r 줄의 셀 하나를 고른다. 칸은 지금 고른 칸 그대로, 없으면 컬럼 이름. */
    private static void selectCell(JTable t, int r) {
        int c = t.getSelectedColumn();
        t.changeSelection(r, c < 0 ? 1 : c, false, false);
    }

    /** 컬럼 표. 셀 단위로 선택하고 (드래그하면 범위), 복사하면 선택한 셀의 내용만 나간다. */
    static JTable columnTable(Model model, TableRowSorter<Model> sorter, IntConsumer copied) {
        JTable table = new JTable(model);
        table.setAutoCreateRowSorter(false);
        table.setRowSorter(sorter);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setCellSelectionEnabled(true);
        table.setTransferHandler(new TransferHandler() {
            @Override
            public int getSourceActions(JComponent c) {
                return COPY;
            }

            @Override
            protected Transferable createTransferable(JComponent c) {
                String s = selectedText(table);
                return s == null ? null : new StringSelection(s);
            }

            @Override
            protected void exportDone(JComponent c, Transferable data, int action) {
                if (action == COPY) copied.accept(table.getSelectedRowCount() * table.getSelectedColumnCount());
            }
        });
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        int[] widths = {34, 170, 190, 46, 34, 260};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        DefaultTableCellRenderer center = new DefaultTableCellRenderer();
        center.setHorizontalAlignment(JLabel.CENTER);
        table.getColumnModel().getColumn(0).setCellRenderer(center);
        table.getColumnModel().getColumn(3).setCellRenderer(center);
        table.getColumnModel().getColumn(4).setCellRenderer(center);
        DefaultTableCellRenderer nameR = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable tb, Object v, boolean sel, boolean foc, int r, int c) {
                super.getTableCellRendererComponent(tb, v, sel, foc, r, c);
                ColumnInfo ci = model.cols.get(tb.convertRowIndexToModel(r));
                setFont(getFont().deriveFont(ci.pk ? Font.BOLD : Font.PLAIN));
                return this;
            }
        };
        table.getColumnModel().getColumn(1).setCellRenderer(nameR);
        return table;
    }

    /** 선택한 셀의 내용: 가로는 탭, 세로는 줄바꿈으로 잇는다 (엑셀에 그대로 붙음). 선택이 없으면 null. */
    static String selectedText(JTable t) {
        int[] rows = t.getSelectedRows();
        int[] cols = t.getSelectedColumns();
        if (rows.length == 0 || cols.length == 0) return null;
        boolean one = rows.length == 1 && cols.length == 1;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) sb.append('\n');
            for (int k = 0; k < cols.length; k++) {
                if (k > 0) sb.append('\t');
                String s = String.valueOf(t.getValueAt(rows[i], cols[k]));
                sb.append(one ? s : s.replaceAll("[\\t\\r\\n]+", " ")); // 여러 줄 코멘트가 칸을 밀지 않게
            }
        }
        return sb.toString();
    }

    static final class Model extends AbstractTableModel {
        private static final String[] NAMES = {"#", "컬럼", "타입", "NULL", "PK", "코멘트"};
        final List<ColumnInfo> cols;

        Model(List<ColumnInfo> cols) {
            this.cols = cols;
        }

        @Override
        public int getRowCount() {
            return cols.size();
        }

        @Override
        public int getColumnCount() {
            return NAMES.length;
        }

        @Override
        public String getColumnName(int c) {
            return NAMES[c];
        }

        @Override
        public Class<?> getColumnClass(int c) {
            return c == 0 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int r, int c) {
            ColumnInfo ci = cols.get(r);
            switch (c) {
                case 0: return r + 1;
                case 1: return ci.name;
                case 2: return ci.typeDisplay();
                case 3: return ci.nullable ? "Y" : "N";
                case 4: return ci.pk ? "●" : "";
                default: return ci.comment;
            }
        }
    }
}
