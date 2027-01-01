package com.dbdesk.core;

import com.dbdesk.core.SqlTables.TK;
import com.dbdesk.core.SqlTables.Tok;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 문장에 나온 테이블과 컬럼의 코멘트 (에디터의 줄 오른쪽에 보여 주려고). */
public final class SqlHints {

    /** 테이블 정보 찾기. 기다리지 않고 아는 것만 답한다. 모르면 null. */
    public interface Lookup {
        TableInfo info(String schema, String name);

        List<ColumnInfo> columnInfos(String schema, String name);
    }

    /** 코멘트 하나. */
    public static final class Hint {
        /** 이름이 있는 위치 (글 전체 기준). */
        public final int pos;
        public final String name;
        public final String comment;

        Hint(int pos, String name, String comment) {
            this.pos = pos;
            this.name = name;
            this.comment = comment;
        }

        @Override
        public String toString() {
            return name + "=" + comment;
        }
    }

    private static final Set<String> VERBS = SqlWords.set("SELECT INSERT UPDATE DELETE MERGE WITH REPLACE EXPLAIN");

    private SqlHints() {
    }

    /** 문장의 테이블/컬럼 코멘트를 나온 순서대로. */
    public static List<Hint> find(SqlSplitter.Stmt s, DbType t, Lookup l) {
        SqlWords w = new SqlWords(s, t);
        String verb = w.first();
        return verb == null || !VERBS.contains(verb) ? Collections.emptyList() : new Finder(w, verb, l).run();
    }

    private static final class Finder {
        final SqlWords w;
        final Lookup l;
        final Map<Integer, SqlWords.Ref> refAt = new TreeMap<>(); // 토큰 번호 → 테이블 (나온 순서)
        final List<Integer> selects = new ArrayList<>();

        Finder(SqlWords w, String verb, Lookup l) {
            this.w = w;
            this.l = l;
            w.ctes();
            w.tables(verb);
            for (int i = 0; i < w.n; i++) {
                for (SqlWords.Ref r : w.refs) if (r.tok == w.at(i)) refAt.put(i, r);
                if (w.at(i).word("SELECT") && w.frames[i] != null) selects.add(i);
            }
        }

        List<Hint> run() {
            List<Hint> out = new ArrayList<>();
            for (int i = 0; i < w.n; i++) {
                Tok k = w.at(i);
                String c = refAt.containsKey(i) ? table(refAt.get(i)) : column(i);
                if (c != null && !c.isEmpty()) out.add(new Hint(w.s.start + k.pos, k.text, c));
            }
            return out;
        }

        String table(SqlWords.Ref r) {
            TableInfo t = r.derived ? null : l.info(r.schema, r.name);
            if (t == null || t.comment.isEmpty()) return null;
            StringBuilder pk = new StringBuilder();
            List<ColumnInfo> cols = l.columnInfos(r.schema, r.name);
            if (cols != null) for (ColumnInfo c : cols) if (c.pk) pk.append(pk.length() == 0 ? "" : ", ").append(c.name);
            return clean(t.comment) + (pk.length() == 0 ? "" : " [PK(" + pk + ")]");
        }

        /** i 가 컬럼이면 코멘트, 아니거나 모르면 null. */
        String column(int i) {
            Tok k = w.at(i);
            if (w.done.contains(i) || k.kind != TK.WORD && k.kind != TK.QUOTED || w.string(k) || w.number(k)) return null;
            if (w.at(i + 1).sym('.') || w.at(i + 1).sym('(') && !w.at(i + 2).text.equals("+")) return null; // 별칭, 함수
            String q = null;
            if (w.at(i - 1).sym('.')) {
                q = w.at(i - 2).text;
            } else {
                // 줄 맨 앞의 이름은 앞줄에서 쉼표를 빠뜨린 것일 수 있으므로 별칭으로 보지 않는다
                boolean ownLine = w.valueEnd(i - 1) && w.s.sql.substring(w.at(i - 1).end, k.pos).indexOf('\n') >= 0;
                boolean slot = w.valueSlot(i) || ownLine || w.at(i - 1).word("UPDATE") || w.at(i - 1).word("FROM");
                if (!slot || w.callOrLabel(i)) return null;
            }
            for (SqlWords.Frame f = scope(i); f != null; f = f.parent == null ? null : f.parent.scope()) {
                List<SqlWords.Ref> here = new ArrayList<>();
                for (Map.Entry<Integer, SqlWords.Ref> e : refAt.entrySet()) {
                    SqlWords.Ref r = e.getValue();
                    if (!r.derived && r.frame != null && r.frame.scope() == f && part(f, e.getKey()) == part(f, i) && named(r, q)) here.add(r);
                }
                Set<String> c = comments(here, k.text);
                if (!c.isEmpty()) return c.iterator().next();
            }
            // 하위 조회를 거쳐 온 컬럼: 이 문장 어디서나 뜻이 하나면 그것
            if (q != null) for (SqlWords.Ref r : w.refs) if (!r.derived && named(r, q)) return null; // 그 테이블에 없는 컬럼
            Set<String> any = comments(w.refs, k.text);
            return any.size() == 1 ? any.iterator().next() : null;
        }

        private SqlWords.Frame scope(int i) {
            return w.frames[i] == null ? null : w.frames[i].scope();
        }

        private static boolean named(SqlWords.Ref r, String q) {
            return q == null || q.equalsIgnoreCase(r.alias) || q.equalsIgnoreCase(r.name);
        }

        /** UNION 이나 INSERT ... SELECT 로 나뉜 것 중 몇 번째 부분인지. */
        private int part(SqlWords.Frame f, int i) {
            int n = 0;
            for (int s : selects) if (s <= i && w.frames[s] == f) n++;
            return n;
        }

        private Set<String> comments(List<SqlWords.Ref> refs, String column) {
            Set<String> out = new LinkedHashSet<>();
            for (SqlWords.Ref r : refs) {
                List<ColumnInfo> cols = r.derived ? null : l.columnInfos(r.schema, r.name);
                if (cols != null) for (ColumnInfo c : cols) if (c.name.equalsIgnoreCase(column) && !c.comment.isEmpty()) out.add(clean(c.comment));
            }
            return out;
        }
    }

    private static String clean(String comment) {
        return comment.replaceAll("\\s+", " ").trim();
    }

    /**
     * 줄마다 보여 줄 글: {줄 시작 위치 → 글}. 한 줄에 하나면 코멘트만, 여럿이면 "이름: 코멘트" 를 쉼표로 잇는다.
     * 그 줄에 이미 적혀 있는 코멘트는 뺀다.
     */
    public static Map<Integer, String> byLine(String text, List<Hint> hints) {
        Map<Integer, Map<String, String>> lines = new LinkedHashMap<>();
        for (Hint h : hints) {
            int a = text.lastIndexOf('\n', h.pos - 1) + 1;
            int b = text.indexOf('\n', h.pos);
            String line = text.substring(a, b < 0 ? text.length() : b);
            int mark = h.comment.indexOf(" [PK(");
            if (line.contains(mark < 0 ? h.comment : h.comment.substring(0, mark))) continue;
            lines.computeIfAbsent(a, k -> new LinkedHashMap<>()).putIfAbsent(h.name.toUpperCase(java.util.Locale.ROOT) + "\n" + h.comment, h.name + ": " + h.comment);
        }
        Map<Integer, String> out = new LinkedHashMap<>();
        for (Map.Entry<Integer, Map<String, String>> e : lines.entrySet()) {
            Map<String, String> m = e.getValue();
            String only = m.keySet().iterator().next();
            out.put(e.getKey(), m.size() == 1 ? only.substring(only.indexOf('\n') + 1) : String.join(", ", m.values()));
        }
        return out;
    }
}
