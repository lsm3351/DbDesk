package com.dbdesk.ui;

import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.MetaService;
import com.dbdesk.core.TableInfo;

import javax.swing.BorderFactory;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeWillExpandListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/** 왼쪽 DB 트리: 접속 → 스키마 → 테이블/뷰 → 컬럼. 펼칠 때 백그라운드로 읽는다. */
public class DbTreePanel extends JPanel {
    private final MainFrame frame;
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
    private final DefaultTreeModel model = new DefaultTreeModel(root);
    final JTree tree = new JTree(model);
    private final JTextField filter = new JTextField();

    // ------------------------------------------------------------------ 노드 데이터

    /** 사용자가 만든 접속 폴더. */
    static final class GroupData {
        final String path;
        GroupData(String path) { this.path = path; }
    }

    static final class ConnData {
        final ConnectionInfo ci;
        ConnData(ConnectionInfo ci) { this.ci = ci; }
    }

    static final class SchemaData {
        final ConnectionInfo ci;
        final String schema;
        final boolean current;
        SchemaData(ConnectionInfo ci, String schema, boolean current) {
            this.ci = ci;
            this.schema = schema;
            this.current = current;
        }
    }

    static final class FolderData {
        final ConnectionInfo ci;
        final String schema;
        final boolean views;
        final List<TableInfo> all;
        FolderData(ConnectionInfo ci, String schema, boolean views, List<TableInfo> all) {
            this.ci = ci;
            this.schema = schema;
            this.views = views;
            this.all = all;
        }
    }

    static final class TableData {
        final ConnectionInfo ci;
        final TableInfo t;
        TableData(ConnectionInfo ci, TableInfo t) {
            this.ci = ci;
            this.t = t;
        }
    }

    static final class ColumnData {
        final ColumnInfo c;
        ColumnData(ColumnInfo c) { this.c = c; }
    }

    static final class MsgData {
        final String text;
        final boolean error;
        MsgData(String text, boolean error) {
            this.text = text;
            this.error = error;
        }
    }

    /** 아직 읽지 않은 노드 표시. */
    private static DefaultMutableTreeNode placeholder() {
        return new DefaultMutableTreeNode(new MsgData("읽는 중 ...", false));
    }

    private static boolean isLazy(DefaultMutableTreeNode n) {
        Object o = n.getUserObject();
        return o instanceof ConnData || o instanceof SchemaData || o instanceof TableData;
    }

    private static boolean notLoaded(DefaultMutableTreeNode n) {
        if (n.getChildCount() != 1) return false;
        Object o = ((DefaultMutableTreeNode) n.getChildAt(0)).getUserObject();
        return o instanceof MsgData && !((MsgData) o).error && ((MsgData) o).text.startsWith("읽는 중");
    }

    DbTreePanel(MainFrame frame) {
        super(new BorderLayout());
        this.frame = frame;
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setToggleClickCount(0);
        tree.setRowHeight(0);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        javax.swing.ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addTreeWillExpandListener(new TreeWillExpandListener() {
            @Override
            public void treeWillExpand(TreeExpansionEvent e) {
                DefaultMutableTreeNode n = (DefaultMutableTreeNode) e.getPath().getLastPathComponent();
                if (isLazy(n) && notLoaded(n)) load(n, null);
            }

            @Override
            public void treeWillCollapse(TreeExpansionEvent e) {
            }
        });
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
                TreePath p = tree.getPathForLocation(e.getX(), e.getY());
                if (p == null) return;
                activate((DefaultMutableTreeNode) p.getLastPathComponent(), p);
            }

            @Override
            public void mousePressed(MouseEvent e) {
                popup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                popup(e);
            }
        });
        Ui.key(tree, "ENTER", "activate", () -> {
            TreePath p = tree.getSelectionPath();
            if (p != null) activate((DefaultMutableTreeNode) p.getLastPathComponent(), p);
        });
        Ui.key(tree, "F5", "refresh", this::refreshSelected);

        filter.putClientProperty("JTextField.placeholderText", "테이블 이름/코멘트로 거르기");
        filter.putClientProperty("JTextField.showClearButton", true);
        filter.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { applyFilter(); }
            public void removeUpdate(DocumentEvent e) { applyFilter(); }
            public void changedUpdate(DocumentEvent e) { applyFilter(); }
        });
        JPanel top = new JPanel(new BorderLayout());
        top.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        top.add(filter, BorderLayout.CENTER);
        javax.swing.JButton newFolder = new javax.swing.JButton(Icons.FOLDER);
        newFolder.setToolTipText("새 폴더 (접속을 끌어다 넣을 수 있습니다)");
        newFolder.setFocusable(false);
        newFolder.putClientProperty("JButton.buttonType", "toolBarButton");
        newFolder.addActionListener(e -> frame.createFolder(selectedFolder()));
        top.add(newFolder, BorderLayout.EAST);
        tree.setDragEnabled(true);
        tree.setDropMode(javax.swing.DropMode.ON_OR_INSERT);
        tree.setTransferHandler(new Dnd());
        add(top, BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(tree);
        sp.setBorder(BorderFactory.createEmptyBorder());
        add(sp, BorderLayout.CENTER);
    }

    // ------------------------------------------------------------------ 접속 목록

    /**
     * 접속/폴더 목록으로 트리를 다시 만든다. 이미 읽어 둔 접속 노드(스키마, 테이블)는 그대로 옮겨 쓰고,
     * 펼쳐 둔 폴더와 노드는 다시 펼친다.
     */
    void setConnections(List<ConnectionInfo> list, List<String> folders) {
        java.util.Set<String> openGroups = new java.util.HashSet<>();
        List<DefaultMutableTreeNode> openNodes = new ArrayList<>();
        Enumeration<TreePath> ex = tree.getExpandedDescendants(new TreePath(root.getPath()));
        if (ex != null) {
            while (ex.hasMoreElements()) {
                DefaultMutableTreeNode n = (DefaultMutableTreeNode) ex.nextElement().getLastPathComponent();
                if (n.getUserObject() instanceof GroupData) openGroups.add(((GroupData) n.getUserObject()).path);
                else if (n != root) openNodes.add(n);
            }
        }
        java.util.Map<String, DefaultMutableTreeNode> old = new java.util.HashMap<>();
        List<DefaultMutableTreeNode> existing = new ArrayList<>();
        collect(root, existing);
        for (DefaultMutableTreeNode n : existing) {
            if (n.getUserObject() instanceof ConnData) old.put(((ConnData) n.getUserObject()).ci.id, n);
        }
        root.removeAllChildren();
        java.util.Map<String, DefaultMutableTreeNode> groups = new java.util.HashMap<>();
        for (String f : folders) groupNode(f, groups);
        for (ConnectionInfo ci : list) {
            DefaultMutableTreeNode n = old.get(ci.id);
            // 같은 접속 객체일 때만 다시 쓴다 (편집한 접속은 새로 읽음)
            if (n == null || ((ConnData) n.getUserObject()).ci != ci) n = connNode(ci);
            DefaultMutableTreeNode parent = ci.folder == null || ci.folder.isEmpty() ? root : groupNode(ci.folder, groups);
            parent.add(n);
        }
        model.reload();
        for (String g : openGroups) {
            DefaultMutableTreeNode gn = groups.get(g);
            if (gn != null) tree.expandPath(new TreePath(gn.getPath()));
        }
        for (DefaultMutableTreeNode n : openNodes) {
            if (n.getRoot() == root) tree.expandPath(new TreePath(n.getPath()));
        }
    }

    private DefaultMutableTreeNode groupNode(String path, java.util.Map<String, DefaultMutableTreeNode> groups) {
        DefaultMutableTreeNode g = groups.get(path);
        if (g != null) return g;
        String parent = com.dbdesk.core.Folders.parent(path);
        DefaultMutableTreeNode p = parent.isEmpty() ? root : groupNode(parent, groups);
        g = new DefaultMutableTreeNode(new GroupData(path), true);
        // 폴더는 같은 부모의 접속보다 앞에
        int at = 0;
        while (at < p.getChildCount() && ((DefaultMutableTreeNode) p.getChildAt(at)).getUserObject() instanceof GroupData) at++;
        p.insert(g, at);
        groups.put(path, g);
        return g;
    }

    private static DefaultMutableTreeNode connNode(ConnectionInfo ci) {
        DefaultMutableTreeNode n = new DefaultMutableTreeNode(new ConnData(ci));
        n.add(placeholder());
        return n;
    }

    /** 폴더와 접속 노드만 (접속 아래 스키마/테이블은 빼고) 모은다. */
    private static void collect(DefaultMutableTreeNode n, List<DefaultMutableTreeNode> out) {
        for (int i = 0; i < n.getChildCount(); i++) {
            DefaultMutableTreeNode c = (DefaultMutableTreeNode) n.getChildAt(i);
            Object o = c.getUserObject();
            if (o instanceof GroupData) {
                out.add(c);
                collect(c, out);
            } else if (o instanceof ConnData) {
                out.add(c);
            }
        }
    }

    DefaultMutableTreeNode findConn(ConnectionInfo ci) {
        List<DefaultMutableTreeNode> l = new ArrayList<>();
        collect(root, l);
        for (DefaultMutableTreeNode n : l) {
            Object o = n.getUserObject();
            if (o instanceof ConnData && ((ConnData) o).ci.id.equals(ci.id)) return n;
        }
        return null;
    }

    private DefaultMutableTreeNode findGroup(String path) {
        List<DefaultMutableTreeNode> l = new ArrayList<>();
        collect(root, l);
        for (DefaultMutableTreeNode n : l) {
            Object o = n.getUserObject();
            if (o instanceof GroupData && ((GroupData) o).path.equals(path)) return n;
        }
        return null;
    }

    void selectFolder(String path) {
        DefaultMutableTreeNode n = findGroup(path);
        if (n == null) return;
        TreePath p = new TreePath(n.getPath());
        tree.setSelectionPath(p);
        tree.scrollPathToVisible(p);
    }

    /** 선택한 노드가 속한 폴더 (폴더면 그 폴더, 접속이면 접속의 폴더, 없으면 ""). */
    String selectedFolder() {
        TreePath p = tree.getSelectionPath();
        if (p == null) return "";
        for (int i = p.getPathCount() - 1; i >= 0; i--) {
            Object o = ((DefaultMutableTreeNode) p.getPathComponent(i)).getUserObject();
            if (o instanceof GroupData) return ((GroupData) o).path;
            if (o instanceof ConnData) return ((ConnData) o).ci.folder;
        }
        return "";
    }
    void repaintConn(ConnectionInfo ci) {
        DefaultMutableTreeNode n = findConn(ci);
        if (n != null) model.nodeChanged(n);
    }

    ConnectionInfo selectedConnection() {
        TreePath p = tree.getSelectionPath();
        if (p == null) return null;
        for (int i = 1; i < p.getPathCount(); i++) {
            Object o = ((DefaultMutableTreeNode) p.getPathComponent(i)).getUserObject();
            if (o instanceof ConnData) return ((ConnData) o).ci;
        }
        return null;
    }

    void select(ConnectionInfo ci) {
        DefaultMutableTreeNode n = findConn(ci);
        if (n != null) {
            TreePath p = new TreePath(n.getPath());
            tree.setSelectionPath(p);
            tree.scrollPathToVisible(p);
        }
    }

    // ------------------------------------------------------------------ 읽기

    /** 노드의 자식을 읽는다. 끝나면 after 실행 (화면 스레드). */
    private void load(DefaultMutableTreeNode n, Runnable after) {
        Object o = n.getUserObject();
        if (o instanceof ConnData) {
            ConnectionInfo ci = ((ConnData) o).ci;
            if (!Ui.ensurePassword(frame, ci)) {
                setMessage(n, "비밀번호를 입력하지 않았습니다.", true);
                return;
            }
            MetaService meta = frame.meta(ci);
            Ui.bg(() -> new Object[]{meta.schemas(), meta.currentSchema()}, r -> {
                @SuppressWarnings("unchecked") List<String> schemas = (List<String>) r[0];
                String cur = (String) r[1];
                n.removeAllChildren();
                DefaultMutableTreeNode curNode = null;
                List<String> ordered = new ArrayList<>(schemas);
                if (ordered.remove(cur)) ordered.add(0, cur);
                for (String s : ordered) {
                    DefaultMutableTreeNode sn = new DefaultMutableTreeNode(new SchemaData(ci, s, s.equals(cur)));
                    sn.add(placeholder());
                    n.add(sn);
                    if (s.equals(cur)) curNode = sn;
                }
                model.nodeStructureChanged(n);
                repaintConn(ci);
                if (curNode != null && after == null) tree.expandPath(new TreePath(curNode.getPath()));
                if (after != null) after.run();
            }, err -> setMessage(n, "오류: " + Ui.message(err), true));
        } else if (o instanceof SchemaData) {
            SchemaData sd = (SchemaData) o;
            Ui.bg(() -> frame.meta(sd.ci).tables(sd.schema), list -> {
                n.removeAllChildren();
                List<TableInfo> tables = new ArrayList<>();
                List<TableInfo> views = new ArrayList<>();
                for (TableInfo t : list) (t.isView() ? views : tables).add(t);
                n.add(folder(new FolderData(sd.ci, sd.schema, false, tables)));
                if (!views.isEmpty()) n.add(folder(new FolderData(sd.ci, sd.schema, true, views)));
                model.nodeStructureChanged(n);
                if (!filter.getText().isBlank()) expandFolders(n);
                if (after != null) after.run();
            }, err -> setMessage(n, "오류: " + Ui.message(err), true));
        } else if (o instanceof TableData) {
            TableData td = (TableData) o;
            Ui.bg(() -> frame.meta(td.ci).columns(td.t.schema, td.t.name), cols -> {
                n.removeAllChildren();
                for (ColumnInfo c : cols) n.add(new DefaultMutableTreeNode(new ColumnData(c), false));
                if (cols.isEmpty()) n.add(new DefaultMutableTreeNode(new MsgData("컬럼 없음", false), false));
                model.nodeStructureChanged(n);
                if (after != null) after.run();
            }, err -> setMessage(n, "오류: " + Ui.message(err), true));
        }
    }

    private void setMessage(DefaultMutableTreeNode n, String msg, boolean error) {
        n.removeAllChildren();
        n.add(new DefaultMutableTreeNode(new MsgData(msg, error), false));
        model.nodeStructureChanged(n);
        tree.expandPath(new TreePath(n.getPath()));
    }

    private DefaultMutableTreeNode folder(FolderData fd) {
        DefaultMutableTreeNode f = new DefaultMutableTreeNode(fd);
        fillFolder(f, fd);
        return f;
    }

    private void fillFolder(DefaultMutableTreeNode f, FolderData fd) {
        f.removeAllChildren();
        String q = filter.getText().trim().toLowerCase(Locale.ROOT);
        for (TableInfo t : fd.all) {
            if (!q.isEmpty() && !t.name.toLowerCase(Locale.ROOT).contains(q) && !t.comment.toLowerCase(Locale.ROOT).contains(q)) continue;
            DefaultMutableTreeNode tn = new DefaultMutableTreeNode(new TableData(fd.ci, t));
            tn.add(placeholder());
            f.add(tn);
        }
    }

    private void applyFilter() {
        List<DefaultMutableTreeNode> folders = new ArrayList<>();
        Enumeration<?> e = root.breadthFirstEnumeration();
        while (e.hasMoreElements()) {
            DefaultMutableTreeNode n = (DefaultMutableTreeNode) e.nextElement();
            if (n.getUserObject() instanceof FolderData) folders.add(n);
        }
        for (DefaultMutableTreeNode f : folders) {
            fillFolder(f, (FolderData) f.getUserObject());
            model.nodeStructureChanged(f);
            if (!filter.getText().isBlank()) tree.expandPath(new TreePath(f.getPath()));
        }
    }

    private void expandFolders(DefaultMutableTreeNode schemaNode) {
        for (int i = 0; i < schemaNode.getChildCount(); i++) {
            tree.expandPath(new TreePath(((DefaultMutableTreeNode) schemaNode.getChildAt(i)).getPath()));
        }
    }

    /** 접속 노드 다시 읽기. */
    void refresh(ConnectionInfo ci) {
        DefaultMutableTreeNode n = findConn(ci);
        if (n == null) return;
        frame.meta(ci).invalidate();
        n.removeAllChildren();
        n.add(placeholder());
        model.nodeStructureChanged(n);
        tree.expandPath(new TreePath(n.getPath()));
    }

    void refreshSelected() {
        TreePath p = tree.getSelectionPath();
        if (p == null) return;
        DefaultMutableTreeNode n = (DefaultMutableTreeNode) p.getLastPathComponent();
        // 다시 읽을 수 있는 가장 가까운 노드
        while (n != null && !isLazy(n)) n = (DefaultMutableTreeNode) n.getParent();
        if (n == null) return;
        Object o = n.getUserObject();
        if (o instanceof ConnData) {
            refresh(((ConnData) o).ci);
            return;
        }
        if (o instanceof SchemaData) frame.meta(((SchemaData) o).ci).invalidateSchema(((SchemaData) o).schema);
        if (o instanceof TableData) frame.meta(((TableData) o).ci).invalidateSchema(((TableData) o).t.schema);
        n.removeAllChildren();
        n.add(placeholder());
        model.nodeStructureChanged(n);
        TreePath np = new TreePath(n.getPath());
        tree.collapsePath(np);
        tree.expandPath(np);
    }

    /** 테이블 노드를 찾아 선택 (필요하면 접속/스키마를 차례로 읽음). */
    void reveal(ConnectionInfo ci, String schema, String table) {
        filter.setText("");
        DefaultMutableTreeNode cn = findConn(ci);
        if (cn == null) return;
        Runnable step2 = () -> {
            DefaultMutableTreeNode sn = child(cn, o -> o instanceof SchemaData && ((SchemaData) o).schema.equals(schema));
            if (sn == null) return;
            Runnable step3 = () -> {
                for (int i = 0; i < sn.getChildCount(); i++) {
                    DefaultMutableTreeNode f = (DefaultMutableTreeNode) sn.getChildAt(i);
                    DefaultMutableTreeNode tn = child(f, o -> o instanceof TableData && ((TableData) o).t.name.equals(table));
                    if (tn != null) {
                        TreePath p = new TreePath(tn.getPath());
                        tree.expandPath(p.getParentPath());
                        tree.setSelectionPath(p);
                        tree.scrollPathToVisible(p);
                        tree.requestFocusInWindow();
                        return;
                    }
                }
            };
            if (notLoaded(sn)) load(sn, () -> {
                tree.expandPath(new TreePath(sn.getPath()));
                step3.run();
            });
            else {
                tree.expandPath(new TreePath(sn.getPath()));
                step3.run();
            }
        };
        if (notLoaded(cn)) load(cn, () -> {
            tree.expandPath(new TreePath(cn.getPath()));
            step2.run();
        });
        else {
            tree.expandPath(new TreePath(cn.getPath()));
            step2.run();
        }
    }

    private interface Match {
        boolean test(Object userObject);
    }

    private static DefaultMutableTreeNode child(DefaultMutableTreeNode parent, Match m) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            DefaultMutableTreeNode c = (DefaultMutableTreeNode) parent.getChildAt(i);
            if (m.test(c.getUserObject())) return c;
        }
        return null;
    }

    // ------------------------------------------------------------------ 동작

    private void activate(DefaultMutableTreeNode n, TreePath p) {
        Object o = n.getUserObject();
        if (o instanceof ConnData) {
            frame.openConsole(((ConnData) o).ci);
        } else if (o instanceof TableData) {
            TableData td = (TableData) o;
            frame.showTableData(td.ci, td.t);
        } else if (o instanceof ColumnData) {
            frame.insertIntoConsole(selectedConnection(), ((ColumnData) o).c.name);
        } else if (!n.isLeaf()) {
            if (tree.isExpanded(p)) tree.collapsePath(p); else tree.expandPath(p);
        }
    }

    private void popup(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        TreePath p = rowPathAt(e.getX(), e.getY());
        JPopupMenu m = new JPopupMenu();
        if (p == null) {
            tree.clearSelection();
            m.add(item("새 폴더", () -> frame.createFolder("")));
            m.add(item("새 접속", () -> frame.newConnection("")));
            m.show(tree, e.getX(), e.getY());
            return;
        }
        tree.setSelectionPath(p);
        DefaultMutableTreeNode n = (DefaultMutableTreeNode) p.getLastPathComponent();
        Object o = n.getUserObject();
        if (o instanceof GroupData) {
            String path = ((GroupData) o).path;
            m.add(item("이 폴더에 새 접속", () -> frame.newConnection(path)));
            m.add(item("하위 폴더 만들기", () -> frame.createFolder(path)));
            m.addSeparator();
            m.add(item("이름 바꾸기", () -> frame.renameFolder(path)));
            m.add(moveFolderMenu(path));
            m.add(item("삭제 (안의 접속은 위로 옮김)", () -> frame.deleteFolder(path)));
            m.show(tree, e.getX(), e.getY());
            return;
        }
        if (o instanceof ConnData) {
            ConnectionInfo ci = ((ConnData) o).ci;
            m.add(item("콘솔 열기", () -> frame.openConsole(ci)));
            m.add(item("새 콘솔", () -> frame.newConsole(ci)));
            javax.swing.JMenu consoles = new javax.swing.JMenu("콘솔 선택");
            frame.fillConsoleMenu(consoles, ci, null);
            m.add(consoles);
            m.addSeparator();
            m.add(item("편집", () -> frame.editConnection(ci)));
            m.add(item("복제", () -> frame.duplicateConnection(ci)));
            m.add(item("삭제", () -> frame.deleteConnection(ci)));
            m.addSeparator();
            m.add(moveConnMenu(ci));
            m.add(item("새 폴더로 묶기", () -> frame.groupIntoNewFolder(ci)));
            m.addSeparator();
            m.add(item("테이블 찾기 (Ctrl+N)", () -> TableSearchDialog.show(frame, ci)));
            m.add(item("새로고침 (F5)", () -> refresh(ci)));
            m.add(item("메타데이터 연결 끊기", () -> {
                frame.meta(ci).close();
                refresh(ci);
                tree.collapsePath(new TreePath(findConn(ci).getPath()));
            }));
        } else if (o instanceof SchemaData) {
            SchemaData sd = (SchemaData) o;
            m.add(item("이 스키마로 테이블 찾기", () -> TableSearchDialog.show(frame, sd.ci)));
            m.add(item("이름 복사", () -> Ui.copy(sd.schema)));
            m.add(item("새로고침 (F5)", this::refreshSelected));
        } else if (o instanceof TableData) {
            TableData td = (TableData) o;
            m.add(item("데이터 보기 (더블클릭)", () -> frame.showTableData(td.ci, td.t)));
            m.add(item("SELECT 문 만들기", () -> frame.insertSelect(td.ci, td.t)));
            m.add(item("DDL 보기", () -> frame.showDdl(td.ci, td.t)));
            m.add(item("행 수 세기", () -> frame.countRows(td.ci, td.t)));
            m.addSeparator();
            m.add(item("이름 복사", () -> Ui.copy(td.t.name)));
            m.add(item("콘솔에 이름 넣기", () -> frame.insertIntoConsole(td.ci, td.t.name)));
            m.add(item("새로고침 (F5)", this::refreshSelected));
        } else if (o instanceof ColumnData) {
            ColumnInfo c = ((ColumnData) o).c;
            m.add(item("이름 복사", () -> Ui.copy(c.name)));
            m.add(item("콘솔에 이름 넣기", () -> frame.insertIntoConsole(selectedConnection(), c.name)));
        } else if (o instanceof FolderData) {
            m.add(item("새로고침", this::refreshSelected));
        } else {
            return;
        }
        m.show(tree, e.getX(), e.getY());
    }

    /** 줄 전체(글자 오른쪽 빈 곳 포함)를 기준으로 그 줄의 노드. */
    private TreePath rowPathAt(int x, int y) {
        int row = tree.getClosestRowForLocation(x, y);
        if (row < 0) return null;
        java.awt.Rectangle r = tree.getRowBounds(row);
        return r != null && y >= r.y && y < r.y + r.height ? tree.getPathForRow(row) : null;
    }

    /** "폴더로 이동" 하위 메뉴: 최상위 + 모든 폴더. */
    private javax.swing.JMenu moveConnMenu(ConnectionInfo ci) {
        javax.swing.JMenu mm = new javax.swing.JMenu("폴더로 이동");
        JMenuItem top = item("(최상위)", () -> frame.moveConnection(ci, "", null));
        top.setEnabled(!ci.folder.isEmpty());
        mm.add(top);
        for (String f : frame.folders()) {
            JMenuItem it = item(indentName(f), () -> frame.moveConnection(ci, f, null));
            it.setEnabled(!f.equals(ci.folder));
            mm.add(it);
        }
        return mm;
    }

    private javax.swing.JMenu moveFolderMenu(String path) {
        javax.swing.JMenu mm = new javax.swing.JMenu("다른 폴더로 이동");
        JMenuItem top = item("(최상위)", () -> frame.moveFolder(path, "", null));
        top.setEnabled(!com.dbdesk.core.Folders.parent(path).isEmpty());
        mm.add(top);
        for (String f : frame.folders()) {
            JMenuItem it = item(indentName(f), () -> frame.moveFolder(path, f, null));
            it.setEnabled(!com.dbdesk.core.Folders.isUnder(f, path) && !f.equals(com.dbdesk.core.Folders.parent(path)));
            mm.add(it);
        }
        return mm;
    }

    private static String indentName(String path) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < path.length(); i++) if (path.charAt(i) == '/') sb.append("    ");
        return sb + com.dbdesk.core.Folders.name(path);
    }

    // ------------------------------------------------------------------ 끌어서 옮기기

    /** 끄는 노드 표시 (같은 JVM 안에서만 쓰는 형식이라 에디터 등에는 떨어지지 않는다). */
    static final class NodeRef implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        final String key;
        NodeRef(String key) { this.key = key; }
    }

    private static final java.awt.datatransfer.DataFlavor NODE_FLAVOR =
            new java.awt.datatransfer.DataFlavor(NodeRef.class, "DbDesk 트리 노드");

    private final class Dnd extends javax.swing.TransferHandler {
        private DefaultMutableTreeNode dragged;

        @Override
        public int getSourceActions(javax.swing.JComponent c) {
            return MOVE;
        }

        @Override
        protected java.awt.datatransfer.Transferable createTransferable(javax.swing.JComponent c) {
            TreePath p = tree.getSelectionPath();
            if (p == null) return null;
            DefaultMutableTreeNode n = (DefaultMutableTreeNode) p.getLastPathComponent();
            Object o = n.getUserObject();
            if (!(o instanceof ConnData) && !(o instanceof GroupData)) return null;
            dragged = n;
            NodeRef ref = new NodeRef(o instanceof ConnData ? "c:" + ((ConnData) o).ci.id : "g:" + ((GroupData) o).path);
            return new java.awt.datatransfer.Transferable() {
                public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
                    return new java.awt.datatransfer.DataFlavor[]{NODE_FLAVOR};
                }

                public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor f) {
                    return NODE_FLAVOR.equals(f);
                }

                public Object getTransferData(java.awt.datatransfer.DataFlavor f) {
                    return ref;
                }
            };
        }

        @Override
        protected void exportDone(javax.swing.JComponent source, java.awt.datatransfer.Transferable data, int action) {
            dragged = null;
        }

        /** 놓을 곳: {부모 노드, 앞에 놓을 노드(없으면 null)}. 놓을 수 없으면 null. */
        private DefaultMutableTreeNode[] target(TransferSupport sup) {
            if (dragged == null || !sup.isDrop() || !sup.isDataFlavorSupported(NODE_FLAVOR)) return null;
            JTree.DropLocation dl = (JTree.DropLocation) sup.getDropLocation();
            TreePath p = dl.getPath();
            // 접속을 끌 때는 폴더 줄 어디에 놓아도 그 폴더 안으로
            if (dragged.getUserObject() instanceof ConnData) {
                TreePath under = tree.getPathForLocation(dl.getDropPoint().x, dl.getDropPoint().y);
                if (under == null) {
                    int row = tree.getClosestRowForLocation(dl.getDropPoint().x, dl.getDropPoint().y);
                    java.awt.Rectangle r = row < 0 ? null : tree.getRowBounds(row);
                    if (r != null && dl.getDropPoint().y >= r.y && dl.getDropPoint().y < r.y + r.height) under = tree.getPathForRow(row);
                }
                if (under != null && ((DefaultMutableTreeNode) under.getLastPathComponent()).getUserObject() instanceof GroupData) {
                    return new DefaultMutableTreeNode[]{(DefaultMutableTreeNode) under.getLastPathComponent(), null};
                }
            }
            DefaultMutableTreeNode parent;
            DefaultMutableTreeNode before = null;
            if (p == null) {
                parent = root;
            } else {
                DefaultMutableTreeNode n = (DefaultMutableTreeNode) p.getLastPathComponent();
                Object o = n.getUserObject();
                if (dl.getChildIndex() == -1) {
                    if (o instanceof GroupData) parent = n;
                    else if (o instanceof ConnData) {
                        parent = (DefaultMutableTreeNode) n.getParent();
                        before = n.getNextSibling();
                    } else return null;
                } else {
                    if (n != root && !(o instanceof GroupData)) return null;
                    parent = n;
                    int idx = dl.getChildIndex();
                    before = idx < n.getChildCount() ? (DefaultMutableTreeNode) n.getChildAt(idx) : null;
                }
            }
            if (before == dragged) before = dragged.getNextSibling();
            if (dragged.getUserObject() instanceof GroupData) {
                String path = ((GroupData) dragged.getUserObject()).path;
                if (com.dbdesk.core.Folders.isUnder(folderOf(parent), path)) return null; // 자기 안으로는 안 됨
            }
            return new DefaultMutableTreeNode[]{parent, before};
        }

        private String folderOf(DefaultMutableTreeNode n) {
            Object o = n.getUserObject();
            return o instanceof GroupData ? ((GroupData) o).path : "";
        }

        @Override
        public boolean canImport(TransferSupport sup) {
            return target(sup) != null;
        }

        @Override
        public boolean importData(TransferSupport sup) {
            DefaultMutableTreeNode[] t = target(sup);
            if (t == null) return false;
            DefaultMutableTreeNode parent = t[0];
            DefaultMutableTreeNode before = t[1];
            Object d = dragged.getUserObject();
            String folder = folderOf(parent);
            if (d instanceof ConnData) {
                ConnectionInfo ci = ((ConnData) d).ci;
                String beforeId = null;
                if (before != null && before.getUserObject() instanceof ConnData) {
                    beforeId = ((ConnData) before.getUserObject()).ci.id;
                } else if (before != null && before.getUserObject() instanceof GroupData) {
                    // 폴더들 사이에 놓으면: 그 폴더의 첫 접속 앞 (접속은 항상 폴더 뒤에 보인다)
                    for (int i = 0; i < parent.getChildCount(); i++) {
                        Object o = ((DefaultMutableTreeNode) parent.getChildAt(i)).getUserObject();
                        if (o instanceof ConnData && ((ConnData) o).ci != ci) {
                            beforeId = ((ConnData) o).ci.id;
                            break;
                        }
                    }
                }
                String bid = beforeId;
                SwingUtilities.invokeLater(() -> frame.moveConnection(ci, folder, bid));
            } else {
                String path = ((GroupData) d).path;
                String beforeFolder = before != null && before.getUserObject() instanceof GroupData
                        ? ((GroupData) before.getUserObject()).path : null;
                SwingUtilities.invokeLater(() -> frame.moveFolder(path, folder, beforeFolder));
            }
            return true;
        }
    }

    private static JMenuItem item(String text, Runnable r) {
        JMenuItem i = new JMenuItem(text);
        i.addActionListener(e -> r.run());
        return i;
    }

    // ------------------------------------------------------------------ 그리기

    private final class Renderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree t, Object value, boolean sel, boolean exp, boolean leaf, int row, boolean focus) {
            super.getTreeCellRendererComponent(t, value, sel, exp, leaf, row, focus);
            Object o = ((DefaultMutableTreeNode) value).getUserObject();
            String g = Ui.hex(sel ? getForeground() : Ui.gray());
            setToolTipText(null);
            if (o instanceof GroupData) {
                DefaultMutableTreeNode gn = (DefaultMutableTreeNode) value;
                List<DefaultMutableTreeNode> inside = new ArrayList<>();
                collect(gn, inside);
                int n = 0;
                for (DefaultMutableTreeNode x : inside) if (x.getUserObject() instanceof ConnData) n++;
                setIcon(Icons.FOLDER);
                setText("<html><b>" + Ui.html(com.dbdesk.core.Folders.name(((GroupData) o).path)) + "</b> <span style='color:"
                        + g + "'>" + n + "</span></html>");
                setToolTipText(((GroupData) o).path);
            } else if (o instanceof ConnData) {
                ConnectionInfo ci = ((ConnData) o).ci;
                setIcon(Icons.db(ci.type, frame.hasOpenConnection(ci)));
                String name = Ui.html(ci.name);
                if (ci.production) name = "<span style='color:" + Ui.hex(Ui.danger()) + "'>" + name + "</span>";
                setText("<html>" + name + " <span style='color:" + g + "'>" + Ui.html(ci.type.label) + "</span></html>");
                setToolTipText(ci.jdbcUrl() + (ci.user.isEmpty() ? "" : "  (" + ci.user + ")"));
            } else if (o instanceof SchemaData) {
                SchemaData sd = (SchemaData) o;
                setIcon(Icons.SCHEMA);
                setText(sd.current ? "<html><b>" + Ui.html(sd.schema) + "</b></html>" : sd.schema);
            } else if (o instanceof FolderData) {
                FolderData fd = (FolderData) o;
                setIcon(Icons.FOLDER);
                int shown = ((DefaultMutableTreeNode) value).getChildCount();
                String count = shown == fd.all.size() ? String.valueOf(fd.all.size()) : shown + "/" + fd.all.size();
                setText("<html>" + (fd.views ? "뷰" : "테이블") + " <span style='color:" + g + "'>" + count + "</span></html>");
            } else if (o instanceof TableData) {
                TableInfo ti = ((TableData) o).t;
                setIcon(ti.isView() ? Icons.VIEW : Icons.TABLE);
                setText(ti.comment.isEmpty() ? ti.name
                        : "<html>" + Ui.html(ti.name) + " <span style='color:" + g + "'>" + Ui.html(ti.comment) + "</span></html>");
                if (!ti.comment.isEmpty()) setToolTipText(ti.comment);
            } else if (o instanceof ColumnData) {
                ColumnInfo c = ((ColumnData) o).c;
                setIcon(c.pk ? Icons.KEY : Icons.COLUMN);
                setText("<html>" + Ui.html(c.name) + " <span style='color:" + g + "'>" + Ui.html(c.typeDisplay())
                        + (c.nullable ? "" : " NOT NULL") + (c.comment.isEmpty() ? "" : " · " + Ui.html(c.comment)) + "</span></html>");
            } else if (o instanceof MsgData) {
                MsgData md = (MsgData) o;
                setIcon(null);
                String color = md.error ? Ui.hex(Ui.danger()) : g;
                setText("<html><span style='color:" + color + "'>" + Ui.html(md.text) + "</span></html>");
                setToolTipText(md.error ? md.text : null);
            }
            return this;
        }
    }
}
