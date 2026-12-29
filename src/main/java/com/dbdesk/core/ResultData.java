package com.dbdesk.core;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 조회 결과 하나. 첫 페이지를 읽은 뒤 행이 더 남아 있으면 커서를 열어 둔 채로 "더 가져오기"를 지원한다.
 * fetchMore / closeCursor 는 콘솔의 실행 스레드에서만 부른다.
 */
public class ResultData {

    /** 결과 컬럼 정보. */
    public static final class Col {
        public String label;
        /** 원래 컬럼 이름 (별칭이 아닌). 모르면 label. */
        public String name;
        public String table;
        public String schema;
        public String typeName;
        public int sqlType;
        public int precision;
        public int scale;
        /** 테이블 컬럼 코멘트 (나중에 채워짐). */
        public volatile String comment;
        /** 코멘트를 찾은 테이블 (툴팁용). */
        public volatile String sourceTable;
    }

    public final String sql;
    public final DbType db;
    public final List<Col> cols = new ArrayList<>();
    public final List<Object[]> rows = new ArrayList<>();
    public boolean hasMore;
    /** PG 자동커밋 상태의 최대 행 제한에 걸렸는지. */
    public boolean truncated;
    public long elapsedMs;

    /** 사용자가 멈춰서 / 메모리가 부족해서 도중에 그만 읽었는지. */
    public volatile boolean stopped;
    public volatile boolean lowMemory;

    private volatile Statement st;
    private volatile ResultSet rs;

    public ResultData(String sql, DbType db) {
        this.sql = sql;
        this.db = db;
    }

    /** 메타데이터와 첫 페이지를 읽는다. */
    public void read(ResultSet rs, int pageSize) throws SQLException {
        readColumns(rs);
        this.rs = rs;
        fetch(pageSize, () -> false, null);
    }

    /** 컬럼 정보만 읽는다 (커서는 건드리지 않음). */
    public void readColumns(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        int n = md.getColumnCount();
        for (int i = 1; i <= n; i++) {
            final int k = i;
            Col c = new Col();
            c.label = safe(() -> md.getColumnLabel(k));
            if (c.label == null || c.label.isEmpty()) c.label = safe(() -> md.getColumnName(k));
            c.name = safe(() -> md.getColumnName(k));
            c.table = safe(() -> md.getTableName(k));
            c.schema = db == DbType.MARIADB ? safe(() -> md.getCatalogName(k)) : safe(() -> md.getSchemaName(k));
            c.typeName = safe(() -> md.getColumnTypeName(k));
            try {
                c.sqlType = md.getColumnType(i);
                c.precision = md.getPrecision(i);
                c.scale = md.getScale(i);
            } catch (SQLException | RuntimeException ignored) {
                // 일부 드라이버는 지원하지 않음
            }
            if (db == DbType.POSTGRESQL) {
                // pgjdbc: getColumnName 은 별칭을 돌려주므로 원래 이름/스키마는 PGResultSetMetaData 에서 읽는다
                String base = reflect(md, "getBaseColumnName", i);
                if (base != null && !base.isEmpty()) c.name = base;
                String bt = reflect(md, "getBaseTableName", i);
                if (bt != null && !bt.isEmpty()) c.table = bt;
                String bs = reflect(md, "getBaseSchemaName", i);
                if (bs != null && !bs.isEmpty()) c.schema = bs;
            }
            if (c.name == null || c.name.isEmpty()) c.name = c.label;
            cols.add(c);
        }
    }

    private interface SqlSupplier {
        String get() throws SQLException;
    }

    private static String safe(SqlSupplier s) {
        try {
            String v = s.get();
            return v == null ? "" : v;
        } catch (SQLException | RuntimeException e) {
            return "";
        }
    }

    private static String reflect(ResultSetMetaData md, String method, int i) {
        try {
            Method m = md.getClass().getMethod(method, int.class);
            m.setAccessible(true);
            Object v = m.invoke(md, i);
            return v == null ? null : v.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 최대 n 행을 더 읽는다. 읽은 행 수를 돌려준다.
     * stop 이 true 가 되거나 메모리가 부족하면 읽은 데까지만 두고 멈춘다 (커서는 열어 두므로 이어서 읽을 수 있다).
     */
    public int fetch(int n, java.util.function.BooleanSupplier stop, java.util.function.IntConsumer progress) throws SQLException {
        ResultSet rs = this.rs;
        if (rs == null) return 0;
        stopped = false;
        lowMemory = false;
        int count = 0;
        int cn = cols.size();
        boolean more = false;
        while (count < n) {
            if (stop.getAsBoolean()) {
                stopped = true;
                more = true;
                break;
            }
            if (count > 0 && count % 200 == 0 && Memory.low()) {
                lowMemory = true;
                more = true;
                break;
            }
            if (!rs.next()) {
                more = false;
                break;
            }
            Object[] row = new Object[cn];
            for (int i = 0; i < cn; i++) row[i] = Values.read(rs, i + 1, cols.get(i).sqlType, db);
            rows.add(row);
            count++;
            more = true;
            if (progress != null && count % 1000 == 0) progress.accept(rows.size());
        }
        hasMore = more && (count == n || stopped || lowMemory);
        if (!hasMore) closeCursor();
        return count;
    }

    /** 커서를 넘겨받아 열어 둔다 (다음 페이지용). */
    public void keep(Statement st) {
        this.st = st;
    }

    /** 열어 둔 커서의 Statement (취소용). */
    public Statement statement() {
        return st;
    }

    /** 첫 페이지를 읽다가 오류가 났을 때: 남은 행이 있는 결과로 보고 closeCursor 가 서버에서 멈추고 닫게 한다. */
    public void failed(Statement st) {
        this.st = st;
        hasMore = true;
    }

    /** 연결을 강제로 끊었을 때: 닫으려고 기다리지 않고 커서를 버린다. */
    public void abandon() {
        rs = null;
        st = null;
    }

    public boolean cursorOpen() {
        return rs != null;
    }

    public void closeCursor() {
        ResultSet rs = this.rs;
        Statement st = this.st;
        if (rs == null && st == null) return;
        // MariaDB 는 스트리밍 결과를 닫을 때 남은 행을 모두 읽으므로, 먼저 서버에서 멈춘다
        boolean killed = hasMore && db == DbType.MARIADB && st != null && Conns.killMariaDbQuery(st);
        try {
            if (rs != null) rs.close();
        } catch (SQLException ignored) {
            // 무시
        }
        Connection c = null;
        try {
            if (killed) c = st.getConnection();
            if (st != null) st.close();
        } catch (SQLException ignored) {
            // 무시
        }
        if (c != null) {
            // 행이 얼마 안 남아 이미 다 보낸 뒤였다면 취소가 다음 문장에 걸릴 수 있으므로, 빈 문장이 대신 받게 한다
            try (Statement s = c.createStatement()) {
                s.execute("SELECT 1");
            } catch (SQLException ignored) {
                // 취소를 받았거나 연결이 끊김 (다음 실행 때 확인한다)
            }
        }
        this.rs = null;
        this.st = null;
    }
}
