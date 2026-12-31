package com.dbdesk.ui;

import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.Settings;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JToolBar;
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
import java.awt.Desktop;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 왼쪽 아래 Files 패널: 붙인 폴더 안의 SQL 파일을 찾아 콘솔로 연다. */
class FilesPanel extends JPanel {
    private static final Set<String> EXT = new HashSet<>(Arrays.asList(
            "sql", "txt", "ddl", "pks", "pkb", "pls", "prc", "fnc", "trg", "vw", "psql"));

    private final MainFrame frame;
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode("files");
    private final DefaultTreeModel model = new DefaultTreeModel(root);
    final JTree tree = new JTree(model);
    private final JTextField filter = new JTextField();

    /** 트리 노드 데이터. */
    static final class FileData {
        final Path path;
        final boolean dir;
        final boolean isRoot;
        boolean loaded;

        FileData(Path path, boolean dir, boolean isRoot) {
            this.path = path;
            this.dir = dir;
            this.isRoot = isRoot;
        }
    }

    FilesPanel(MainFrame frame) {
        super(new BorderLayout());
        this.frame = frame;
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setToggleClickCount(0);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        javax.swing.ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addTreeWillExpandListener(new TreeWillExpandListener() {
            @Override
            public void treeWillExpand(TreeExpansionEvent e) {
                DefaultMutableTreeNode n = (DefaultMutableTreeNode) e.getPath().getLastPathComponent();
                if (n.getUserObject() instanceof FileData && !((FileData) n.getUserObject()).loaded) load(n);
            }

            @Override
            public void treeWillCollapse(TreeExpansionEvent e) {
            }
        });
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
                TreePath p = rowPathAt(e.getX(), e.getY());
                if (p != null) activate(p);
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
        Ui.key(tree, "ENTER", "open", () -> {
            TreePath p = tree.getSelectionPath();
            if (p != null) activate(p);
        });
        Ui.key(tree, "F5", "refresh", this::refreshSelected);

        // ---- 머리줄
        JLabel title = new JLabel("Files");
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        title.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 8));
        JToolBar tb = new JToolBar();
        tb.setFloatable(false);
        tb.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 2));
        tb.add(title);
        tb.add(javax.swing.Box.createHorizontalGlue());
        tb.add(Ui.button("", Icons.ADD, "폴더 추가 (SQL 파일이 있는 폴더를 붙입니다)", this::addRoot));
        tb.add(Ui.button("", Icons.REFRESH, "새로고침 (F5)", this::reloadAll));
        filter.putClientProperty("JTextField.placeholderText", "파일 이름으로 찾기 (Enter: 하위 폴더까지)");
        filter.putClientProperty("JTextField.showClearButton", true);
        filter.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { reloadAll(); }
            public void removeUpdate(DocumentEvent e) { reloadAll(); }
            public void changedUpdate(DocumentEvent e) { }
        });
        filter.addActionListener(e -> searchDeep());
        JPanel top = new JPanel(new BorderLayout(0, 2));
        top.add(tb, BorderLayout.NORTH);
        JPanel fp = new JPanel(new BorderLayout());
        fp.setBorder(BorderFactory.createEmptyBorder(0, 4, 4, 4));
        fp.add(filter);
        top.add(fp, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(tree);
        sp.setBorder(BorderFactory.createEmptyBorder());
        add(sp, BorderLayout.CENTER);
        reloadAll();
    }

    // ------------------------------------------------------------------ 읽기

    private void reloadAll() {
        root.removeAllChildren();
        for (String r : Settings.fileRoots) {
            Path p = Paths.get(r);
            DefaultMutableTreeNode n = new DefaultMutableTreeNode(new FileData(p, true, true));
            n.add(new DefaultMutableTreeNode("…"));
            root.add(n);
        }
        if (Settings.fileRoots.isEmpty()) root.add(new DefaultMutableTreeNode("＋ 버튼으로 SQL 폴더를 추가하세요"));
        model.reload();
        // 루트는 펼쳐 둔다
        for (int i = 0; i < root.getChildCount(); i++) {
            DefaultMutableTreeNode n = (DefaultMutableTreeNode) root.getChildAt(i);
            if (n.getUserObject() instanceof FileData) tree.expandPath(new TreePath(n.getPath()));
        }
    }

    private boolean matches(String name) {
        String q = filter.getText().trim().toLowerCase(Locale.ROOT);
        return q.isEmpty() || name.toLowerCase(Locale.ROOT).contains(q);
    }

    static boolean isSqlFile(Path p) {
        String n = p.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return dot > 0 && EXT.contains(n.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** 폴더 하나의 내용 (폴더 먼저, 이름순). 숨김 폴더와 SQL 이 아닌 파일은 뺀다. */
    private void load(DefaultMutableTreeNode n) {
        FileData fd = (FileData) n.getUserObject();
        fd.loaded = true;
        n.removeAllChildren();
        List<Path> dirs = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        if (!Files.isDirectory(fd.path)) {
            n.add(new DefaultMutableTreeNode("폴더가 없습니다: " + fd.path));
            model.nodeStructureChanged(n);
            return;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(fd.path)) {
            for (Path c : ds) {
                String name = c.getFileName().toString();
                if (name.startsWith(".")) continue;
                if (Files.isDirectory(c)) dirs.add(c);
                else if (isSqlFile(c) && matches(name)) files.add(c);
            }
        } catch (IOException e) {
            n.add(new DefaultMutableTreeNode("읽기 실패: " + e.getMessage()));
        }
        java.util.Comparator<Path> byName = (a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
        dirs.sort(byName);
        files.sort(byName);
        for (Path d : dirs) {
            DefaultMutableTreeNode dn = new DefaultMutableTreeNode(new FileData(d, true, false));
            dn.add(new DefaultMutableTreeNode("…"));
            n.add(dn);
        }
        for (Path f : files) n.add(new DefaultMutableTreeNode(new FileData(f, false, false), false));
        model.nodeStructureChanged(n);
    }

    private void refreshSelected() {
        TreePath p = tree.getSelectionPath();
        if (p == null) {
            reloadAll();
            return;
        }
        DefaultMutableTreeNode n = (DefaultMutableTreeNode) p.getLastPathComponent();
        if (n.getUserObject() instanceof FileData && !((FileData) n.getUserObject()).dir) n = (DefaultMutableTreeNode) n.getParent();
        if (!(n.getUserObject() instanceof FileData)) return;
        load(n);
        tree.expandPath(new TreePath(n.getPath()));
    }

    /** 찾기 칸에서 Enter: 붙인 폴더 전체(하위 폴더 포함)에서 이름이 맞는 파일을 찾아 보여준다. */
    private void searchDeep() {
        String q = filter.getText().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return;
        List<Path> roots = new ArrayList<>();
        for (String r : Settings.fileRoots) roots.add(Paths.get(r));
        frame.status("파일 찾는 중 ...");
        Ui.bg(() -> {
            List<Path> found = new ArrayList<>();
            for (Path r : roots) {
                if (!Files.isDirectory(r)) continue;
                try (java.util.stream.Stream<Path> st = Files.walk(r, 12)) {
                    st.filter(x -> !Files.isDirectory(x) && isSqlFile(x)
                            && x.getFileName().toString().toLowerCase(Locale.ROOT).contains(q)).limit(500).forEach(found::add);
                }
            }
            return found;
        }, found -> {
            root.removeAllChildren();
            DefaultMutableTreeNode res = new DefaultMutableTreeNode("찾은 파일 " + found.size() + "개 (찾기 칸을 비우면 원래대로)");
            for (Path f : found) res.add(new DefaultMutableTreeNode(new FileData(f, false, false), false));
            root.add(res);
            model.reload();
            tree.expandPath(new TreePath(res.getPath()));
            frame.status("파일 " + found.size() + "개를 찾았습니다.");
        }, err -> Ui.error(this, "파일 찾기 실패", err));
    }

    // ------------------------------------------------------------------ 동작

    private void addRoot() {
        JFileChooser fc = new JFileChooser();
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("SQL 파일이 있는 폴더 고르기");
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        String p = fc.getSelectedFile().toPath().toAbsolutePath().normalize().toString();
        if (!Settings.fileRoots.contains(p)) Settings.fileRoots.add(p);
        Settings.save();
        reloadAll();
    }

    private void removeRoot(Path p) {
        Settings.fileRoots.remove(p.toString());
        Settings.save();
        reloadAll();
    }

    private void activate(TreePath p) {
        DefaultMutableTreeNode n = (DefaultMutableTreeNode) p.getLastPathComponent();
        if (!(n.getUserObject() instanceof FileData)) return;
        FileData fd = (FileData) n.getUserObject();
        if (fd.dir) {
            if (tree.isExpanded(p)) tree.collapsePath(p); else tree.expandPath(p);
        } else {
            frame.openFile(fd.path, null);
        }
    }

    private TreePath rowPathAt(int x, int y) {
        int row = tree.getClosestRowForLocation(x, y);
        if (row < 0) return null;
        java.awt.Rectangle r = tree.getRowBounds(row);
        return r != null && y >= r.y && y < r.y + r.height ? tree.getPathForRow(row) : null;
    }

    private void popup(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        TreePath p = rowPathAt(e.getX(), e.getY());
        JPopupMenu m = new JPopupMenu();
        if (p == null || !(((DefaultMutableTreeNode) p.getLastPathComponent()).getUserObject() instanceof FileData)) {
            m.add(item("폴더 추가 ...", this::addRoot));
            m.add(item("새로고침", this::reloadAll));
            m.show(tree, e.getX(), e.getY());
            return;
        }
        tree.setSelectionPath(p);
        DefaultMutableTreeNode n = (DefaultMutableTreeNode) p.getLastPathComponent();
        FileData fd = (FileData) n.getUserObject();
        if (fd.dir) {
            m.add(item("새 SQL 파일 ...", () -> newFile(n)));
            m.add(item("새 폴더 ...", () -> newDir(n)));
            m.addSeparator();
            m.add(item("새로고침 (F5)", this::refreshSelected));
            m.add(item("탐색기에서 열기", () -> openInExplorer(fd.path)));
            m.add(item("경로 복사", () -> Ui.copy(fd.path.toString())));
            if (fd.isRoot) {
                m.addSeparator();
                m.add(item("Files 에서 빼기 (폴더는 지우지 않음)", () -> removeRoot(fd.path)));
            }
        } else {
            ConnectionInfo last = frame.lastConnection(fd.path);
            m.add(item(last == null ? "열기" : "열기 (" + last.name + ")", () -> frame.openFile(fd.path, null)));
            JMenu with = new JMenu("접속을 골라 열기");
            for (ConnectionInfo ci : frame.connections()) {
                JMenuItem it = item((ci.folder.isEmpty() ? "" : ci.folder + " / ") + ci.name, () -> frame.openFile(fd.path, ci));
                it.setIcon(Icons.dot(ci.production ? Ui.danger() : Icons.dbColor(ci.type)));
                with.add(it);
            }
            with.setEnabled(!frame.connections().isEmpty());
            m.add(with);
            m.addSeparator();
            m.add(item("이름 바꾸기 ...", () -> rename(n)));
            m.add(item("휴지통으로 삭제", () -> delete(n)));
            m.addSeparator();
            m.add(item("탐색기에서 보기", () -> openInExplorer(fd.path.getParent())));
            m.add(item("경로 복사", () -> Ui.copy(fd.path.toString())));
        }
        m.show(tree, e.getX(), e.getY());
    }

    private void newFile(DefaultMutableTreeNode dirNode) {
        FileData fd = (FileData) dirNode.getUserObject();
        String name = JOptionPane.showInputDialog(this, "파일 이름", "새 SQL 파일", JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.trim().isEmpty()) return;
        name = name.trim();
        if (!name.contains(".")) name += ".sql";
        Path f = fd.path.resolve(name);
        try {
            if (Files.exists(f)) {
                JOptionPane.showMessageDialog(this, "같은 이름의 파일이 있습니다.");
                return;
            }
            Files.write(f, new byte[0]);
        } catch (IOException ex) {
            Ui.error(this, "파일 만들기 실패", ex);
            return;
        }
        load(dirNode);
        tree.expandPath(new TreePath(dirNode.getPath()));
        frame.openFile(f, null);
    }

    private void newDir(DefaultMutableTreeNode dirNode) {
        FileData fd = (FileData) dirNode.getUserObject();
        String name = JOptionPane.showInputDialog(this, "폴더 이름", "새 폴더", JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.trim().isEmpty()) return;
        try {
            Files.createDirectories(fd.path.resolve(name.trim()));
        } catch (IOException ex) {
            Ui.error(this, "폴더 만들기 실패", ex);
            return;
        }
        load(dirNode);
        tree.expandPath(new TreePath(dirNode.getPath()));
    }

    private void rename(DefaultMutableTreeNode n) {
        FileData fd = (FileData) n.getUserObject();
        for (ConsolePanel c : frame.consoleList()) {
            if (c.fileConsole && c.file().equals(fd.path.toAbsolutePath().normalize())) {
                JOptionPane.showMessageDialog(this, "열려 있는 파일입니다. 탭을 먼저 닫으세요.");
                return;
            }
        }
        String name = (String) JOptionPane.showInputDialog(this, "새 이름", "이름 바꾸기", JOptionPane.PLAIN_MESSAGE,
                null, null, fd.path.getFileName().toString());
        if (name == null || name.trim().isEmpty() || name.trim().equals(fd.path.getFileName().toString())) return;
        try {
            Files.move(fd.path, fd.path.resolveSibling(name.trim()));
            com.dbdesk.core.FileLinks.move(fd.path, fd.path.resolveSibling(name.trim()));
        } catch (IOException ex) {
            Ui.error(this, "이름 바꾸기 실패", ex);
            return;
        }
        DefaultMutableTreeNode parent = (DefaultMutableTreeNode) n.getParent();
        if (parent.getUserObject() instanceof FileData) load(parent); else reloadAll();
    }

    private void delete(DefaultMutableTreeNode n) {
        FileData fd = (FileData) n.getUserObject();
        for (ConsolePanel c : frame.consoleList()) {
            if (c.fileConsole && c.file().equals(fd.path.toAbsolutePath().normalize())) {
                JOptionPane.showMessageDialog(this, "열려 있는 파일입니다. 탭을 먼저 닫으세요.");
                return;
            }
        }
        if (!Ui.confirm(this, "삭제", fd.path.getFileName() + " 을(를) 휴지통으로 옮길까요?")) return;
        boolean ok = false;
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)) {
                ok = Desktop.getDesktop().moveToTrash(fd.path.toFile());
            }
        } catch (Exception ignored) {
            // 아래에서 알림
        }
        if (!ok) {
            JOptionPane.showMessageDialog(this, "휴지통으로 옮기지 못했습니다. 탐색기에서 지워 주세요.");
            return;
        }
        DefaultMutableTreeNode parent = (DefaultMutableTreeNode) n.getParent();
        if (parent.getUserObject() instanceof FileData) load(parent); else reloadAll();
    }

    private static void openInExplorer(Path p) {
        try {
            Desktop.getDesktop().open(p.toFile());
        } catch (Exception ignored) {
            // 무시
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
            setToolTipText(null);
            if (o instanceof FileData) {
                FileData fd = (FileData) o;
                String name = fd.isRoot ? fd.path.toString() : String.valueOf(fd.path.getFileName());
                if (fd.dir) {
                    setIcon(Icons.FOLDER);
                    setText(fd.isRoot ? "<html><b>" + Ui.html(String.valueOf(fd.path.getFileName() == null ? name : fd.path.getFileName()))
                            + "</b> <span style='color:" + Ui.hex(sel ? getForeground() : Ui.gray()) + "'>" + Ui.html(name) + "</span></html>" : name);
                } else {
                    setIcon(Icons.FILE_SQL);
                    setText(name);
                }
                setToolTipText(fd.path.toString());
            } else {
                setIcon(null);
                setText("<html><span style='color:" + Ui.hex(Ui.gray()) + "'>" + Ui.html(String.valueOf(o)) + "</span></html>");
            }
            return this;
        }
    }
}
