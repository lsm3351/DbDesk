package com.dbdesk.ui;

import com.dbdesk.core.AppPaths;
import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.ConnectionStore;
import com.dbdesk.core.FileLinks;
import com.dbdesk.core.Consoles;
import com.dbdesk.core.DriverRegistry;
import com.dbdesk.core.MetaService;
import com.dbdesk.core.Settings;
import com.dbdesk.core.TableInfo;
import com.formdev.flatlaf.FlatClientProperties;

import javax.swing.BorderFactory;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Rectangle;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** 메인 창: 왼쪽 DB 트리, 오른쪽 콘솔 탭. */
public class MainFrame extends JFrame {
    private final List<ConnectionInfo> conns;
    private final List<String> folders;
    private final Map<String, MetaService> metas = new HashMap<>();
    private final DbTreePanel tree;
    private final DragTabbedPane consoles = new DragTabbedPane();
    private final JPanel center = new JPanel(new CardLayout());
    private final JLabel status = new JLabel(" ");
    private final JSplitPane split;
    private final JSplitPane leftSplit;
    private final FilesPanel files;
    private final JLabel welcome = new JLabel();
    private final javax.swing.JButton themeButton = new javax.swing.JButton();

    public MainFrame() {
        super("DbDesk");
        setIconImages(AppIcon.images());
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        conns = new ArrayList<>(ConnectionStore.load());
        folders = new ArrayList<>(ConnectionStore.loadFolders(conns));
        tree = new DbTreePanel(this);
        tree.setConnections(conns, folders);

        consoles.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true);
        consoles.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSE_TOOLTIPTEXT, "닫기 (Ctrl+W)");
        consoles.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSE_CALLBACK,
                (BiConsumer<JTabbedPane, Integer>) (tp, i) -> closeConsole(i));
        consoles.putClientProperty(FlatClientProperties.TABBED_PANE_SCROLL_BUTTONS_POLICY, "asNeeded");
        consoles.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        consoles.addChangeListener(e -> {
            if (consoles.isMoving()) return; // 순서만 바뀜
            ConsolePanel c = activeConsole();
            if (c != null) {
                tree.select(c.info);
                c.refreshConsoleBox();
                c.focusEditor();
            }
        });

        consoles.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                tabPopup(e);
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                tabPopup(e);
            }
        });

        welcome.setText(welcomeHtml());
        welcome.setHorizontalAlignment(SwingConstants.CENTER);
        center.add(welcome, "welcome");
        center.add(consoles, "tabs");

        files = new FilesPanel(this);
        leftSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tree, files);
        leftSplit.setResizeWeight(0.6);
        leftSplit.setBorder(BorderFactory.createEmptyBorder());
        leftSplit.setDividerLocation(Settings.filesSplit > 0 ? Settings.filesSplit : 420);
        split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftSplit, center);
        split.setDividerLocation(Settings.treeWidth);
        split.setBorder(BorderFactory.createEmptyBorder());

        status.setBorder(statusBorder());
        getContentPane().add(toolbar(), BorderLayout.NORTH);
        getContentPane().add(split, BorderLayout.CENTER);
        getContentPane().add(status, BorderLayout.SOUTH);
        setJMenuBar(menu());

        bindGlobalKeys();
        Keymap.addListener(this::bindGlobalKeys);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                exit();
            }
        });
        restoreBounds();
        updateCenter();
        status(conns.isEmpty() ? "새 접속을 추가하세요." : "접속 " + conns.size() + "개 · 드라이버 jar " + DriverRegistry.jars().size() + "개");
    }

    private JToolBar toolbar() {
        JToolBar tb = new JToolBar();
        tb.setFloatable(false);
        tb.setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
        tb.add(Ui.button("새 접속", Icons.ADD, "접속 추가 (Ctrl+Shift+N)", this::newConnection));
        tb.add(Ui.button("새 콘솔", Icons.CONSOLE, "선택한 접속의 콘솔을 하나 더 열기 (Ctrl+T)", () -> {
            ConnectionInfo ci = tree.selectedConnection();
            if (ci == null) status("왼쪽에서 접속을 먼저 선택하세요."); else newConsole(ci);
        }));
        tb.add(Ui.button("새로고침", Icons.REFRESH, "트리 다시 읽기 (F5)", () -> {
            if (tree.tree.getSelectionPath() != null) tree.refreshSelected();
        }));
        tb.addSeparator();
        tb.add(Ui.button("테이블 찾기", Icons.SEARCH, "이름이나 코멘트로 테이블 찾기 (Ctrl+N)",
                () -> TableSearchDialog.show(this, currentConnection())));
        tb.add(Ui.button("실행 기록", Icons.HISTORY, "실행한 SQL 기록 (Ctrl+H)", () -> HistoryDialog.show(this, activeConsole())));
        tb.add(javax.swing.Box.createHorizontalGlue());
        themeButton.setFocusable(false);
        themeButton.addActionListener(e -> toggleTheme());
        updateThemeButton();
        tb.add(themeButton);
        return tb;
    }

    private JMenuBar menu() {
        JMenuBar mb = new JMenuBar();
        JMenu file = new JMenu("파일");
        file.add(mi("새 접속", Keymap.NEW_CONN));
        file.add(mi("설정", Keymap.SETTINGS));
        file.addSeparator();
        file.add(mi("데이터 폴더 열기", null, () -> open(AppPaths.dataDir())));
        file.addSeparator();
        file.add(mi("종료", null, this::exit));
        JMenu tools = new JMenu("도구");
        tools.add(mi("테이블 찾기", Keymap.TABLE_SEARCH));
        tools.add(mi("실행 기록", Keymap.HISTORY));
        tools.addSeparator();
        tools.add(mi("새 콘솔", Keymap.NEW_CONSOLE));
        tools.add(mi("콘솔 닫기", Keymap.CLOSE_CONSOLE));
        tools.add(mi("다음 콘솔", Keymap.NEXT_CONSOLE));
        tools.add(mi("이전 콘솔", Keymap.PREV_CONSOLE));
        tools.addSeparator();
        tools.add(mi("DB 트리로 이동", Keymap.FOCUS_TREE));
        tools.add(mi("에디터로 이동", Keymap.FOCUS_EDITOR));
        tools.addSeparator();
        tools.add(mi("라이트/다크 테마 전환", Keymap.THEME));
        JMenu help = new JMenu("도움말");
        help.add(mi("단축키 목록", null, this::shortcuts));
        help.add(mi("단축키 바꾸기", null, () -> SettingsDialog.show(this, 1)));
        help.add(mi("드라이버 정보", null, this::driverInfo));
        mb.add(file);
        mb.add(tools);
        mb.add(help);
        return mb;
    }

    /** 전체 창 기능의 메뉴 항목. 단축키는 메뉴 accelerator 로 동작한다. */
    private JMenuItem mi(String text, String keymapId) {
        JMenuItem i = new JMenuItem(text);
        i.setAccelerator(Keymap.get(keymapId));
        i.addActionListener(e -> runGlobal(keymapId));
        return i;
    }

    /**
     * 전체 창 단축키. 메뉴에 있는 기능은 메뉴가 처리하므로, 여기서는 메뉴가 다시 만들어지게만 한다.
     * (같은 키를 메뉴와 루트 패널 양쪽에 걸면 두 번 실행될 수 있다.)
     */
    private void bindGlobalKeys() {
        setJMenuBar(menu());
        getJMenuBar().revalidate();
        updateThemeButton();
        welcome.setText(welcomeHtml());
    }

    /** 전체 창 기능 실행 (메뉴, 에디터 단축키에서 부른다). */
    void runGlobal(String id) {
        switch (id) {
            case Keymap.TABLE_SEARCH:
                TableSearchDialog.show(this, currentConnection());
                break;
            case Keymap.HISTORY:
                HistoryDialog.show(this, activeConsole());
                break;
            case Keymap.NEW_CONSOLE: {
                ConnectionInfo ci = currentConnection();
                if (ci == null) status("접속을 먼저 추가하세요."); else newConsole(ci);
                break;
            }
            case Keymap.CLOSE_CONSOLE: {
                int i = consoles.getSelectedIndex();
                if (i >= 0) closeConsole(i);
                break;
            }
            case Keymap.NEXT_CONSOLE:
            case Keymap.PREV_CONSOLE: {
                int n = consoles.getTabCount();
                if (n > 1) consoles.setSelectedIndex((consoles.getSelectedIndex() + (id.equals(Keymap.NEXT_CONSOLE) ? 1 : n - 1)) % n);
                break;
            }
            case Keymap.NEW_CONN:
                newConnection();
                break;
            case Keymap.FOCUS_TREE:
                tree.tree.requestFocusInWindow();
                break;
            case Keymap.FOCUS_EDITOR: {
                ConsolePanel c = activeConsole();
                if (c != null) c.focusEditor();
                break;
            }
            case Keymap.THEME:
                toggleTheme();
                break;
            case Keymap.SETTINGS:
                SettingsDialog.show(this, 0);
                break;
            default:
                break;
        }
    }

    private static JMenuItem mi(String text, String key, Runnable r) {
        JMenuItem i = new JMenuItem(text);
        if (key != null) i.setAccelerator(KeyStroke.getKeyStroke(key));
        i.addActionListener(e -> r.run());
        return i;
    }

    // ------------------------------------------------------------------ 접속

    MetaService meta(ConnectionInfo ci) {
        return metas.computeIfAbsent(ci.id, k -> new MetaService(ci));
    }

    boolean hasOpenConnection(ConnectionInfo ci) {
        MetaService m = metas.get(ci.id);
        if (m != null && m.isConnected()) return true;
        for (ConsolePanel c : consoleList()) if (c.info.id.equals(ci.id) && c.isConnected()) return true;
        return false;
    }

    void refreshTree(ConnectionInfo ci) {
        tree.repaintConn(ci);
    }

    ConnectionInfo currentConnection() {
        ConsolePanel c = activeConsole();
        if (c != null) return c.info;
        ConnectionInfo ci = tree.selectedConnection();
        if (ci != null) return ci;
        return conns.isEmpty() ? null : conns.get(0);
    }

    void newConnection() {
        newConnection(tree.selectedFolder());
    }

    /** 새 접속을 만들어 folder 폴더에 넣는다. */
    void newConnection(String folder) {
        ConnectionInfo init = new ConnectionInfo();
        init.folder = folder == null ? "" : folder;
        ConnectionDialog d = new ConnectionDialog(this, init, true);
        d.setVisible(true);
        ConnectionInfo ci = d.result();
        if (ci == null) return;
        ci.folder = init.folder;
        conns.add(ci);
        saveConnections();
        tree.setConnections(conns, folders);
        tree.select(ci);
    }

    // ------------------------------------------------------------------ 폴더

    List<String> folders() {
        return folders;
    }

    private String askFolderName(String title, String initial) {
        while (true) {
            String n = (String) JOptionPane.showInputDialog(this, "폴더 이름", title, JOptionPane.PLAIN_MESSAGE, null, null, initial);
            if (n == null) return null;
            String err = com.dbdesk.core.Folders.checkName(n);
            if (err == null) return n.trim();
            JOptionPane.showMessageDialog(this, err);
            initial = n;
        }
    }

    void createFolder(String parent) {
        String name = askFolderName("새 폴더", "새 폴더");
        if (name == null) return;
        String path = com.dbdesk.core.Folders.join(parent == null ? "" : parent, name);
        com.dbdesk.core.Folders.addWithParents(folders, path);
        saveConnections();
        tree.setConnections(conns, folders);
        tree.selectFolder(path);
    }

    /** 접속 여러 개를 새 폴더 하나로 묶는다. */
    void groupIntoNewFolder(ConnectionInfo ci) {
        String name = askFolderName("새 폴더로 묶기", "새 폴더");
        if (name == null) return;
        String path = com.dbdesk.core.Folders.join(ci.folder, name);
        com.dbdesk.core.Folders.addWithParents(folders, path);
        ci.folder = path;
        saveConnections();
        tree.setConnections(conns, folders);
        tree.select(ci);
    }

    void renameFolder(String path) {
        String name = askFolderName("폴더 이름 바꾸기", com.dbdesk.core.Folders.name(path));
        if (name == null || name.equals(com.dbdesk.core.Folders.name(path))) return;
        String to = com.dbdesk.core.Folders.join(com.dbdesk.core.Folders.parent(path), name);
        if (folders.contains(to) && !Ui.confirm(this, "폴더", "'" + name + "' 폴더가 이미 있습니다. 합칠까요?")) return;
        com.dbdesk.core.Folders.moveFolder(folders, conns, path, to, path);
        saveConnections();
        tree.setConnections(conns, folders);
        tree.selectFolder(to);
    }

    void deleteFolder(String path) {
        int n = 0;
        for (ConnectionInfo c : conns) if (com.dbdesk.core.Folders.isUnder(c.folder, path)) n++;
        String msg = "'" + com.dbdesk.core.Folders.name(path) + "' 폴더를 삭제할까요?"
                + (n > 0 ? "\n안에 있는 접속 " + n + "개와 하위 폴더는 지워지지 않고 한 단계 위로 옮겨집니다." : "");
        if (!Ui.confirm(this, "폴더 삭제", msg)) return;
        com.dbdesk.core.Folders.deleteFolder(folders, conns, path);
        saveConnections();
        tree.setConnections(conns, folders);
    }

    /** 접속을 folder 로 옮기고, beforeId 접속 앞에 놓는다 (null 이면 그 폴더의 끝). */
    void moveConnection(ConnectionInfo ci, String folder, String beforeId) {
        int from = indexOf(ci);
        if (from < 0) return;
        ConnectionInfo c = conns.remove(from);
        c.folder = folder;
        int at = -1;
        if (beforeId != null) {
            for (int i = 0; i < conns.size(); i++) if (conns.get(i).id.equals(beforeId)) at = i;
        }
        if (at < 0) {
            // 그 폴더의 마지막 접속 뒤
            for (int i = 0; i < conns.size(); i++) if (conns.get(i).folder.equals(folder)) at = i + 1;
        }
        if (at < 0) at = conns.size();
        conns.add(at, c);
        saveConnections();
        tree.setConnections(conns, folders);
        tree.select(c);
    }

    /** 폴더를 newParent 아래로 옮기고, beforeFolder 앞에 놓는다. */
    void moveFolder(String path, String newParent, String beforeFolder) {
        String to = com.dbdesk.core.Folders.join(newParent, com.dbdesk.core.Folders.name(path));
        if (com.dbdesk.core.Folders.isUnder(newParent, path)) return;
        if (!to.equals(path) && folders.contains(to)
                && !Ui.confirm(this, "폴더", "'" + newParent + "' 에 같은 이름의 폴더가 있습니다. 합칠까요?")) return;
        com.dbdesk.core.Folders.moveFolder(folders, conns, path, to, beforeFolder);
        saveConnections();
        tree.setConnections(conns, folders);
        tree.selectFolder(to);
    }

    void editConnection(ConnectionInfo ci) {
        ConnectionDialog d = new ConnectionDialog(this, ci, false);
        d.setVisible(true);
        ConnectionInfo edited = d.result();
        if (edited == null) return;
        int i = indexOf(ci);
        if (i < 0) return;
        conns.set(i, edited);
        MetaService old = metas.remove(ci.id);
        if (old != null) Ui.BG.submit(old::close);
        saveConnections();
        tree.setConnections(conns, folders);
        tree.select(edited);
        boolean open = false;
        for (ConsolePanel c : consoleList()) if (c.info.id.equals(ci.id)) open = true;
        if (open) status("열려 있는 콘솔은 이전 설정을 계속 씁니다. 새 설정은 콘솔을 다시 열면 적용됩니다.");
    }

    void duplicateConnection(ConnectionInfo ci) {
        ConnectionInfo c = ci.copy();
        c.id = java.util.UUID.randomUUID().toString();
        c.name = ci.name + " (복사)";
        c.folder = ci.folder;
        conns.add(indexOf(ci) + 1, c);
        saveConnections();
        tree.setConnections(conns, folders);
        editConnection(c);
    }

    void deleteConnection(ConnectionInfo ci) {
        for (ConsolePanel c : consoleList()) {
            if (c.info.id.equals(ci.id)) {
                JOptionPane.showMessageDialog(this, "열려 있는 콘솔을 먼저 닫으세요.");
                return;
            }
        }
        if (!Ui.confirm(this, "접속 삭제", "'" + ci.name + "' 접속을 삭제할까요?")) return;
        conns.removeIf(c -> c.id.equals(ci.id));
        MetaService m = metas.remove(ci.id);
        if (m != null) Ui.BG.submit(m::close);
        saveConnections();
        tree.setConnections(conns, folders);
    }

    private int indexOf(ConnectionInfo ci) {
        for (int i = 0; i < conns.size(); i++) if (conns.get(i).id.equals(ci.id)) return i;
        return -1;
    }

    private void saveConnections() {
        try {
            ConnectionStore.save(conns, folders);
        } catch (IOException e) {
            Ui.error(this, "접속 저장 실패", e);
        }
    }

    // ------------------------------------------------------------------ 콘솔

    List<ConsolePanel> consoleList() {
        List<ConsolePanel> l = new ArrayList<>();
        for (int i = 0; i < consoles.getTabCount(); i++) {
            Component c = consoles.getComponentAt(i);
            if (c instanceof ConsolePanel) l.add((ConsolePanel) c);
        }
        return l;
    }

    ConsolePanel activeConsole() {
        Component c = consoles.getSelectedComponent();
        return c instanceof ConsolePanel ? (ConsolePanel) c : null;
    }

    List<ConnectionInfo> connections() {
        return conns;
    }

    /** 이 SQL 파일에 마지막으로 쓴 접속. 기억한 것이 없거나 지운 접속이면 null. */
    ConnectionInfo lastConnection(Path sqlFile) {
        FileLinks.Link l = FileLinks.get(sqlFile);
        if (l != null) for (ConnectionInfo c : conns) if (c.id.equals(l.connId)) return c;
        return null;
    }

    /** SQL 파일을 콘솔로 연다 (이미 열려 있으면 그 탭으로). ci 가 null 이면 이 파일에 마지막으로 쓴 접속, 없으면 지금 쓰는 접속. */
    void openFile(Path p, ConnectionInfo ci) {
        Path abs = p.toAbsolutePath().normalize();
        for (ConsolePanel c : consoleList()) {
            if (c.fileConsole && c.file().equals(abs)) {
                consoles.setSelectedComponent(c);
                if (ci != null && !ci.id.equals(c.info.id)) c.switchConnection(ci);
                return;
            }
        }
        ConnectionInfo last = lastConnection(abs);
        ConnectionInfo use = ci != null ? ci : last != null ? last : currentConnection();
        if (use == null) {
            JOptionPane.showMessageDialog(this, "SQL 파일을 실행할 접속이 없습니다. 먼저 접속을 추가하세요.");
            return;
        }
        if (ci != null && ci != last) FileLinks.put(abs, ci.id, ""); // 골라서 열었으면 바로 기억한다
        ConsolePanel cp = new ConsolePanel(this, use, meta(use), 0, abs);
        consoles.addTab("", null, cp);
        updateConsoleTab(cp);
        consoles.setSelectedComponent(cp);
        updateCenter();
        cp.refreshConsoleBox();
        cp.focusEditor();
        if (use == last) status(abs.getFileName() + ": 지난번에 쓴 접속으로 열었습니다 (" + use.name + ")");
    }

    /** 콘솔 탭의 제목/아이콘/설명을 지금 상태로. */
    void updateConsoleTab(ConsolePanel cp) {
        int i = consoles.indexOfComponent(cp);
        if (i < 0) return;
        ConnectionInfo ci = cp.info;
        String title = cp.fileConsole ? (cp.isDirty() ? "*" : "") + cp.file().getFileName()
                : consoleLabel(ci, cp.number);
        consoles.setTitleAt(i, title);
        consoles.setIconAt(i, cp.fileConsole ? Icons.FILE_SQL : Icons.dot(ci.production ? Ui.danger() : Icons.dbColor(ci.type)));
        consoles.setToolTipTextAt(i, cp.fileConsole ? cp.file() + "  →  " + ci.name : ci.name + "  " + ci.jdbcUrl());
    }

    /** 콘솔 하나를 가리킨다: 열려 있으면 open 이 있고, 저장만 돼 있으면 null. */
    static final class ConsoleRef {
        final ConnectionInfo ci;
        final int number;
        final String label;
        final ConsolePanel open;
        private final String saved;

        ConsoleRef(ConnectionInfo ci, int number, String label, ConsolePanel open, String saved) {
            this.ci = ci;
            this.number = number;
            this.label = label;
            this.open = open;
            this.saved = saved;
        }

        String preview() {
            String s = open != null ? open.preview() : saved;
            return s.isEmpty() ? "(빈 콘솔)" : s;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static String consoleLabel(ConnectionInfo ci, int number) {
        String name = Consoles.name(ci.id, number);
        return name != null ? name : ci.name + (number > 1 ? " (" + number + ")" : "");
    }

    /** 이 접속의 콘솔: 열린 것과 저장된 것 모두 (번호 순). SQL 파일 탭은 빼고. */
    List<ConsoleRef> consolesOf(ConnectionInfo ci) {
        java.util.TreeMap<Integer, ConsoleRef> all = new java.util.TreeMap<>();
        for (Consoles.Saved s : Consoles.list(ci.id)) {
            all.put(s.number, new ConsoleRef(ci, s.number, consoleLabel(ci, s.number), null, s.preview));
        }
        for (ConsolePanel c : consoleList()) {
            if (!c.fileConsole && c.info.id.equals(ci.id)) {
                all.put(c.number, new ConsoleRef(ci, c.number, consoleLabel(ci, c.number), c, ""));
            }
        }
        return new ArrayList<>(all.values());
    }

    /** 이 접속에서 열려 있는 콘솔 번호 (except 는 빼고). */
    Set<Integer> openNumbers(ConnectionInfo ci, ConsolePanel except) {
        Set<Integer> used = new HashSet<>();
        for (ConsolePanel c : consoleList()) if (c != except && !c.fileConsole && c.info.id.equals(ci.id)) used.add(c.number);
        return used;
    }

    private ConsolePanel findConsole(ConnectionInfo ci, int number) {
        for (ConsolePanel c : consoleList()) if (!c.fileConsole && c.info.id.equals(ci.id) && c.number == number) return c;
        return null;
    }

    /** 이 접속의 콘솔이 열려 있으면 그것을, 없으면 저장된 콘솔을 연다. */
    ConsolePanel openConsole(ConnectionInfo ci) {
        ConsolePanel a = activeConsole();
        if (a != null && !a.fileConsole && a.info.id.equals(ci.id)) return a;
        for (ConsolePanel c : consoleList()) {
            if (!c.fileConsole && c.info.id.equals(ci.id)) {
                consoles.setSelectedComponent(c);
                return c;
            }
        }
        return openConsole(ci, Consoles.defaultNumber(ci.id));
    }

    /** 번호로 콘솔을 연다. 이미 열려 있으면 그 탭으로 간다. */
    ConsolePanel openConsole(ConnectionInfo ci, int number) {
        ConsolePanel cp = findConsole(ci, number);
        if (cp == null) {
            cp = new ConsolePanel(this, ci, meta(ci), number);
            consoles.addTab("", null, cp);
            updateConsoleTab(cp);
        }
        consoles.setSelectedComponent(cp);
        updateCenter();
        cp.refreshConsoleBox();
        cp.focusEditor();
        return cp;
    }

    /** 빈 콘솔을 하나 더 연다. 저장된 콘솔은 그대로 두고 목록에서 고를 수 있다. */
    ConsolePanel newConsole(ConnectionInfo ci) {
        return openConsole(ci, Consoles.freeNumber(ci.id, openNumbers(ci, null)));
    }

    /** 콘솔 메뉴: 이 접속의 콘솔 고르기, 새 콘솔, 이름 바꾸기, 삭제. current 는 메뉴를 연 콘솔 (없으면 null). */
    void fillConsoleMenu(JMenu menu, ConnectionInfo ci, ConsolePanel current) {
        menu.removeAll();
        List<ConsoleRef> all = consolesOf(ci);
        JMenu del = new JMenu("콘솔 삭제");
        for (ConsoleRef r : all) {
            String text = r.label + "   " + r.preview();
            JMenuItem open = new javax.swing.JRadioButtonMenuItem(text, r.open != null && r.open == activeConsole());
            open.addActionListener(e -> openConsole(ci, r.number));
            menu.add(open);
            JMenuItem d = new JMenuItem(text);
            d.addActionListener(e -> deleteConsole(ci, r.number));
            del.add(d);
        }
        if (all.isEmpty()) {
            JMenuItem none = new JMenuItem("저장된 콘솔 없음");
            none.setEnabled(false);
            menu.add(none);
        }
        menu.addSeparator();
        JMenuItem add = new JMenuItem("새 콘솔", Icons.ADD);
        add.addActionListener(e -> newConsole(ci));
        menu.add(add);
        if (current != null && !current.fileConsole) {
            JMenuItem ren = new JMenuItem("이 콘솔 이름 바꾸기");
            ren.addActionListener(e -> renameConsole(current));
            menu.add(ren);
        }
        del.setEnabled(!all.isEmpty());
        menu.add(del);
    }

    void renameConsole(ConsolePanel cp) {
        String old = Consoles.name(cp.info.id, cp.number);
        Object s = JOptionPane.showInputDialog(this, "콘솔 이름 (비우면 기본 이름으로)", "콘솔 이름 바꾸기",
                JOptionPane.PLAIN_MESSAGE, null, null, old == null ? "" : old);
        if (s == null) return;
        try {
            Consoles.rename(cp.info.id, cp.number, s.toString());
        } catch (IOException e) {
            Ui.error(this, "이름 저장 실패", e);
        }
        updateConsoleTab(cp);
        cp.refreshConsoleBox();
    }

    /** 콘솔을 삭제한다. 열려 있으면 닫고, 저장된 파일은 _deleted 폴더로 옮긴다. */
    void deleteConsole(ConnectionInfo ci, int number) {
        ConsoleRef ref = null;
        for (ConsoleRef r : consolesOf(ci)) if (r.number == number) ref = r;
        if (ref == null) return;
        boolean empty = ref.open != null ? ref.open.editor.getText().isBlank() : ref.saved.isEmpty();
        if (!empty && !Ui.confirm(this, "콘솔 삭제", "'" + ref.label + "' 콘솔을 삭제할까요?\n\n    " + ref.preview()
                + "\n\n파일은 아래 폴더로 옮겨 두므로 필요하면 되찾을 수 있습니다.\n" + Consoles.deletedDir())) return;
        if (ref.open != null && !closeConsole(ref.open)) return;
        try {
            Consoles.delete(ci.id, number);
            status("'" + ref.label + "' 콘솔을 삭제했습니다.");
        } catch (IOException e) {
            Ui.error(this, "콘솔 삭제 실패", e);
        }
        if (activeConsole() != null) activeConsole().refreshConsoleBox();
    }

    private void closeConsole(int i) {
        Component c = consoles.getComponentAt(i);
        if (c instanceof ConsolePanel) closeConsole((ConsolePanel) c);
    }

    /** 콘솔 탭을 닫는다 (내용은 저장됨). 사용자가 그만두면 false. */
    private boolean closeConsole(ConsolePanel cp) {
        if (!cp.canClose()) return false;
        boolean active = cp == activeConsole();
        cp.close();
        consoles.remove(cp);
        tree.repaintConn(cp.info);
        if (active) { // 같은 접속의 콘솔이 남아 있으면 그쪽으로
            ConsolePanel a = activeConsole();
            if (a != null && !a.info.id.equals(cp.info.id)) {
                for (ConsolePanel c : consoleList()) {
                    if (c.info.id.equals(cp.info.id)) {
                        consoles.setSelectedComponent(c);
                        break;
                    }
                }
            }
        }
        updateCenter();
        if (activeConsole() != null) activeConsole().refreshConsoleBox();
        return true;
    }

    /** 콘솔 탭 오른쪽 클릭. */
    private void tabPopup(java.awt.event.MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int i = consoles.indexAtLocation(e.getX(), e.getY());
        if (i < 0 || !(consoles.getComponentAt(i) instanceof ConsolePanel)) return;
        ConsolePanel cp = (ConsolePanel) consoles.getComponentAt(i);
        javax.swing.JPopupMenu m = new javax.swing.JPopupMenu();
        JMenu pick = new JMenu("콘솔");
        fillConsoleMenu(pick, cp.info, cp);
        m.add(pick);
        m.addSeparator();
        JMenuItem close = new JMenuItem("닫기");
        close.addActionListener(a -> closeConsole(cp));
        m.add(close);
        if (!cp.fileConsole) {
            JMenuItem del = new JMenuItem("콘솔 삭제");
            del.addActionListener(a -> deleteConsole(cp.info, cp.number));
            m.add(del);
        }
        m.show(consoles, e.getX(), e.getY());
    }

    private void updateCenter() {
        ((CardLayout) center.getLayout()).show(center, consoles.getTabCount() == 0 ? "welcome" : "tabs");
    }

    void insertIntoConsole(ConnectionInfo ci, String text) {
        if (ci == null) return;
        openConsole(ci).insertText(text);
    }

    void showTableData(ConnectionInfo ci, TableInfo t) {
        if (!Ui.ensurePassword(this, ci)) return;
        ConsolePanel c = openConsole(ci);
        c.runSql("SELECT * FROM " + ci.type.qualified(t.schema, t.name, c.currentSchema()), t.name);
    }

    void insertSelect(ConnectionInfo ci, TableInfo t) {
        if (!Ui.ensurePassword(this, ci)) return;
        Ui.bg(() -> meta(ci).columns(t.schema, t.name), cols -> {
            ConsolePanel c = openConsole(ci);
            StringBuilder sb = new StringBuilder("SELECT ");
            for (int i = 0; i < cols.size(); i++) {
                ColumnInfo col = cols.get(i);
                String line = (i == 0 ? "" : "     , ") + ci.type.quote(col.name);
                sb.append(line);
                if (!col.comment.isEmpty()) sb.append(spaces(Math.max(1, 28 - line.length()))).append("-- ").append(col.comment);
                sb.append('\n');
            }
            sb.append("  FROM ").append(ci.type.qualified(t.schema, t.name, c.currentSchema()));
            if (!t.comment.isEmpty()) sb.append("  -- ").append(t.comment);
            sb.append('\n');
            c.insertText(sb.toString());
        }, err -> Ui.error(this, "컬럼 조회 실패", err));
    }

    private static String spaces(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(' ');
        return sb.toString();
    }

    void showDdl(ConnectionInfo ci, TableInfo t) {
        if (!Ui.ensurePassword(this, ci)) return;
        status("DDL 읽는 중 ...");
        Ui.bg(() -> meta(ci).ddl(t), ddl -> {
            status(" ");
            TextViewDialog.show(this, "DDL - " + t.name, ddl, ci.type, text -> insertIntoConsole(ci, text));
        }, err -> Ui.error(this, "DDL 조회 실패", err));
    }

    void countRows(ConnectionInfo ci, TableInfo t) {
        if (!Ui.ensurePassword(this, ci)) return;
        com.dbdesk.core.Stopper stop = new com.dbdesk.core.Stopper();
        javax.swing.JDialog[] dlg = new javax.swing.JDialog[1];
        // 금방 끝나면 창을 띄우지 않는다
        javax.swing.Timer late = new javax.swing.Timer(1500, e -> dlg[0] = Ui.stopDialog(this, "행 수 세기",
                new JLabel(t.name + " 행 수를 세는 중 ..."), stop::stop));
        late.setRepeats(false);
        late.start();
        Runnable end = () -> {
            late.stop();
            if (dlg[0] != null) dlg[0].dispose();
        };
        status(t.name + " 행 수 세는 중 ...");
        Ui.bg(() -> meta(ci).count(t, stop), n -> {
            end.run();
            status(String.format("%s: %,d행", t.name, n));
        }, err -> {
            end.run();
            if (stop.stopped()) status(t.name + " 행 수 세기를 중지했습니다.");
            else Ui.error(this, "행 수 조회 실패", err);
        });
    }

    void status(String msg) {
        if (SwingUtilities.isEventDispatchThread()) status.setText(msg);
        else SwingUtilities.invokeLater(() -> status.setText(msg));
    }

    void revealTable(ConnectionInfo ci, TableInfo t) {
        tree.reveal(ci, t.schema, t.name);
    }

    // ------------------------------------------------------------------ 설정 / 종료

    void toggleTheme() {
        Settings.dark = !Settings.dark;
        Settings.save();
        applySettings(true);
    }

    private void updateThemeButton() {
        themeButton.setIcon(Settings.dark ? Icons.SUN : Icons.MOON);
        String k = Keymap.display(Keymap.THEME);
        themeButton.setToolTipText((Settings.dark ? "라이트 테마로" : "다크 테마로") + (k.isEmpty() ? "" : " (" + k + ")"));
    }

    private String welcomeHtml() {
        return "<html><div style='text-align:center'>"
                + "<span style='font-size:18px'><b>DbDesk</b></span><br><br>"
                + "왼쪽에서 접속을 더블클릭하면 SQL 콘솔이 열립니다.<br>"
                + "접속이 없으면 도구 모음의 <b>새 접속</b>을 누르세요.<br><br>"
                + "<span style='color:" + Ui.hex(Ui.gray()) + "'>"
                + k(Keymap.RUN) + " 현재 문장 실행 &nbsp; " + k(Keymap.RUN_SCRIPT) + " 전체 실행 &nbsp; " + k(Keymap.FORMAT) + " SQL 정렬<br>"
                + k(Keymap.TABLE_SEARCH) + " 테이블 찾기 &nbsp; " + k(Keymap.HISTORY) + " 실행 기록 &nbsp; "
                + k(Keymap.COMPLETE) + " 자동완성 &nbsp; Alt+드래그 열 편집<br>"
                + "단축키 목록과 변경: 도움말 메뉴 또는 설정(" + k(Keymap.SETTINGS) + ")</span></div></html>";
    }

    private static String k(String id) {
        String s = Keymap.display(id);
        return s.isEmpty() ? "(없음)" : s;
    }

    void applySettings(boolean themeChanged) {
        if (themeChanged) Themes.switchTo(Settings.dark);
        updateThemeButton();
        welcome.setText(welcomeHtml());
        status.setBorder(statusBorder());
        for (ConsolePanel c : consoleList()) c.applySettings();
        tree.tree.repaint();
    }

    private static javax.swing.border.Border statusBorder() {
        java.awt.Color line = javax.swing.UIManager.getColor("Component.borderColor");
        return BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, line == null ? java.awt.Color.GRAY : line),
                BorderFactory.createEmptyBorder(4, 10, 4, 10));
    }

    private void shortcuts() {
        StringBuilder sb = new StringBuilder();
        String group = null;
        for (Keymap.Def d : Keymap.defs()) {
            if (!d.group.equals(group)) {
                group = d.group;
                sb.append(sb.length() == 0 ? "" : "\n").append("[").append(group).append("]\n");
            }
            String key = Keymap.display(d.id);
            sb.append(String.format("  %-20s %s%n", key.isEmpty() ? "(없음)" : key, d.label));
        }
        sb.append("\n[마우스]\n");
        sb.append("  Alt+드래그            열(사각형) 선택  (가운데 버튼 드래그도 같음)\n");
        sb.append("  열 선택 중 입력        선택한 모든 줄에 같이 입력 / 삭제 / 붙여넣기\n");
        sb.append("  콘솔 탭을 좌우로 드래그  탭 순서 바꾸기 (Esc 취소)\n");
        sb.append("\n[결과 그리드]\n");
        sb.append("  Ctrl+C 복사, Ctrl+Shift+C 헤더 포함 복사, Ctrl+F 결과 거르기, Enter/더블클릭 값 보기\n");
        sb.append("\n문장 구분: 세미콜론(;), 빈 줄(설정에서 끌 수 있음), '/' 만 있는 줄.\n");
        sb.append("단축키는 도움말 > 단축키 바꾸기 (또는 설정 > 단축키 탭) 에서 바꿀 수 있습니다.");
        Ui.showText(this, "단축키", sb.toString(), JOptionPane.INFORMATION_MESSAGE);
    }
    private void driverInfo() {
        StringBuilder sb = new StringBuilder("드라이버 폴더:\n");
        for (Path p : AppPaths.driverDirs()) sb.append("  ").append(p).append('\n');
        sb.append("\n읽은 jar:\n");
        for (Path p : DriverRegistry.jars()) sb.append("  ").append(p.getFileName()).append('\n');
        sb.append("\nOracle 에서 한글이 ??? 로 보이면 drivers 폴더에 orai18n.jar 를 넣고 다시 시작하세요.");
        sb.append("\n\n데이터 폴더: ").append(AppPaths.dataDir());
        sb.append("\nJava: ").append(System.getProperty("java.version")).append(" (").append(System.getProperty("java.home")).append(')');
        Ui.showText(this, "드라이버 정보", sb.toString(), JOptionPane.INFORMATION_MESSAGE);
    }

    private static void open(Path p) {
        try {
            Desktop.getDesktop().open(p.toFile());
        } catch (Exception ignored) {
            // 무시
        }
    }

    private void restoreBounds() {
        String[] b = Settings.windowBounds.split(",");
        if (b.length == 5) {
            try {
                setBounds(new Rectangle(Integer.parseInt(b[0]), Integer.parseInt(b[1]), Integer.parseInt(b[2]), Integer.parseInt(b[3])));
                if (b[4].equals("1")) setExtendedState(MAXIMIZED_BOTH);
                return;
            } catch (NumberFormatException ignored) {
                // 기본 크기
            }
        }
        setSize(1400, 860);
        setLocationRelativeTo(null);
    }

    void exit() {
        for (ConsolePanel c : consoleList()) {
            consoles.setSelectedComponent(c);
            if (!c.canClose()) return;
        }
        boolean max = (getExtendedState() & MAXIMIZED_BOTH) == MAXIMIZED_BOTH;
        Rectangle r = max ? new Rectangle(getX(), getY(), 1400, 860) : getBounds();
        Settings.windowBounds = r.x + "," + r.y + "," + r.width + "," + r.height + "," + (max ? "1" : "0");
        Settings.treeWidth = split.getDividerLocation();
        Settings.filesSplit = leftSplit.getDividerLocation();
        Settings.save();
        for (ConsolePanel c : consoleList()) c.close();
        for (MetaService m : metas.values()) Ui.BG.submit(m::close);
        dispose();
        // 커넥션 닫기를 잠깐 기다린 뒤 종료
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException ignored) {
                // 종료
            }
            System.exit(0);
        });
        t.setDaemon(false);
        t.start();
    }
}
