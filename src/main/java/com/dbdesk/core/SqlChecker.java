package com.dbdesk.core;

import com.dbdesk.core.SqlTables.TK;
import com.dbdesk.core.SqlTables.Tok;
import com.dbdesk.core.SqlWords.Ref;

import static com.dbdesk.core.SqlWords.KNOWN;
import static com.dbdesk.core.SqlWords.set;
import static com.dbdesk.core.SqlWords.up;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 입력 중인 SQL 에서 틀린 곳을 찾는다 (빨간 밑줄용).
 *
 * <p>DB 마다 다른 문법을 모두 해석하지는 않는다. 맞는 SQL 에 표시가 뜨면 쓸모가 없으므로 확실한 것만 알리고,
 * 확인할 수 없는 것(모르는 키워드, 함수 테이블, DB 링크, 아직 읽지 못한 테이블 등)은 그냥 지나간다.</p>
 */
public final class SqlChecker {

    /** 틀린 곳. start/end 는 검사한 글 기준 위치. */
    public static final class Problem {
        public final int start;
        public final int end;
        public final String message;
        /** 따옴표/괄호/주석이 닫히지 않은 것 (입력 중인 단어여도 알린다). */
        public final boolean open;

        Problem(int start, int end, String message, boolean open) {
            this.start = start;
            this.end = end;
            this.message = message;
            this.open = open;
        }

        @Override
        public String toString() {
            return start + "-" + end + " " + message;
        }
    }

    /** 테이블과 컬럼 이름 찾기. 기다리지 않고 아는 것만 답한다. */
    public interface Names {
        /** 있으면 true, 없으면 false, 모르면 null. schema 가 null 이면 현재 스키마. */
        Boolean table(String schema, String name);

        /** 컬럼 이름들 (대문자). 모르면 null. */
        Set<String> columns(String schema, String name);

        /** column 이 없는 것을 새로 읽은 목록으로 확인했는지. 아니면 다시 읽게 하고 false (방금 추가한 컬럼일 수 있다). */
        boolean confirmed(String schema, String name, String column);

        /** 이런 이름의 객체나 스키마가 있는지 (Oracle 은 괄호 없는 함수, 패키지, 시퀀스가 컬럼처럼 보인다). 모르면 null. */
        Boolean object(String name);

        /** 비슷한 테이블 이름 (없으면 null). */
        String similarTable(String schema, String name);
    }

    private SqlChecker() {
    }

    // ------------------------------------------------------------------ 전체

    /**
     * @param stmts text 를 나눈 문장들
     * @param known 이미 실행에 성공한 문장들 (검사하지 않는다)
     * @param names 문장마다 쓸 이름 찾기. null 을 돌려주면 이름은 보지 않는다
     */
    public static List<Problem> check(String text, List<SqlSplitter.Stmt> stmts, DbType t, Collection<String> known,
                                      java.util.function.Function<SqlSplitter.Stmt, Names> names) {
        List<Problem> out = new ArrayList<>();
        int open = unclosed(text, t, out);
        Set<String> created = created(stmts, t);
        for (SqlSplitter.Stmt s : stmts) {
            if (open >= 0 && s.end > open) break; // 닫히지 않은 따옴표 뒤는 어디까지가 글자인지 알 수 없다
            if (known.contains(s.sql)) continue;
            new Statement(s, t, created, out).check(names.apply(s));
            if (out.size() >= 200) break;
        }
        return out;
    }

    /** 닫히지 않은 따옴표나 주석이 시작하는 곳. 없으면 -1. */
    private static int unclosed(String text, DbType t, List<Problem> out) {
        String s = text + " "; // 끝까지 닫히지 않았으면 이 공백까지 삼킨다
        List<Integer> multi = new ArrayList<>(); // 여러 줄에 걸친 문자열
        int bad = firstUnclosed(s, 0, t, multi);
        if (bad < 0) return -1;
        // 따옴표 하나를 빠뜨리면 뒤의 짝이 모두 어긋나 맨 끝 따옴표가 남는다. 그 줄에서 닫혔다고 보면 나머지가 맞아떨어지는 첫 문자열이 범인이다.
        for (int i = 0; i < Math.min(multi.size(), 30); i++) {
            int le = s.indexOf('\n', multi.get(i));
            if (firstUnclosed(s, le, t, null) < 0) {
                bad = multi.get(i);
                break;
            }
        }
        int e = text.indexOf('\n', bad);
        if (e < 0) e = text.length();
        while (e > bad + 1 && Character.isWhitespace(text.charAt(e - 1))) e--;
        char c = text.charAt(bad);
        String what = c == '/' ? "주석(/*)이" : c == '"' || c == '`' ? "따옴표(" + c + ")가" : c == '$' ? "$$ 문자열이" : "작은따옴표(')가";
        out.add(new Problem(bad, e, what + " 닫히지 않았습니다.", true));
        return bad;
    }

    private static int firstUnclosed(String s, int from, DbType t, List<Integer> multi) {
        int i = from;
        int n = s.length();
        while (i < n) {
            SqlLexer.Kind k = SqlLexer.kindAt(s, i, t);
            if (k == null) {
                i++;
                continue;
            }
            int e = Math.max(SqlLexer.skip(s, i, t), i + 1);
            if (k != SqlLexer.Kind.LINE_COMMENT) {
                if (e >= n) return i;
                if (multi != null && k != SqlLexer.Kind.BLOCK_COMMENT && s.charAt(i) != '$') {
                    int nl = s.indexOf('\n', i);
                    if (nl >= 0 && nl < e) multi.add(i);
                }
            }
            i = e;
        }
        return -1;
    }

    /** 이 글 안에서 만드는 테이블/뷰 이름 (대문자). 아직 실행하지 않았어도 없는 테이블로 보지 않는다. */
    private static Set<String> created(List<SqlSplitter.Stmt> stmts, DbType t) {
        Set<String> out = new HashSet<>();
        for (SqlSplitter.Stmt s : stmts) out.addAll(createdNames(s.sql, t));
        return out;
    }

    /** CREATE TABLE / VIEW 문이 만드는 이름 (대문자). 아니면 빈 목록. */
    public static List<String> createdNames(String sql, DbType t) {
        String w = SqlTables.firstWord(sql);
        if (!w.equals("CREATE") && !w.equals("ALTER") && !w.equals("RENAME") && !w.equals("SELECT")) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        List<Tok> toks = SqlTables.lex(sql, t);
        for (int i = 0; i + 1 < toks.size(); i++) {
            Tok k = toks.get(i);
            // CREATE TABLE x, CREATE VIEW x, RENAME a TO x, SELECT ... INTO x
            if (w.equals("CREATE") ? !k.word("TABLE") && !k.word("VIEW") : w.equals("SELECT") ? !k.word("INTO") : !k.word("TO")) continue;
            int j = i + 1;
            while (j < toks.size() && (toks.get(j).word("IF") || toks.get(j).word("NOT") || toks.get(j).word("EXISTS")
                    || toks.get(j).word("TEMP") || toks.get(j).word("TEMPORARY") || toks.get(j).word("TABLE"))) j++;
            while (j + 2 < toks.size() && toks.get(j + 1).sym('.')) j += 2;
            if (j < toks.size() && toks.get(j).kind != TK.SYMBOL) out.add(up(toks.get(j).text));
            if (w.equals("CREATE")) break;
        }
        return out;
    }

    // ------------------------------------------------------------------ 단어 목록

    /** 문장을 시작할 수 있는 단어. */
    private static final Set<String> STARTERS = set("SELECT INSERT UPDATE DELETE MERGE WITH CREATE ALTER DROP TRUNCATE COMMENT GRANT REVOKE "
            + "COMMIT ROLLBACK SAVEPOINT SET SHOW DESC DESCRIBE EXPLAIN CALL EXEC EXECUTE BEGIN DECLARE USE LOCK UNLOCK ANALYZE ANALYSE REPLACE "
            + "VALUES TABLE RENAME FLUSH KILL OPTIMIZE REPAIR CHECK CHECKSUM LOAD PURGE FLASHBACK AUDIT NOAUDIT START STOP PREPARE DEALLOCATE DO "
            + "HANDLER RESET VACUUM REINDEX CLUSTER COPY LISTEN NOTIFY UNLISTEN DISCARD REFRESH REASSIGN SECURITY IMPORT FETCH CLOSE OPEN MOVE "
            + "CHECKPOINT END ABORT RELEASE SIGNAL RESIGNAL GET HELP INSTALL UNINSTALL CHANGE BINLOG CACHE SHUTDOWN XA ASSOCIATE DISASSOCIATE "
            + "IF WHILE LOOP CASE RETURN FOR BACKUP SCRIPT RUNSCRIPT ADMINISTER VALIDATE "
            // 다른 툴의 명령. 실행은 안 되지만 스크립트에 흔해서 표시하지 않는다
            + "DELIMITER PROMPT SPOOL SOURCE CONNECT CONN DISCONNECT EXIT QUIT DEFINE UNDEFINE VARIABLE VAR PRINT COLUMN COL ACCEPT WHENEVER "
            + "HOST TTITLE BTITLE BREAK COMPUTE CLEAR REM REMARK PAUSE STARTUP ARCHIVE");

    /** 자리로 보아 이름일 수 없을 때, 이 단어의 오타인지 본다. */
    private static final String[] CLAUSES = {"FROM", "WHERE", "AND", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "CROSS", "HAVING", "UNION",
            "VALUES", "INTO", "BETWEEN", "LIKE", "THEN", "ELSE", "WHEN", "LIMIT", "OFFSET", "INTERSECT", "MINUS", "EXCEPT"};

    /** 값이 와야 할 자리에 올 수 없는 단어. */
    private static final Set<String> CLAUSE_START = set("FROM WHERE AND OR GROUP ORDER HAVING UNION INTERSECT EXCEPT THEN");

    private static final Set<String> OPAQUE = set("PIVOT UNPIVOT MODEL MATCH_RECOGNIZE SYSTEM_TIME TABLESAMPLE");

    // ------------------------------------------------------------------ 문장 하나

    private static final class Statement extends SqlWords {
        final Set<String> created;
        final List<Problem> out;
        final int before;

        Statement(SqlSplitter.Stmt s, DbType db, Set<String> created, List<Problem> out) {
            super(s, db);
            this.created = created;
            this.out = out;
            this.before = out.size();
        }

        void add(int from, int to, String msg) {
            add(from, to, msg, false);
        }

        void add(int from, int to, String msg, boolean open) {
            out.add(new Problem(s.start + toks.get(from).pos, s.start + toks.get(to).end, msg, open));
        }

        boolean ok() {
            return out.size() == before;
        }

        void check(Names names) {
            if (n == 0) return;
            parens();
            String w = first();
            if (w == null || !ok()) return;
            if (!STARTERS.contains(w)) {
                int i = 0;
                while (at(i).sym('(')) i++;
                String like = typo(w, STARTERS_LIKELY);
                add(i, i, like != null ? like + " 의 오타로 보입니다." : KNOWN.contains(w)
                        ? "SQL 문장이 " + w + " 로 시작할 수 없습니다. 빈 줄이 있는 문장은 세미콜론(;)으로 끝내야 한 문장으로 봅니다."
                        : "SQL 문장을 시작하는 말이 아닙니다: " + at(i).text);
                return;
            }
            switch (w) {
                case "SELECT": case "INSERT": case "UPDATE": case "DELETE": case "MERGE": case "WITH": case "REPLACE":
                    break;
                default:
                    return;
            }
            words();
            if (ok() && names != null) names(names, w);
        }

        void parens() {
            Deque<Integer> st = new ArrayDeque<>();
            for (int i = 0; i < n; i++) {
                Tok k = toks.get(i);
                if (k.sym('(')) st.push(i);
                else if (k.sym(')')) {
                    if (st.isEmpty()) {
                        add(i, i, "여는 괄호가 없습니다.", true);
                        return;
                    }
                    st.pop();
                }
            }
            if (!st.isEmpty()) add(st.peekLast(), st.peekLast(), "닫는 괄호가 없습니다.", true);
        }

        // -------------------------------------------------------------- 키워드와 자리

        void words() {
            for (int i = 0; i < n; i++) {
                Tok k = toks.get(i);
                Tok p = at(i - 1);
                Tok x = at(i + 1);
                if (k.kind == TK.WORD && !p.sym('.') && !x.sym('.') && !k.text.isEmpty() && ascii(k.text)) {
                    String u = up(k.text);
                    if (!KNOWN.contains(u)) {
                        String like = null;
                        if (x.word("BY") && !u.equals("SORT") && !u.equals("DISTRIBUTE")) like = typo(u, "GROUP", "ORDER", "PARTITION", "CONNECT");
                        else if (valueEnd(i - 1) && (valueStart(i + 1) || x.sym('('))) like = typo(u, CLAUSES);
                        else if ((p.word("LEFT") || p.word("RIGHT") || p.word("INNER") || p.word("OUTER") || p.word("CROSS") || p.word("FULL"))
                                && x.kind != TK.OTHER) like = typo(u, "JOIN", "OUTER");
                        else if (p.sym('(') && (valueStart(i + 1) || x.text.equals("*"))) like = typo(u, "SELECT");
                        if (like != null) {
                            add(i, i, like + " 의 오타로 보입니다.");
                            return;
                        }
                    }
                }
                if (p.sym('.')) continue; // t.order 처럼 점 뒤에는 키워드도 이름으로 쓸 수 있다
                if (k.sym(',')) {
                    if (x.word("FROM") || x.word("WHERE") || x.word("GROUP") || x.word("ORDER") || x.word("HAVING") || x.word("UNION")) {
                        add(i, i, "쉼표 뒤에 " + up(x.text) + " 이(가) 올 수 없습니다. 쉼표를 지우거나 항목을 넣으세요.");
                    } else if (x.sym(',') || x.sym(')')) {
                        add(i, i, "쉼표 뒤에 항목이 없습니다.");
                    }
                } else if (k.kind == TK.OTHER && (k.text.equals("=") || k.text.equals("<") || k.text.equals(">"))) {
                    if (clause(x) || x.sym(')') || x.sym(',')) {
                        int a = operator(i);
                        add(a, i, "'" + s.sql.substring(at(a).pos, k.end) + "' 뒤에 값이 없습니다.");
                    }
                } else if (k.word("WHERE") || k.word("AND") || k.word("OR") || k.word("HAVING") || k.word("ON")) {
                    if (clause(x) || x.sym(')')) add(i, i, up(k.text) + " 뒤에 조건이 없습니다.");
                } else if (k.word("SELECT")) {
                    if (x.sym(',') || x.word("FROM") && db != DbType.POSTGRESQL) add(i, i, "SELECT 뒤에 조회할 컬럼이 없습니다.");
                } else if (k.word("FROM") && !p.word("DISTINCT")) {
                    if (x.word("WHERE") || x.word("GROUP") || x.word("ORDER") || x.sym(',') || x.sym(')')) add(i, i, "FROM 뒤에 테이블이 없습니다.");
                } else if ((k.word("GROUP") || k.word("ORDER")) && !p.word("AS")) {
                    boolean by = x.word("BY") || x.word("SIBLINGS") || x.sym('(') || x == NONE;
                    if (!by && (valueStart(i + 1) || x.sym(',')) && (p.sym('(') || valueEnd(i - 1))) add(i, i, up(k.text) + " 뒤에 BY 가 없습니다.");
                }
                if (!ok()) return;
            }
        }

        boolean clause(Tok k) {
            return k.kind == TK.WORD && CLAUSE_START.contains(up(k.text));
        }

        /** i 에서 끝나는 연산자(=, <=, <> 등)의 첫 글자 위치. */
        int operator(int i) {
            int a = i;
            while (at(a - 1).kind == TK.OTHER && "<>!=:".contains(at(a - 1).text) && at(a - 1).end == at(a).pos) a--;
            return a;
        }

        // -------------------------------------------------------------- 테이블과 컬럼 이름

        void names(Names names, String verb) {
            ctes();
            tables(verb);
            for (Ref r : refs) {
                if (r.derived || r.schema == null && (r.name.equalsIgnoreCase("DUAL") || created.contains(up(r.name)))) continue;
                if (r.schema != null && created.contains(up(r.name))) continue;
                if (!Boolean.FALSE.equals(names.table(r.schema, r.name))) continue;
                String like = names.similarTable(r.schema, r.name);
                out.add(new Problem(s.start + r.tok.pos, s.start + r.tok.end, "테이블이나 뷰를 찾을 수 없습니다: " + r.name
                        + (like == null ? "" : "  (" + like + " 인가요?)"), false));
            }
            for (int i = 0; i < n; i++) if (toks.get(i).kind == TK.WORD && OPAQUE.contains(up(toks.get(i).text))) opaque = true;
            columns(names);
        }

        void columns(Names names) {
            // 별칭: 컬럼이 올 수 없는 자리에 있는 단어는 모두 이 문장이 만든 이름으로 본다
            for (int i = 0; i < n; i++) {
                Tok k = toks.get(i);
                if (done.contains(i) || k.kind != TK.WORD && k.kind != TK.QUOTED || at(i - 1).sym('.') || at(i + 1).sym('.')) continue;
                if (!valueSlot(i)) {
                    defined.add(up(k.text));
                    if (at(i - 1).sym(')') || at(i - 1).word("AS") && at(i - 2).sym(')')) subAliases.add(up(k.text));
                    if (at(i + 1).sym('(') && !known(k) && (at(i - 1).word("AS") || at(i - 1).sym(')'))) defineList(i + 1); // ) x (a, b)
                }
            }
            if (refs.isEmpty()) return;
            Set<String> all = opaque ? null : union(names);
            for (int i = 0; i < n; i++) {
                Tok k = toks.get(i);
                if (done.contains(i) || k.kind != TK.WORD && k.kind != TK.QUOTED || at(i - 1).sym('.')) continue;
                if (at(i + 1).sym('.')) {
                    if (valueSlot(i) || at(i - 1).word("FROM") || at(i - 1).word("UPDATE")) qualified(i, names); // CAST(x AS sys.t) 등은 빼고
                } else if (all != null && k.kind == TK.WORD && valueSlot(i) && !known(k) && !number(k) && !callOrLabel(i) && identifier(k.text)) {
                    String u = up(k.text);
                    if (defined.contains(u) || all.contains(u) || u.startsWith("SQL_TSI_") || !confirmed(names, u)) continue;
                    if (db == DbType.ORACLE && !Boolean.FALSE.equals(names.object(u))) continue;
                    missing(i, k, all, onlyTable());
                }
            }
        }

        void qualified(int i, Names names) {
            List<Integer> parts = new ArrayList<>();
            parts.add(i);
            int j = i;
            while (at(j + 1).sym('.') && (at(j + 2).kind == TK.WORD || at(j + 2).kind == TK.QUOTED)) {
                j += 2;
                parts.add(j);
            }
            Tok p = at(i - 1);
            if (p.kind == TK.OTHER && ":@$&#{?".contains(p.text)) return; // 바인드 변수 등
            if (number(at(i))) return; // 1.5
            boolean star = at(j + 1).sym('.') && at(j + 2).text.equals("*");
            boolean call = at(j + 1).sym('(') && !at(j + 2).text.equals("+") || at(j + 1).text.equals("@");
            if (call || parts.size() > 3 || star && parts.size() > 1) return;
            Tok col = at(j);
            if (parts.size() == 3) {
                for (Ref r : refs) {
                    if (r.schema != null && r.schema.equalsIgnoreCase(at(i).text) && r.name.equalsIgnoreCase(at(i + 2).text)) {
                        check(j, col, Collections.singletonList(r), names);
                        return;
                    }
                }
                return;
            }
            String q = at(i).text;
            List<Ref> hit = new ArrayList<>();
            for (Ref r : refs) if (q.equalsIgnoreCase(r.alias) || q.equalsIgnoreCase(r.name)) hit.add(r);
            if (!hit.isEmpty()) {
                // 하위 조회의 별칭으로도 쓰였으면 어느 쪽인지 알 수 없다
                if (!star && !subAliases.contains(up(q))) check(j, col, hit, names);
                return;
            }
            if (opaque || defined.contains(up(q)) || known(at(i)) || !star && (col.word("NEXTVAL") || col.word("CURRVAL"))) return;
            if (db == DbType.ORACLE && !Boolean.FALSE.equals(names.object(up(q)))) return; // 패키지, 스키마
            for (Ref r : refs) if (r.derived) return;
            add(i, i, "이 문장에 없는 테이블이나 별칭입니다: " + q);
        }

        void check(int i, Tok col, List<Ref> hit, Names names) {
            if (known(col)) return;
            Set<String> all = new LinkedHashSet<>();
            for (Ref r : hit) {
                Set<String> c = r.derived ? null : names.columns(r.schema, r.name);
                if (c == null) return;
                all.addAll(c);
            }
            if (all.contains(up(col.text))) return;
            for (Ref r : hit) if (!names.confirmed(r.schema, r.name, up(col.text))) return;
            missing(i, col, all, hit.size() == 1 ? hit.get(0).name : null);
        }

        void missing(int i, Tok k, Set<String> all, String table) {
            String like = near(up(k.text), all.toArray(new String[0]));
            add(i, i, "컬럼을 찾을 수 없습니다: " + k.text + (table == null ? "" : " (" + table + ")") + (like == null ? "" : "  (" + like + " 인가요?)"));
        }

        String onlyTable() {
            return refs.size() == 1 ? refs.get(0).name : null;
        }

        /** 이 문장에 나온 모든 테이블의 컬럼. 하나라도 모르면 null. */
        Set<String> union(Names names) {
            Set<String> all = new LinkedHashSet<>();
            for (Ref r : refs) {
                if (r.derived) continue; // WITH 안의 테이블이 따로 들어 있다
                if (r.name.equalsIgnoreCase("DUAL")) continue;
                Set<String> c = names.columns(r.schema, r.name);
                if (c == null) return null;
                all.addAll(c);
            }
            return all;
        }

        boolean confirmed(Names names, String column) {
            boolean ok = true;
            for (Ref r : refs) if (!r.derived && !r.name.equalsIgnoreCase("DUAL") && !names.confirmed(r.schema, r.name, column)) ok = false;
            return ok;
        }
    }

    /** 오타인지 볼 문장 시작 단어. */
    private static final String[] STARTERS_LIKELY = {"SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH", "CREATE", "ALTER", "DROP", "TRUNCATE",
            "COMMIT", "ROLLBACK", "GRANT", "REVOKE", "EXPLAIN", "CALL", "SHOW", "DESCRIBE"};

    // ------------------------------------------------------------------ 비슷한 단어

    private static boolean ascii(String s) {
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) return false;
        return true;
    }

    private static boolean identifier(String s) {
        for (int i = 0; i < s.length(); i++) if (!Character.isLetterOrDigit(s.charAt(i)) && s.charAt(i) != '_') return false;
        return true;
    }

    /** 이름 중 w 를 잘못 친 것으로 보이는 것 (가장 가까운 것). 없으면 null. */
    public static String near(String w, String... names) {
        return nearest(w, names, false);
    }

    /** 문장을 시작하는 단어의 오타이면 원래 단어, 아니면 null. */
    static String starterTypo(String w) {
        return typo(w, STARTERS_LIKELY);
    }

    /** 키워드의 오타인지. 짧은 단어는 별칭과 헷갈리기 쉬워 글자 순서만 바뀐 경우만 본다 (ADN -> AND). */
    private static String typo(String w, String... words) {
        return nearest(w, words, true);
    }

    private static String nearest(String w, String[] words, boolean strict) {
        String best = null;
        int min = 99;
        for (String c : words) {
            if (Math.abs(c.length() - w.length()) > 2 || c.equals(w)) continue;
            int d = distance(w, c);
            int max = c.length() >= 6 ? 2 : c.length() >= 3 ? 1 : 0;
            if (strict && c.length() <= 3) {
                char[] a = w.toCharArray();
                char[] b = c.toCharArray();
                Arrays.sort(a);
                Arrays.sort(b);
                if (!Arrays.equals(a, b)) continue;
            }
            if (d <= max && d < min) {
                min = d;
                best = c;
            }
        }
        return best;
    }

    /** 글자를 넣고 빼고 바꾸고 이웃끼리 뒤바꾼 횟수. */
    static int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int c = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + c);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }
}
