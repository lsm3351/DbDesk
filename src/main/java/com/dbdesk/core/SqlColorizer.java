package com.dbdesk.core;

import com.dbdesk.core.SqlTables.TK;
import com.dbdesk.core.SqlTables.Tok;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static com.dbdesk.core.SqlWords.set;
import static com.dbdesk.core.SqlWords.up;

/**
 * SQL 의 단어를 종류별로 나눈다 (에디터 색칠용). 구분은 DataGrip 을 따른다: 키워드(타입 포함), 함수, 컬럼, 문자열, 숫자, 주석이 따로고,
 * 테이블·별칭·스키마·바인드 변수는 보통 글자다. 하위 조회 안에서 쓴 바깥 조회의 컬럼은 따로 구분한다.
 *
 * <p>DB 에 묻지 않고 단어가 놓인 자리만 보고 정한다. 그래서 없는 컬럼도 컬럼 색이 된다 (틀린 것은 빨간 밑줄로 알린다).</p>
 */
public final class SqlColorizer {

    public enum Kind { PLAIN, KEYWORD, FUNCTION, COLUMN, OUTER_COLUMN, STRING, NUMBER, COMMENT }

    /** 단어 하나 [start, end). */
    public static final class Span {
        public final int start;
        public final int end;
        public final Kind kind;

        Span(int start, int end, Kind kind) {
            this.start = start;
            this.end = end;
            this.kind = kind;
        }
    }

    private SqlColorizer() {
    }

    /** 앞에서부터 차례로, 겹치지 않게. 빈칸과 기호는 들어 있지 않다. */
    public static List<Span> classify(String text, DbType t, boolean blankLineDelimits) {
        List<Span> out = new ArrayList<>();
        int i = 0;
        int n = text.length();
        while (i < n) { // 문자열과 주석
            SqlLexer.Kind k = SqlLexer.kindAt(text, i, t);
            if (k == null) {
                i++;
                continue;
            }
            int e = Math.min(n, Math.max(SqlLexer.skip(text, i, t), i + 1));
            if (k == SqlLexer.Kind.LINE_COMMENT || k == SqlLexer.Kind.BLOCK_COMMENT) out.add(new Span(i, e, Kind.COMMENT));
            else if (k == SqlLexer.Kind.STRING) string(text, i, e, t, out);
            else if (text.charAt(i) == '"' && t == DbType.MARIADB) out.add(new Span(i, e, Kind.STRING));
            i = e;
        }
        for (SqlSplitter.Stmt s : SqlSplitter.split(text, t, blankLineDelimits)) {
            if (!BLOCK.matcher(SqlComments.stripLeading(s.sql, t)).find()) statement(s, t, new HashSet<>(), out);
            else if (t == DbType.POSTGRESQL) new Words(s, t, new HashSet<>(), true).emit(out); // 본문은 $$ 문자열로 따로 칠했다
            else block(s, t, new HashSet<>(), out);
        }
        out.sort(Comparator.comparingInt(x -> x.start));
        return out;
    }

    private static final Pattern BLOCK = Pattern.compile("^(BEGIN|DECLARE)\\b|^CREATE\\b[^;(]*?\\b(PROCEDURE|FUNCTION|PACKAGE|TRIGGER|TYPE|EVENT)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE = Pattern.compile("\\b(BEGIN|DECLARE|RETURN|SELECT|INSERT|UPDATE|DELETE)\\b", Pattern.CASE_INSENSITIVE);

    /** 문자열. PostgreSQL 의 $$ 본문은 함수 코드이므로 안쪽을 SQL 로 칠한다. */
    private static void string(String text, int s, int e, DbType t, List<Span> out) {
        int body = text.charAt(s) == '$' ? text.indexOf('$', s + 1) + 1 : 0;
        int tail = e - (body - s);
        if (body <= 0 || tail < body || !CODE.matcher(text.substring(body, tail)).find()) {
            out.add(new Span(s, e, Kind.STRING));
            return;
        }
        out.add(new Span(s, body, Kind.STRING));
        String code = text.substring(body, tail);
        List<Span> in = new ArrayList<>();
        int i = 0;
        while (i < code.length()) {
            SqlLexer.Kind k = SqlLexer.kindAt(code, i, t);
            int x = k == null ? i + 1 : Math.min(code.length(), Math.max(SqlLexer.skip(code, i, t), i + 1));
            if (k == SqlLexer.Kind.STRING) in.add(new Span(i, x, Kind.STRING));
            else if (k != null && k != SqlLexer.Kind.QUOTED_IDENT) in.add(new Span(i, x, Kind.COMMENT));
            i = x;
        }
        String head = text.substring(text.lastIndexOf(';', s) + 1, s); // CREATE FUNCTION f(x int) ... AS
        Set<String> args = new HashSet<>();
        List<Tok> h = SqlTables.lex(head, t);
        for (int j = 1; j + 1 < h.size(); j++) if ((h.get(j - 1).sym('(') || h.get(j - 1).sym(',')) && h.get(j + 1).kind == TK.WORD) args.add(up(h.get(j).text));
        block(new SqlSplitter.Stmt(0, code.length(), code), t, args, in);
        for (Span x : in) out.add(new Span(x.start + body, x.end + body, x.kind));
        out.add(new Span(tail, e, Kind.STRING));
    }

    // ------------------------------------------------------------------ 프로시저 등

    private static final Set<String> DML = set("SELECT INSERT UPDATE DELETE MERGE WITH");
    private static final Set<String> BEFORE_DML = set("BEGIN THEN ELSE LOOP DECLARE IS AS DO QUERY EXECUTE PERFORM");

    /** PL/SQL 블록: 세미콜론마다 잘라, 안에 든 SQL 은 보통 문장처럼 보고 나머지는 변수와 함수만 가른다. */
    private static void block(SqlSplitter.Stmt s, DbType t, Set<String> vars, List<Span> out) {
        List<Tok> toks = SqlTables.lex(s.sql, t);
        List<int[]> parts = new ArrayList<>(); // {시작 토큰, 끝 토큰, SQL 이면 1}
        int from = 0;
        int depth = 0;
        boolean dml = false;
        for (int i = 0; i < toks.size(); i++) {
            Tok k = toks.get(i);
            if (k.sym('(')) depth++;
            else if (k.sym(')')) depth = Math.max(0, depth - 1);
            if (k.text.equals(";") && k.kind == TK.OTHER) {
                parts.add(new int[]{from, i, dml ? 1 : 0});
                from = i + 1;
                depth = 0;
                dml = false;
            } else if (!dml && depth == 0 && k.kind == TK.WORD && DML.contains(up(k.text))
                    && (i == from || toks.get(i - 1).kind == TK.WORD && BEFORE_DML.contains(up(toks.get(i - 1).text)))) {
                if (i > from) parts.add(new int[]{from, i, 0});
                from = i;
                dml = true;
            }
        }
        if (from < toks.size()) parts.add(new int[]{from, toks.size(), dml ? 1 : 0});

        for (int[] p : parts) { // 선언한 변수와 인자를 모은다 (컬럼과 가르려고)
            if (p[2] == 1) continue;
            for (int i = p[0]; i + 1 < p[1]; i++) {
                Tok k = toks.get(i);
                Tok b = i > p[0] ? toks.get(i - 1) : null;
                boolean lead = b == null || b.sym('(') || b.sym(',') || b.word("DECLARE") || b.word("IS") || b.word("AS") || b.word("FOR");
                if (lead && k.kind == TK.WORD && !SqlWords.KNOWN.contains(up(k.text)) && toks.get(i + 1).kind == TK.WORD) vars.add(up(k.text));
            }
        }
        for (int[] p : parts) {
            if (p[0] >= p[1]) continue;
            int a = toks.get(p[0]).pos;
            int e = toks.get(p[1] - 1).end;
            SqlSplitter.Stmt x = new SqlSplitter.Stmt(s.start + a, s.start + e, s.sql.substring(a, e));
            if (p[2] == 1) statement(x, t, vars, out);
            else new Words(x, t, vars, true).emit(out);
        }
    }

    private static void statement(SqlSplitter.Stmt s, DbType t, Set<String> vars, List<Span> out) {
        new Words(s, t, vars, false).emit(out);
    }

    // ------------------------------------------------------------------ 단어 종류

    /** 키워드이면서 괄호가 붙으면 함수인 것. */
    private static final Set<String> CALLABLE = set("CAST CONVERT EXTRACT TRIM REPLACE LEFT RIGHT MOD IF DATE TIME TIMESTAMP YEAR MONTH DAY HOUR MINUTE "
            + "SECOND WEEK QUARTER MICROSECOND USER DATABASE SCHEMA REPEAT FORMAT POSITION OVERLAY GROUPING DENSE_RANK COLLECT TREAT UNNEST TRUNCATE "
            + "VALUE UUID CHAR CHARSET COLLATION NORMALIZE CURRENT_DATE CURRENT_TIME CURRENT_TIMESTAMP CURRENT_USER LOCALTIME LOCALTIMESTAMP SYSDATE "
            + "SESSION_USER SYSTEM_USER UTC_DATE UTC_TIME UTC_TIMESTAMP NEXTVAL CURRVAL XMLTYPE LAST FIRST");

    /** 괄호 없이 쓰는 함수. */
    private static final Set<String> BARE_CALL = set("SYSDATE SYSTIMESTAMP SESSIONTIMEZONE DBTIMEZONE");

    /** 컬럼처럼 쓰는 것. */
    private static final Set<String> PSEUDO = set("ROWNUM ROWID LEVEL ORA_ROWSCN CONNECT_BY_ISLEAF CONNECT_BY_ISCYCLE COLUMN_VALUE CTID XMIN XMAX CMIN CMAX TABLEOID");

    /** 키워드지만 컬럼 이름으로도 흔한 것. 컬럼 자리에 있으면 컬럼으로 본다. */
    private static final Set<String> ALSO_NAME = set("TYPE VALUE YEAR MONTH DAY HOUR MINUTE SECOND WEEK QUARTER COMMENT MODE POSITION PATH LANGUAGE OWNER "
            + "CONTENT STATISTICS PERIOD FORMAT QUERY ACTION ACCESS SIZE LINK SESSION DOCUMENT LINES OPTION OPTIONS SEQUENCE STATEMENT CONDITION OBJECT "
            + "PACKAGE DOMAIN CATALOG LAST FIRST NEXT CLOSE OPEN");

    /** 바로 뒤에 테이블 등 객체 이름이 오는 단어. */
    private static final Set<String> BEFORE_OBJECT = set("TABLE VIEW INDEX REFERENCES SEQUENCE SYNONYM TRIGGER TRUNCATE CONSTRAINT INTO JOIN USE DESC DESCRIBE "
            + "TABLESPACE DATABASE SCHEMA PACKAGE BODY TYPE COLLATE PARTITION");

    private static final Set<String> DDL = set("CREATE ALTER DROP TRUNCATE COMMENT GRANT REVOKE RENAME ANALYZE LOCK");

    private static final class Words extends SqlWords {
        final Set<String> vars;
        /** SQL 이 아닌 프로그램 부분 (IF, 대입 등). 이름은 변수로 본다. */
        final boolean code;
        final boolean ddl;
        final Set<String> aliases = new HashSet<>();
        final String[] clause;

        Words(SqlSplitter.Stmt s, DbType db, Set<String> vars, boolean code) {
            super(s, db);
            this.vars = vars;
            this.code = code;
            String w = first();
            this.ddl = w != null && DDL.contains(w);
            this.clause = new String[n];
            ctes();
            tables(w == null ? "" : w);
            clauses();
            for (int i = 0; i < n; i++) {
                Tok k = toks.get(i);
                if (name(k) && !known(k) && !at(i - 1).sym('.') && !at(i + 1).sym('.') && !valueSlot(i)
                        && (at(i - 1).word("AS") || valueEnd(i - 1))) aliases.add(up(k.text));
            }
        }

        boolean name(Tok k) {
            return k.kind == TK.WORD && !number(k) || k.kind == TK.QUOTED && !string(k);
        }

        /** 토큰마다 속한 절 (같은 괄호 안에서 가장 가까운 앞의 SELECT, FROM, WHERE, ORDER ...). */
        void clauses() {
            java.util.Map<Frame, String> now = new java.util.HashMap<>();
            for (int i = 0; i < n; i++) {
                Tok k = toks.get(i);
                Frame f = frames[i];
                if (f == null) continue;
                if (k.kind == TK.WORD && !at(i - 1).sym('.')) {
                    String u = up(k.text);
                    if (u.equals("SELECT") || u.equals("FROM") || u.equals("WHERE") || u.equals("SET") || u.equals("ORDER") && at(i + 1).word("BY")
                            || u.equals("GROUP") && at(i + 1).word("BY") || u.equals("HAVING")) now.put(f, u);
                }
                String c = now.get(f);
                for (Frame p = f.parent; c == null && p != null && !f.query; p = p.parent) c = now.get(p); // 함수 괄호 안은 바깥 절
                clause[i] = c;
            }
        }

        void emit(List<Span> out) {
            for (int i = 0; i < n; i++) {
                Tok k = toks.get(i);
                Kind kind;
                if (k.kind == TK.WORD || k.kind == TK.QUOTED) {
                    if (string(k)) continue; // 문자열은 따로 넣었다
                    kind = kind(i);
                } else if (k.sym('.') && number(at(i + 1)) && at(i + 1).pos == k.end && !name(at(i - 1))) {
                    kind = Kind.NUMBER; // 1.5 의 점
                } else {
                    continue;
                }
                out.add(new Span(s.start + k.pos, s.start + k.end, kind));
            }
        }

        boolean call(int i) {
            return at(i + 1).sym('(') && !at(i + 2).text.equals("+"); // (+) 는 Oracle 아우터 조인
        }

        Kind kind(int i) {
            Tok k = at(i);
            Tok p = at(i - 1);
            if (number(k)) return Kind.NUMBER;
            if (tableToks.contains(i)) return Kind.PLAIN;
            boolean known = known(k);
            if (p != NONE && p.kind == TK.OTHER && p.end == k.pos && ":@&?{$".contains(p.text)) { // :id, @x, &x, #{x} 는 변수, ::type 은 타입
                boolean cast = p.text.equals(":") && at(i - 2).text.equals(":") && at(i - 2).end == p.pos;
                return cast && known ? Kind.KEYWORD : Kind.PLAIN;
            }
            if (at(i + 1).sym('.')) return Kind.PLAIN; // 별칭, 스키마, 패키지
            if (p.sym('.')) return afterDot(i);
            if (done.contains(i) && !known) {
                if (skipped.contains(i) && ddl) return Kind.COLUMN; // PRIMARY KEY (id)
                return call(i) ? Kind.FUNCTION : Kind.PLAIN;
            }
            boolean slot = valueSlot(i);
            if (k.kind == TK.QUOTED) return slot && !objectAfter(i) && !aliasUse(i) ? Kind.COLUMN : Kind.PLAIN;
            String u = up(k.text);
            if (known) {
                if (call(i)) return CALLABLE.contains(u) && (slot || code || done.contains(i) || p.word("FROM")) ? Kind.FUNCTION : Kind.KEYWORD;
                if (BARE_CALL.contains(u)) return Kind.FUNCTION;
                if (PSEUDO.contains(u) && !ddl) return Kind.COLUMN;
                boolean unit = p.sym('(') && at(i - 2).kind == TK.WORD && up(at(i - 2).text).startsWith("TIMESTAMP"); // TIMESTAMPDIFF(MONTH, ...)
                if (ALSO_NAME.contains(u) && slot && !code && !unit && !label(i) && !valueStart(i + 1)) return Kind.COLUMN;
                return Kind.KEYWORD;
            }
            if (call(i)) {
                if (p.sym(')') || p.word("AS") || objectAfter(i)) return Kind.PLAIN; // ) x (a, b), CREATE TABLE emp (, REFERENCES dept (
                return Kind.FUNCTION;
            }
            if (p.word("PROCEDURE") || p.word("FUNCTION") || p.word("CALL") || p.word("EXEC") || p.word("EXECUTE")) return Kind.FUNCTION;
            if (code || vars.contains(u) || objectAfter(i)) return Kind.PLAIN;
            if (p.word("COLUMN") || ddl && (p.word("ADD") || p.word("MODIFY") || p.word("CHANGE") || p.word("TO") && at(i - 3).word("COLUMN"))) return Kind.COLUMN;
            if (slot || p.word("FROM") || p.word("UPDATE") && i > 1) return label(i) || aliasUse(i) ? Kind.PLAIN : Kind.COLUMN;
            return Kind.PLAIN;
        }

        /** 이름 => 값 처럼 이름표로 쓴 것, EXTRACT(YEAR FROM x) 의 YEAR. */
        boolean label(int i) {
            Tok x = at(i + 1);
            return x.text.equals("=") && at(i + 2).text.equals(">") && x.end == at(i + 2).pos
                    || x.text.equals(":") && at(i + 2).text.equals("=") || x.word("FROM") && at(i - 1).sym('(') && !frames(i).query;
        }

        private Frame frames(int i) {
            return frames[i] == null ? new Frame(null) : frames[i];
        }

        /** 앞 단어로 보아 테이블 등 객체 이름이 오는 자리인지. */
        boolean objectAfter(int i) {
            Tok p = at(i - 1);
            if (p.kind != TK.WORD || at(i - 2).sym('.')) return false;
            String u = up(p.text);
            if (BEFORE_OBJECT.contains(u)) return true;
            return ddl && (u.equals("ON") || u.equals("TO") && !at(i - 3).word("COLUMN") || u.equals("EXISTS") || u.equals("FROM"));
        }

        /** ORDER BY 등에서 SELECT 의 별칭을 쓴 것인지. */
        boolean aliasUse(int i) {
            String c = clause[i];
            return ("ORDER".equals(c) || "GROUP".equals(c) || "HAVING".equals(c)) && aliases.contains(up(at(i).text));
        }

        Kind afterDot(int i) {
            int a = i;
            while (at(a - 1).sym('.') && name(at(a - 2))) a -= 2;
            if (call(i)) return tableToks.contains(a) ? Kind.PLAIN : Kind.FUNCTION;
            Tok p = at(a - 1);
            if (p.word("COLUMN")) return Kind.COLUMN;
            if (code || done.contains(i) || p.word("AS") || objectAfter(a)) return Kind.PLAIN;
            if (p.word("PROCEDURE") || p.word("FUNCTION") || p.word("CALL") || p.word("EXEC") || p.word("EXECUTE")) return Kind.FUNCTION;
            if (vars.contains(up(at(a).text))) return Kind.PLAIN;
            return i - a == 2 && outer(a) ? Kind.OUTER_COLUMN : Kind.COLUMN;
        }

        /** 별칭 a 가 이 하위 조회가 아니라 바깥 조회의 테이블인지. */
        boolean outer(int a) {
            if (frames[a] == null) return false;
            Frame here = frames[a].scope();
            if (here.parent == null) return false;
            String q = at(a).text;
            boolean out = false;
            for (Ref r : refs) {
                if (r.frame == null || !q.equalsIgnoreCase(r.alias == null ? r.name : r.alias)) continue;
                Frame f = r.frame.scope();
                if (f == here) return false;
                for (Frame x = here.parent; x != null; x = x.parent) if (x == f) out = true;
            }
            return out;
        }
    }

    /** 시험용: 종류별 단어 "종류:단어 단어 ...". */
    public static String describe(String text, DbType t, Kind... kinds) {
        StringBuilder sb = new StringBuilder();
        for (Span x : classify(text, t, true)) {
            if (Arrays.asList(kinds).contains(x.kind)) sb.append(sb.length() == 0 ? "" : " ").append(text, x.start, x.end);
        }
        return sb.toString();
    }
}
