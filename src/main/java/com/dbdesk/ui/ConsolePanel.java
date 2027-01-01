package com.dbdesk.ui;

import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.CommentResolver;
import com.dbdesk.core.Conns;
import com.dbdesk.core.Consoles;
import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.DbType;
import com.dbdesk.core.DriverRegistry;
import com.dbdesk.core.FileLinks;
import com.dbdesk.core.History;
import com.dbdesk.core.MetaService;
import com.dbdesk.core.NameLookup;
import com.dbdesk.core.ResultData;
import com.dbdesk.core.RowLimit;
import com.dbdesk.core.Settings;
import com.dbdesk.core.SqlSplitter;
import com.dbdesk.core.SqlTables;
import com.dbdesk.core.Stopper;
import com.dbdesk.core.TableInfo;
import org.fife.ui.autocomplete.AutoCompletion;
import com.dbdesk.core.SqlFormatter;
import com.dbdesk.core.SqlChecker;
import com.dbdesk.core.SqlComments;
import com.dbdesk.core.SqlErrors;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.fife.ui.rtextarea.SearchContext;
import org.fife.ui.rtextarea.SearchEngine;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SQL 콘솔: 에디터 + 결과 탭. 콘솔마다 자기 커넥션 하나를 가지며, 모든 DB 작업은 콘솔 전용 스레드 하나에서 순서대로 돈다.
 */
public class ConsolePanel extends JPanel {
    final MainFrame frame;
    /** 지금 쓰는 접속 (파일 콘솔에서는 도구 모음에서 바꿀 수 있다). */
    volatile ConnectionInfo info;
    volatile MetaService meta;
    /** 접속 안에서의 콘솔 번호. 접속을 바꾸면 새 접속의 빈 번호로 바뀐다. */
    int number;
    private Path file;
    /** 사용자가 연 SQL 파일이면 true (아니면 접속별 임시 콘솔). */
    final boolean fileConsole;
    private java.nio.charset.Charset charset = StandardCharsets.UTF_8;
    private boolean bom;
    private boolean lineSepCRLF;
    private JLabel connDot;
    private final JComboBox<ConnectionInfo> connBox = new JComboBox<>();
    private boolean connBoxUpdating;
    /** 이 접속의 콘솔 목록 (고르면 그 콘솔 탭으로 간다). */
    private final JComboBox<MainFrame.ConsoleRef> consoleBox = new JComboBox<MainFrame.ConsoleRef>() {
        private boolean layout;

        @Override
        public void doLayout() {
            layout = true;
            super.doLayout();
            layout = false;
        }

        /** 펼친 목록의 폭은 이 값으로 정해진다. 첫 줄 미리보기가 잘리지 않게 콤보보다 넓게 한다. */
        @Override
        public java.awt.Dimension getSize() {
            java.awt.Dimension d = super.getSize();
            return layout ? d : new java.awt.Dimension(Math.max(460, d.width), d.height);
        }
    };
    private boolean consoleBoxUpdating;
    private JButton deleteBtn;
    private final JLabel prodLabel = new JLabel(" 운영 DB ");

    final SqlEditor editor = new SqlEditor(20, 80);
    private SqlMarks marks;
    private SqlColors colors;
    private FieldHints hints;
    /** 검사할 때 쓸 이름 찾기. 접속을 바꾸면 새로 만든다. */
    private NameLookup names;
    /** 스키마를 바꾸는 문장을 직접 실행해, 지금 어느 스키마인지 확신할 수 없는지. */
    private volatile boolean schemaUnsure;
    /** 사용자가 스키마 목록에서 고른 스키마 (SQL 파일이면 다음에 열 때도 쓴다). 고르지 않았으면 null. */
    private volatile String chosenSchema;
    private final JTabbedPane bottom = new JTabbedPane();
    private final JTextPane log = new JTextPane();
    /** DB 작업 스레드. 강제 중단하면 막힌 스레드를 버리고 새로 만든다. */
    private volatile ExecutorService exec;

    private volatile Connection conn;
    /** 지금 도는 작업 (없으면 null). 화면 스레드에서만 바꾼다. */
    private volatile Run run;
    private volatile boolean busy;
    private volatile long lastUse;
    /** 행이 남아 커서를 열어 둔 결과들. */
    private final Set<ResultData> openCursors = ConcurrentHashMap.newKeySet();
    private final Timer runTimer = new Timer(500, e -> showRunState());
    private volatile String schema;
    /** 스키마나 세션 설정이 바뀔 때마다 올라가는 번호. */
    private volatile int session;
    /** 지금 연결에서 USE, SET 등을 실행했는지 (다시 접속하면 사라지는 설정이 있는지). */
    private volatile boolean sessionTouched;
    private boolean autoCommit;
    private volatile boolean txPending;
    private boolean dirty;
    private boolean schemaBoxUpdating;

    private final JButton runBtn;
    private final JButton scriptBtn;
    private final JButton cancelBtn;
    private final JButton commitBtn;
    private final JButton rollbackBtn;
    private final JCheckBox autoCommitBox = new JCheckBox("자동 커밋");
    private final JComboBox<String> schemaBox = new JComboBox<>();
    private final JLabel txLabel = new JLabel();
    private final JLabel stateLabel = new JLabel();
    private final JPanel findBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
    private final JTextField findField = new JTextField(22);
    private final JTextField replaceField = new JTextField(18);
    private final JLabel replaceLabel = new JLabel("바꿀 말");
    private final JButton replaceBtn = new JButton("바꾸기");
    private final JButton replaceAllBtn = new JButton("모두 바꾸기");
    private final javax.swing.JToggleButton columnBtn = new javax.swing.JToggleButton("열 편집");
    private final List<Object[]> popupItems = new ArrayList<>(); // {JMenuItem, 기능 ID}
    private final Runnable keymapListener = this::bindKeys;
    private AutoCompletion autoCompletion;
    private final List<ResultPanel> results = new ArrayList<>();
    private final Timer autosave;

    ConsolePanel(MainFrame frame, ConnectionInfo info, MetaService meta, int number) {
        this(frame, info, meta, number, null);
    }

    /** sqlFile 이 있으면 그 파일을 여는 파일 콘솔. */
    ConsolePanel(MainFrame frame, ConnectionInfo info, MetaService meta, int number, Path sqlFile) {
        super(new BorderLayout());
        this.frame = frame;
        this.info = info;
        this.meta = meta;
        this.number = number;
        this.autoCommit = info.autoCommit;
        this.exec = Executors.newSingleThreadExecutor(Ui.threads("console-" + info.name));
        this.fileConsole = sqlFile != null;
        this.file = sqlFile != null ? sqlFile.toAbsolutePath().normalize()
                : Consoles.file(info.id, number);
        if (fileConsole) {
            FileLinks.Link l = FileLinks.get(file);
            if (l != null && l.connId.equals(info.id) && !l.schema.isEmpty()) schema = chosenSchema = l.schema;
        }

        // ---- 에디터
        editor.setSyntaxEditingStyle(SyntaxConstants.SYNTAX_STYLE_SQL);
        editor.setCodeFoldingEnabled(false);
        editor.setAntiAliasingEnabled(true);
        editor.setTabSize(4);
        editor.setTabsEmulated(true);
        editor.setMarkOccurrences(true);
        editor.setBracketMatchingEnabled(true);
        editor.setAnimateBracketMatching(false);
        editor.setAutoIndentEnabled(true);
        editor.setHighlightCurrentLine(true);
        RTextScrollPane editorScroll = new RTextScrollPane(editor);
        editorScroll.setLineNumbersEnabled(true);
        Themes.styleEditor(editor);
        editorScroll.setBorder(BorderFactory.createEmptyBorder());
        loadFile();
        editor.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { markDirty(); }
            public void removeUpdate(DocumentEvent e) { markDirty(); }
            public void changedUpdate(DocumentEvent e) { }
        });
        colors = SqlColors.install(editor, () -> this.info.type);
        marks = new SqlMarks(editor, new SqlMarks.Source() {
            @Override
            public DbType type() {
                return ConsolePanel.this.info.type;
            }

            @Override
            public java.util.function.Function<Boolean, SqlChecker.Names> names() {
                if (ConsolePanel.this.info.needsPasswordPrompt()) return ask -> null;
                NameLookup l = names;
                String s = currentSchema();
                boolean unsure = schemaUnsure;
                return ask -> l.view(s, unsure, ask);
            }
        });
        names = lookup();
        hints = new FieldHints(editor, () -> this.info.type,
                () -> this.info.needsPasswordPrompt() ? null : names.hints(currentSchema(), schemaUnsure));

        SqlCompletionProvider provider = new SqlCompletionProvider(this);
        AutoCompletion ac = new AutoCompletion(provider);
        ac.setAutoActivationEnabled(true);
        ac.setAutoActivationDelay(300);
        ac.setShowDescWindow(false);
        ac.setAutoCompleteSingleChoices(false);
        ac.setParameterAssistanceEnabled(false);
        ac.install(editor);
        autoCompletion = ac;
        // 한글을 치던 중(조합 중)이면 그 글자를 먼저 확정한 뒤 찾는다
        javax.swing.Action open = editor.getActionMap().get("AutoComplete");
        editor.getActionMap().put("AutoComplete", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (editor.finishComposing()) SwingUtilities.invokeLater(() -> open.actionPerformed(e));
                else open.actionPerformed(e);
            }
        });

        // ---- 찾기 줄
        findField.putClientProperty("JTextField.placeholderText", "찾기 (↓·Enter 다음, ↑ 이전)");
        replaceField.putClientProperty("JTextField.placeholderText", "바꿀 말 (Enter 바꾸기)");
        findBar.add(new JLabel("찾기"));
        findBar.add(findField);
        JButton fnext = new JButton("다음");
        JButton fprev = new JButton("이전");
        JButton fclose = new JButton("닫기");
        fnext.addActionListener(e -> find(true));
        fprev.addActionListener(e -> find(false));
        fclose.addActionListener(e -> hideFind());
        replaceBtn.addActionListener(e -> replaceOne());
        replaceAllBtn.addActionListener(e -> replaceAll());
        replaceField.addActionListener(e -> replaceOne());
        Ui.key(replaceField, "ESCAPE", "findClose", this::hideFind);
        findBar.add(fnext);
        findBar.add(fprev);
        findBar.add(replaceLabel);
        findBar.add(replaceField);
        findBar.add(replaceBtn);
        findBar.add(replaceAllBtn);
        findBar.add(fclose);
        setReplaceVisible(false);
        findBar.setVisible(false);
        findField.addActionListener(e -> find(true));
        Ui.key(findField, "shift ENTER", "findPrev", () -> find(false));
        Ui.key(findField, "ESCAPE", "findClose", this::hideFind);
        // 찾기 칸에 커서를 둔 채 위/아래로 이전/다음 단어로 간다
        for (JTextField f : new JTextField[]{findField, replaceField}) {
            Ui.key(f, "DOWN", "findNextArrow", () -> find(true));
            Ui.key(f, "UP", "findPrevArrow", () -> find(false));
        }

        JPanel editorPanel = new JPanel(new BorderLayout());
        editorPanel.add(editorScroll, BorderLayout.CENTER);
        editorPanel.add(findBar, BorderLayout.SOUTH);

        // ---- 출력
        log.setEditable(false);
        log.setFont(Themes.editorFont().deriveFont((float) Math.max(11, Settings.editorFontSize - 1)));
        bottom.addTab("출력", new JScrollPane(log));
        bottom.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                tabPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                tabPopup(e);
            }
        });

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, editorPanel, bottom);
        split.setResizeWeight(0.45);
        split.setDividerLocation(0.45);
        split.setBorder(BorderFactory.createEmptyBorder());
        SwingUtilities.invokeLater(() -> split.setDividerLocation(0.45));

        // ---- 도구 모음
        runBtn = Ui.button("실행", Icons.RUN, "커서 위치 문장 또는 선택 영역 실행 (Ctrl+Enter)", this::runCurrent);
        scriptBtn = Ui.button("전체 실행", Icons.RUN_ALL, "스크립트 전체 또는 선택 영역을 차례로 실행 (Ctrl+Shift+Enter, Alt+X)", this::runScript);
        cancelBtn = Ui.button("취소", Icons.STOP, "실행 중인 쿼리 취소", this::cancel);
        commitBtn = Ui.button("커밋", Icons.COMMIT, "커밋", () -> endTx(true));
        rollbackBtn = Ui.button("롤백", Icons.ROLLBACK, "롤백", () -> endTx(false));
        autoCommitBox.setSelected(autoCommit);
        autoCommitBox.setFocusable(false);
        autoCommitBox.addActionListener(e -> toggleAutoCommit());
        schemaBox.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXX");
        schemaBox.setMaximumSize(schemaBox.getPreferredSize());
        schemaBox.setToolTipText("이 콘솔의 현재 스키마");
        schemaBox.setFocusable(false);
        schemaBox.addActionListener(e -> schemaSelected());

        JToolBar tb = new JToolBar();
        tb.setFloatable(false);
        tb.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        setupConnBox();
        tb.add(new JLabel(Icons.dot(Icons.dbColor(info.type))));
        tb.add(connBox);
        setupConsoleBox();
        tb.add(javax.swing.Box.createHorizontalStrut(4));
        tb.add(consoleBox);
        tb.add(Ui.button("", Icons.ADD, "이 접속의 새 콘솔 (Ctrl+T)", () -> frame.newConsole(this.info)));
        deleteBtn = Ui.button("", Icons.TRASH, "이 콘솔 삭제", () -> frame.deleteConsole(this.info, this.number));
        deleteBtn.setEnabled(!fileConsole);
        if (fileConsole) deleteBtn.setToolTipText("SQL 파일은 왼쪽 Files 목록에서 관리합니다");
        tb.add(deleteBtn);
        tb.addSeparator();
        tb.add(runBtn);
        tb.add(scriptBtn);
        tb.add(cancelBtn);
        tb.addSeparator();
        tb.add(autoCommitBox);
        tb.add(commitBtn);
        tb.add(rollbackBtn);
        tb.add(txLabel);
        tb.addSeparator();
        tb.add(new JLabel("스키마 "));
        tb.add(schemaBox);
        tb.addSeparator();
        tb.add(Ui.button("", Icons.HISTORY, "실행 기록", () -> HistoryDialog.show(frame, this)));
        tb.addSeparator();
        columnBtn.setFocusable(false);
        columnBtn.addActionListener(e -> {
            editor.setColumnMode(columnBtn.isSelected());
            editor.requestFocusInWindow();
        });
        editor.setModeListener(() -> columnBtn.setSelected(editor.isColumnMode()));
        tb.add(columnBtn);
        tb.add(javax.swing.Box.createHorizontalGlue());
        prodLabel.setOpaque(true);
        prodLabel.setBackground(Ui.danger());
        prodLabel.setForeground(Color.WHITE);
        tb.add(prodLabel);
        tb.add(javax.swing.Box.createHorizontalStrut(8));
        tb.add(stateLabel);
        connDot = (JLabel) tb.getComponent(0);

        add(tb, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        updateConnVisuals();

        // ---- 단축키 (설정에서 바꿀 수 있음)
        buildPopup();
        bindKeys();
        Keymap.addListener(keymapListener);
        autosave = new Timer(20_000, e -> {
            if (dirty) saveFile();
        });
        autosave.start();

        updateButtons();
        setState("연결 안 됨");
        log((fileConsole ? "파일 열림: " + file + "  [" + charset.name() + "]\n           접속: " : "콘솔 준비: ")
                + info.name + "  (" + info.jdbcUrl() + ")", null);
        log(Keymap.display(Keymap.RUN) + " 현재 문장 실행 · " + Keymap.display(Keymap.RUN_SCRIPT) + " 전체 실행 · "
                + Keymap.display(Keymap.COMPLETE) + " 자동완성 · Alt+드래그 열 편집 · 단축키 변경: 설정", Ui.gray());
        loadSchemas();
    }

    private NameLookup lookup() {
        return new NameLookup(meta, Ui.BG, () -> SwingUtilities.invokeLater(() -> {
            marks.loaded();
            hints.refresh();
        }), () -> !loading.isEmpty());
    }

    /** 단축키를 (다시) 건다. 설정에서 단축키를 바꾸면 다시 불린다. */
    private void bindKeys() {
        Map<String, Runnable> ed = new LinkedHashMap<>();
        Runnable complete = () -> {
            javax.swing.Action a = editor.getActionMap().get("AutoComplete");
            if (a != null) a.actionPerformed(new java.awt.event.ActionEvent(editor, 0, null));
        };
        ed.put(Keymap.COMPLETE, complete);
        ed.put(Keymap.COMPLETE2, complete);
        ed.put(Keymap.FORMAT, this::formatSql);
        ed.put(Keymap.COMMENT, () -> editor.toggleComment(SqlComments.lineMarker(info.type)));
        ed.put(Keymap.UPPER, () -> changeCase(true));
        ed.put(Keymap.LOWER, () -> changeCase(false));
        ed.put(Keymap.DUP_LINE, editor::duplicateLines);
        ed.put(Keymap.DEL_LINE, editor::deleteLines);
        ed.put(Keymap.MOVE_UP, () -> editor.moveLines(-1));
        ed.put(Keymap.MOVE_DOWN, () -> editor.moveLines(1));
        ed.put(Keymap.SELECT_STMT, this::selectStatement);
        ed.put(Keymap.INFO, this::showObjectInfo);
        ed.put(Keymap.COL_MODE, editor::toggleColumnMode);
        ed.put(Keymap.COL_UP, () -> editor.extendBlock(-1, 0));
        ed.put(Keymap.COL_DOWN, () -> editor.extendBlock(1, 0));
        ed.put(Keymap.COL_LEFT, () -> editor.extendBlock(0, -1));
        ed.put(Keymap.COL_RIGHT, () -> editor.extendBlock(0, 1));
        ed.put(Keymap.FIND, () -> showFind(false));
        ed.put(Keymap.REPLACE, () -> showFind(true));
        ed.put(Keymap.FIND_NEXT, () -> find(true));
        ed.put(Keymap.FIND_PREV, () -> find(false));
        ed.put(Keymap.GOTO_LINE, this::gotoLine);
        // 전체 창 단축키도 에디터에 걸어, 에디터 기본 키(예: Ctrl+H)보다 먼저 처리되게 한다
        for (Keymap.Def d : Keymap.defs()) {
            if (d.scope == Keymap.Scope.GLOBAL) ed.put(d.id, () -> frame.runGlobal(d.id));
        }

        // 콘솔 어디서나 (결과 그리드에 포커스가 있어도)
        Map<String, Runnable> panel = new LinkedHashMap<>();
        panel.put(Keymap.RUN, this::runCurrent);
        panel.put(Keymap.RUN_SCRIPT, this::runScript);
        panel.put(Keymap.EXPLAIN, this::explain);
        panel.put(Keymap.CANCEL, () -> {
            if (busy) cancel();
            else if (findBar.isVisible()) hideFind();
        });
        panel.put(Keymap.COMMIT, () -> {
            if (!autoCommit) endTx(true);
        });
        panel.put(Keymap.ROLLBACK, () -> {
            if (!autoCommit) endTx(false);
        });
        panel.put(Keymap.SAVE, () -> {
            saveFile();
            frame.status("콘솔 저장됨: " + file);
        });
        Keymap.bind(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, panel);
        // 에디터 기본 키(RSyntaxTextArea)보다 앞서도록 에디터에도 직접 건다
        ed.putAll(panel);
        Keymap.bind(editor, WHEN_FOCUSED, ed);

        KeyStroke trigger = Keymap.get(Keymap.COMPLETE);
        if (autoCompletion != null && trigger != null) autoCompletion.setTriggerKey(trigger);

        runBtn.setToolTipText(tip("커서 위치 문장 또는 선택 영역 실행", Keymap.RUN));
        scriptBtn.setToolTipText(tip("스크립트 전체 또는 선택 영역을 차례로 실행", Keymap.RUN_SCRIPT));
        updateButtons();
        commitBtn.setToolTipText(tip("커밋", Keymap.COMMIT));
        rollbackBtn.setToolTipText(tip("롤백", Keymap.ROLLBACK));
        columnBtn.setToolTipText(tip("열(블록) 편집 모드: 끌어서 사각형 선택, 여러 줄에 한 번에 입력. Alt+드래그는 언제나 열 선택", Keymap.COL_MODE));
        for (Object[] pi : popupItems) ((JMenuItem) pi[0]).setAccelerator(Keymap.get((String) pi[1]));
    }

    private static String tip(String text, String id) {
        String k = Keymap.display(id);
        return k.isEmpty() ? text : text + " (" + k + ")";
    }

    /** 에디터 오른쪽 클릭 메뉴 앞에 실행/편집 항목을 붙인다. */
    private void buildPopup() {
        JPopupMenu pm = editor.getPopupMenu();
        if (pm == null) return;
        javax.swing.JMenu consoleMenu = new javax.swing.JMenu("콘솔");
        pm.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                frame.fillConsoleMenu(consoleMenu, info, ConsolePanel.this);
            }
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        Object[][] items = {
                {"실행", Keymap.RUN, (Runnable) this::runCurrent},
                {"전체 실행", Keymap.RUN_SCRIPT, (Runnable) this::runScript},
                {"실행 계획", Keymap.EXPLAIN, (Runnable) this::explain},
                {null, null, null},
                {"SQL 정렬", Keymap.FORMAT, (Runnable) this::formatSql},
                {"테이블/컬럼 정보", Keymap.INFO, (Runnable) this::showObjectInfo},
                {"현재 문장 선택", Keymap.SELECT_STMT, (Runnable) this::selectStatement},
                {"줄 복제", Keymap.DUP_LINE, (Runnable) editor::duplicateLines},
                {"줄 삭제", Keymap.DEL_LINE, (Runnable) editor::deleteLines},
                {"열 편집 모드", Keymap.COL_MODE, (Runnable) editor::toggleColumnMode},
                {null, null, null},
        };
        pm.insert(consoleMenu, 0);
        pm.insert(new javax.swing.JPopupMenu.Separator(), 1);
        int pos = 2;
        for (Object[] it : items) {
            if (it[0] == null) {
                pm.insert(new javax.swing.JPopupMenu.Separator(), pos++);
                continue;
            }
            JMenuItem mi = new JMenuItem((String) it[0]);
            Runnable r = (Runnable) it[2];
            mi.addActionListener(e -> r.run());
            pm.insert(mi, pos++);
            popupItems.add(new Object[]{mi, it[1]});
        }
    }

    // ------------------------------------------------------------------ 편집 기능

    /** 선택 영역(없으면 현재 문장)을 정렬한다. */
    private void formatSql() {
        editor.exitBlock();
        int a;
        int b;
        String sel = editor.getSelectedText();
        if (sel != null && !sel.isBlank()) {
            a = editor.getSelectionStart();
            b = editor.getSelectionEnd();
        } else {
            String text = editor.getText();
            SqlSplitter.Stmt s = SqlSplitter.at(SqlSplitter.split(text, info.type, Settings.blankLineDelimiter), text, editor.getCaretPosition());
            if (s == null || s.start < 0) {
                frame.status("정렬할 SQL 이 없습니다.");
                return;
            }
            a = s.start;
            b = s.end;
        }
        String src = editor.getText().substring(a, b);
        String out = SqlFormatter.format(src, info.type);
        // 앞뒤 공백/세미콜론은 원래대로
        String lead = src.substring(0, src.length() - src.replaceAll("^\\s+", "").length());
        String trail = src.substring(src.replaceAll("\\s+$", "").length());
        out = lead + out + trail;
        if (out.equals(src)) return;
        editor.beginAtomicEdit();
        try {
            editor.replaceRange(out, a, b);
        } finally {
            editor.endAtomicEdit();
        }
        editor.select(a + lead.length(), a + out.length() - trail.length());
    }

    private void selectStatement() {
        editor.exitBlock();
        String text = editor.getText();
        SqlSplitter.Stmt s = SqlSplitter.at(SqlSplitter.split(text, info.type, Settings.blankLineDelimiter), text, editor.getCaretPosition());
        if (s != null && s.start >= 0) editor.select(s.start, s.end);
    }

    private void gotoLine() {
        int n = editor.getLineCount();
        String v = JOptionPane.showInputDialog(this, "줄 번호 (1 - " + n + ")", "줄로 이동", JOptionPane.PLAIN_MESSAGE);
        if (v == null) return;
        try {
            int line = Math.max(1, Math.min(n, Integer.parseInt(v.trim()))) - 1;
            editor.setCaretPosition(editor.getLineStartOffset(line));
            editor.requestFocusInWindow();
        } catch (NumberFormatException | BadLocationException ignored) {
            // 무시
        }
    }

    /** 현재 문장(또는 선택 영역)의 실행 계획. */
    void explain() {
        String text = editor.getText();
        String sel = editor.getSelectedText();
        String sql;
        if (sel != null && !sel.isBlank()) {
            List<SqlSplitter.Stmt> l = SqlSplitter.split(sel, info.type, Settings.blankLineDelimiter);
            sql = l.isEmpty() ? "" : l.get(0).sql;
        } else {
            SqlSplitter.Stmt s = SqlSplitter.at(SqlSplitter.split(text, info.type, Settings.blankLineDelimiter), text, editor.getCaretPosition());
            sql = s == null ? "" : s.sql;
        }
        if (sql.isBlank()) {
            frame.status("실행 계획을 볼 SQL 이 없습니다.");
            return;
        }
        // 앞 주석(설명)은 EXPLAIN 앞에 붙지 않게 뗀다
        sql = SqlComments.stripLeading(SqlComments.executable(sql, info.type), info.type);
        String w = SqlTables.firstWord(sql);
        if (w.equals("EXPLAIN")) {
            runSql(sql, "실행 계획");
            return;
        }
        List<SqlSplitter.Stmt> stmts = new ArrayList<>();
        if (info.type == DbType.ORACLE) {
            stmts.add(new SqlSplitter.Stmt(-1, -1, "EXPLAIN PLAN FOR " + sql));
            stmts.add(new SqlSplitter.Stmt(-1, -1, "SELECT PLAN_TABLE_OUTPUT AS \"실행 계획\" FROM TABLE(DBMS_XPLAN.DISPLAY())"));
        } else {
            stmts.add(new SqlSplitter.Stmt(-1, -1, "EXPLAIN " + sql));
        }
        execute(stmts, "실행 계획");
    }

    // ------------------------------------------------------------------ 파일

    private void loadFile() {
        try {
            if (Files.exists(file)) {
                byte[] b = Files.readAllBytes(file);
                String txt = decode(b);
                lineSepCRLF = txt.contains("\r\n");
                editor.setText(txt.replace("\r\n", "\n"));
                editor.setCaretPosition(0);
            }
        } catch (IOException e) {
            if (fileConsole) log("파일을 읽지 못했습니다: " + e.getMessage(), Ui.danger());
        }
        editor.discardAllEdits();
        dirty = false;
    }

    /** UTF-8(BOM 포함)로 읽고, UTF-8 이 아니면 MS949(EUC-KR) 로 읽는다. 저장할 때 같은 방식으로 쓴다. */
    private String decode(byte[] b) {
        int off = 0;
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) {
            bom = true;
            off = 3;
        }
        try {
            String s = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(b, off, b.length - off)).toString();
            charset = StandardCharsets.UTF_8;
            return s;
        } catch (java.nio.charset.CharacterCodingException e) {
            java.nio.charset.Charset ms949;
            try {
                ms949 = java.nio.charset.Charset.forName("MS949");
            } catch (Exception ex) {
                ms949 = java.nio.charset.Charset.forName("EUC-KR");
            }
            charset = ms949;
            bom = false;
            return new String(b, ms949);
        }
    }

    void saveFile() {
        if (!dirty) return; // 바뀐 게 없으면 파일을 건드리지 않는다 (빈 콘솔은 파일을 만들지 않음)
        try {
            Files.createDirectories(file.getParent());
            String text = editor.getText();
            if (fileConsole && lineSepCRLF) text = text.replace("\r\n", "\n").replace("\n", "\r\n");
            byte[] body = text.getBytes(charset);
            if (bom) {
                byte[] all = new byte[body.length + 3];
                all[0] = (byte) 0xEF;
                all[1] = (byte) 0xBB;
                all[2] = (byte) 0xBF;
                System.arraycopy(body, 0, all, 3, body.length);
                body = all;
            }
            Files.write(file, body);
            dirty = false;
            if (fileConsole) frame.updateConsoleTab(this);
        } catch (IOException e) {
            frame.status("저장 실패: " + e.getMessage());
        }
    }

    Path file() {
        return file;
    }

    private void markDirty() {
        if (dirty) return;
        dirty = true;
        if (fileConsole) frame.updateConsoleTab(this);
    }

    // ------------------------------------------------------------------ 접속 고르기

    private void setupConnBox() {
        connBox.setFocusable(false);
        connBox.setToolTipText("이 콘솔에서 실행할 접속 (바꾸면 새 접속으로 실행합니다)");
        connBox.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(javax.swing.JList<?> l, Object v, int i, boolean sel, boolean focus) {
                super.getListCellRendererComponent(l, v, i, sel, focus);
                if (v instanceof ConnectionInfo) {
                    ConnectionInfo c = (ConnectionInfo) v;
                    setText((c.folder.isEmpty() ? "" : c.folder + " / ") + c.name);
                    setIcon(Icons.dot(c.production ? Ui.danger() : Icons.dbColor(c.type)));
                }
                return this;
            }
        });
        refillConnBox();
        connBox.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                refillConnBox();
            }
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        connBox.addActionListener(e -> {
            if (connBoxUpdating) return;
            Object sel = connBox.getSelectedItem();
            if (sel instanceof ConnectionInfo && !((ConnectionInfo) sel).id.equals(info.id)) switchConnection((ConnectionInfo) sel);
        });
    }

    private void setupConsoleBox() {
        consoleBox.setFocusable(false);
        consoleBox.setToolTipText("이 접속의 콘솔 목록 (고르면 그 콘솔로 이동)");
        consoleBox.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(javax.swing.JList<?> l, Object v, int i, boolean sel, boolean focus) {
                super.getListCellRendererComponent(l, v, i, sel, focus);
                if (v instanceof MainFrame.ConsoleRef) {
                    MainFrame.ConsoleRef r = (MainFrame.ConsoleRef) v;
                    setIcon(r.open != null && r.open.fileConsole ? Icons.FILE_SQL : Icons.CONSOLE);
                    // 펼친 목록에서는 어떤 콘솔인지 알 수 있게 첫 줄도 보여 준다
                    if (i < 0) setText(r.label);
                    else setText("<html><nobr><b>" + Ui.html(r.label) + "</b>&nbsp; <span style='color:"
                            + Ui.hex(sel ? getForeground() : Ui.gray()) + "'>" + Ui.html(r.preview())
                            + (r.open == null ? " (닫힘)" : "") + "</span></nobr></html>");
                }
                return this;
            }
        });
        consoleBox.addActionListener(e -> {
            Object sel = consoleBox.getSelectedItem();
            if (consoleBoxUpdating || !(sel instanceof MainFrame.ConsoleRef)) return;
            MainFrame.ConsoleRef r = (MainFrame.ConsoleRef) sel;
            if (r.open != this) frame.openConsole(r.ci, r.number);
        });
    }

    /** 콘솔 목록을 지금 상태로. 이 탭이 앞으로 나올 때와 콘솔을 열고, 닫고, 지울 때 부른다. */
    void refreshConsoleBox() {
        consoleBoxUpdating = true;
        try {
            consoleBox.removeAllItems();
            MainFrame.ConsoleRef mine = null;
            if (fileConsole) {
                mine = new MainFrame.ConsoleRef(info, 0, file.getFileName().toString(), this, "");
                consoleBox.addItem(mine);
            }
            for (MainFrame.ConsoleRef r : frame.consolesOf(info)) {
                consoleBox.addItem(r);
                if (r.open == this) mine = r;
            }
            consoleBox.setSelectedItem(mine);
            consoleBox.setMaximumRowCount(20);
            java.awt.Dimension d = connBox.getPreferredSize();
            consoleBox.setPreferredSize(new java.awt.Dimension(170, d.height));
            consoleBox.setMaximumSize(new java.awt.Dimension(170, d.height));
        } finally {
            consoleBoxUpdating = false;
        }
    }

    /** 내용의 첫 줄. */
    String preview() {
        try {
            return Consoles.preview(editor.getText(0, Math.min(4000, editor.getDocument().getLength())));
        } catch (BadLocationException e) {
            return "";
        }
    }

    /** 접속을 바꾼 콘솔은 저장 파일도 새 접속의 콘솔로 옮긴다. 그대로 두면 원래 접속의 콘솔을 열 때 두 탭이 한 파일을 덮어쓴다. */
    private void moveConsoleTo(ConnectionInfo from, ConnectionInfo to) {
        if (fileConsole || from.id.equals(to.id)) return;
        saveFile();
        int n = Consoles.freeNumber(to.id, frame.openNumbers(to, this));
        try {
            Consoles.move(from.id, number, to.id, n);
        } catch (IOException e) {
            dirty = true; // 옮기지 못했으면 다음 저장 때 새 파일로 쓴다
            log("콘솔 파일을 옮기지 못했습니다: " + e.getMessage(), Ui.warn());
        }
        number = n;
        file = Consoles.file(to.id, n);
    }

    private void refillConnBox() {
        connBoxUpdating = true;
        try {
            connBox.removeAllItems();
            ConnectionInfo selected = null;
            for (ConnectionInfo c : frame.connections()) {
                connBox.addItem(c);
                if (c.id.equals(info.id)) selected = c;
            }
            if (selected == null) {
                connBox.addItem(info);
                selected = info;
            }
            connBox.setSelectedItem(selected);
            java.awt.Dimension d = connBox.getPreferredSize();
            connBox.setMaximumSize(new java.awt.Dimension(Math.min(320, Math.max(140, d.width)), d.height));
        } finally {
            connBoxUpdating = false;
        }
    }

    private void updateConnVisuals() {
        prodLabel.setVisible(info.production);
        setBorder(info.production ? BorderFactory.createMatteBorder(2, 2, 2, 2, Ui.danger()) : null);
        if (connDot != null) connDot.setIcon(Icons.dot(info.production ? Ui.danger() : Icons.dbColor(info.type)));
    }

    /** 이 콘솔의 접속을 바꾼다. 진행 중인 트랜잭션은 먼저 마무리한다. */
    void switchConnection(ConnectionInfo ci) {
        if (busy) {
            frame.status("실행 중에는 접속을 바꿀 수 없습니다.");
            refillConnBox();
            return;
        }
        if (!canClose()) {
            refillConnBox();
            return;
        }
        ConnectionInfo old = info;
        for (ResultPanel rp : new ArrayList<>(results)) {
            results.remove(rp);
            bottom.remove(rp);
        }
        discardConnection();
        setState("연결 안 됨");
        moveConsoleTo(old, ci);
        info = ci;
        meta = frame.meta(ci);
        schema = null;
        chosenSchema = null;
        schemaUnsure = false;
        rememberFile();
        names = lookup();
        marks.forget();
        hints.refresh();
        colors.refresh();
        autoCommit = ci.autoCommit;
        autoCommitBox.setSelected(autoCommit);
        txPending = false;
        fillSchemaBox(new ArrayList<>(), null);
        refillConnBox();
        updateConnVisuals();
        updateButtons();
        log("접속 변경: " + old.name + " → " + ci.name + "  (" + ci.jdbcUrl() + ")", null);
        loadSchemas();
        frame.updateConsoleTab(this);
        refreshConsoleBox();
        frame.refreshTree(old);
        editor.requestFocusInWindow();
    }

    /** SQL 파일이면 지금 접속과 고른 스키마를 기억한다. 다음에 이 파일을 열 때 쓴다. */
    private void rememberFile() {
        if (fileConsole) FileLinks.put(file, info.id, chosenSchema);
    }

    boolean isDirty() {
        return dirty;
    }

    // ------------------------------------------------------------------ 스키마 / 자동완성 데이터

    String currentSchema() {
        String s = schema;
        if (s != null && !s.isEmpty()) return s;
        Object sel = schemaBox.getSelectedItem();
        return sel == null ? "" : sel.toString();
    }

    private void loadSchemas() {
        if (info.needsPasswordPrompt()) return; // 첫 실행 때 비밀번호를 받은 뒤 불러온다
        Ui.bg(() -> {
            String cur = meta.currentSchema();
            List<String> list = meta.schemas();
            String target = schema != null ? schema : (info.defaultSchema.isBlank() ? cur : info.defaultSchema);
            try {
                meta.tables(target); // 자동완성용 미리 읽기
            } catch (SQLException ignored) {
                // 무시
            }
            return new Object[]{list, target, cur};
        }, r -> {
            @SuppressWarnings("unchecked") List<String> list = (List<String>) r[0];
            String target = (String) r[1];
            if (target.equals(chosenSchema) && conn == null && list.stream().noneMatch(target::equalsIgnoreCase)) {
                log("지난번에 쓴 스키마 " + target + " 이(가) 없어 기본 스키마를 씁니다.", Ui.warn());
                schema = chosenSchema = null;
                target = info.defaultSchema.isBlank() ? (String) r[2] : info.defaultSchema;
            }
            fillSchemaBox(list, target);
            marks.refresh(); // 이제 테이블 이름을 확인할 수 있다
            hints.refresh();
        }, err -> log("스키마 목록을 읽지 못했습니다: " + Ui.message(err), Ui.danger()));
    }

    private void fillSchemaBox(List<String> list, String selected) {
        schemaBoxUpdating = true;
        schemaBox.removeAllItems();
        for (String s : list) schemaBox.addItem(s);
        if (selected != null && !list.contains(selected)) schemaBox.addItem(selected);
        schemaBox.setSelectedItem(selected);
        schemaBoxUpdating = false;
    }

    private void selectSchemaInBox(String s) {
        schemaBoxUpdating = true;
        if (s != null) {
            boolean found = false;
            for (int i = 0; i < schemaBox.getItemCount(); i++) if (s.equals(schemaBox.getItemAt(i))) found = true;
            if (!found) schemaBox.addItem(s);
            schemaBox.setSelectedItem(s);
        }
        schemaBoxUpdating = false;
    }

    private void schemaSelected() {
        if (schemaBoxUpdating) return;
        String s = (String) schemaBox.getSelectedItem();
        if (s == null || s.equals(schema)) return;
        if (busy) {
            selectSchemaInBox(schema);
            return;
        }
        exec.submit(() -> {
            try {
                releaseForMariaDb();
                Connection c = conn; // 끊어졌으면 다음 접속 때 이 스키마로 붙는다
                if (c != null && !c.isClosed()) info.type.applySchema(c, s);
                schema = s;
                chosenSchema = s;
                rememberFile();
                session++;
                schemaUnsure = false;
                SwingUtilities.invokeLater(() -> {
                    marks.forget();
                    hints.refresh();
                });
                log("스키마 변경: " + s, null);
            } catch (SQLException e) {
                log("스키마 변경 실패: " + Ui.message(e), Ui.danger());
                SwingUtilities.invokeLater(() -> selectSchemaInBox(schema));
            }
        });
        Ui.bg(() -> meta.tables(s), t -> { }, null);
    }

    private long completionDeadline;
    private int completionCaret;
    /** 아직 못 읽은 정보가 있어, 다 읽으면 목록을 다시 띄워야 하는지. */
    private volatile boolean completionWaiting;
    private final Set<String> loading = ConcurrentHashMap.newKeySet();

    /** 자동완성 한 번을 시작한다. 이번 목록을 만드는 동안 화면이 기다리는 시간은 모두 합해 0.25초까지. */
    void beginCompletion() {
        completionDeadline = System.currentTimeMillis() + 250;
        completionCaret = editor.getCaretPosition();
        completionWaiting = false;
    }

    /** 백그라운드로 읽는다. 제때 끝나면 그 값을, 아니면 none 을 주고 다 읽었을 때 목록을 다시 띄운다. */
    private <T> T quick(String key, Ui.Task<T> task, T none) {
        String k = info.id + "\u0000" + key;
        if (!loading.add(k)) { // 이미 읽는 중
            completionWaiting = true;
            return none;
        }
        Future<T> f = Ui.BG.submit(() -> {
            T v;
            try {
                v = task.run();
            } finally {
                loading.remove(k);
            }
            if (completionWaiting) SwingUtilities.invokeLater(this::completionReady);
            return v;
        });
        try {
            return f.get(Math.max(1, completionDeadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            completionWaiting = true;
            if (f.isDone()) SwingUtilities.invokeLater(this::completionReady);
            return none;
        } catch (Exception e) {
            return none;
        }
    }

    /** 늦게 읽힌 정보가 도착: 커서가 그대로면 자동완성 목록을 다시 띄운다. */
    private void completionReady() {
        if (!completionWaiting) return;
        completionWaiting = false;
        if (autoCompletion != null && editor.isFocusOwner() && editor.getCaretPosition() == completionCaret) autoCompletion.doCompletion();
    }

    /** 자동완성: 테이블 목록. */
    List<TableInfo> tablesFor(String s) {
        if (s == null || s.isEmpty()) return Collections.emptyList();
        MetaService m = meta;
        if (m.hasTables(s) || info.needsPasswordPrompt()) return m.cachedTables(s);
        return quick("t:" + s, () -> m.tables(s), Collections.emptyList());
    }

    List<TableInfo> tablesWait(String s) {
        return tablesFor(s);
    }

    /** 자동완성: 스키마 이름 목록 (처음 한 번만 DB 에서 읽고 이후는 캐시). */
    List<String> schemaNames() {
        MetaService m = meta;
        List<String> l = m.cachedSchemas();
        if (l != null) return l;
        if (info.needsPasswordPrompt()) return Collections.emptyList();
        return quick("s", m::schemas, Collections.emptyList());
    }

    /** 자동완성: 컬럼 목록. */
    List<ColumnInfo> columnsFor(String s, String table) {
        if (s == null || table == null || info.needsPasswordPrompt()) return Collections.emptyList();
        MetaService m = meta;
        List<ColumnInfo> c = m.cachedColumns(s, table);
        if (c != null) return c;
        return quick("c:" + s + "." + table, () -> m.columns(s, table), Collections.emptyList());
    }

    /** F2: 커서 위치의 테이블/컬럼 정보 창. */
    void showObjectInfo() {
        List<String> parts = ObjectInfoPopup.identAt(editor.getText(), editor.getCaretPosition());
        if (parts.isEmpty()) {
            frame.status("커서를 테이블이나 컬럼 이름 위에 두고 누르세요.");
            return;
        }
        if (!Ui.ensurePassword(frame, info)) return;
        MetaService m = meta;
        DbType db = info.type;
        String cur = currentSchema();
        List<SqlTables.TableRef> refs = SqlTables.extract(currentStatementText(), db);
        String name = String.join(".", parts);
        frame.status(name + " 정보 읽는 중 ...");
        Ui.bg(() -> ObjectInfoPopup.resolve(m, db, cur, refs, parts), found -> {
            if (found == null) {
                frame.status(name + " 에 해당하는 테이블/컬럼을 찾지 못했습니다. (스키마: " + cur + ")");
                return;
            }
            frame.status(" ");
            ObjectInfoPopup.show(this, editor, found);
        }, err -> frame.status("정보 조회 실패: " + Ui.message(err)));
    }

    /** 커서 위치 문장의 텍스트 (자동완성 문맥). */
    String currentStatementText() {
        String text = editor.getText();
        List<SqlSplitter.Stmt> l = SqlSplitter.split(text, info.type, Settings.blankLineDelimiter);
        SqlSplitter.Stmt s = SqlSplitter.at(l, text, editor.getCaretPosition());
        return s == null ? "" : s.sql;
    }

    // ------------------------------------------------------------------ 실행

    void runCurrent() {
        String text = editor.getText();
        String sel = editor.getSelectedText();
        List<SqlSplitter.Stmt> stmts;
        if (sel != null && !sel.isBlank()) {
            stmts = shift(SqlSplitter.split(sel, info.type, Settings.blankLineDelimiter), editor.getSelectionStart());
        } else {
            SqlSplitter.Stmt s = SqlSplitter.at(SqlSplitter.split(text, info.type, Settings.blankLineDelimiter), text, editor.getCaretPosition());
            stmts = s == null ? Collections.emptyList() : Collections.singletonList(s);
        }
        execute(stmts, null);
    }

    void runScript() {
        String sel = editor.getSelectedText();
        List<SqlSplitter.Stmt> stmts = sel != null && !sel.isBlank()
                ? shift(SqlSplitter.split(sel, info.type, Settings.blankLineDelimiter), editor.getSelectionStart())
                : SqlSplitter.split(editor.getText(), info.type, Settings.blankLineDelimiter);
        execute(stmts, null);
    }

    /** 에디터 내용과 상관없이 SQL 실행 (테이블 데이터 보기 등). */
    void runSql(String sql, String title) {
        execute(Collections.singletonList(new SqlSplitter.Stmt(-1, -1, sql)), title);
    }

    private static List<SqlSplitter.Stmt> shift(List<SqlSplitter.Stmt> l, int off) {
        List<SqlSplitter.Stmt> out = new ArrayList<>();
        for (SqlSplitter.Stmt s : l) out.add(new SqlSplitter.Stmt(s.start + off, s.end + off, s.sql));
        return out;
    }

    private boolean confirmSafety(List<SqlSplitter.Stmt> stmts) {
        List<String> writes = new ArrayList<>();
        List<String> unbounded = new ArrayList<>();
        for (SqlSplitter.Stmt s : stmts) {
            if (!DbType.isReadOnlySql(s.sql)) writes.add(s.sql);
            if (SqlTables.isUnboundedWrite(s.sql, info.type)) unbounded.add(s.sql);
        }
        if (Settings.confirmNoWhere && !unbounded.isEmpty()) {
            if (!Ui.confirm(this, "WHERE 없는 변경", "WHERE 절이 없는 UPDATE/DELETE 입니다. 테이블 전체가 바뀝니다.\n\n"
                    + preview(unbounded) + "\n\n실행할까요?")) return false;
        }
        if (info.production && !writes.isEmpty()) {
            return Ui.confirm(this, "운영 DB", "운영 DB [" + info.name + "] 에 변경 SQL " + writes.size() + "개를 실행합니다.\n\n"
                    + preview(writes) + "\n\n실행할까요?");
        }
        return true;
    }

    private static String preview(List<String> sqls) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(5, sqls.size()); i++) {
            String s = sqls.get(i).replaceAll("\\s+", " ");
            sb.append(i > 0 ? "\n" : "").append("• ").append(s.length() > 90 ? s.substring(0, 90) + "…" : s);
        }
        if (sqls.size() > 5) sb.append("\n… 외 ").append(sqls.size() - 5).append("개");
        return sb.toString();
    }

    private void execute(List<SqlSplitter.Stmt> stmts, String title) {
        if (busy) {
            frame.status("이전 실행이 끝나지 않았습니다. (취소: Esc)");
            return;
        }
        if (stmts.isEmpty()) {
            frame.status("실행할 SQL 이 없습니다.");
            return;
        }
        if (!confirmSafety(stmts)) return;
        boolean firstPassword = info.needsPasswordPrompt();
        if (!Ui.ensurePassword(this, info)) return;
        if (firstPassword) loadSchemas();
        closeResults();
        marks.clearErrors();
        boolean readOnly = true;
        for (SqlSplitter.Stmt s : stmts) readOnly &= DbType.isReadOnlySql(s.sql);
        Run r = begin(readOnly);
        if (stmts.get(0).start >= 0) flash(stmts.get(0));
        exec.submit(() -> doExecute(r, stmts, title));
    }

    // ------------------------------------------------------------------ 실행 상태와 취소

    /** 실행 하나. 강제 중단하면 dead 가 되고, 그 뒤에 막혔던 스레드가 풀려도 화면과 연결을 건드리지 않는다. */
    private static final class Run {
        final long start = System.currentTimeMillis();
        /** 조회만 하는 실행 (끊어도 데이터가 바뀌지 않음). */
        final boolean readOnly;
        volatile Statement st;
        volatile boolean connecting;
        volatile boolean fetching;
        volatile boolean cancel;
        volatile long cancelAt;
        volatile boolean dead;
        volatile String phase = "실행 중";

        Run(boolean readOnly) {
            this.readOnly = readOnly;
        }
    }

    private Run begin(boolean readOnly) {
        Run r = new Run(readOnly);
        run = r;
        setBusy(true);
        runTimer.start();
        return r;
    }

    /** 화면 스레드에서: 실행 마무리. 이미 강제 중단된 실행이면 false. */
    private boolean end(Run r) {
        if (run != r) return false;
        run = null;
        lastUse = System.currentTimeMillis();
        runTimer.stop();
        setBusy(false);
        setState(conn != null ? "연결됨" : "연결 안 됨");
        return true;
    }

    /** 실행 중 표시: 무엇을 하고 있는지와 지난 시간. */
    private void showRunState() {
        Run r = run;
        if (r == null) return;
        long sec = (System.currentTimeMillis() - r.start) / 1000;
        if (sec < 1 && !r.cancel) return;
        stateLabel.setForeground(Ui.warn());
        stateLabel.setText((r.cancel ? "취소 중" : r.phase) + String.format(" %d:%02d  ", sec / 60, sec % 60));
    }

    private void log(Run r, String text, Color color) {
        if (!r.dead) log(text, color);
    }

    /**
     * 취소. 처음에는 서버에 취소를 보내고, 그래도 끝나지 않으면 연결을 끊는다.
     * 조회만 하는 실행은 5초 뒤 알아서 끊고, 변경 SQL 이나 커밋 안 한 변경이 있으면 한 번 더 눌러야 끊는다.
     */
    void cancel() {
        Run r = run;
        if (r == null) return;
        long now = System.currentTimeMillis();
        if (r.cancel) {
            if (now - r.cancelAt >= 1000) force(r); // 연달아 눌린 것은 무시
            return;
        }
        r.cancel = true;
        r.cancelAt = now;
        updateButtons();
        showRunState();
        log("취소 요청 ...", Ui.warn());
        if (r.connecting) {
            force(r); // 접속 중에는 취소할 문장이 없다. 기다리지 않는다
            return;
        }
        Thread t = new Thread(() -> {
            try {
                if (r.fetching) Thread.sleep(500); // 행을 읽는 중이면 다음 행에서 스스로 멈춘다
                for (int i = 0; i < 4 && run == r; i++) {
                    Statement s = r.st;
                    if (s != null) {
                        try {
                            s.cancel();
                        } catch (SQLException | RuntimeException e) {
                            if (i == 0 && run == r) log(r, "취소 요청 실패: " + Ui.message(e), Ui.danger());
                        }
                    }
                    Thread.sleep(1000);
                }
            } catch (InterruptedException ignored) {
                // 끝
            }
        }, "cancel");
        t.setDaemon(true);
        t.start();
        Timer late = new Timer(5000, e -> {
            if (run != r) return;
            if (r.readOnly && !txPending) force(r);
            else log("서버가 취소에 응답하지 않습니다. '강제 중단'을 누르면 연결을 끊습니다."
                    + (txPending ? " (커밋하지 않은 변경은 롤백됩니다)" : ""), Ui.danger());
        });
        late.setRepeats(false);
        late.start();
    }

    /** 강제 중단: 연결을 끊고, 막힌 작업 스레드는 버린다. 콘솔은 바로 다시 쓸 수 있다. */
    private void force(Run r) {
        if (run != r) return;
        Connection c;
        synchronized (r) { // ensureConnection 이 막 접속을 마치는 순간과 겹치지 않게
            r.dead = true;
            c = conn;
            conn = null;
        }
        boolean lost = txPending;
        txPending = false;
        for (ResultData d : openCursors) d.abandon();
        openCursors.clear();
        Conns.kill(r.st, c);
        ExecutorService old = exec;
        exec = Executors.newSingleThreadExecutor(Ui.threads("console-" + info.name));
        old.shutdown();
        end(r);
        for (ResultPanel rp : results) rp.updateInfo();
        log("강제로 중단하고 연결을 끊었습니다. 다시 실행하면 새로 접속합니다."
                + (lost ? "\n           커밋하지 않은 변경은 롤백됩니다." : "")
                + (r.readOnly ? "" : "\n           변경 SQL 은 서버에서 이미 처리됐을 수 있으니 결과를 확인하세요."), Ui.warn());
        frame.status(info.name + ": 강제 중단됨");
        frame.refreshTree(info);
    }

    private void release(ResultData d) {
        try (Conns.Guard g = guard()) {
            d.closeCursor();
        }
        openCursors.remove(d);
    }

    /**
     * 커서 닫기와 연결 확인을 지켜본다. 연결이 죽었거나 남은 행이 많으면 끝없이 걸릴 수 있으므로, 5초가 넘으면 연결을 끊고 새로 접속하게 한다.
     * 커밋하지 않은 변경이 있으면 끊지 않고 알리기만 한다.
     */
    private Conns.Guard guard() {
        Connection c = conn;
        return Conns.guard(5000, () -> {
            if (c == null) return;
            if (txPending) {
                log("이전 결과를 정리하는 데 오래 걸립니다. 커밋하지 않은 변경이 있어 연결을 끊지 않고 기다립니다.\n"
                        + "           기다리지 않으려면 취소를 두 번 누르세요. (커밋하지 않은 변경은 롤백됩니다)", Ui.warn());
            } else {
                Conns.kill(null, c);
            }
        });
    }

    /** 이 콘솔의 커넥션을 버린다 (콘솔을 닫거나 접속을 바꿀 때). 열린 결과가 있으면 다 읽지 않고 끊는다. */
    private void discardConnection() {
        Connection c = conn;
        conn = null;
        boolean open = !openCursors.isEmpty();
        for (ResultData d : openCursors) d.abandon();
        openCursors.clear();
        if (open) Conns.kill(null, c);
        else exec.submit(() -> Conns.closeQuietly(c));
    }

    /** MariaDB 는 커서가 열린 채 다른 문장을 실행하면 남은 행을 전부 메모리로 읽으므로, 먼저 닫는다. */
    private void releaseForMariaDb() {
        if (info.type != DbType.MARIADB) return;
        for (ResultData d : openCursors) release(d);
    }

    private void doExecute(Run r, List<SqlSplitter.Stmt> stmts, String title) {
        int[] done = new int[1];
        boolean[] error = new boolean[1];
        List<ResultPanel> created = new ArrayList<>();
        try {
            runAll(r, stmts, title, created, done, error);
        } catch (Throwable e) { // 메모리 부족 등. 여기서 놓치면 콘솔이 계속 '실행 중'으로 남는다
            error[0] = true;
            log(r, "오류: " + failure(e), Ui.danger());
        } finally {
            finish(r, created, error[0], done[0]);
        }
    }

    private static String failure(Throwable e) {
        return e instanceof OutOfMemoryError ? "메모리가 부족합니다. 조회 조건을 줄이거나 'CSV 저장 > 전체 다시 조회'를 쓰세요." : Ui.message(e);
    }

    private void runAll(Run r, List<SqlSplitter.Stmt> stmts, String title, List<ResultPanel> created, int[] done, boolean[] error) {
        ResultData lastOpen = null;
        Connection c;
        try {
            c = ensureConnection(r);
        } catch (SQLException e) {
            log(r, "접속 실패: " + Ui.message(e), Ui.danger());
            error[0] = true;
            return;
        }
        int resultNo = 0;
        for (SqlSplitter.Stmt s : stmts) {
            if (r.cancel || r.dead) break;
            if (stmts.size() > 1 && stmts.size() <= 50 && s.start >= 0) SwingUtilities.invokeLater(() -> flash(s));
            log(r, "> " + oneLine(s.sql), Ui.gray());
            long t0 = System.currentTimeMillis();
            Statement st = null;
            boolean keep = false;
            ResultData reading = null;
            String status = "OK";
            try {
                if (lastOpen != null) release(lastOpen); // 앞 결과의 남은 행이 다음 실행을 막지 않게
                lastOpen = null;
                releaseForMariaDb();
                if (c.isClosed()) c = ensureConnection(r); // 앞 결과를 정리하다 끊었을 때
                st = c.createStatement();
                r.st = st;
                st.setFetchSize(Math.min(Settings.pageSize, 1000));
                // DB 가 모르는 # 주석은 떼고 보낸다 (MariaDB 말고)
                String execSql = SqlComments.executable(s.sql, info.type);
                int limit = RowLimit.first(c, info.type, execSql, Settings.pageSize);
                boolean pgBuffered = limit == 0 && info.type == DbType.POSTGRESQL && c.getAutoCommit();
                if (pgBuffered) st.setMaxRows(RowLimit.PG_MAX);
                String desc = SqlComments.title(s.sql, info.type);
                int stmtResults = 0;
                if (r.cancel || r.dead) {
                    status = "취소";
                    break;
                }
                boolean isRs = RowLimit.execute(st, info.type, execSql, limit);
                while (!r.dead) {
                    if (isRs) {
                        ResultData d = new ResultData(execSql, info.type);
                        reading = d;
                        d.limit(pgBuffered ? RowLimit.PG_MAX : limit, limit > 0);
                        d.session = session;
                        d.read(st.getResultSet(), Settings.pageSize);
                        reading = null;
                        if (r.dead) break;
                        d.elapsedMs = System.currentTimeMillis() - t0;
                        if (lastOpen != null) release(lastOpen);
                        if (d.cursorOpen()) {
                            d.keep(st);
                            keep = true;
                            lastOpen = d;
                            openCursors.add(d);
                        }
                        resultNo++;
                        stmtResults++;
                        String t = title != null ? title
                                : desc != null ? (stmtResults > 1 ? desc + " (" + stmtResults + ")" : desc)
                                : resultTitle(s.sql, resultNo);
                        status = d.rows.size() + (d.hasMore ? "+" : "") + "행";
                        log(r, String.format("  %,d행%s · %d ms", d.rows.size(), d.hasMore ? " (더 있음)" : "", d.elapsedMs), Ui.okColor());
                        SwingUtilities.invokeLater(() -> {
                            if (!r.dead) created.add(addResult(d, t));
                        });
                        resolveComments(d);
                        if (keep) break; // 커서를 열어 둔 결과가 있으면 다음 결과로 넘어가지 않는다
                    } else {
                        int uc = st.getUpdateCount();
                        if (uc == -1) break;
                        long ms = System.currentTimeMillis() - t0;
                        status = uc + "행 처리";
                        log(r, String.format("  %,d행 처리됨 · %d ms", uc, ms), Ui.okColor());
                    }
                    isRs = st.getMoreResults();
                }
                if (!r.dead) {
                    String w = SqlTables.firstWord(s.sql);
                    if (w.equals("COMMIT") || w.equals("ROLLBACK")) txPending = false;
                    else if (!autoCommit && !DbType.isReadOnlySql(s.sql)) txPending = true;
                    if (w.equals("USE") || w.equals("SET") || w.equals("RESET")) {
                        session++;
                        sessionTouched = true;
                    }
                    if (CHANGES_SCHEMA.matcher(SqlComments.stripLeading(s.sql, info.type)).find()) schemaUnsure = true;
                    succeeded(s.sql, w);
                }
                done[0]++;
            } catch (SQLException e) {
                error[0] = true;
                boolean lost = MetaService.isConnError(e);
                if (r.cancel && !lost) {
                    status = "취소";
                } else {
                    status = "오류";
                    log(r, "  오류: " + Ui.message(e), Ui.danger());
                    int[] at = lost ? null : SqlErrors.locate(info.type, s.sql, e);
                    if (s.start >= 0) SwingUtilities.invokeLater(() -> {
                        if (!r.dead) showError(s, at, Ui.message(e));
                    });
                }
                if (lost && !r.dead) {
                    log(r, "  연결이 끊어졌습니다. 다시 실행하면 새로 접속합니다." + (txPending ? " (진행 중이던 트랜잭션은 취소됨)" : ""), Ui.danger());
                    dropConnection(c);
                }
            } finally {
                r.st = null;
                if (reading != null && !r.dead && conn == c) { // 읽다가 오류: 그냥 닫으면 남은 행을 끝까지 읽을 수 있다
                    reading.failed(st);
                    release(reading);
                } else if (!keep && st != null) {
                    try {
                        st.close();
                    } catch (SQLException | RuntimeException ignored) {
                        // 무시
                    }
                }
                History.add(info.name, System.currentTimeMillis() - t0, r.dead ? "강제 중단" : status, s.sql);
            }
            if (error[0]) break;
        }
        if (r.cancel) log(r, "취소되었습니다.", Ui.warn());
    }

    private static final java.util.regex.Pattern CHANGES_SCHEMA = java.util.regex.Pattern.compile(
            "^(USE\\b|RESET\\b|SET\\b.*(SEARCH_PATH|SCHEMA)|ALTER\\s+SESSION\\b.*CURRENT_SCHEMA)",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);

    /** 실행에 성공한 문장은 맞는 SQL 이다. 테이블을 만들거나 고쳤으면 이름을 다시 확인하게 한다. */
    private void succeeded(String sql, String firstWord) {
        NameLookup l = names;
        List<String> made = SqlChecker.createdNames(sql, info.type);
        if (!made.isEmpty()) l.made(made);
        if (firstWord.equals("CREATE") || firstWord.equals("ALTER") || firstWord.equals("DROP") || firstWord.equals("RENAME")) l.changed();
        SwingUtilities.invokeLater(() -> marks.succeeded(sql));
    }

    /** 오류가 난 자리에 빨간 밑줄을 긋고 커서를 옮긴다. 자리를 모르면 문장 전체를 선택한다. */
    private void showError(SqlSplitter.Stmt s, int[] at, String message) {
        marks.failed(s.sql);
        String text = editor.getText();
        if (!text.startsWith(s.sql, s.start)) return; // 실행하는 동안 고침
        if (at == null) {
            editor.select(s.start, s.end);
            return;
        }
        int p = s.start + at[0];
        int line = 1;
        int col = 1;
        for (int i = 0; i < p; i++) {
            if (text.charAt(i) == '\n') {
                line++;
                col = 1;
            } else {
                col++;
            }
        }
        log("  오류 위치: " + line + "번째 줄 " + col + "번째 글자, " + oneLine(text.substring(p, s.start + at[1])), Ui.danger());
        marks.error(p, s.start + at[1], message, s.start, s.end);
    }

    private void finish(Run r, List<ResultPanel> created, boolean error, int done) {
        long ms = System.currentTimeMillis() - r.start;
        SwingUtilities.invokeLater(() -> {
            if (!end(r)) return;
            for (ResultPanel rp : created) rp.updateInfo();
            if (error || created.isEmpty()) bottom.setSelectedIndex(0);
            else bottom.setSelectedComponent(created.get(0));
            frame.status(info.name + ": 문장 " + done + "개 실행 · " + ms + " ms" + (r.cancel ? " · 취소" : error ? " · 오류" : ""));
            frame.refreshTree(info); // 접속 표시 갱신
        });
    }

    private static String oneLine(String sql) {
        String s = sql.replaceAll("\\s+", " ").trim();
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    private String resultTitle(String sql, int n) {
        List<SqlTables.TableRef> refs = SqlTables.extract(sql, info.type);
        String base = refs.isEmpty() ? "결과" : refs.get(0).name;
        return n > 1 || refs.isEmpty() ? base + " " + n : base;
    }

    private void resolveComments(ResultData d) {
        String sc = schema;
        Ui.bg(() -> {
            CommentResolver.resolve(meta, d, sc);
            return d;
        }, x -> {
            for (ResultPanel rp : results) if (rp.data == d) rp.commentsReady();
        }, null);
    }

    /** 이 실행에서 쓸 커넥션. 오래 쉬었으면 살아 있는지 먼저 본다 (방화벽이 끊은 연결로 실행하면 한참 멈춘다). */
    private Connection ensureConnection(Run r) throws SQLException {
        Connection old = conn;
        if (old != null) {
            boolean ok;
            try {
                ok = !old.isClosed();
                if (ok && System.currentTimeMillis() - lastUse > 30_000) {
                    r.phase = "연결 확인 중";
                    releaseForMariaDb();
                    try (Conns.Guard g = guard()) { // MariaDB 드라이버는 isValid 의 제한 시간을 지키지 않는다
                        ok = !old.isClosed() && old.isValid(5);
                    }
                    r.phase = "실행 중";
                }
            } catch (SQLException e) {
                ok = false;
            }
            if (r.dead) throw new SQLException("중단됨");
            if (ok) return old;
            boolean lost = txPending;
            dropConnection(old);
            if (lost) {
                throw new SQLException("연결이 끊어져 커밋하지 않은 변경이 롤백됐습니다. 확인한 뒤 다시 실행하세요.");
            }
            log(r, "이전 연결이 끊어졌거나 응답이 없어 새로 접속합니다.", Ui.warn());
        }
        log(r, "접속 중 ...", Ui.gray());
        r.phase = "접속 중";
        r.connecting = true;
        Connection c = DriverRegistry.connect(info);
        String s;
        String product;
        try {
            c.setAutoCommit(autoCommit);
            String target = schema != null ? schema : info.defaultSchema;
            if (target != null && !target.isBlank()) {
                try {
                    info.type.applySchema(c, target);
                } catch (SQLException e) {
                    if (!target.equals(chosenSchema) || MetaService.isConnError(e)) throw e;
                    log(r, "스키마 " + target + " 을(를) 쓸 수 없어 기본 스키마로 접속합니다.", Ui.warn());
                    chosenSchema = null;
                    if (!info.defaultSchema.isBlank()) info.type.applySchema(c, info.defaultSchema);
                }
            }
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(info.type.currentSchemaSql())) {
                s = rs.next() ? rs.getString(1) : target;
            }
            product = c.getMetaData().getDatabaseProductName() + " " + c.getMetaData().getDatabaseProductVersion();
        } catch (SQLException e) {
            Conns.kill(null, c);
            throw e;
        } finally {
            r.connecting = false;
        }
        synchronized (r) {
            if (r.dead) { // 기다리는 동안 강제 중단됨
                Conns.kill(null, c);
                throw new SQLException("중단됨");
            }
            schema = s;
            conn = c;
            if (sessionTouched) session++;
            sessionTouched = false;
            schemaUnsure = false;
        }
        rememberFile();
        r.phase = "실행 중";
        log(r, "접속됨 (" + product + (s == null ? "" : ", 스키마 " + s) + ")", null);
        SwingUtilities.invokeLater(() -> selectSchemaInBox(s));
        return c;
    }

    /** 끊어진 커넥션을 버린다. */
    private void dropConnection(Connection c) {
        if (conn == c) {
            conn = null;
            txPending = false;
            for (ResultData d : openCursors) d.abandon();
            openCursors.clear();
        }
        Conns.kill(null, c);
    }

    boolean isConnected() {
        return conn != null;
    }

    // ------------------------------------------------------------------ 결과 탭

    private ResultPanel addResult(ResultData d, String title) {
        ResultPanel rp = new ResultPanel(this, d, title);
        results.add(rp);
        bottom.addTab(title, Icons.TABLE, rp, d.sql.length() > 300 ? d.sql.substring(0, 300) + "…" : d.sql);
        return rp;
    }

    /** 고정하지 않은 결과 탭을 닫는다 (커서는 실행 스레드에서 닫음). */
    private void closeResults() {
        for (ResultPanel rp : new ArrayList<>(results)) {
            if (rp.pinned) continue;
            results.remove(rp);
            bottom.remove(rp);
            exec.submit(() -> release(rp.data));
        }
    }

    private void tabPopup(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int i = bottom.indexAtLocation(e.getX(), e.getY());
        if (i <= 0) return;
        Component c = bottom.getComponentAt(i);
        if (!(c instanceof ResultPanel)) return;
        ResultPanel rp = (ResultPanel) c;
        JPopupMenu m = new JPopupMenu();
        JMenuItem pin = new JMenuItem(rp.pinned ? "고정 해제" : "고정 (다음 실행 때 닫지 않음)");
        pin.addActionListener(a -> {
            rp.pinned = !rp.pinned;
            bottom.setTitleAt(bottom.indexOfComponent(rp), (rp.pinned ? "[고정] " : "") + rp.title);
        });
        JMenuItem close = new JMenuItem("닫기");
        close.addActionListener(a -> {
            results.remove(rp);
            bottom.remove(rp);
            exec.submit(() -> release(rp.data));
        });
        JMenuItem sql = new JMenuItem("SQL 보기");
        sql.addActionListener(a -> TextViewDialog.show(this, rp.title, rp.data.sql, rp.data.db, this::insertText));
        m.add(pin);
        m.add(sql);
        m.add(close);
        m.show(bottom, e.getX(), e.getY());
    }

    void fetchMore(ResultPanel rp, int n) {
        if (busy) return;
        if (!rp.data.canFetchMore()) {
            frame.status("커서가 닫혔습니다. 다시 실행하세요.");
            return;
        }
        if (!rp.data.cursorOpen()) {
            refetch(rp, n);
            return;
        }
        Run r = begin(true);
        r.fetching = true;
        r.phase = "가져오는 중";
        r.st = rp.data.statement();
        exec.submit(() -> {
            String msg = null;
            try {
                long t0 = System.currentTimeMillis();
                int k = rp.data.fetch(n, () -> r.cancel || r.dead, total -> r.phase = String.format("가져오는 중 %,d행", total));
                if (!rp.data.cursorOpen()) openCursors.remove(rp.data);
                msg = String.format("%,d행 더 가져옴 · %d ms", k, System.currentTimeMillis() - t0);
                if (rp.data.stopped) msg += " · 취소됨 (이어서 더 가져올 수 있습니다)";
                if (rp.data.lowMemory) {
                    msg += " · 메모리가 부족해 멈춤";
                    log(r, String.format("메모리가 부족해 %,d행에서 멈췄습니다. 전체가 필요하면 'CSV 저장 > 전체 다시 조회해서 저장'을 쓰세요.",
                            rp.data.rows.size()), Ui.warn());
                }
            } catch (Throwable e) {
                log(r, r.cancel ? "가져오기를 취소했습니다." : "가져오기 오류: " + failure(e), r.cancel ? Ui.warn() : Ui.danger());
                if (!r.dead) release(rp.data);
            } finally {
                String m = msg;
                SwingUtilities.invokeLater(() -> {
                    rp.rowsAdded();
                    if (end(r) && m != null) frame.status(m);
                });
            }
        });
    }

    /**
     * 서버에 행 수를 제한해 조회한 결과를 더 가져온다. 제한을 늘려 SQL 을 다시 실행하고, 앞에서부터 새로 받은 행으로 바꾼다.
     * (받은 만큼 건너뛰고 이어 붙이면, 정렬이 없는 SQL 에서 행이 빠지거나 겹칠 수 있다)
     */
    private void refetch(ResultPanel rp, int n) {
        ResultData d = rp.data;
        int old = d.rows.size();
        Run r = begin(true);
        r.phase = "더 가져오는 중";
        exec.submit(() -> {
            String msg = null;
            ResultData got = null;
            boolean same = false;
            Connection c = null;
            try {
                long t0 = System.currentTimeMillis();
                c = ensureConnection(r);
                releaseForMariaDb();
                if (c.isClosed()) c = ensureConnection(r);
                if (d.session != session) {
                    throw new SQLException("조회한 뒤에 스키마나 세션 설정이 바뀌어 이어서 가져올 수 없습니다. SQL 을 다시 실행하세요.");
                }
                log(r, "> 더 가져오기: SQL 을 다시 실행합니다.", Ui.gray());
                ResultData t = requery(r, c, d, n == Integer.MAX_VALUE ? n : old + n, RowLimit.next(info.type, old, n));
                int size = t.rows.size();
                String time = " · " + (System.currentTimeMillis() - t0) + " ms";
                if ((t.stopped || t.lowMemory) && size <= old) { // 이미 보여 준 만큼도 못 받았으면 버린다
                    if (!r.dead) release(t);
                    msg = t.stopped ? "가져오기를 취소했습니다." : "메모리가 부족해 더 가져오지 못했습니다.";
                } else {
                    got = t;
                    same = t.startsWith(d.rows);
                    msg = same ? String.format("%,d행 더 가져옴", size - old) + time
                            : String.format("%,d행을 새로 표시했습니다 (다시 조회하니 순서나 내용이 달라짐)", size) + time;
                    if (t.stopped) msg += " · 취소됨 (이어서 더 가져올 수 있습니다)";
                    if (t.lowMemory) msg += " · 메모리가 부족해 멈춤";
                    if (t.truncated) msg += String.format(" · 화면에는 %,d행까지만 표시합니다", size);
                }
                if (t.lowMemory || t.truncated) log(r, msg + ". 전체가 필요하면 'CSV 저장 > 전체 다시 조회해서 저장'을 쓰세요.", Ui.warn());
            } catch (Throwable e) {
                boolean lost = e instanceof SQLException && MetaService.isConnError((SQLException) e);
                boolean cancelled = r.cancel && !lost;
                log(r, cancelled ? "가져오기를 취소했습니다." : "가져오기 오류: " + failure(e), cancelled ? Ui.warn() : Ui.danger());
                msg = cancelled ? "가져오기를 취소했습니다." : "가져오기 오류: 로그를 확인하세요.";
                if (lost && c != null && !r.dead) dropConnection(c);
            } finally {
                r.st = null;
                String m = msg;
                ResultData t = got;
                boolean append = same;
                SwingUtilities.invokeLater(() -> {
                    if (t != null && !r.dead) {
                        rp.refilled(t, append);
                        if (d.cursorOpen()) {
                            openCursors.add(d);
                            if (!results.contains(rp)) exec.submit(() -> release(d)); // 기다리는 동안 탭을 닫음
                        }
                    }
                    if (end(r)) {
                        rp.updateInfo();
                        if (m != null) frame.status(m);
                    }
                });
            }
        });
    }

    /** d 의 SQL 을 제한을 바꿔 다시 실행하고 n 행까지 읽는다. */
    private ResultData requery(Run r, Connection c, ResultData d, int n, int limit) throws SQLException {
        Statement st = c.createStatement();
        ResultData t = new ResultData(d.sql, d.db);
        t.keep(st);
        t.limit(limit, true);
        boolean ok = false;
        boolean reading = false;
        try {
            r.st = st;
            st.setFetchSize(Math.min(Settings.pageSize, 1000));
            if (r.cancel || r.dead) throw new SQLException("취소됨");
            if (!RowLimit.execute(st, info.type, d.sql, limit)) throw new SQLException("조회 결과가 없습니다.");
            reading = true;
            r.fetching = true;
            t.read(st.getResultSet(), n, () -> r.cancel || r.dead, total -> r.phase = String.format("가져오는 중 %,d행", total));
            if (!d.sameColumns(t)) throw new SQLException("조회 결과의 컬럼이 바뀌었습니다. SQL 을 다시 실행하세요.");
            ok = true;
            return t;
        } finally {
            if (!ok && !r.dead) {
                if (reading && t.cursorOpen()) t.failed(st); // 남은 행을 다 읽지 않고 닫게
                release(t);
            }
        }
    }

    /** 결과의 SQL 을 새 커넥션으로 다시 실행해 CSV 로 저장 (전체 행). */
    void exportAll(ResultPanel rp) {
        File f = rp.chooseCsv();
        if (f == null) return;
        Stopper stop = new Stopper();
        JLabel msg = new JLabel("준비 중 ...");
        javax.swing.JDialog dlg = Ui.stopDialog(this, "CSV 저장 - " + f.getName(), msg, stop::stop);
        String sc = schema;
        Ui.bg(() -> {
            long count = 0;
            try (Connection c = DriverRegistry.connect(info); Writer w = ResultPanel.csvWriter(f)) {
                stop.attach(c);
                if (sc != null) info.type.applySchema(c, sc);
                if (info.type == DbType.POSTGRESQL) c.setAutoCommit(false); // PG 는 트랜잭션 안에서만 스트리밍
                try (Statement st = c.createStatement()) {
                    stop.attach(st);
                    st.setFetchSize(2000);
                    try (ResultSet rs = st.executeQuery(rp.data.sql)) {
                        ResultData d = new ResultData(rp.data.sql, info.type);
                        d.readColumns(rs);
                        ResultPanel.writeCsvHeader(w, d);
                        int cn = d.cols.size();
                        while (!stop.stopped() && rs.next()) {
                            Object[] row = new Object[cn];
                            for (int i = 0; i < cn; i++) row[i] = com.dbdesk.core.Values.read(rs, i + 1, d.cols.get(i).sqlType, info.type);
                            ResultPanel.writeCsvRow(w, row);
                            if (++count % 5000 == 0) {
                                long n = count;
                                SwingUtilities.invokeLater(() -> msg.setText(String.format("%,d행 저장 중 ...", n)));
                            }
                        }
                    }
                } finally {
                    if (info.type == DbType.POSTGRESQL && !stop.stopped()) c.rollback();
                }
            }
            return count;
        }, n -> {
            dlg.dispose();
            frame.status(f.getName() + (stop.stopped() ? " 저장 중지됨 (" : " 저장 완료 (") + String.format("%,d행)", n));
            if (!stop.stopped()) JOptionPane.showMessageDialog(this, String.format("%,d행을 저장했습니다.\n%s", n, f));
        }, err -> {
            dlg.dispose();
            if (!stop.stopped()) Ui.error(this, "CSV 저장 실패", err);
            else frame.status(f.getName() + " 저장 중지됨");
        });
    }

    // ------------------------------------------------------------------ 트랜잭션

    private void endTx(boolean commit) {
        Connection c = conn;
        if (busy || c == null) return;
        Run r = begin(false);
        r.phase = commit ? "커밋 중" : "롤백 중";
        exec.submit(() -> {
            try {
                releaseForMariaDb();
                if (commit) c.commit(); else c.rollback();
                if (!r.dead) txPending = false;
                log(r, commit ? "커밋 완료" : "롤백 완료", Ui.okColor());
                History.add(info.name, 0, "OK", commit ? "COMMIT" : "ROLLBACK");
            } catch (Throwable e) {
                log(r, (commit ? "커밋" : "롤백") + " 실패: " + Ui.message(e), Ui.danger());
            } finally {
                SwingUtilities.invokeLater(() -> end(r));
            }
        });
    }

    private void toggleAutoCommit() {
        boolean want = autoCommitBox.isSelected();
        if (want == autoCommit) return;
        if (busy) {
            autoCommitBox.setSelected(autoCommit);
            return;
        }
        Boolean commitFirst = null;
        if (want && txPending) {
            int r = JOptionPane.showOptionDialog(this, "진행 중인 트랜잭션이 있습니다. 자동 커밋으로 바꾸기 전에 어떻게 할까요?",
                    "자동 커밋", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                    new Object[]{"커밋", "롤백", "취소"}, "취소");
            if (r != 0 && r != 1) {
                autoCommitBox.setSelected(autoCommit);
                return;
            }
            commitFirst = r == 0;
        }
        autoCommit = want;
        Boolean cf = commitFirst;
        exec.submit(() -> {
            try {
                Connection c = conn;
                if (c != null) {
                    releaseForMariaDb();
                    if (cf != null) {
                        if (cf) c.commit(); else c.rollback();
                    }
                    c.setAutoCommit(want);
                }
                txPending = false;
                log(want ? "자동 커밋 켬" : "자동 커밋 끔 (커밋/롤백 버튼으로 마무리)", null);
            } catch (SQLException e) {
                log("자동 커밋 변경 실패: " + Ui.message(e), Ui.danger());
            }
            SwingUtilities.invokeLater(this::updateButtons);
        });
        updateButtons();
    }

    /** 닫아도 되는지 확인하고, 진행 중인 트랜잭션을 마무리한다. */
    boolean canClose() {
        if (busy) {
            if (!Ui.confirm(this, "콘솔 닫기", info.name + " 콘솔에서 쿼리를 실행 중입니다. 중단하고 닫을까요?"
                    + (txPending ? "\n커밋하지 않은 변경은 롤백됩니다." : ""))) return false;
            Run r = run; // 확인하는 사이 끝났을 수 있다
            if (r != null) force(r);
        }
        Connection c = conn;
        if (txPending && c != null) {
            int r = JOptionPane.showOptionDialog(this, info.name + " 콘솔에 커밋하지 않은 변경이 있습니다.",
                    "트랜잭션", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null,
                    new Object[]{"커밋", "롤백", "취소"}, "취소");
            if (r != 0 && r != 1) return false;
            boolean commit = r == 0;
            Future<?> f = exec.submit(() -> {
                try {
                    releaseForMariaDb();
                    if (commit) c.commit(); else c.rollback();
                    txPending = false;
                } catch (SQLException e) {
                    log("실패: " + Ui.message(e), Ui.danger());
                }
            });
            if (!Ui.await(f, this, commit ? "커밋 중 ..." : "롤백 중 ...", 30)) {
                return Ui.confirm(this, "트랜잭션", "커밋/롤백이 끝나지 않았습니다. 그래도 닫을까요?");
            }
        }
        return true;
    }

    /** 콘솔을 닫을 때 (canClose 이후). */
    void close() {
        Keymap.removeListener(keymapListener);
        autosave.stop();
        marks.close();
        hints.close();
        saveFile();
        runTimer.stop();
        // 해제하지 않으면 메인 창이 자동완성을 통해 이 콘솔과 조회 결과를 계속 붙들고 있다
        if (autoCompletion != null) autoCompletion.uninstall();
        autoCompletion = null;
        discardConnection();
        exec.shutdown();
    }

    // ------------------------------------------------------------------ 화면 상태

    private void setBusy(boolean b) {
        busy = b;
        if (SwingUtilities.isEventDispatchThread()) updateButtons(); else SwingUtilities.invokeLater(this::updateButtons);
    }

    private void updateButtons() {
        runBtn.setEnabled(!busy);
        scriptBtn.setEnabled(!busy);
        cancelBtn.setEnabled(busy);
        Run r = run;
        boolean again = r != null && r.cancel;
        cancelBtn.setText(again ? "강제 중단" : "취소");
        cancelBtn.setToolTipText(again ? "서버가 응답하지 않으면 연결을 끊고 바로 중단합니다"
                : tip("실행 중인 쿼리 취소. 한 번 더 누르면 연결을 끊고 강제 중단", Keymap.CANCEL));
        commitBtn.setEnabled(!busy && !autoCommit);
        rollbackBtn.setEnabled(!busy && !autoCommit);
        commitBtn.setVisible(!autoCommit);
        rollbackBtn.setVisible(!autoCommit);
        schemaBox.setEnabled(!busy);
        if (!autoCommit && txPending) {
            txLabel.setText("  ● 커밋 안 된 변경 있음  ");
            txLabel.setForeground(Ui.warn());
        } else {
            txLabel.setText(autoCommit ? "" : "  수동 커밋  ");
            txLabel.setForeground(Ui.gray());
        }
        setCursor(busy ? java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.WAIT_CURSOR) : null);
        editor.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.TEXT_CURSOR));
    }

    private void setState(String s) {
        SwingUtilities.invokeLater(() -> {
            stateLabel.setText(s + "  ");
            stateLabel.setForeground(s.equals("연결됨") ? Ui.okColor() : Ui.gray());
        });
    }

    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss");

    private final ConcurrentLinkedQueue<Object[]> logQueue = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean logScheduled = new AtomicBoolean();

    void log(String text, Color color) {
        String time;
        synchronized (timeFmt) {
            time = timeFmt.format(new Date());
        }
        logQueue.add(new Object[]{"[" + time + "] " + text + "\n", color});
        // 문장이 많은 스크립트에서 줄마다 화면을 다시 그리지 않게 모아서 쓴다
        if (logScheduled.compareAndSet(false, true)) SwingUtilities.invokeLater(this::flushLog);
    }

    private void flushLog() {
        logScheduled.set(false);
        StyledDocument doc = log.getStyledDocument();
        try {
            if (doc.getLength() > 400_000) doc.remove(0, 100_000);
            Object[] l;
            while ((l = logQueue.poll()) != null) {
                SimpleAttributeSet a = new SimpleAttributeSet();
                if (l[1] != null) StyleConstants.setForeground(a, (Color) l[1]);
                doc.insertString(doc.getLength(), (String) l[0], a);
            }
            log.setCaretPosition(doc.getLength());
        } catch (BadLocationException ignored) {
            // 무시
        }
    }

    /** 실행하는 문장을 잠깐 강조한다. */
    private void flash(SqlSplitter.Stmt s) {
        try {
            int len = editor.getDocument().getLength();
            if (s.end > len) return;
            Color c = Ui.dark() ? new Color(0x2F4F2F) : new Color(0xD8F0D8);
            Object tag = editor.getHighlighter().addHighlight(s.start, s.end, new DefaultHighlighter.DefaultHighlightPainter(c));
            Timer t = new Timer(600, e -> editor.getHighlighter().removeHighlight(tag));
            t.setRepeats(false);
            t.start();
        } catch (BadLocationException ignored) {
            // 무시
        }
    }

    private void changeCase(boolean upper) {
        String sel = editor.getSelectedText();
        if (sel == null) return;
        int a = editor.getSelectionStart();
        editor.replaceSelection(upper ? sel.toUpperCase() : sel.toLowerCase());
        editor.select(a, a + sel.length());
    }

    private void setReplaceVisible(boolean b) {
        replaceLabel.setVisible(b);
        replaceField.setVisible(b);
        replaceBtn.setVisible(b);
        replaceAllBtn.setVisible(b);
    }

    private void showFind(boolean replace) {
        editor.exitBlock();
        setReplaceVisible(replace);
        findBar.setVisible(true);
        String sel = editor.getSelectedText();
        if (sel != null && !sel.contains("\n")) findField.setText(sel);
        findField.selectAll();
        findField.requestFocusInWindow();
        revalidate();
    }

    private void hideFind() {
        findBar.setVisible(false);
        SearchEngine.markAll(editor, new SearchContext(""));
        editor.requestFocusInWindow();
        revalidate();
    }

    private SearchContext replaceContext() {
        SearchContext ctx = new SearchContext(findField.getText());
        ctx.setReplaceWith(replaceField.getText());
        ctx.setMatchCase(false);
        ctx.setSearchWrap(true);
        ctx.setMarkAll(true);
        return ctx;
    }

    private void replaceOne() {
        if (findField.getText().isEmpty()) return;
        if (!SearchEngine.replace(editor, replaceContext()).wasFound()) frame.status("'" + findField.getText() + "' 을(를) 찾지 못했습니다.");
    }

    private void replaceAll() {
        if (findField.getText().isEmpty()) return;
        int n = SearchEngine.replaceAll(editor, replaceContext()).getCount();
        frame.status(n + "곳을 바꿨습니다.");
    }

    private void find(boolean forward) {
        String q = findField.getText();
        if (q.isEmpty()) {
            showFind(false);
            return;
        }
        SearchContext ctx = new SearchContext(q);
        ctx.setSearchForward(forward);
        ctx.setMatchCase(false);
        ctx.setMarkAll(true);
        ctx.setSearchWrap(true);
        if (!SearchEngine.find(editor, ctx).wasFound()) frame.status("'" + q + "' 을(를) 찾지 못했습니다.");
    }

    void insertText(String text) {
        int p = editor.getCaretPosition();
        String before = p > 0 ? editor.getText().substring(Math.max(0, p - 1), p) : "";
        String prefix = !before.isEmpty() && !before.equals("\n") ? "\n\n" : "";
        editor.insert(prefix + text, p);
        editor.requestFocusInWindow();
    }

    void applySettings() {
        Themes.styleEditor(editor);
        marks.recolor();
        colors.refresh();
        hints.refresh();
        marks.refresh();
        log.setFont(Themes.editorFont().deriveFont((float) Math.max(11, Settings.editorFontSize - 1)));
        for (ResultPanel rp : results) rp.commentsReady(); // 헤더 회색 다시 계산
        updateButtons();
    }

    void focusEditor() {
        SwingUtilities.invokeLater(editor::requestFocusInWindow);
    }

    boolean isBusy() {
        return busy;
    }

    boolean hasPendingTx() {
        return txPending;
    }
}
