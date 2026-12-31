package com.dbdesk.core;

import com.dbdesk.core.SqlTables.TK;
import com.dbdesk.core.SqlTables.Tok;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 실행 오류가 SQL 의 어디에서 났는지 찾는다. DB 마다 알려 주는 방식이 다르다. */
public final class SqlErrors {
    private SqlErrors() {
    }

    /** 오류가 난 단어의 위치 {시작, 끝} (sql 기준). 알 수 없으면 null. */
    public static int[] locate(DbType t, String sql, SQLException e) {
        try {
            switch (t) {
                case POSTGRESQL:
                    return postgres(sql, e);
                case ORACLE:
                    return oracle(sql, e);
                case MARIADB:
                    return maria(sql, e);
                default:
                    return h2(sql, e);
            }
        } catch (RuntimeException x) {
            return null;
        }
    }

    private static Object call(Object o, String method) {
        try {
            return o == null ? null : o.getClass().getMethod(method).invoke(o);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ DB 별

    /** PostgreSQL: 오류 메시지에 글자 위치(1부터)가 들어 있다. */
    private static int[] postgres(String sql, SQLException e) {
        Object pos = call(call(e, "getServerErrorMessage"), "getPosition");
        if (!(pos instanceof Integer) || (Integer) pos <= 0) return null;
        return token(sql, DbType.POSTGRESQL, SqlComments.toOriginal(sql, DbType.POSTGRESQL, (Integer) pos - 1));
    }

    private static final Pattern ORA_NAME = Pattern.compile("ORA-00904: ((?:\"[^\"]+\"\\.)*\"[^\"]+\")");

    /**
     * Oracle: 원인 예외(OracleDatabaseException)에 위치(0부터)가 있다. 서버가 바이트로 세어 주므로 앞에 한글이 있으면
     * 글자 위치로 바꿔야 하는데 문자셋을 알 수 없어, 단어가 시작하는 자리와 맞는 쪽을 고른다.
     */
    private static int[] oracle(String sql, SQLException e) {
        Object pos = call(e.getCause(), "getErrorPosition");
        if (!(pos instanceof Integer)) return null;
        int p = (Integer) pos;
        if (p < 0 || p == 0 && e.getErrorCode() != 900) return null; // 0 은 대개 위치를 모른다는 뜻
        String sent = SqlComments.executable(sql, DbType.ORACLE);
        Set<Integer> tries = new LinkedHashSet<>();
        for (Charset c : new Charset[]{StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1, Charset.forName("MS949")}) {
            int at = charIndex(sent, p, c);
            if (at >= 0) tries.add(SqlComments.toOriginal(sql, DbType.ORACLE, at));
        }
        List<int[]> named = new ArrayList<>();
        Matcher m = ORA_NAME.matcher(String.valueOf(e.getMessage()));
        if (m.find()) named = find(sql, DbType.ORACLE, m.group(1).replace("\"", ""));
        for (int at : tries) for (int[] r : named) if (at >= r[0] && at < r[1] || r.length > 2 && at == r[2]) return new int[]{r[0], r[1]};
        for (int at : tries) for (Tok k : SqlTables.lex(sql, DbType.ORACLE)) if (k.pos == at) return new int[]{k.pos, k.end};
        if (named.size() == 1) return new int[]{named.get(0)[0], named.get(0)[1]};
        return tries.isEmpty() ? null : token(sql, DbType.ORACLE, tries.iterator().next());
    }

    /** 문자셋 c 로 bytes 번째 바이트가 있는 글자. 글자 경계가 아니면 -1. ISO_8859_1 은 글자 하나를 1바이트로 센다. */
    private static int charIndex(String s, int bytes, Charset c) {
        if (c == StandardCharsets.ISO_8859_1) return bytes <= s.length() ? bytes : -1;
        int b = 0;
        for (int i = 0; i < s.length(); ) {
            if (b == bytes) return i;
            if (b > bytes) return -1;
            int cp = s.codePointAt(i);
            int w = Character.charCount(cp);
            b += cp < 128 ? 1 : s.substring(i, i + w).getBytes(c).length;
            i += w;
        }
        return b == bytes ? s.length() : -1;
    }

    private static final Pattern NEAR = Pattern.compile("near '(.*)' at line (\\d+)", Pattern.DOTALL);
    private static final Pattern QUOTED = Pattern.compile("'([^']+)'");
    private static final Pattern ROUTINE = Pattern.compile("(?:FUNCTION|PROCEDURE) (\\S+) does not exist");
    /** 메시지 맨 앞 따옴표 안에 틀린 이름이 들어 있는 오류들. */
    private static final List<Integer> MARIA_NAME = Arrays.asList(1049, 1051, 1052, 1054, 1072, 1091, 1109, 1110, 1146, 1176, 1364);

    /** MariaDB: 문법 오류는 그 자리부터의 글자와 줄 번호를, 이름 오류는 이름만 알려 준다. */
    private static int[] maria(String sql, SQLException e) {
        String msg = String.valueOf(e.getMessage());
        int code = e.getErrorCode();
        if (code == 1064) {
            Matcher m = NEAR.matcher(msg);
            if (!m.find()) return null;
            String near = m.group(1).replace("\r", "");
            String sent = SqlComments.executable(sql, DbType.MARIADB); // 서버가 받은 글 (글자 수는 같다)
            int line = Integer.parseInt(m.group(2));
            if (near.isEmpty()) return token(sql, DbType.MARIADB, sql.length()); // 문장이 덜 끝남
            for (; !near.isEmpty(); near = near.substring(0, near.length() - 1)) { // 80자에서 한글이 잘렸을 수 있다
                int best = -1;
                for (int i = sent.indexOf(near); i >= 0; i = sent.indexOf(near, i + 1)) {
                    if (best < 0 || lineOf(sql, i) == line && lineOf(sql, best) != line) best = i;
                    else if (lineOf(sql, i) == line && sql.length() - i == near.length()) best = i; // 문장 끝까지 이어지는 쪽
                }
                if (best >= 0) return token(sql, DbType.MARIADB, best);
                if (near.length() < 70) return null;
            }
            return null;
        }
        Matcher m = code == 1305 ? ROUTINE.matcher(msg) : MARIA_NAME.contains(code) ? QUOTED.matcher(msg) : null;
        return m == null || !m.find() ? null : named(sql, DbType.MARIADB, m.group(1));
    }

    private static final Pattern H2_NAME = Pattern.compile("(?:Table|Column|Schema|Function) \"(.+?)\" (?:not found|\\()");

    private static int[] h2(String sql, SQLException e) {
        String msg = String.valueOf(e.getMessage());
        int mark = msg.indexOf("[*]");
        int from = msg.indexOf('"');
        if (mark > from && from >= 0) return token(sql, DbType.H2, SqlComments.toOriginal(sql, DbType.H2, mark - from - 1));
        Matcher m = H2_NAME.matcher(msg);
        return m.find() ? named(sql, DbType.H2, m.group(1)) : null;
    }

    // ------------------------------------------------------------------ 찾기

    private static int lineOf(String s, int at) {
        int n = 1;
        for (int i = 0; i < at; i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    /** at 에 있는 단어. 빈칸이면 다음 단어, 끝이면 마지막 단어. */
    private static int[] token(String sql, DbType t, int at) {
        Tok last = null;
        for (Tok k : SqlTables.lex(sql, t)) {
            if (k.end > at) return new int[]{k.pos, k.end};
            last = k;
        }
        return last == null ? null : new int[]{last.pos, last.end};
    }

    private static int[] named(String sql, DbType t, String name) {
        List<int[]> l = find(sql, t, name);
        return l.isEmpty() ? null : new int[]{l.get(0)[0], l.get(0)[1]};
    }

    /** a.b.c 의 마지막 이름이 나오는 곳들 {시작, 끝, 앞 이름까지 포함한 시작}. 앞 이름까지 맞는 곳이 있으면 그것만. */
    private static List<int[]> find(String sql, DbType t, String name) {
        String[] want = name.split("\\.");
        List<Tok> toks = SqlTables.lex(sql, t);
        List<int[]> exact = new ArrayList<>();
        List<int[]> loose = new ArrayList<>();
        for (int i = 0; i < toks.size(); i++) {
            Tok k = toks.get(i);
            if (k.kind != TK.WORD && k.kind != TK.QUOTED || !k.text.equalsIgnoreCase(want[want.length - 1])) continue;
            int j = i;
            int w = want.length - 1;
            while (w > 0 && j >= 2 && toks.get(j - 1).sym('.') && toks.get(j - 2).text.equalsIgnoreCase(want[w - 1])) {
                j -= 2;
                w--;
            }
            int[] r = {k.pos, k.end, toks.get(j).pos};
            (w == 0 ? exact : loose).add(r);
        }
        return exact.isEmpty() ? loose : exact;
    }
}
