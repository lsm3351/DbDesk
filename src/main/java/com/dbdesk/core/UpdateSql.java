package com.dbdesk.core;

import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 조회 결과의 행으로 UPDATE 문을 만든다. 조건은 기본키, 없으면 비교할 수 있는 모든 컬럼. */
public final class UpdateSql {

    /** sql 이 비어 있으면 만들지 못한 것이고, note 에 이유가 있다. */
    public static final class Result {
        public final String sql;
        public final int count;
        public final String note;

        Result(String sql, int count, String note) {
            this.sql = sql;
            this.count = count;
            this.note = note;
        }

        /** SQL 맨 위에 주의 문구를 더한다. */
        public Result withWarning(String w) {
            return sql.isEmpty() ? this : new Result("-- 주의: " + w + "\n" + sql, count, note.isEmpty() ? w : note + " " + w);
        }
    }

    private UpdateSql() {
    }

    /**
     * @param table     SQL 에 쓸 테이블 이름 (필요하면 스키마와 따옴표 포함)
     * @param tableCols 테이블의 컬럼 (모르면 빈 목록)
     * @param usable    이 테이블의 것으로 볼 결과 컬럼 번호
     * @param set       SET 에 넣을 결과 컬럼 번호. null 이면 기본키를 뺀 전부
     */
    public static Result build(DbType db, String table, List<ColumnInfo> tableCols, List<ResultData.Col> cols,
                               List<Integer> usable, Set<Integer> set, List<Object[]> rows) {
        List<Integer> idx = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<Integer> pk = new ArrayList<>(); // idx 안에서의 위치
        Set<String> seen = new HashSet<>();
        int pkTotal = 0;
        for (ColumnInfo c : tableCols) if (c.pk) pkTotal++;
        for (int i : usable) {
            ResultData.Col col = cols.get(i);
            String name = col.name == null || col.name.isEmpty() ? col.label : col.name;
            if (!tableCols.isEmpty()) {
                ColumnInfo ci = find(tableCols, name);
                if (ci == null) continue; // 계산식이나 다른 테이블의 컬럼
                name = ci.name;
                if (!seen.add(name)) continue;
                if (ci.pk) pk.add(idx.size());
            } else if (!seen.add(name)) {
                continue;
            }
            idx.add(i);
            names.add(name);
        }
        boolean byKey = pkTotal > 0 && pk.size() == pkTotal;

        List<Integer> sets = new ArrayList<>();
        List<Integer> where = new ArrayList<>();
        for (int k = 0; k < idx.size(); k++) {
            if (!pk.contains(k) && (set == null || set.contains(idx.get(k)))) sets.add(k);
            if (byKey ? pk.contains(k) : comparable(cols.get(idx.get(k)).sqlType)) where.add(k);
        }
        if (sets.isEmpty()) return new Result("", 0, "UPDATE 로 바꿀 컬럼이 없습니다. (기본키, 계산식, 다른 테이블의 컬럼은 제외됩니다)");
        if (where.isEmpty()) return new Result("", 0, "행을 구분할 컬럼이 없어 UPDATE 문을 만들 수 없습니다. 기본키를 함께 조회하세요.");

        Set<String> out = new LinkedHashSet<>(); // 조인으로 같은 행이 여러 번 나오면 하나만
        int noKey = 0;
        int bigBlob = 0;
        for (Object[] row : rows) {
            if (byKey && pk.stream().anyMatch(k -> row[idx.get(k)] == null)) { // OUTER JOIN 에서 짝이 없는 행
                noKey++;
                continue;
            }
            StringBuilder sb = new StringBuilder("UPDATE ").append(table);
            int first = sb.length();
            for (int k : sets) {
                if (Values.partial(row[idx.get(k)])) { // 앞부분만 받은 큰 BLOB: 넣으면 원래 값이 지워진다
                    bigBlob++;
                    continue;
                }
                sb.append(sb.length() == first ? "\nSET " : "\n  , ").append(db.quote(names.get(k))).append(" = ")
                        .append(Values.literal(row[idx.get(k)], db));
            }
            if (sb.length() == first) continue;
            for (int n = 0; n < where.size(); n++) {
                int k = where.get(n);
                Object v = row[idx.get(k)];
                sb.append(n == 0 ? "\nWHERE " : "\n  AND ").append(db.quote(names.get(k)))
                        .append(v == null ? " IS NULL" : " = " + Values.literal(v, db));
            }
            out.add(sb.append(";\n").toString());
        }
        if (out.isEmpty()) return new Result("", 0, bigBlob > 0 ? "큰 BLOB 값은 UPDATE 문으로 만들 수 없습니다."
                : "선택한 행의 기본키가 비어 있어 UPDATE 문을 만들 수 없습니다.");
        String warn = byKey ? "" : pkTotal > 0
                ? "조회 결과에 기본키가 모두 들어 있지 않아 다른 컬럼을 조건으로 썼습니다. 여러 행이 바뀔 수 있습니다."
                : "기본키를 찾지 못해 조회한 컬럼을 조건으로 썼습니다. 여러 행이 바뀔 수 있습니다.";
        String sql = (warn.isEmpty() ? "" : "-- 주의: " + warn + "\n") + String.join("\n", out);
        Result r = new Result(sql, out.size(), warn + (noKey > 0 ? (warn.isEmpty() ? "" : " ") + "기본키가 빈 " + noKey + "행은 뺐습니다." : ""));
        return bigBlob == 0 ? r : r.withWarning("큰 BLOB 값 " + bigBlob + "개는 SQL 로 옮길 수 없어 SET 에서 뺐습니다.");
    }

    private static ColumnInfo find(List<ColumnInfo> l, String name) {
        for (ColumnInfo c : l) if (c.name.equals(name)) return c;
        for (ColumnInfo c : l) if (c.name.toUpperCase(Locale.ROOT).equals(name.toUpperCase(Locale.ROOT))) return c;
        return null;
    }

    /** WHERE 에서 = 로 비교해도 되는 타입인지 (LOB, 실수, 특수 타입 제외). */
    private static boolean comparable(int t) {
        switch (t) {
            case Types.CLOB: case Types.NCLOB: case Types.BLOB: case Types.SQLXML:
            case Types.LONGVARCHAR: case Types.LONGNVARCHAR: case Types.LONGVARBINARY:
            case Types.FLOAT: case Types.REAL: case Types.DOUBLE: case 100: case 101: // Oracle BINARY_FLOAT/DOUBLE
            case Types.ARRAY: case Types.STRUCT: case Types.OTHER:
                return false;
            default:
                return true;
        }
    }
}
