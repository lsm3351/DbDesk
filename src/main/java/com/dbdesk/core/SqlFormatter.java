package com.dbdesk.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 간단한 SQL 정렬기. 절(SELECT/FROM/WHERE ...)마다 줄을 바꾸고, 목록의 쉼표와 AND/OR 에서 줄을 바꾸며,
 * 키워드는 대문자로 바꾼다. 문자열, 주석, 따옴표 식별자는 그대로 둔다. PL/SQL 블록은 건드리지 않는다.
 */
public final class SqlFormatter {
    private SqlFormatter() {
    }

    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
            "SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "NULL", "IS", "IN", "EXISTS", "BETWEEN", "LIKE", "AS",
            "DISTINCT", "GROUP", "ORDER", "BY", "HAVING", "ASC", "DESC", "UNION", "ALL", "INTERSECT", "MINUS",
            "EXCEPT", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "OUTER", "CROSS", "NATURAL", "ON", "USING", "CASE",
            "WHEN", "THEN", "ELSE", "END", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE", "MERGE", "MATCHED",
            "WITH", "RECURSIVE", "OVER", "PARTITION", "ROWS", "RANGE", "LIMIT", "OFFSET", "FETCH", "FIRST", "NEXT",
            "ONLY", "FOR", "NOWAIT", "CONNECT", "START", "PRIOR", "RETURNING", "ANY", "SOME", "ESCAPE", "TRUE",
            "FALSE", "UNBOUNDED", "PRECEDING", "FOLLOWING", "CURRENT", "ROW", "LATERAL", "WINDOW", "DEFAULT",
            "TABLE", "CREATE", "ALTER", "DROP", "TRUNCATE", "VIEW", "INDEX", "REPLACE", "PRIMARY", "KEY", "FOREIGN",
            "REFERENCES", "CONSTRAINT", "UNIQUE", "CHECK", "COMMENT", "ADD", "MODIFY", "COLUMN", "CAST", "INTERVAL",
            "SIBLINGS", "NOCYCLE", "LEVEL", "ROWNUM", "SYSDATE", "ILIKE", "SIMILAR", "TO"));

    /** 앞에 줄바꿈이 오는 절 (두 단어 절은 공백 하나로). */
    private static final Set<String> CLAUSES = new HashSet<>(Arrays.asList(
            "SELECT", "FROM", "WHERE", "GROUP BY", "ORDER BY", "HAVING", "LIMIT", "OFFSET", "UNION", "UNION ALL",
            "INTERSECT", "MINUS", "EXCEPT", "VALUES", "SET", "INSERT INTO", "UPDATE", "DELETE", "DELETE FROM",
            "MERGE INTO", "WITH", "RETURNING", "FETCH", "CONNECT BY", "START WITH", "WINDOW", "FOR UPDATE",
            "WHEN MATCHED", "WHEN NOT", "USING"));

    /** 쉼표마다 줄을 바꾸는 절. */
    private static final Set<String> LIST_CLAUSES = new HashSet<>(Arrays.asList(
            "SELECT", "GROUP BY", "ORDER BY", "SET", "WITH", "RETURNING", "PARTITION BY"));

    private static final Set<String> JOIN_WORDS = new HashSet<>(Arrays.asList(
            "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "NATURAL", "OUTER", "STRAIGHT_JOIN"));

    /** JOIN 아래 ON 과, 그 조건을 잇는 AND/OR 의 들여쓰기. */
    private static final int ON_INDENT = 5;
    private static final int ON_AND_INDENT = 9;

    enum T { WORD, NUMBER, STRING, QIDENT, LINE_COMMENT, BLOCK_COMMENT, OPEN, CLOSE, COMMA, SEMI, DOT, OP }

    static final class Tok {
        final T type;
        final String text;

        Tok(T type, String text) {
            this.type = type;
            this.text = text;
        }

        String upper() {
            return text.toUpperCase(Locale.ROOT);
        }

        boolean is(String w) {
            return type == T.WORD && text.equalsIgnoreCase(w);
        }
    }

    /** 문장 여러 개를 정렬한다. 문장 사이는 빈 줄 하나. */
    public static String format(String sql, DbType type) {
        List<SqlSplitter.Stmt> stmts = SqlSplitter.split(sql, type, false);
        if (stmts.isEmpty()) return sql;
        StringBuilder out = new StringBuilder();
        for (SqlSplitter.Stmt s : stmts) {
            if (out.length() > 0) out.append("\n\n");
            String body = s.start >= 0 ? sql.substring(s.start, s.end) : s.sql;
            boolean hadSemi = sql.length() > s.end && s.end >= 0 && endsWithSemi(sql, s.end);
            out.append(formatOne(body.trim(), type));
            if (hadSemi && !isBlock(body)) out.append(';');
        }
        return out.toString();
    }

    private static boolean endsWithSemi(String sql, int end) {
        int i = end;
        while (i < sql.length() && (sql.charAt(i) == ' ' || sql.charAt(i) == '\t')) i++;
        return i < sql.length() && sql.charAt(i) == ';';
    }

    private static boolean isBlock(String sql) {
        String u = sql.toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        return u.contains("BEGIN") || u.startsWith("DECLARE") || u.matches("^CREATE( OR REPLACE)? (EDITIONABLE |NONEDITIONABLE )?"
                + "(PROCEDURE|FUNCTION|TRIGGER|PACKAGE|TYPE)\\b.*") || u.startsWith("DO ");
    }

    /** 문장 하나 정렬. */
    public static String formatOne(String sql, DbType type) {
        String trimmed = sql.trim();
        while (trimmed.endsWith(";")) trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        if (trimmed.isEmpty() || isBlock(trimmed)) return trimmed;
        List<Tok> toks = tokenize(trimmed, type);
        return new Writer(toks).run();
    }

    // ------------------------------------------------------------------ 토큰

    static List<Tok> tokenize(String s, DbType type) {
        List<Tok> out = new ArrayList<>();
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            SqlLexer.Kind k = SqlLexer.kindAt(s, i, type);
            if (k != null) {
                int e = SqlLexer.skip(s, i, type);
                String text = s.substring(i, e);
                T t = k == SqlLexer.Kind.STRING ? T.STRING : k == SqlLexer.Kind.QUOTED_IDENT ? T.QIDENT
                        : k == SqlLexer.Kind.LINE_COMMENT ? T.LINE_COMMENT : T.BLOCK_COMMENT;
                out.add(new Tok(t, t == T.LINE_COMMENT ? text.trim() : text));
                i = e;
                continue;
            }
            if (Character.isDigit(c) || (c == '.' && i + 1 < n && Character.isDigit(s.charAt(i + 1))
                    && (out.isEmpty() || out.get(out.size() - 1).type != T.WORD))) {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '.')) j++;
                out.add(new Tok(T.NUMBER, s.substring(i, j)));
                i = j;
                continue;
            }
            if (SqlLexer.identChar(c) || c == '@' || c == ':' && i + 1 < n && SqlLexer.identChar(s.charAt(i + 1))
                    && (i == 0 || s.charAt(i - 1) != ':')) {
                int j = i + 1;
                while (j < n && (SqlLexer.identChar(s.charAt(j)) || s.charAt(j) == '@')) j++;
                out.add(new Tok(T.WORD, s.substring(i, j)));
                i = j;
                continue;
            }
            switch (c) {
                case '(':
                    out.add(new Tok(T.OPEN, "("));
                    i++;
                    continue;
                case ')':
                    out.add(new Tok(T.CLOSE, ")"));
                    i++;
                    continue;
                case ',':
                    out.add(new Tok(T.COMMA, ","));
                    i++;
                    continue;
                case ';':
                    out.add(new Tok(T.SEMI, ";"));
                    i++;
                    continue;
                case '.':
                    out.add(new Tok(T.DOT, "."));
                    i++;
                    continue;
                default:
                    break;
            }
            String two = i + 1 < n ? s.substring(i, i + 2) : "";
            if (two.equals("<=") || two.equals(">=") || two.equals("<>") || two.equals("!=") || two.equals("||")
                    || two.equals("::") || two.equals(":=") || two.equals("=>") || two.equals("->")) {
                out.add(new Tok(T.OP, two));
                i += 2;
            } else {
                out.add(new Tok(T.OP, String.valueOf(c)));
                i++;
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 출력

    private static final class Level {
        final int base;       // 절 키워드가 놓이는 칸
        final boolean inline; // 함수 호출, IN 목록 같은 괄호 (줄을 바꾸지 않음)
        String clause = "";
        int listIndent;       // 목록 쉼표 뒤 줄의 칸
        int caseDepth;
        boolean vertical;     // INSERT 컬럼 목록, VALUES 값 목록: 한 줄에 하나씩

        Level(int base, boolean inline) {
            this.base = base;
            this.inline = inline;
        }
    }

    private static final class Writer {
        final List<Tok> toks;
        final StringBuilder sb = new StringBuilder();
        final Deque<Level> stack = new ArrayDeque<>();
        Tok prev;
        boolean newlinePending;
        boolean leadComma;          // 다음 줄 앞에 ", " 를 붙인다 (앞 콤마 방식)
        boolean lastClosedVertical; // 바로 앞 ")" 가 세로 목록을 닫았는지

        Writer(List<Tok> toks) {
            this.toks = toks;
            stack.push(new Level(0, false));
        }

        int column() {
            int nl = sb.lastIndexOf("\n");
            return sb.length() - (nl + 1);
        }

        void newline(int indent) {
            trimTrailing();
            if (sb.length() > 0) sb.append('\n');
            for (int i = 0; i < indent; i++) sb.append(' ');
            prev = null;
            newlinePending = false;
        }

        void trimTrailing() {
            int e = sb.length();
            while (e > 0 && sb.charAt(e - 1) == ' ') e--;
            sb.setLength(e);
        }

        boolean atLineStart() {
            int e = sb.length();
            while (e > 0 && sb.charAt(e - 1) == ' ') e--;
            return e == 0 || sb.charAt(e - 1) == '\n';
        }

        void emit(Tok t, String text) {
            if (newlinePending) {
                Level l = stack.peek();
                if (leadComma) {
                    newline(Math.max(0, l.listIndent - 2));
                    sb.append(", ");
                    leadComma = false;
                } else {
                    newline(l.inline ? column() : l.listIndent);
                }
            }
            boolean insertCols = t.type == T.OPEN && prev != null && prev.type != T.OPEN
                    && stack.peek().clause.equals("INSERT INTO");
            if (prev != null && (needSpace(prev, t) || insertCols)) sb.append(' ');
            sb.append(text);
            prev = t;
        }

        static boolean needSpace(Tok a, Tok b) {
            if (b.type == T.COMMA || b.type == T.CLOSE || b.type == T.SEMI || b.type == T.DOT) return false;
            if (a.type == T.OPEN || a.type == T.DOT) return false;
            if (a.type == T.OP && a.text.equals("::") || b.type == T.OP && b.text.equals("::")) return false;
            if (b.type == T.OPEN) {
                // 함수 호출: 키워드가 아닌 단어 바로 뒤의 괄호
                if (a.type == T.WORD && !KEYWORDS.contains(a.upper())) return false;
                if (a.type == T.QIDENT || a.is("CAST")) return false;
            }
            return true;
        }

        /** i 위치부터 두 단어로 된 절 이름 (예: GROUP BY). */
        String clauseAt(int i) {
            Tok t = toks.get(i);
            if (t.type != T.WORD) return null;
            String w = t.upper();
            String next = nextWord(i);
            if (next != null && CLAUSES.contains(w + " " + next)) return w + " " + next;
            if (CLAUSES.contains(w)) {
                if (w.equals("FETCH") || w.equals("GROUP") || w.equals("ORDER")) return null;
                if (w.equals("USING") && !stack.peek().clause.equals("MERGE INTO")) return null;
                if (w.equals("SET") && prev != null && prev.is("CHARACTER")) return null;
                if (w.equals("VALUES") && prev != null && prev.type == T.OPEN) return null;
                return w;
            }
            if (w.equals("FETCH") && next != null && (next.equals("FIRST") || next.equals("NEXT"))) return "FETCH";
            return null;
        }

        String nextWord(int i) {
            for (int j = i + 1; j < toks.size(); j++) {
                Tok t = toks.get(j);
                if (t.type == T.LINE_COMMENT || t.type == T.BLOCK_COMMENT) continue;
                return t.type == T.WORD ? t.upper() : null;
            }
            return null;
        }

        String run() {
            for (int i = 0; i < toks.size(); i++) {
                Tok t = toks.get(i);
                Level lv = stack.peek();
                switch (t.type) {
                    case LINE_COMMENT:
                        if (newlinePending && leadComma) {
                            // "a, -- 설명" → "a -- 설명" 다음 줄이 ", b"
                            sb.append(' ').append(t.text);
                            continue;
                        }
                        if (newlinePending) newline(lv.listIndent);
                        if (!atLineStart()) sb.append(' ');
                        sb.append(t.text);
                        newlinePending = true;
                        prev = t;
                        continue;
                    case OPEN: {
                        boolean sub = "SELECT".equals(nextWord(i)) || "WITH".equals(nextWord(i));
                        boolean vertical = !sub && !lv.inline && lv.caseDepth == 0 && prev != null
                                && ((lv.clause.equals("INSERT INTO") && prev.type != T.OPEN)
                                || (lv.clause.equals("VALUES") && (prev.is("VALUES") || leadComma)));
                        emit(t, "(");
                        if (vertical) {
                            Level n = new Level(lv.base, false);
                            n.vertical = true;
                            n.clause = "(LIST)";
                            n.listIndent = lv.base + 6;
                            stack.push(n);
                            newline(n.listIndent);
                        } else if (sub) {
                            Level n = new Level(lv.base + 4, false);
                            stack.push(n);
                            newline(n.base);
                        } else {
                            Level n = new Level(column(), true);
                            n.listIndent = column();
                            stack.push(n);
                        }
                        continue;
                    }
                    case CLOSE: {
                        Level closing = stack.size() > 1 ? stack.pop() : lv;
                        if (closing.vertical) newline(closing.base);
                        else if (!closing.inline) newline(closing.base - 4);
                        emit(t, ")");
                        lastClosedVertical = closing.vertical;
                        continue;
                    }
                    case COMMA:
                        if (lv.caseDepth == 0 && (lv.vertical || (!lv.inline && LIST_CLAUSES.contains(lv.clause))
                                || (!lv.inline && lv.clause.equals("VALUES")))) {
                            // 앞 콤마: 쉼표는 다음 줄 맨 앞에 붙인다
                            newlinePending = true;
                            leadComma = true;
                        } else {
                            emit(t, ",");
                        }
                        continue;
                    case SEMI:
                        emit(t, ";");
                        newline(0);
                        continue;
                    default:
                        break;
                }
                if (t.type != T.WORD) {
                    emit(t, t.text);
                    continue;
                }
                String up = t.upper();
                if (up.equals("CASE")) lv.caseDepth++;
                if (up.equals("END") && lv.caseDepth > 0) lv.caseDepth--;
                if (!lv.inline && lv.caseDepth == 0 || !lv.inline && up.equals("CASE")) {
                    String clause = up.equals("CASE") ? null : clauseAt(i);
                    if (clause != null && !(prev != null && prev.type == T.DOT)) {
                        boolean sameLine = clause.equals("VALUES") && prev != null && prev.type == T.CLOSE
                                && lastClosedVertical && !newlinePending;
                        if (sameLine) {
                            // ") VALUES (" 를 한 줄에
                        } else if (!atLineStart() || newlinePending) newline(lv.base);
                        else if (column() != lv.base) newline(lv.base);
                        int words = clause.split(" ").length;
                        StringBuilder kw = new StringBuilder();
                        for (int w = 0; w < words; w++) {
                            if (w > 0) {
                                i++;
                                while (toks.get(i).type == T.BLOCK_COMMENT) i++;
                            }
                            kw.append(w > 0 ? " " : "").append(toks.get(i).upper());
                        }
                        emit(new Tok(T.WORD, kw.toString()), kw.toString());
                        lv.clause = clause;
                        lv.listIndent = lv.base + kw.length() + 1;
                        if (clause.equals("VALUES")) lv.listIndent = lv.base + 2; // 여러 행: ", (" 를 줄 맨 앞에
                        continue;
                    }
                    if (JOIN_WORDS.contains(up) && !(prev != null && JOIN_WORDS.contains(prev.upper()))
                            && isJoinStart(i)) {
                        newline(lv.base);
                        lv.clause = "JOIN";
                        lv.listIndent = lv.base + 4;
                        emit(t, up);
                        continue;
                    }
                    if (up.equals("ON") && lv.clause.equals("JOIN") && !(prev != null && prev.type == T.DOT)) {
                        newline(lv.base + ON_INDENT);
                        emit(t, up);
                        lv.clause = "ON";
                        lv.listIndent = lv.base + ON_INDENT + 3;
                        continue;
                    }
                    if ((up.equals("AND") || up.equals("OR")) && lv.clause.equals("ON") && !betweenAnd(i)) {
                        newline(lv.base + ON_AND_INDENT);
                        emit(t, up);
                        continue;
                    }
                    if ((up.equals("AND") || up.equals("OR")) && !betweenAnd(i)
                            && (lv.clause.equals("WHERE") || lv.clause.equals("HAVING")
                            || lv.clause.equals("CONNECT BY") || lv.clause.equals("START WITH") || lv.clause.equals("WHEN MATCHED"))) {
                        newline(lv.base + 2);
                        emit(t, up);
                        continue;
                    }
                }
                emit(t, KEYWORDS.contains(up) ? up : t.text);
            }
            trimTrailing();
            return sb.toString().trim();
        }

        boolean isJoinStart(int i) {
            for (int j = i; j < toks.size(); j++) {
                Tok t = toks.get(j);
                if (t.type != T.WORD) return false;
                String u = t.upper();
                if (u.equals("JOIN") || u.equals("STRAIGHT_JOIN") || u.equals("APPLY")) return true;
                if (!JOIN_WORDS.contains(u)) return false;
            }
            return false;
        }

        /** BETWEEN a AND b 의 AND 인지. */
        boolean betweenAnd(int i) {
            int depth = 0;
            for (int j = i - 1; j >= 0 && j >= i - 12; j--) {
                Tok t = toks.get(j);
                if (t.type == T.CLOSE) depth++;
                else if (t.type == T.OPEN) {
                    if (depth == 0) return false;
                    depth--;
                } else if (depth == 0 && t.type == T.WORD) {
                    String u = t.upper();
                    if (u.equals("BETWEEN")) return true;
                    if (u.equals("AND") || u.equals("OR") || CLAUSES.contains(u)) return false;
                }
            }
            return false;
        }
    }
}
