package com.dbdesk.ui;

import com.dbdesk.core.AppPaths;
import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.ConnectionStore;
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
    private final JTabbedPane consoles = new JTabbedPane();
    private final JPanel center = new JPanel(new CardLayout());
    private final JLabel status = new JLabel(" ");
    private final JSplitPane split;
    private final JSplitPane leftSplit;
    private final FilesPanel files;
    private final JLabel welcome = new JLabel();
    private final javax.swing.JButton themeButton = new javax.swing.JButton();

    public MainFrame() {
        super("DbDesk");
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
            ConsolePanel c = activeConsole();
            if (c != null) {
                tree.select(c.info);
                c.focusEditor();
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
        tb.add(Ui.button("콘솔", Icons.CONSOLE, "선택한 접속의 SQL 콘솔 열기", () -> {
            ConnectionInfo ci = tree.selectedConnection();
            if (ci == null) status("왼쪽에서 접속을 먼저 선택하세요."); else openConsole(ci);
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

    /** 이 접속의 콘솔이 있으면 그것을, 없으면 새로 연다. */
    List<ConnectionInfo> connections() {
        return conns;
    }

    /** SQL 파일을 콘솔로 연다 (이미 열려 있으면 그 탭으로). ci 가 null 이면 지금 쓰는 접속. */
    void openFile(Path p, ConnectionInfo ci) {
        Path abs = p.toAbsolutePath().normalize();
        for (ConsolePanel c : consoleList()) {
            if (c.fileConsole && c.file().equals(abs)) {
                consoles.setSelectedComponent(c);
                if (ci != null && !ci.id.equals(c.info.id)) c.switchConnection(ci);
                return;
            }
        }
        ConnectionInfo use = ci != null ? ci : currentConnection();
        if (use == null) {
            JOptionPane.showMessageDialog(this, "SQL 파일을 실행할 접속이 없습니다. 먼저 접속을 추가하세요.");
            return;
        }
        ConsolePanel cp = new ConsolePanel(this, use, meta(use), 0, abs);
        consoles.addTab("", null, cp);
        updateConsoleTab(cp);
        consoles.setSelectedComponent(cp);
        updateCenter();
        cp.focusEditor();
    }

    /** 콘솔 탭의 제목/아이콘/설명을 지금 상태로. */
    void updateConsoleTab(ConsolePanel cp) {
        int i = consoles.indexOfComponent(cp);
        if (i < 0) return;
        ConnectionInfo ci = cp.info;
        String title = cp.fileConsole ? (cp.isDirty() ? "*" : "") + cp.file().getFileName()
                : ci.name + (cp.number > 1 ? " (" + cp.number + ")" : "");
        consoles.setTitleAt(i, title);
        consoles.setIconAt(i, cp.fileConsole ? Icons.FILE_SQL : Icons.dot(ci.production ? Ui.danger() : Icons.dbColor(ci.type)));
        consoles.setToolTipTextAt(i, cp.fileConsole ? cp.file() + "  →  " + ci.name : ci.jdbcUrl());
    }

    ConsolePanel openConsole(ConnectionInfo ci) {
        ConsolePanel a = activeConsole();
        if (a != null && !a.fileConsole && a.info.id.equals(ci.id)) return a;
        for (ConsolePanel c : consoleList()) {
            if (!c.fileConsole && c.info.id.equals(ci.id)) {
                consoles.setSelectedComponent(c);
                return c;
            }
        }
        return newConsole(ci);
    }

    ConsolePanel newConsole(ConnectionInfo ci) {
        Set<Integer> used = new HashSet<>();
        for (ConsolePanel c : consoleList()) if (!c.fileConsole && c.info.id.equals(ci.id)) used.add(c.number);
        int n = 1;
        while (used.contains(n)) n++;
        ConsolePanel cp = new ConsolePanel(this, ci, meta(ci), n);
        consoles.addTab("", null, cp);
        updateConsoleTab(cp);
        consoles.setSelectedComponent(cp);
        updateCenter();
        cp.focusEditor();
        return cp;
    }

    private void closeConsole(int i) {
        Component c = consoles.getComponentAt(i);
        if (c instanceof ConsolePanel) {
            ConsolePanel cp = (ConsolePanel) c;
            if (!cp.canClose()) return;
            cp.close();
            consoles.remove(i);
            tree.repaintConn(cp.info);
        }
        updateCenter();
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
            TextViewDialog.show(this, "DDL - " + t.name, ddl, true, text -> insertIntoConsole(ci, text));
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
