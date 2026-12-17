package com.dbdesk.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 스크립트를 문장 단위로 나눈다.
 * <ul>
 *   <li>구분자: 세미콜론, '/' 만 있는 줄, (설정 시) 빈 줄</li>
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
                    add(out, text, stmtStart, i, type, true);
                    stmtStart = le;
                    depth = 0;
                    i = le;
                    lineStart = false;
                    continue;
                }
                if (line.isEmpty() && blankLineDelimits && le < n && depth == 0
                        && !isBlock(text, stmtStart, i, type)) {
                    add(out, text, stmtStart, i, type, false);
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
                add(out, text, stmtStart, i, type, false);
                stmtStart = i + 1;
                depth = 0;
            }
            i++;
        }
        add(out, text, stmtStart, n, type, true);
        return out;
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

    private static void add(List<Stmt> out, String text, int s, int e, DbType type, boolean atBlockEnd) {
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
