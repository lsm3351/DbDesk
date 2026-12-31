package com.dbdesk.core;

/** 문자열/주석/따옴표 식별자를 건너뛰는 공통 도우미. */
final class SqlLexer {
    static final int NONE = -1;

    enum Kind { STRING, QUOTED_IDENT, LINE_COMMENT, BLOCK_COMMENT }

    private SqlLexer() {
    }

    static boolean identChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }

    /** i 위치에서 시작하는 특수 토큰 종류. 아니면 null. */
    static Kind kindAt(String s, int i, DbType t) {
        char c = s.charAt(i);
        char n = i + 1 < s.length() ? s.charAt(i + 1) : 0;
        if (c == '\'') return Kind.STRING;
        if (c == '"') return Kind.QUOTED_IDENT;
        if (c == '`' && t == DbType.MARIADB) return Kind.QUOTED_IDENT;
        if (c == '-' && n == '-' && !(t == DbType.MARIADB && minusMinus(s, i))) return Kind.LINE_COMMENT;
        // # 주석: MariaDB 는 어디서나, 다른 DB 는 줄 맨 앞(앞에 공백만)일 때. 실행할 때 DbDesk 가 떼고 보낸다.
        if (c == '#' && (t == DbType.MARIADB || atLineStart(s, i))) return Kind.LINE_COMMENT;
        if (c == '/' && n == '*') return Kind.BLOCK_COMMENT;
        if ((c == 'q' || c == 'Q' || c == 'n' || c == 'N') && t == DbType.ORACLE && (i == 0 || !identChar(s.charAt(i - 1)))) {
            if (n == '\'') return Kind.STRING;
            if ((c == 'n' || c == 'N') && (n == 'q' || n == 'Q') && i + 2 < s.length() && s.charAt(i + 2) == '\'') return Kind.STRING;
        }
        if (c == '$' && t == DbType.POSTGRESQL && dollarTagEnd(s, i) > 0 && (i == 0 || !identChar(s.charAt(i - 1)))) {
            return Kind.STRING;
        }
        if ((c == 'E' || c == 'e') && t == DbType.POSTGRESQL && n == '\'' && (i == 0 || !identChar(s.charAt(i - 1)))) {
            return Kind.STRING;
        }
        return null;
    }

    /** MariaDB 의 a--1 처럼 빼기 두 번인지. MariaDB 는 -- 뒤에 빈칸이 있어야 주석이지만, 줄 앞이나 빈칸 뒤의 --x 는 주석으로 쓴 것으로 본다. */
    private static boolean minusMinus(String s, int i) {
        return i > 0 && identChar(s.charAt(i - 1)) && i + 2 < s.length() && !Character.isWhitespace(s.charAt(i + 2));
    }

    /** 특수 토큰의 끝(다음 문자 위치). 줄 주석은 줄바꿈 문자 앞에서 멈춘다. */
    static int skip(String s, int i, DbType t) {
        int len = s.length();
        char c = s.charAt(i);
        Kind k = kindAt(s, i, t);
        if (k == null) return NONE;
        switch (k) {
            case LINE_COMMENT: {
                int e = s.indexOf('\n', i);
                return e < 0 ? len : e;
            }
            case BLOCK_COMMENT: {
                int e = s.indexOf("*/", i + 2);
                return e < 0 ? len : e + 2;
            }
            case QUOTED_IDENT:
                return closeQuote(s, i + 1, c, c == '"' && t == DbType.MARIADB); // MariaDB 의 "..." 는 문자열이라 \" 를 쓸 수 있다
            default:
                break;
        }
        // 문자열 종류
        if (c == '$') {
            int tagEnd = dollarTagEnd(s, i);
            String tag = s.substring(i, tagEnd);
            int e = s.indexOf(tag, tagEnd);
            return e < 0 ? len : e + tag.length();
        }
        if (c == 'E' || c == 'e') return closeQuote(s, i + 2, '\'', true);
        if (c == 'q' || c == 'Q' || ((c == 'n' || c == 'N') && (s.charAt(i + 1) == 'q' || s.charAt(i + 1) == 'Q'))) {
            int q = s.indexOf('\'', i);
            if (q + 1 >= len) return len;
            char open = s.charAt(q + 1);
            char close = open == '[' ? ']' : open == '(' ? ')' : open == '{' ? '}' : open == '<' ? '>' : open;
            int e = s.indexOf(close + "'", q + 2);
            return e < 0 ? len : e + 2;
        }
        if (c == 'n' || c == 'N') return closeQuote(s, i + 2, '\'', false);
        return closeQuote(s, i + 1, '\'', t == DbType.MARIADB);
    }

    private static int closeQuote(String s, int j, char q, boolean backslash) {
        int len = s.length();
        while (j < len) {
            char ch = s.charAt(j);
            if (backslash && ch == '\\') {
                j += 2;
                continue;
            }
            if (ch == q) {
                if (j + 1 < len && s.charAt(j + 1) == q) {
                    j += 2;
                    continue;
                }
                return j + 1;
            }
            j++;
        }
        return len;
    }

    /** $tag$ 의 끝 위치 (없으면 -1). */
    private static int dollarTagEnd(String s, int i) {
        int j = i + 1;
        while (j < s.length()) {
            char ch = s.charAt(j);
            if (ch == '$') return j + 1;
            if (!(Character.isLetterOrDigit(ch) || ch == '_')) return -1;
            if (j == i + 1 && Character.isDigit(ch)) return -1; // $1 은 파라미터
            j++;
        }
        return -1;
    }

    /** i 앞이 줄 처음이거나 공백/탭뿐인지. */
    static boolean atLineStart(String s, int i) {
        for (int j = i - 1; j >= 0; j--) {
            char c = s.charAt(j);
            if (c == '\n' || c == '\r') return true;
            if (c != ' ' && c != '\t') return false;
        }
        return true;
    }

    /** 주석과 공백 말고 실제 SQL 이 있는지. */
    static boolean hasCode(String s, DbType t) {
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            Kind k = kindAt(s, i, t);
            if (k == Kind.LINE_COMMENT || k == Kind.BLOCK_COMMENT) {
                i = skip(s, i, t);
                continue;
            }
            return true;
        }
        return false;
    }
}
