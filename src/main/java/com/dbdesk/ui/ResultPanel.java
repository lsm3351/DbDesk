package com.dbdesk.ui;

import com.dbdesk.core.ResultData;
import com.dbdesk.core.UpdateSql;
import com.dbdesk.core.TableInfo;
import com.dbdesk.core.MetaService;
import com.dbdesk.core.SqlTables;
import com.dbdesk.core.Values;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.RowFilter;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 조회 결과 그리드. 헤더에 컬럼명과 그 아래 코멘트를 함께 보여 준다. */
public class ResultPanel extends JPanel {
    final ConsolePanel console;
    final ResultData data;
    final String title;
    boolean pinned;

    private final Model model = new Model();
    private final JTable table;
    private final TableRowSorter<Model> sorter;
    private final JLabel info = new JLabel();
    private final JTextField filter = new JTextField(18);
    private final JButton more = new JButton();
    private final JButton all = new JButton("모두 가져오기");
    private final RowHeader rowHeader;
    /** 표에 보여 주는 행 수. data.rows 는 실행 스레드가 늘리는 중일 수 있으므로 다 읽은 뒤에만 맞춘다. */
    private int shown;
    private final javax.swing.Timer filterTimer = new javax.swing.Timer(250, e -> applyFilter());

    ResultPanel(ConsolePanel console, ResultData data, String title) {
        super(new BorderLayout());
        this.console = console;
        this.data = data;
        this.title = title;
        this.shown = data.rows.size();
        filterTimer.setRepeats(false);

        table = new JTable(model) {
            @Override
            protected JTableHeader createDefaultTableHeader() {
                return new JTableHeader(columnModel) {
                    @Override
                    public String getToolTipText(MouseEvent e) {
                        int vc = columnAtPoint(e.getPoint());
                        if (vc < 0) return null;
                        return headerTip(table.convertColumnIndexToModel(vc));
                    }
                };
            }
        };
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setCellSelectionEnabled(true);
        table.setFillsViewportHeight(true);
        table.setDefaultRenderer(Object.class, new CellRenderer());
        table.getTableHeader().setReorderingAllowed(true);
        TableCellRenderer base = table.getTableHeader().getDefaultRenderer();
        table.getTableHeader().setDefaultRenderer((t, v, sel, foc, r, c) -> {
            Component comp = base.getTableCellRendererComponent(t, v, sel, foc, r, c);
            if (comp instanceof JLabel) ((JLabel) comp).setHorizontalAlignment(SwingConstants.LEADING);
            return comp;
        });
        sorter = new TableRowSorter<>(model);
        for (int i = 0; i < data.cols.size(); i++) sorter.setComparator(i, ResultPanel::compare);
        table.setRowSorter(sorter);
        updateHeaders();

        JScrollPane sp = new JScrollPane(table);
        rowHeader = new RowHeader();
        sp.setRowHeaderView(rowHeader);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sorter.addRowSorterListener(e -> rowHeader.refresh());

        filter.putClientProperty("JTextField.placeholderText", "결과에서 찾기");
        filter.putClientProperty("JTextField.showClearButton", true);
        filter.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filterTimer.restart(); }
            public void removeUpdate(DocumentEvent e) { filterTimer.restart(); }
            public void changedUpdate(DocumentEvent e) { filterTimer.restart(); }
        });
        more.addActionListener(e -> console.fetchMore(this, com.dbdesk.core.Settings.pageSize));
        all.addActionListener(e -> console.fetchMore(this, Integer.MAX_VALUE));
        more.setFocusable(false);
        all.setFocusable(false);
        JButton csv = new JButton("CSV 저장");
        csv.setFocusable(false);
        csv.addActionListener(e -> exportMenu(csv));

        JPanel top = new JPanel(new BorderLayout());
        top.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        left.add(info);
        left.add(more);
        left.add(all);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.add(filter);
        right.add(csv);
        top.add(left, BorderLayout.WEST);
        top.add(right, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);
        add(sp, BorderLayout.CENTER);

        installMouse();
        Ui.key(table, "ctrl C", "dbdesk.copy", () -> copy(false));
        table.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("ctrl C"), "dbdesk.copy");
        table.getActionMap().put("dbdesk.copy", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                copy(false);
            }
        });
        Ui.key(table, "ctrl shift C", "dbdesk.copyHeader", () -> copy(true));
        Ui.key(table, "ENTER", "dbdesk.view", this::viewCell);
        Ui.key(this, "ctrl F", "dbdesk.filter", filter::requestFocusInWindow);
        autoSize();
        updateInfo();
    }

    // ------------------------------------------------------------------ 모델

    final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return shown;
        }

        @Override
        public int getColumnCount() {
            return data.cols.size();
        }

        @Override
        public String getColumnName(int c) {
            return data.cols.get(c).label;
        }

        @Override
        public Object getValueAt(int r, int c) {
            return data.rows.get(r)[c];
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compare(Object a, Object b) {
        if (a == b) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        if (a instanceof Comparable && a.getClass() == b.getClass()) return ((Comparable) a).compareTo(b);
        if (a instanceof Number && b instanceof Number) {
            return new java.math.BigDecimal(a.toString()).compareTo(new java.math.BigDecimal(b.toString()));
        }
        return String.valueOf(Values.text(a)).compareTo(String.valueOf(Values.text(b)));
    }

    // ------------------------------------------------------------------ 헤더

    /** 코멘트가 도착했을 때. */
    void commentsReady() {
        updateHeaders();
        autoSize();
    }

    private void updateHeaders() {
        Color g = Ui.gray();
        for (int vc = 0; vc < table.getColumnCount(); vc++) {
            TableColumn tc = table.getColumnModel().getColumn(vc);
            ResultData.Col c = data.cols.get(tc.getModelIndex());
            String comment = c.comment == null ? "" : c.comment;
            tc.setHeaderValue("<html><b>" + Ui.html(c.label) + "</b><br><span style='color:" + Ui.hex(g) + "'>"
                    + (comment.isEmpty() ? "&nbsp;" : Ui.html(comment)) + "</span></html>");
        }
        table.getTableHeader().repaint();
    }

    private String headerTip(int mc) {
        ResultData.Col c = data.cols.get(mc);
        StringBuilder sb = new StringBuilder("<html><b>").append(Ui.html(c.label)).append("</b>");
        String type = typeText(c);
        sb.append("&nbsp;&nbsp;").append(Ui.html(type));
        if (c.sourceTable != null) sb.append("<br>테이블: ").append(Ui.html(c.sourceTable)).append('.').append(Ui.html(c.name));
        if (c.comment != null && !c.comment.isEmpty()) sb.append("<br>").append(Ui.html(c.comment));
        return sb.append("</html>").toString();
    }

    /** VARCHAR2(20), NUMBER(10,2) 형태. */
    private static String typeText(ResultData.Col c) {
        String type = c.typeName == null ? "" : c.typeName;
        if (c.precision > 0 && (type.toUpperCase(Locale.ROOT).contains("CHAR") || type.toUpperCase(Locale.ROOT).contains("NUM")
                || type.toUpperCase(Locale.ROOT).contains("DEC"))) {
            type += "(" + c.precision + (c.scale > 0 ? "," + c.scale : "") + ")";
        }
        return type;
    }

    private void autoSize() {
        FontMetrics fm = table.getFontMetrics(table.getFont());
        FontMetrics bold = table.getFontMetrics(table.getFont().deriveFont(java.awt.Font.BOLD));
        int sample = Math.min(shown, 200);
        for (int vc = 0; vc < table.getColumnCount(); vc++) {
            TableColumn tc = table.getColumnModel().getColumn(vc);
            int mc = tc.getModelIndex();
            ResultData.Col c = data.cols.get(mc);
            int w = Math.max(bold.stringWidth(c.label), fm.stringWidth(c.comment == null ? "" : c.comment));
            for (int r = 0; r < sample; r++) {
                String s = display(data.rows.get(r)[mc]);
                w = Math.max(w, fm.stringWidth(s));
            }
            tc.setPreferredWidth(Math.max(60, Math.min(w + 24, 360)));
        }
    }

    // ------------------------------------------------------------------ 셀

    static String display(Object v) {
        if (v == null) return "<null>";
        String s = Values.text(v);
        if (s.length() > 300) s = s.substring(0, 300) + "…";
        if (s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) s = s.replace("\r\n", " ⏎ ").replace('\n', '⏎').replace('\r', ' ');
        return s;
    }

    private static final class CellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
            setForeground(null); // 이전 셀(null 회색) 색이 남지 않게 초기화
            super.getTableCellRendererComponent(t, display(v), sel, foc, r, c);
            setHorizontalAlignment(Values.isNumber(v) ? SwingConstants.RIGHT : SwingConstants.LEFT);
            if (v == null && !sel) setForeground(Ui.gray());
            return this;
        }
    }

    /** 왼쪽 행 번호. */
    private final class RowHeader extends JComponent {
        RowHeader() {
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    int row = e.getY() / table.getRowHeight();
                    if (row < 0 || row >= table.getRowCount()) return;
                    if (e.isShiftDown() && table.getSelectedRow() >= 0) {
                        table.setRowSelectionInterval(table.getSelectionModel().getAnchorSelectionIndex(), row);
                    } else {
                        table.setRowSelectionInterval(row, row);
                    }
                    if (table.getColumnCount() > 0) table.setColumnSelectionInterval(0, table.getColumnCount() - 1);
                    table.requestFocusInWindow();
                }
            });
        }

        void refresh() {
            revalidate();
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(table.getFont());
            int digits = String.valueOf(Math.max(1, table.getRowCount())).length();
            return new Dimension(fm.charWidth('0') * digits + 14, table.getRowCount() * table.getRowHeight());
        }

        @Override
        protected void paintComponent(Graphics g) {
            Rectangle clip = g.getClipBounds();
            Color bg = UIManager.getColor("TableHeader.background");
            g.setColor(bg == null ? getBackground() : bg);
            g.fillRect(clip.x, clip.y, clip.width, clip.height);
            g.setFont(table.getFont());
            g.setColor(Ui.gray());
            FontMetrics fm = g.getFontMetrics();
            int rh = table.getRowHeight();
            int first = Math.max(0, clip.y / rh);
            int last = Math.min(table.getRowCount() - 1, (clip.y + clip.height) / rh);
            for (int r = first; r <= last; r++) {
                String s = String.valueOf(r + 1);
                int y = r * rh + (rh + fm.getAscent() - fm.getDescent()) / 2;
                g.drawString(s, getWidth() - fm.stringWidth(s) - 6, y);
            }
        }
    }

    // ------------------------------------------------------------------ 상태

    void rowsAdded() {
        int old = shown;
        shown = data.rows.size();
        if (shown > old) model.fireTableRowsInserted(old, shown - 1);
        rowHeader.refresh();
        updateInfo();
    }

    /** 다시 조회해서 더 가져왔을 때. same: 앞쪽 행이 그대로라 뒤에 더하기만 하면 되는지. */
    void refilled(ResultData d, boolean same) {
        data.adopt(d);
        if (same) {
            rowsAdded();
            return;
        }
        shown = data.rows.size();
        model.fireTableDataChanged();
        rowHeader.refresh();
        updateInfo();
    }

    void updateInfo() {
        String s = String.format("%,d행", shown) + (data.hasMore ? " (더 있음)" : "") + " · " + data.elapsedMs + " ms";
        if (data.truncated) s += " · 최대 행 제한";
        info.setText(s);
        more.setText("더 가져오기 (+" + com.dbdesk.core.Settings.pageSize + ")");
        more.setVisible(data.canFetchMore());
        all.setVisible(data.canFetchMore());
        String tip = data.cursorOpen() ? null : "SQL 을 다시 실행해서 가져옵니다 (DB 부하를 줄이려고 처음에는 한 화면만큼만 조회합니다)";
        more.setToolTipText(tip);
        all.setToolTipText(tip);
    }

    private void applyFilter() {
        String q = filter.getText().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            sorter.setRowFilter(null);
        } else {
            sorter.setRowFilter(new RowFilter<Model, Integer>() {
                @Override
                public boolean include(Entry<? extends Model, ? extends Integer> e) {
                    for (int i = 0; i < e.getValueCount(); i++) {
                        String s = Values.text(e.getValue(i));
                        if (s != null && s.toLowerCase(Locale.ROOT).contains(q)) return true;
                    }
                    return false;
                }
            });
        }
        rowHeader.refresh();
    }

    // ------------------------------------------------------------------ 복사 / 보기 / 내보내기

    private void installMouse() {
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                popup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                popup(e);
            }

            private void popup(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int vc = table.getTableHeader().columnAtPoint(e.getPoint());
                if (vc >= 0) headerMenu(vc).show(table.getTableHeader(), e.getX(), e.getY());
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && e.getButton() == MouseEvent.BUTTON1) viewCell();
            }

            @Override
            public void mousePressed(MouseEvent e) {
                popup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                popup(e);
            }

            private void popup(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int r = table.rowAtPoint(e.getPoint());
                int c = table.columnAtPoint(e.getPoint());
                if (r >= 0 && c >= 0 && !table.isCellSelected(r, c)) table.changeSelection(r, c, false, false);
                JPopupMenu m = new JPopupMenu();
                m.add(item("값 보기", "Enter", ResultPanel.this::viewCell));
                m.addSeparator();
                m.add(item("복사", "Ctrl+C", () -> copy(false)));
                m.add(item("헤더 포함 복사", "Ctrl+Shift+C", () -> copy(true)));
                m.add(item("컬럼명 복사", null, ResultPanel.this::copyColumnNames));
                m.add(item("INSERT 문으로 복사", null, ResultPanel.this::copyInsert));
                m.add(item("UPDATE 문으로 복사", "기본키를 조건으로, 나머지 컬럼을 모두 SET", () -> copyUpdate(false)));
                m.add(item("UPDATE 문으로 복사 (선택한 컬럼만)", "선택한 셀의 컬럼만 SET", () -> copyUpdate(true)));
                m.add(item("WHERE 조건으로 복사", null, ResultPanel.this::copyWhere));
                m.addSeparator();
                m.add(item("CSV 저장 (가져온 행)", null, () -> exportLoaded()));
                m.add(item("CSV 저장 (전체 다시 조회)", null, () -> console.exportAll(ResultPanel.this)));
                m.show(table, e.getX(), e.getY());
            }
        });
    }

    private static JMenuItem item(String text, String key, Runnable r) {
        JMenuItem i = new JMenuItem(text);
        if (key != null) i.setToolTipText(key);
        i.addActionListener(e -> r.run());
        return i;
    }

    private void exportMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        m.add(item("가져온 행만 (" + shown + "행)", null, this::exportLoaded));
        m.add(item("전체 다시 조회해서 저장", null, () -> console.exportAll(this)));
        m.show(c, 0, c.getHeight());
    }

    private void viewCell() {
        int r = table.getSelectedRow();
        int c = table.getSelectedColumn();
        if (r < 0 || c < 0) return;
        Object v = table.getValueAt(r, c);
        String label = data.cols.get(table.convertColumnIndexToModel(c)).label;
        TextViewDialog.show(this, label, v == null ? "" : Values.text(v), false, null);
    }

    private int[] selectedModelColumns() {
        int[] vc = table.getSelectedColumns();
        int[] mc = new int[vc.length];
        for (int i = 0; i < vc.length; i++) mc[i] = table.convertColumnIndexToModel(vc[i]);
        return mc;
    }

    private int[] selectedModelRows() {
        int[] vr = table.getSelectedRows();
        int[] mr = new int[vr.length];
        for (int i = 0; i < vr.length; i++) mr[i] = table.convertRowIndexToModel(vr[i]);
        return mr;
    }

    private void copy(boolean header) {
        int[] rows = selectedModelRows();
        int[] cols = selectedModelColumns();
        if (rows.length == 0 || cols.length == 0) return;
        StringBuilder sb = new StringBuilder();
        if (header) {
            for (int i = 0; i < cols.length; i++) sb.append(i > 0 ? "\t" : "").append(data.cols.get(cols[i]).label);
            sb.append('\n');
        }
        for (int r : rows) {
            for (int i = 0; i < cols.length; i++) {
                if (i > 0) sb.append('\t');
                String s = Values.text(data.rows.get(r)[cols[i]]);
                if (s != null) sb.append(s);
            }
            sb.append('\n');
        }
        if (!header && rows.length == 1 && cols.length == 1) sb.setLength(sb.length() - 1);
        Ui.copy(sb.toString());
    }

    /** 헤더 오른쪽 클릭 메뉴. vc 는 누른 컬럼 (화면 순서). */
    JPopupMenu headerMenu(int vc) {
        List<String> names = headerNames(vc);
        JPopupMenu m = new JPopupMenu();
        m.add(item(names.size() == 1 ? "필드명 복사" : "선택한 필드명 복사 (" + names.size() + "개)", null, () -> {
            Ui.copy(String.join(", ", names));
            console.frame.status(names.size() == 1 ? "필드명을 복사했습니다: " + names.get(0) : "필드명 " + names.size() + "개를 복사했습니다.");
        }));
        m.add(item("전체 필드 정보 복사", "필드명, 코멘트, 타입, 테이블을 표로 복사 (엑셀에 바로 붙여넣기 가능)", () -> {
            Ui.copy(fieldInfo());
            console.frame.status("필드 " + table.getColumnCount() + "개의 정보를 복사했습니다.");
        }));
        return m;
    }

    /** 누른 헤더의 필드명. 여러 컬럼의 셀을 선택해 두고 그중 하나를 눌렀으면 선택한 컬럼 전부. */
    List<String> headerNames(int vc) {
        int[] cols = table.getSelectedRowCount() > 0 && table.isColumnSelected(vc) ? table.getSelectedColumns() : new int[]{vc};
        List<String> names = new ArrayList<>();
        for (int c : cols) names.add(data.cols.get(table.convertColumnIndexToModel(c)).label);
        return names;
    }

    /** 모든 필드의 이름, 코멘트, 타입, 테이블 (탭으로 나눈 표, 화면에 보이는 순서). */
    String fieldInfo() {
        StringBuilder sb = new StringBuilder("필드명\t코멘트\t타입\t테이블\n");
        for (int vc = 0; vc < table.getColumnCount(); vc++) {
            ResultData.Col c = data.cols.get(table.convertColumnIndexToModel(vc));
            String src = c.sourceTable != null ? c.sourceTable : c.table;
            sb.append(cell(c.label)).append('\t').append(cell(c.comment)).append('\t').append(cell(typeText(c))).append('\t')
                    .append(cell(src)).append('\n');
        }
        return sb.toString();
    }

    private static String cell(String s) {
        return s == null ? "" : s.replaceAll("[\\t\\r\\n]+", " ").trim();
    }

    private void copyColumnNames() {
        int[] cols = selectedModelColumns();
        if (cols.length == 0) return;
        List<String> names = new ArrayList<>();
        for (int c : cols) names.add(data.cols.get(c).label);
        Ui.copy(String.join(", ", names));
    }

    private String tableName() {
        for (ResultData.Col c : data.cols) if (c.table != null && !c.table.isEmpty()) return c.table;
        List<SqlTables.TableRef> refs = SqlTables.extract(data.sql, data.db);
        return refs.isEmpty() ? "TABLE_NAME" : refs.get(0).name;
    }

    private void copyInsert() {
        int[] rows = selectedModelRows();
        if (rows.length == 0) return;
        List<String> names = new ArrayList<>();
        for (ResultData.Col c : data.cols) names.add(data.db.quote(c.name == null || c.name.isEmpty() ? c.label : c.name));
        String head = "INSERT INTO " + tableName() + " (" + String.join(", ", names) + ") VALUES (";
        StringBuilder sb = new StringBuilder();
        int bigBlob = 0;
        for (int r : rows) {
            Object[] row = data.rows.get(r);
            List<String> vals = new ArrayList<>();
            for (Object v : row) {
                vals.add(Values.literal(v, data.db));
                if (Values.partial(v)) bigBlob++;
            }
            sb.append(head).append(String.join(", ", vals)).append(");\n");
        }
        if (bigBlob > 0) {
            String warn = "큰 BLOB 값 " + bigBlob + "개는 SQL 로 옮길 수 없어 NULL 로 적었습니다.";
            sb.insert(0, "-- 주의: " + warn + "\n");
            console.frame.status(warn);
        }
        Ui.copy(sb.toString());
    }

    private void copyUpdate(boolean selectedOnly) {
        console.frame.status("UPDATE 문 만드는 중 ...");
        buildUpdate(selectedOnly, r -> {
            if (r.sql.isEmpty()) {
                console.frame.status(" ");
                showMessage(r.note);
                return;
            }
            Ui.copy(r.sql);
            console.frame.status("UPDATE 문 " + r.count + "개를 복사했습니다." + (r.note.isEmpty() ? "" : " " + r.note));
        });
    }

    /** 선택한 행의 UPDATE 문. 기본키를 DB 에서 읽을 수 있으므로 백그라운드에서 만들고 화면 스레드로 돌려준다. */
    void buildUpdate(boolean selectedOnly, java.util.function.Consumer<UpdateSql.Result> done) {
        int[] rows = selectedModelRows();
        int[] sel = selectedModelColumns();
        if (rows.length == 0 || sel.length == 0) return;
        List<Object[]> values = new ArrayList<>();
        for (int r : rows) values.add(data.rows.get(r));
        java.util.Set<Integer> set = null;
        if (selectedOnly) {
            set = new java.util.HashSet<>();
            for (int c : sel) set.add(c);
        }
        java.util.Set<Integer> setCols = set;
        MetaService meta = console.meta;
        String cur = console.currentSchema();
        Ui.bg(() -> makeUpdate(meta, cur, sel[0], setCols, values), done, err -> {
            console.frame.status(" ");
            Ui.error(this, "UPDATE 문 만들기 실패", err);
        });
    }

    /** lead: 어느 테이블의 UPDATE 인지 정하는 컬럼 (조인 결과면 선택한 셀의 테이블). */
    private UpdateSql.Result makeUpdate(MetaService meta, String cur, int lead, java.util.Set<Integer> set, List<Object[]> values)
            throws java.sql.SQLException {
        List<SqlTables.TableRef> refs = SqlTables.extract(data.sql, data.db);
        String from = data.cols.get(lead).table;
        for (ResultData.Col c : data.cols) if (from == null || from.isEmpty()) from = c.table;
        boolean known = from != null && !from.isEmpty(); // Oracle 드라이버는 테이블을 알려 주지 않는다
        SqlTables.TableRef ref = null;
        if (known) {
            for (SqlTables.TableRef r : refs) if (ref == null && from.equalsIgnoreCase(r.alias)) ref = r;
            for (SqlTables.TableRef r : refs) if (ref == null && from.equalsIgnoreCase(r.name)) ref = r;
        }
        TableInfo t = updateTarget(meta, cur, lead, refs, ref, known ? from : null);
        if (t == null) { // 목록을 읽은 뒤에 만든 테이블일 수 있으니 한 번 새로 읽는다
            meta.invalidateSchema(cur);
            for (SqlTables.TableRef r : refs) if (r.schema != null) meta.invalidateSchema(r.normSchema(data.db));
            t = updateTarget(meta, cur, lead, refs, ref, known ? from : null);
        }
        if (ref == null && !refs.isEmpty()) ref = refs.get(0);
        List<Integer> usable = new ArrayList<>();
        for (int i = 0; i < data.cols.size(); i++) if (!known || from.equalsIgnoreCase(data.cols.get(i).table)) usable.add(i);
        String table = t != null ? data.db.qualified(t.schema, t.name, cur) : ref == null ? data.db.quote(tableName())
                : data.db.qualified(ref.normSchema(data.db), ref.normName(data.db), cur);
        UpdateSql.Result r = UpdateSql.build(data.db, table, t == null ? new ArrayList<>() : meta.columns(t.schema, t.name),
                data.cols, usable, set, values);
        return !known && refs.size() > 1 ? r.withWarning("여러 테이블을 조회한 결과입니다. 이름이 같은 컬럼은 다른 테이블의 값일 수 있습니다.") : r;
    }

    /** UPDATE 할 테이블. from 은 드라이버가 알려 준 테이블 이름 (모르면 null). 못 찾으면 null. */
    private TableInfo updateTarget(MetaService meta, String cur, int lead, List<SqlTables.TableRef> refs, SqlTables.TableRef ref, String from)
            throws java.sql.SQLException {
        ResultData.Col col = data.cols.get(lead);
        if (from != null) {
            TableInfo t = ref == null ? null : ObjectInfoPopup.tableOfRef(meta, data.db, cur, ref);
            return t != null ? t : ObjectInfoPopup.findTable(meta, data.db, col.schema == null || col.schema.isEmpty() ? cur : col.schema, from);
        }
        TableInfo first = null;
        for (SqlTables.TableRef r : refs) { // 선택한 컬럼이 있는 첫 테이블
            TableInfo t = ObjectInfoPopup.tableOfRef(meta, data.db, cur, r);
            if (t == null) continue;
            if (first == null) first = t;
            if (meta.columns(t.schema, t.name).stream().anyMatch(c -> c.name.equalsIgnoreCase(col.name))) return t;
        }
        return first;
    }

    private void copyWhere() {
        int[] rows = selectedModelRows();
        int[] cols = selectedModelColumns();
        if (rows.length == 0 || cols.length == 0) return;
        List<String> ors = new ArrayList<>();
        for (int r : rows) {
            List<String> ands = new ArrayList<>();
            for (int c : cols) {
                Object v = data.rows.get(r)[c];
                String n = data.db.quote(data.cols.get(c).label);
                ands.add(v == null ? n + " IS NULL"
                        : Values.partial(v) ? "DBMS_LOB.GETLENGTH(" + n + ") = " + ((Values.Binary) v).length // 큰 Oracle BLOB
                        : n + " = " + Values.literal(v, data.db));
            }
            ors.add(String.join(" AND ", ands));
        }
        Ui.copy(ors.size() == 1 ? ors.get(0) : "(" + String.join(")\n   OR (", ors) + ")");
    }

    File chooseCsv() {
        return SavePathDialog.choose(this, "CSV 저장", SavePathDialog.safeName(title) + ".csv");
    }

    private void exportLoaded() {
        File f = chooseCsv();
        if (f == null) return;
        try (Writer w = csvWriter(f)) {
            writeCsvHeader(w, data);
            for (int vr = 0; vr < table.getRowCount(); vr++) writeCsvRow(w, data.rows.get(table.convertRowIndexToModel(vr)));
            console.frame.status(f + " 저장 완료 (" + table.getRowCount() + "행)");
        } catch (IOException e) {
            Ui.error(this, "CSV 저장 실패", e);
        }
    }

    /** UTF-8 BOM 을 붙여 Excel 에서 한글이 깨지지 않게 한다. */
    static Writer csvWriter(File f) throws IOException {
        BufferedWriter w = Files.newBufferedWriter(f.toPath(), StandardCharsets.UTF_8);
        w.write('﻿');
        return w;
    }

    static void writeCsvHeader(Writer w, ResultData d) throws IOException {
        List<String> h = new ArrayList<>();
        for (ResultData.Col c : d.cols) h.add(csv(c.label));
        w.write(String.join(",", h));
        w.write("\r\n");
    }

    static void writeCsvRow(Writer w, Object[] row) throws IOException {
        for (int i = 0; i < row.length; i++) {
            if (i > 0) w.write(',');
            String s = Values.text(row[i]);
            if (s != null) w.write(csv(s));
        }
        w.write("\r\n");
    }

    private static String csv(String s) {
        if (s.indexOf(',') < 0 && s.indexOf('"') < 0 && s.indexOf('\n') < 0 && s.indexOf('\r') < 0) return s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    void showMessage(String msg) {
        JOptionPane.showMessageDialog(this, msg);
    }

    JTable table() {
        return table;
    }
}
