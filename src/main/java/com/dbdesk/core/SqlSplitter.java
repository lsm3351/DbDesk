package com.dbdesk.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 스크립트를 문장 단위로 나눈다.
 * <ul>
 *   <li>구분자: 세미콜론, '/' 만 있는 줄, (설정 시) 빈 줄</li>
 *   <li>세미콜론이나 '/' 로 끝낸 문장은 중간에 빈 줄이 있어도 문장이 시작된 곳부터 한 문장</li>
 *   <li>문자열, 주석, 따옴표 식별자, PG 의 $$ 본문 안의 구분자는 무시</li>
 *   <li>Oracle/MariaDB 의 PL/SQL 블록(CREATE PROCEDURE, BEGIN, DECLARE 등)은 '/' 줄이나 끝까지 한 문장</li>
 * </ul>
 */
public final class SqlSplitter {

    /** 나눈 문장. start/end 는 원문 기준 위치 (end 는 마지막 글자 다음). */
    public static final class Stmt {
        public final int start;
        public final int end;
        public final String sql;

        public Stmt(int start, int end, String sql) {
            this.start = start;
            this.end = end;
            this.sql = sql;
        }

        @Override
        public String toString() {
            return sql;
        }
    }

    private static final Pattern BLOCK_START = Pattern.compile(
            "^(CREATE\\s+(OR\\s+REPLACE\\s+)?((NON)?EDITIONABLE\\s+)?(DEFINER\\s*=\\s*\\S+\\s+)?"
                    + "(PROCEDURE|FUNCTION|PACKAGE|TRIGGER|TYPE|EVENT)\\b|DECLARE\\b|BEGIN\\b)",
            Pattern.CASE_INSENSITIVE);

    private SqlSplitter() {
    }

    public static List<Stmt> split(String text, DbType type, boolean blankLineDelimits) {
        List<Stmt> out = new ArrayList<>();
        int n = text.length();
        int stmtStart = 0;
        List<int[]> parts = new ArrayList<>(); // 빈 줄에서 나뉜 앞 토막들 {시작, 끝}
        int i = 0;
        int depth = 0;
        boolean lineStart = true;
        while (i < n) {
            char c = text.charAt(i);
            if (lineStart) {
                int le = text.indexOf('\n', i);
                if (le < 0) le = n;
                String line = text.substring(i, le).trim();
                if (line.equals("/")) {
                    finish(out, text, parts, stmtStart, i, type, true);
                    stmtStart = le;
                    depth = 0;
                    i = le;
                    lineStart = false;
                    continue;
                }
                if (line.isEmpty() && blankLineDelimits && le < n && depth == 0
                        && !isBlock(text, stmtStart, i, type)) {
                    parts.add(new int[]{stmtStart, i});
                    stmtStart = le;
                    i = le;
                    lineStart = false;
                    continue;
                }
                lineStart = false;
            }
            if (c == '\n') {
                lineStart = true;
                i++;
                continue;
            }
            int skip = SqlLexer.skip(text, i, type);
            if (skip != SqlLexer.NONE) {
                i = Math.max(skip, i + 1);
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                if (depth > 0) depth--;
            } else if (c == ';' && !isBlock(text, stmtStart, i, type)) {
                finish(out, text, parts, stmtStart, i, type, true);
                stmtStart = i + 1;
                depth = 0;
            }
            i++;
        }
        finish(out, text, parts, stmtStart, n, type, false);
        return out;
    }

    /**
     * 빈 줄에서 나뉜 토막들과 마지막 토막 [s, e) 를 문장으로 만든다.
     * closed (세미콜론이나 '/' 로 끝남) 이면 마지막으로 문장이 시작된 토막부터 끝까지가 한 문장이다.
     */
    private static void finish(List<Stmt> out, String text, List<int[]> parts, int s, int e, DbType type, boolean closed) {
        parts.add(new int[]{s, e});
        int first = parts.size() - 1;
        if (closed && first > 0) {
            int start = 0; // 지금 보고 있는 문장이 시작된 토막
            boolean found = false;
            for (int k = 0; k < parts.size(); k++) {
                int[] p = parts.get(k);
                List<SqlTables.Tok> toks = SqlTables.lex(text.substring(p[0], p[1]), type);
                if (toks.isEmpty()) continue; // 주석뿐인 토막
                int from = found ? parts.get(start)[0] : p[0];
                if (startsStatement(toks, () -> SqlTables.lex(text.substring(from, p[0]), type))) {
                    start = k;
                    found = true;
                }
            }
            if (found) first = start;
        }
        for (int k = 0; k < first; k++) add(out, text, parts.get(k)[0], parts.get(k)[1], type);
        add(out, text, parts.get(first)[0], e, type);
        parts.clear();
    }

    private static final java.util.Set<String> STARTERS = new java.util.HashSet<>(java.util.Arrays.asList(
            "SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH", "CREATE", "ALTER", "DROP", "TRUNCATE", "GRANT", "REVOKE", "COMMIT",
            "ROLLBACK", "EXPLAIN", "CALL", "EXEC", "EXECUTE", "USE", "SHOW", "DESC", "DESCRIBE", "DECLARE", "BEGIN", "COMMENT", "SET",
            "REPLACE", "RENAME", "ANALYZE", "VALUES", "SAVEPOINT", "LOCK", "FLUSH"));

    /** 이 단어로 끝났으면 문장이 덜 끝난 것이다. */
    private static final java.util.Set<String> UNFINISHED = new java.util.HashSet<>(java.util.Arrays.asList(
            "UNION", "ALL", "MINUS", "INTERSECT", "EXCEPT", "DISTINCT", "AS", "THEN", "ELSE", "FOR", "IN", "EXISTS", "ANY", "SOME", "NOT", "AND",
            "OR", "ON", "WHERE", "BETWEEN", "LIKE", "FROM", "JOIN", "INTO", "SET", "BY", "SELECT", "UPDATE", "USING", "WHEN", "VALUES", "HAVING",
            "WITH", "EXPLAIN", "PLAN", "CASE", "IS", "MATERIALIZED"));

    /** toks 로 시작하는 토막이 새 문장인지. before 는 앞에서 시작한 문장의 지금까지 내용. */
    private static boolean startsStatement(List<SqlTables.Tok> toks, java.util.function.Supplier<List<SqlTables.Tok>> rest) {
        int i = 0;
        while (i < toks.size() && toks.get(i).sym('(')) i++;
        if (i >= toks.size() || toks.get(i).kind != SqlTables.TK.WORD) return false;
        String w = toks.get(i).text.toUpperCase(java.util.Locale.ROOT);
        SqlTables.Tok x = i + 1 < toks.size() ? toks.get(i + 1) : null;
        if (!STARTERS.contains(w)) {
            // SELCT 같은 오타도 문장의 시작으로 본다 (앞 문장에 붙이면 엉뚱한 곳이 틀린 것으로 보인다)
            if (SqlChecker.starterTypo(w) == null || x == null || x.kind == SqlTables.TK.SYMBOL) return false;
        } else if (i == 0) {
            boolean word = x != null && x.kind != SqlTables.TK.SYMBOL;
            switch (w) {
                case "DESC": case "SHOW": case "USE": case "CALL": case "RENAME": case "LOCK": case "FLUSH": case "SAVEPOINT": case "SET":
                    if (!word || w.equals("USE") && (x.word("INDEX") || x.word("KEY"))) return false; // ORDER BY a DESC, USE INDEX (...)
                    break;
                case "COMMENT":
                    if (x == null || !x.word("ON")) return false;
                    break;
                case "REPLACE":
                    if (!word) return false; // 함수 REPLACE(...)
                    break;
                case "WITH":
                    if (x == null || x.word("TIES") || x.word("ROLLUP") || x.word("CHECK") || x.word("READ") || x.word("NO") || x.word("DATA")
                            || x.word("ORDINALITY") || x.word("TIME")) return false;
                    break;
                case "DELETE":
                    if (x == null || x.word("WHERE")) return false; // MERGE 의 DELETE WHERE
                    break;
                default:
                    break;
            }
        }
        List<SqlTables.Tok> before = rest.get();
        if (before.isEmpty()) return true;

        SqlTables.Tok last = before.get(before.size() - 1);
        if (last.kind == SqlTables.TK.WORD && UNFINISHED.contains(last.text.toUpperCase(java.util.Locale.ROOT))) return false;
        if (last.sym(',') || last.sym('(') || last.sym('.') || last.kind == SqlTables.TK.OTHER && "=<>+-|/".contains(last.text)) return false;
        String verb = "";
        java.util.Set<String> top = new java.util.HashSet<>(); // 괄호 밖의 단어
        int depth = 0;
        for (SqlTables.Tok k : before) {
            if (k.sym('(')) depth++;
            else if (k.sym(')')) depth--;
            else if (k.kind == SqlTables.TK.WORD) {
                String u = k.text.toUpperCase(java.util.Locale.ROOT);
                if (verb.isEmpty()) verb = u;
                else if (depth == 0) top.add(u);
            }
        }
        switch (verb) {
            case "INSERT": case "REPLACE": // INSERT INTO a (...) 다음 줄에 SELECT 나 VALUES
                return top.contains("SELECT") || top.contains("VALUES") || top.contains("SET") || !(w.equals("SELECT") || w.equals("WITH") || w.equals("VALUES") || w.equals("SET"));
            case "WITH": // WITH x AS (...) 다음 줄에 본문
                return top.contains("SELECT") || top.contains("INSERT") || top.contains("UPDATE") || top.contains("DELETE") || top.contains("MERGE");
            case "UPDATE":
                return top.contains("SET") || !w.equals("SET");
            default:
                return true;
        }
    }

    /** 문장 앞부분이 PL/SQL 블록 시작인지. */
    private static boolean isBlock(String text, int from, int to, DbType type) {
        if (type != DbType.ORACLE && type != DbType.MARIADB) return false;
        int i = from;
        while (i < to) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            SqlLexer.Kind k = SqlLexer.kindAt(text, i, type);
            if (k == SqlLexer.Kind.LINE_COMMENT || k == SqlLexer.Kind.BLOCK_COMMENT) {
                i = SqlLexer.skip(text, i, type);
                continue;
            }
            break;
        }
        if (i >= to) return false;
        String head = text.substring(i, Math.min(to, i + 200));
        return BLOCK_START.matcher(head).find();
    }

    private static void add(List<Stmt> out, String text, int s, int e, DbType type) {
        if (e <= s) return;
        String raw = text.substring(s, e);
        if (!SqlLexer.hasCode(raw, type)) return;
        int a = 0;
        while (a < raw.length() && Character.isWhitespace(raw.charAt(a))) a++;
        int b = raw.length();
        while (b > a && Character.isWhitespace(raw.charAt(b - 1))) b--;
        String sql = raw.substring(a, b);
        // MariaDB 블록(END;)은 서버가 끝의 ; 를 다중 문장으로 보므로 뺀다. Oracle PL/SQL 은 END; 가 필요하다.
        if (type == DbType.MARIADB && sql.endsWith(";")) sql = sql.substring(0, sql.length() - 1).trim();
        out.add(new Stmt(s + a, s + b, sql));
    }

    /** 커서 위치의 문장. 문장 사이 빈 곳이면 같은 줄의 앞 문장, 아니면 가까운 문장. */
    public static Stmt at(List<Stmt> list, String text, int caret) {
        Stmt prev = null;
        for (Stmt s : list) {
            if (caret >= s.start && caret <= s.end) return s;
            if (s.start > caret) {
                if (prev == null) return s;
                String before = text.substring(prev.end, caret);
                String after = text.substring(caret, s.start);
                if (!before.contains("\n")) return prev;
                if (!after.contains("\n")) return s;
                return newlines(before) <= newlines(after) ? prev : s;
            }
            prev = s;
        }
        return prev;
    }

    private static int newlines(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return n;
    }
}
