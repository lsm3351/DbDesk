package com.dbdesk.core;

/** 문장 앞 주석 다루기: 결과 탭 이름으로 쓸 설명 찾기, DB 가 모르는 # 주석 떼기. */
public final class SqlComments {
    private static final int MAX_TITLE = 40;

    private SqlComments() {
    }

    /**
     * 문장 앞(SQL 시작 전)의 주석 중 SQL 에 가장 가까운 설명 한 줄. 없으면 null.
     * "#부서별 인원", "-- 부서별 인원", "/* 부서별 인원 *&#47;" 모두 같다. "-- =====" 같은 꾸밈 줄은 건너뛴다.
     */
    public static String title(String sql, DbType t) {
        String found = null;
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            SqlLexer.Kind k = SqlLexer.kindAt(sql, i, t);
            if (k != SqlLexer.Kind.LINE_COMMENT && k != SqlLexer.Kind.BLOCK_COMMENT) break;
            int e = SqlLexer.skip(sql, i, t);
            String body = sql.substring(i, e);
            for (String line : body.split("\\r?\\n")) {
                String txt = clean(line);
                if (meaningful(txt)) found = txt;
            }
            i = e;
        }
        if (found == null) return null;
        return found.length() > MAX_TITLE ? found.substring(0, MAX_TITLE) + "…" : found;
    }

    /** 주석 기호와 꾸밈 글자를 뗀 내용. */
    static String clean(String line) {
        String s = line.trim();
        if (s.startsWith("/*")) s = s.substring(2);
        if (s.endsWith("*/")) s = s.substring(0, s.length() - 2);
        s = s.trim();
        if (s.startsWith("--")) s = s.substring(2);
        else if (s.startsWith("#")) s = s.substring(1);
        s = s.trim();
        while (s.startsWith("*") || s.startsWith("#") || s.startsWith("-")) s = s.substring(1).trim();
        return s;
    }

    private static boolean meaningful(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) return true;
        return false;
    }

    /**
     * DB 로 보낼 SQL. MariaDB 가 아니면 줄 맨 앞 # 주석을 지운다 (Oracle/PG 는 # 을 주석으로 모른다).
     * MariaDB 는 빈칸 없는 --설명 을 주석으로 모르므로 # 으로 바꾼다 (글자 수는 그대로).
     * 줄 위치는 그대로 두어 오류 위치가 바뀌지 않게 한다.
     */
    public static String executable(String sql, DbType t) {
        if (t == DbType.MARIADB) return mariaComments(sql);
        if (sql.indexOf('#') < 0) return sql;
        StringBuilder sb = null;
        int last = 0;
        int i = 0;
        int n = sql.length();
        while (i < n) {
            SqlLexer.Kind k = SqlLexer.kindAt(sql, i, t);
            if (k == null) {
                i++;
                continue;
            }
            int e = Math.max(SqlLexer.skip(sql, i, t), i + 1);
            if (k == SqlLexer.Kind.LINE_COMMENT && sql.charAt(i) == '#') {
                if (sb == null) sb = new StringBuilder(n);
                sb.append(sql, last, i);
                last = e; // 줄바꿈은 남긴다
            }
            i = e;
        }
        if (sb == null) return sql;
        sb.append(sql, last, n);
        return sb.toString().trim();
    }

    private static String mariaComments(String sql) {
        if (!sql.contains("--")) return sql;
        StringBuilder sb = new StringBuilder(sql);
        int i = 0;
        while (i < sql.length()) {
            SqlLexer.Kind k = SqlLexer.kindAt(sql, i, DbType.MARIADB);
            if (k == SqlLexer.Kind.LINE_COMMENT && sql.charAt(i) == '-' && i + 2 < sql.length() && !Character.isWhitespace(sql.charAt(i + 2))) {
                sb.replace(i, i + 2, "# ");
            }
            i = k == null ? i + 1 : Math.max(SqlLexer.skip(sql, i, DbType.MARIADB), i + 1);
        }
        return sb.toString();
    }

    /** 이 DB 에서 쓸 줄 주석 표시 (주석 단축키). */
    public static String lineMarker(DbType t) {
        return t == DbType.MARIADB ? "# " : "-- ";
    }

    /** {@link #executable} 로 만든 SQL 의 위치 pos 가 원래 SQL 의 어디인지. */
    public static int toOriginal(String sql, DbType t, int pos) {
        if (executable(sql, t).length() == sql.length()) return pos;
        int i = 0;
        int n = sql.length();
        boolean started = false; // 맨 앞의 빈칸은 보낼 때 잘린다
        while (i < n) {
            SqlLexer.Kind k = SqlLexer.kindAt(sql, i, t);
            int e = k == null ? i + 1 : Math.max(SqlLexer.skip(sql, i, t), i + 1);
            if (k == SqlLexer.Kind.LINE_COMMENT && sql.charAt(i) == '#' || !started && Character.isWhitespace(sql.charAt(i))) {
                i = e;
                continue;
            }
            started = true;
            if (pos < e - i) return i + pos;
            pos -= e - i;
            i = e;
        }
        return n;
    }

    /** 앞쪽 주석을 모두 뗀 SQL (EXPLAIN 앞에 붙일 때 등). */
    public static String stripLeading(String sql, DbType t) {
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            SqlLexer.Kind k = SqlLexer.kindAt(sql, i, t);
            if (k != SqlLexer.Kind.LINE_COMMENT && k != SqlLexer.Kind.BLOCK_COMMENT) break;
            i = SqlLexer.skip(sql, i, t);
        }
        return sql.substring(i);
    }
}
