package com.dbdesk.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * SQL 에서 테이블 참조(FROM, JOIN, UPDATE, INTO, USING 뒤)와 별칭을 뽑는다.
 * 문법 전체를 해석하지는 않고, 결과 컬럼의 코멘트 찾기와 자동완성에 필요한 만큼만 본다.
 */
public final class SqlTables {

    /** 테이블 참조 하나. schema/name 은 SQL 에 적힌 그대로 (따옴표 제거). */
    public static final class TableRef {
        public final String schema;
        public final String name;
        public final String alias;
        public final boolean schemaQuoted;
        public final boolean nameQuoted;

        TableRef(String schema, boolean schemaQuoted, String name, boolean nameQuoted, String alias) {
            this.schema = schema;
            this.schemaQuoted = schemaQuoted;
            this.name = name;
            this.nameQuoted = nameQuoted;
            this.alias = alias;
        }

        public String normSchema(DbType t) {
            return schema == null ? null : t.normalize(schema, schemaQuoted);
        }

        public String normName(DbType t) {
            return t.normalize(name, nameQuoted);
        }

        @Override
        public String toString() {
            return (schema == null ? "" : schema + ".") + name + (alias == null ? "" : " " + alias);
        }
    }

    enum TK { WORD, QUOTED, SYMBOL, OTHER }

    static final class Tok {
        final TK kind;
        final String text;
        final int pos;
        /** 마지막 글자 다음 위치. */
        final int end;

        Tok(TK kind, String text, int pos, int end) {
            this.kind = kind;
            this.text = text;
            this.pos = pos;
            this.end = end;
        }

        boolean sym(char c) {
            return kind == TK.SYMBOL && text.length() == 1 && text.charAt(0) == c;
        }

        boolean word(String w) {
            return kind == TK.WORD && text.equalsIgnoreCase(w);
        }

        boolean name() {
            return kind == TK.QUOTED || (kind == TK.WORD && !SqlKeywords.isNotAlias(text));
        }
    }

    private SqlTables() {
    }

    static List<Tok> lex(String sql, DbType t) {
        List<Tok> out = new ArrayList<>();
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            SqlLexer.Kind k = SqlLexer.kindAt(sql, i, t);
            if (k != null) {
                int e = Math.max(SqlLexer.skip(sql, i, t), i + 1);
                if (k == SqlLexer.Kind.QUOTED_IDENT) {
                    String inner = sql.substring(i + 1, Math.max(i + 1, e - 1));
                    char q = c;
                    out.add(new Tok(TK.QUOTED, inner.replace("" + q + q, "" + q), i, e));
                } else if (k == SqlLexer.Kind.STRING) {
                    out.add(new Tok(TK.OTHER, "'", i, e));
                }
                i = e;
                continue;
            }
            if (SqlLexer.identChar(c)) {
                int j = i + 1;
                while (j < n && SqlLexer.identChar(sql.charAt(j))) j++;
                out.add(new Tok(TK.WORD, sql.substring(i, j), i, j));
                i = j;
                continue;
            }
            out.add(new Tok(c == '.' || c == ',' || c == '(' || c == ')' ? TK.SYMBOL : TK.OTHER, String.valueOf(c), i, i + 1));
            i++;
        }
        return out;
    }

    public static List<TableRef> extract(String sql, DbType t) {
        List<Tok> toks = lex(sql, t);
        List<TableRef> refs = new ArrayList<>();
        Deque<Boolean> stack = new ArrayDeque<>();
        boolean inFrom = false;
        for (int i = 0; i < toks.size(); i++) {
            Tok k = toks.get(i);
            if (k.sym('(')) {
                stack.push(inFrom);
                inFrom = false;
                continue;
            }
            if (k.sym(')')) {
                inFrom = stack.isEmpty() ? false : stack.pop();
                continue;
            }
            if (k.sym(',') && inFrom) {
                i = parseRef(toks, i + 1, refs) - 1;
                continue;
            }
            if (k.kind != TK.WORD) continue;
            String u = k.text.toUpperCase(Locale.ROOT);
            switch (u) {
                case "FROM":
                    inFrom = true;
                    i = parseRef(toks, i + 1, refs) - 1;
                    break;
                case "JOIN":
                case "UPDATE":
                case "INTO":
                    i = parseRef(toks, i + 1, refs) - 1;
                    break;
                case "USING":
                    if (i + 1 < toks.size() && !toks.get(i + 1).sym('(')) i = parseRef(toks, i + 1, refs) - 1;
                    break;
                case "WHERE": case "GROUP": case "ORDER": case "HAVING": case "UNION": case "INTERSECT":
                case "MINUS": case "EXCEPT": case "CONNECT": case "START": case "LIMIT": case "OFFSET":
                case "FETCH": case "FOR": case "WINDOW": case "RETURNING": case "SET": case "VALUES":
                case "SELECT": case "ON":
                    inFrom = false;
                    break;
                default:
                    break;
            }
        }
        return refs;
    }

    /** i 에서 테이블 이름 [schema.]name [AS] [alias] 를 읽고 다음 위치를 돌려준다. */
    private static int parseRef(List<Tok> toks, int i, List<TableRef> refs) {
        if (i < toks.size() && (toks.get(i).word("ONLY") || toks.get(i).word("LATERAL") || toks.get(i).word("TABLE"))) i++;
        if (i >= toks.size()) return i;
        Tok first = toks.get(i);
        if (!(first.kind == TK.QUOTED || (first.kind == TK.WORD && !SqlKeywords.isNotAlias(first.text)
                && !first.word("SELECT")))) {
            return i;
        }
        List<Tok> parts = new ArrayList<>();
        parts.add(first);
        int j = i + 1;
        while (j + 1 < toks.size() && toks.get(j).sym('.')
                && (toks.get(j + 1).kind == TK.WORD || toks.get(j + 1).kind == TK.QUOTED)) {
            parts.add(toks.get(j + 1));
            j += 2;
        }
        // 함수 호출 (FROM TABLE(...), generate_series(...)) 은 테이블이 아니다
        if (j < toks.size() && toks.get(j).sym('(')) return j;
        // DB 링크 (@dblink) 는 건너뜀
        if (j < toks.size() && toks.get(j).text.equals("@")) {
            j++;
            if (j < toks.size() && toks.get(j).kind == TK.WORD) j++;
        }
        Tok nameTok = parts.get(parts.size() - 1);
        Tok schemaTok = parts.size() >= 2 ? parts.get(parts.size() - 2) : null;
        String alias = null;
        if (j < toks.size() && toks.get(j).word("AS")) j++;
        if (j < toks.size() && toks.get(j).name()) {
            alias = toks.get(j).text;
            j++;
        }
        refs.add(new TableRef(schemaTok == null ? null : schemaTok.text, schemaTok != null && schemaTok.kind == TK.QUOTED,
                nameTok.text, nameTok.kind == TK.QUOTED, alias));
        return j;
    }

    /** 문장의 첫 단어 (대문자, 주석 제외). */
    public static String firstWord(String sql) {
        for (Tok t : lex(sql, DbType.H2)) {
            if (t.kind == TK.WORD) return t.text.toUpperCase(Locale.ROOT);
            if (t.sym('(')) continue;
            return "";
        }
        return "";
    }

    /** 데이터를 바꾸거나 잠그지 않는 조회인지 (행을 일부만 받거나 다시 실행해도 되는지). 애매하면 false. */
    public static boolean isPlainQuery(String sql, DbType t) {
        String w = firstWord(sql);
        if (!w.equals("SELECT") && !w.equals("WITH") && !w.equals("VALUES") && !w.equals("TABLE")) return false;
        for (Tok k : lex(sql, t)) {
            if (k.kind != TK.WORD) continue;
            switch (k.text.toUpperCase(Locale.ROOT)) {
                case "INSERT": case "UPDATE": case "DELETE": case "MERGE": case "INTO": // SELECT INTO, FOR UPDATE, WITH ... DELETE
                case "SHARE": case "NEXTVAL": case "SETVAL":
                    return false;
                default:
                    break;
            }
        }
        return true;
    }

    /** 결과 전체에 걸리는 LIMIT / FETCH FIRST 가 SQL 에 있는지 (서브쿼리 안의 것은 빼고). */
    public static boolean hasOwnLimit(String sql, DbType t) {
        List<Tok> toks = lex(sql, t);
        boolean wrapped = !toks.isEmpty() && toks.get(0).sym('('); // (SELECT ... LIMIT 10) 처럼 통째로 묶은 경우
        int depth = 0;
        for (Tok k : toks) {
            if (k.sym('(')) depth++;
            else if (k.sym(')')) depth--;
            else if ((depth == 0 || wrapped) && (k.word("LIMIT") || k.word("FETCH"))) return true;
        }
        return false;
    }

    /** WHERE 없는 UPDATE / DELETE 인지 (실행 전 확인용). */
    public static boolean isUnboundedWrite(String sql, DbType t) {
        String w = firstWord(sql);
        if (!w.equals("UPDATE") && !w.equals("DELETE")) return false;
        for (Tok k : lex(sql, t)) if (k.word("WHERE")) return false;
        return true;
    }
}
