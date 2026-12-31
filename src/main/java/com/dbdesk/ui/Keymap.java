package com.dbdesk.ui;

import com.dbdesk.core.AppPaths;

import javax.swing.AbstractAction;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * 바꿀 수 있는 단축키 목록. 사용자가 바꾼 값은 %USERPROFILE%\.dbdesk\keymap.properties 에 저장한다.
 */
public final class Keymap {

    /** 단축키를 쓰는 곳. */
    public enum Scope { EDITOR, GLOBAL }

    /** 기능 하나. */
    public static final class Def {
        public final String id;
        public final String group;
        public final String label;
        public final String defaultKey;
        public final Scope scope;

        Def(String id, String group, String label, String defaultKey, Scope scope) {
            this.id = id;
            this.group = group;
            this.label = label;
            this.defaultKey = defaultKey;
            this.scope = scope;
        }
    }

    // 에디터 기능 ID
    public static final String RUN = "run.statement";
    public static final String RUN_SCRIPT = "run.script";
    public static final String CANCEL = "run.cancel";
    public static final String EXPLAIN = "run.explain";
    public static final String COMMIT = "tx.commit";
    public static final String ROLLBACK = "tx.rollback";
    public static final String COMPLETE = "edit.complete";
    public static final String COMPLETE2 = "edit.complete2";
    public static final String FORMAT = "edit.format";
    public static final String COMMENT = "edit.comment";
    public static final String UPPER = "edit.upper";
    public static final String LOWER = "edit.lower";
    public static final String DUP_LINE = "edit.duplicate";
    public static final String DEL_LINE = "edit.deleteLine";
    public static final String MOVE_UP = "edit.moveUp";
    public static final String MOVE_DOWN = "edit.moveDown";
    public static final String SELECT_STMT = "edit.selectStatement";
    public static final String INFO = "edit.objectInfo";
    public static final String COL_MODE = "col.mode";
    public static final String COL_UP = "col.up";
    public static final String COL_DOWN = "col.down";
    public static final String COL_LEFT = "col.left";
    public static final String COL_RIGHT = "col.right";
    public static final String FIND = "find.find";
    public static final String REPLACE = "find.replace";
    public static final String FIND_NEXT = "find.next";
    public static final String FIND_PREV = "find.prev";
    public static final String GOTO_LINE = "find.gotoLine";
    public static final String SAVE = "file.save";
    // 전체 창 기능 ID
    public static final String TABLE_SEARCH = "g.tableSearch";
    public static final String HISTORY = "g.history";
    public static final String NEW_CONSOLE = "g.newConsole";
    public static final String CLOSE_CONSOLE = "g.closeConsole";
    public static final String NEXT_CONSOLE = "g.nextConsole";
    public static final String PREV_CONSOLE = "g.prevConsole";
    public static final String NEW_CONN = "g.newConnection";
    public static final String FOCUS_TREE = "g.focusTree";
    public static final String FOCUS_EDITOR = "g.focusEditor";
    public static final String THEME = "g.theme";
    public static final String SETTINGS = "g.settings";

    private static final List<Def> DEFS = new ArrayList<>();
    private static final Map<String, Def> BY_ID = new HashMap<>();
    private static final Map<String, String> custom = new HashMap<>();
    private static final List<Runnable> listeners = new ArrayList<>();

    static {
        Scope e = Scope.EDITOR;
        Scope g = Scope.GLOBAL;
        def(RUN, "실행", "현재 문장(또는 선택 영역) 실행", "ctrl ENTER", e);
        def(RUN_SCRIPT, "실행", "전체(또는 선택 영역) 차례로 실행", "ctrl shift ENTER", e);
        def(CANCEL, "실행", "실행 취소 / 열 편집·찾기 닫기", "ESCAPE", e);
        def(EXPLAIN, "실행", "실행 계획 보기", "ctrl shift E", e);
        def(COMMIT, "실행", "커밋 (수동 커밋일 때)", "", e);
        def(ROLLBACK, "실행", "롤백 (수동 커밋일 때)", "", e);
        def(COMPLETE, "편집", "자동완성", "ctrl SPACE", e);
        def(COMPLETE2, "편집", "자동완성 (두 번째 키)", "ctrl shift SPACE", e);
        def(FORMAT, "편집", "SQL 정렬 (선택 영역 또는 현재 문장)", "ctrl shift F", e);
        def(COMMENT, "편집", "줄 주석 켜기/끄기", "ctrl SLASH", e);
        def(UPPER, "편집", "대문자로", "ctrl shift U", e);
        def(LOWER, "편집", "소문자로", "ctrl shift L", e);
        def(DUP_LINE, "편집", "줄(또는 선택 영역) 복제", "ctrl D", e);
        def(DEL_LINE, "편집", "줄 삭제", "ctrl shift K", e);
        def(MOVE_UP, "편집", "줄 위로 이동", "alt UP", e);
        def(MOVE_DOWN, "편집", "줄 아래로 이동", "alt DOWN", e);
        def(SELECT_STMT, "편집", "현재 문장 선택", "ctrl shift A", e);
        def(INFO, "편집", "커서 위치 테이블/컬럼 정보 보기", "F2", e);
        def(COL_MODE, "열 편집", "열 편집 모드 켜기/끄기 (켜면 끌기·Shift+방향키 = 열 선택)", "alt shift INSERT", e);
        def(COL_UP, "열 편집", "열 선택 위로 늘리기", "ctrl alt shift UP", e);
        def(COL_DOWN, "열 편집", "열 선택 아래로 늘리기", "ctrl alt shift DOWN", e);
        def(COL_LEFT, "열 편집", "열 선택 왼쪽으로 늘리기", "ctrl alt shift LEFT", e);
        def(COL_RIGHT, "열 편집", "열 선택 오른쪽으로 늘리기", "ctrl alt shift RIGHT", e);
        def(FIND, "찾기", "찾기", "ctrl F", e);
        def(REPLACE, "찾기", "바꾸기", "ctrl R", e);
        def(FIND_NEXT, "찾기", "다음 찾기", "F3", e);
        def(FIND_PREV, "찾기", "이전 찾기", "shift F3", e);
        def(GOTO_LINE, "찾기", "줄로 이동", "ctrl G", e);
        def(SAVE, "파일", "콘솔 저장", "ctrl S", e);
        def(TABLE_SEARCH, "창", "테이블 찾기", "ctrl N", g);
        def(HISTORY, "창", "실행 기록", "ctrl H", g);
        def(NEW_CONSOLE, "창", "새 콘솔 (현재 접속)", "ctrl T", g);
        def(CLOSE_CONSOLE, "창", "콘솔 닫기", "ctrl W", g);
        def(NEXT_CONSOLE, "창", "다음 콘솔", "ctrl PAGE_DOWN", g);
        def(PREV_CONSOLE, "창", "이전 콘솔", "ctrl PAGE_UP", g);
        def(NEW_CONN, "창", "새 접속", "ctrl shift N", g);
        def(FOCUS_TREE, "창", "DB 트리로 이동", "alt 1", g);
        def(FOCUS_EDITOR, "창", "에디터로 이동", "alt 2", g);
        def(THEME, "창", "라이트/다크 테마 전환", "ctrl shift D", g);
        def(SETTINGS, "창", "설정", "ctrl alt S", g);
    }

    private Keymap() {
    }

    private static void def(String id, String group, String label, String key, Scope scope) {
        Def d = new Def(id, group, label, key, scope);
        DEFS.add(d);
        BY_ID.put(id, d);
    }

    public static List<Def> defs() {
        return Collections.unmodifiableList(DEFS);
    }

    public static Def def(String id) {
        return BY_ID.get(id);
    }

    /** 현재 단축키 (없으면 null). */
    public static KeyStroke get(String id) {
        String s = custom.containsKey(id) ? custom.get(id) : BY_ID.get(id).defaultKey;
        return s == null || s.isEmpty() ? null : KeyStroke.getKeyStroke(s);
    }

    /** 현재 설정 전체 (id → 키 문자열, 없으면 ""). 설정 창의 작업용 사본. */
    public static Map<String, String> snapshot() {
        Map<String, String> m = new LinkedHashMap<>();
        for (Def d : DEFS) {
            KeyStroke k = get(d.id);
            m.put(d.id, k == null ? "" : k.toString());
        }
        return m;
    }

    /** 설정 창에서 확인을 눌렀을 때. */
    public static void apply(Map<String, String> m) {
        custom.clear();
        for (Def d : DEFS) {
            String v = m.getOrDefault(d.id, "");
            String def = d.defaultKey.isEmpty() ? "" : KeyStroke.getKeyStroke(d.defaultKey).toString();
            if (!v.equals(def)) custom.put(d.id, v);
        }
        save();
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }

    public static String defaultString(String id) {
        String d = BY_ID.get(id).defaultKey;
        return d.isEmpty() ? "" : KeyStroke.getKeyStroke(d).toString();
    }

    public static void addListener(Runnable r) {
        listeners.add(r);
    }

    public static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private static Path file() {
        return AppPaths.dataFile("keymap.properties");
    }

    public static void load() {
        custom.clear();
        Path f = file();
        if (!Files.exists(f)) return;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            return;
        }
        for (String id : p.stringPropertyNames()) {
            if (!BY_ID.containsKey(id)) continue;
            String v = p.getProperty(id).trim();
            if (v.isEmpty() || KeyStroke.getKeyStroke(v) != null) custom.put(id, v);
        }
    }

    private static void save() {
        Properties p = new Properties();
        for (Map.Entry<String, String> e : custom.entrySet()) p.setProperty(e.getKey(), e.getValue());
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            p.store(w, "DbDesk keymap (only changed keys). Empty value = no shortcut.");
        } catch (IOException ignored) {
            // 저장 실패는 무시
        }
    }

    // ------------------------------------------------------------------ 연결

    private static final String BOUND = "dbdesk.keymap.bound";

    /**
     * 컴포넌트에 단축키를 건다. 전에 이 메서드로 건 키는 먼저 지우므로, 단축키를 바꾼 뒤 다시 불러도 된다.
     */
    public static void bind(JComponent c, int condition, Map<String, Runnable> actions) {
        InputMap im = c.getInputMap(condition);
        @SuppressWarnings("unchecked")
        List<KeyStroke> old = (List<KeyStroke>) c.getClientProperty(BOUND + condition);
        if (old != null) for (KeyStroke k : old) im.remove(k);
        List<KeyStroke> now = new ArrayList<>();
        for (Map.Entry<String, Runnable> e : actions.entrySet()) {
            String name = "dbdesk." + e.getKey();
            Runnable r = e.getValue();
            c.getActionMap().put(name, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent ev) {
                    r.run();
                }
            });
            KeyStroke k = get(e.getKey());
            if (k != null) {
                im.put(k, name);
                now.add(k);
            }
        }
        c.putClientProperty(BOUND + condition, now);
    }

    // ------------------------------------------------------------------ 표시

    /** "Ctrl+Shift+Enter" 형태. */
    public static String display(KeyStroke k) {
        if (k == null) return "";
        StringBuilder sb = new StringBuilder();
        int m = k.getModifiers();
        if ((m & InputEvent.CTRL_DOWN_MASK) != 0) sb.append("Ctrl+");
        if ((m & InputEvent.ALT_DOWN_MASK) != 0) sb.append("Alt+");
        if ((m & InputEvent.SHIFT_DOWN_MASK) != 0) sb.append("Shift+");
        if ((m & InputEvent.META_DOWN_MASK) != 0) sb.append("Meta+");
        sb.append(keyName(k.getKeyCode()));
        return sb.toString();
    }

    public static String display(String id) {
        return display(get(id));
    }

    private static String keyName(int code) {
        switch (code) {
            case KeyEvent.VK_ENTER: return "Enter";
            case KeyEvent.VK_ESCAPE: return "Esc";
            case KeyEvent.VK_SPACE: return "Space";
            case KeyEvent.VK_SLASH: return "/";
            case KeyEvent.VK_BACK_SLASH: return "\\";
            case KeyEvent.VK_COMMA: return ",";
            case KeyEvent.VK_PERIOD: return ".";
            case KeyEvent.VK_SEMICOLON: return ";";
            case KeyEvent.VK_MINUS: return "-";
            case KeyEvent.VK_EQUALS: return "=";
            case KeyEvent.VK_OPEN_BRACKET: return "[";
            case KeyEvent.VK_CLOSE_BRACKET: return "]";
            case KeyEvent.VK_QUOTE: return "'";
            case KeyEvent.VK_BACK_QUOTE: return "`";
            case KeyEvent.VK_UP: return "↑";
            case KeyEvent.VK_DOWN: return "↓";
            case KeyEvent.VK_LEFT: return "←";
            case KeyEvent.VK_RIGHT: return "→";
            case KeyEvent.VK_PAGE_UP: return "PgUp";
            case KeyEvent.VK_PAGE_DOWN: return "PgDn";
            case KeyEvent.VK_INSERT: return "Insert";
            case KeyEvent.VK_DELETE: return "Delete";
            case KeyEvent.VK_BACK_SPACE: return "Backspace";
            case KeyEvent.VK_HOME: return "Home";
            case KeyEvent.VK_END: return "End";
            case KeyEvent.VK_TAB: return "Tab";
            default:
                if (code >= KeyEvent.VK_F1 && code <= KeyEvent.VK_F24) return "F" + (code - KeyEvent.VK_F1 + 1);
                if ((code >= KeyEvent.VK_0 && code <= KeyEvent.VK_9) || (code >= KeyEvent.VK_A && code <= KeyEvent.VK_Z)) {
                    return String.valueOf((char) code);
                }
                return KeyEvent.getKeyText(code);
        }
    }
}
