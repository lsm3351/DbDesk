package com.dbdesk.core;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 조회 결과 하나. 첫 페이지를 읽은 뒤 행이 더 남아 있으면 "더 가져오기"를 지원한다.
 * 서버에 행 수를 제한해 조회했으면(RowLimit) 제한을 늘려 다시 실행하고, 아니면 커서를 열어 두었다가 이어서 읽는다.
 * fetch / closeCursor 는 콘솔의 실행 스레드에서만 부른다.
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
    public List<Object[]> rows = new ArrayList<>();
    public boolean hasMore;
    /** PG 자동커밋 상태의 최대 행 제한(RowLimit.PG_MAX)에 걸렸는지. */
    public boolean truncated;
    public long elapsedMs;

    /** 사용자가 멈춰서 / 메모리가 부족해서 도중에 그만 읽었는지. */
    public volatile boolean stopped;
    public volatile boolean lowMemory;

    /** 실행할 때 콘솔의 세션 상태 번호. 그 뒤로 스키마 등이 바뀌었으면 같은 SQL 이 다른 결과를 낼 수 있다. */
    public int session;

    /** 서버에 건 행 제한 (0 이면 없음). */
    private int limit;
    /** 제한을 늘려 다시 실행하면 더 가져올 수 있는지. */
    private boolean limited;
    /** 서버가 보낸 것을 끝까지 읽었는지. */
    private boolean ended;

    private volatile Statement st;
    private volatile ResultSet rs;

    public ResultData(String sql, DbType db) {
        this.sql = sql;
        this.db = db;
    }

    /** 읽기 전에: 실행할 때 건 행 제한(0 이면 없음)과, 제한을 늘려 다시 실행해도 되는 조회인지. */
    public void limit(int limit, boolean again) {
        this.limit = limit;
        limited = again;
    }

    /** 메타데이터와 첫 페이지를 읽는다. */
    public void read(ResultSet rs, int pageSize) throws SQLException {
        read(rs, pageSize, () -> false, null);
    }

    public void read(ResultSet rs, int n, java.util.function.BooleanSupplier stop, java.util.function.IntConsumer progress) throws SQLException {
        readColumns(rs);
        this.rs = rs;
        fetch(n, stop, progress);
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
        boolean end = false;
        while (count < n) {
            if (stop.getAsBoolean()) {
                stopped = true;
                break;
            }
            if (count > 0 && count % 200 == 0 && Memory.low()) {
                lowMemory = true;
                break;
            }
            if (!rs.next()) {
                end = true;
                break;
            }
            readRow(rs);
            count++;
            if (progress != null && count % 1000 == 0) progress.accept(rows.size());
        }
        boolean full = limit > 0 && rows.size() >= limit && !stopped && !lowMemory;
        if (full && !end) { // 제한만큼 받았으면 서버는 이미 끝났다
            end = !rs.next();
            if (!end) { // 서버가 제한을 따르지 않았다: 커서를 열어 두고 이어서 읽는다
                readRow(rs);
                count++;
                limit(0, false);
            }
        }
        truncated = end && full && db == DbType.POSTGRESQL && limit >= RowLimit.PG_MAX;
        hasMore = !end || full && !truncated;
        ended = end;
        if (end) closeCursor();
        return count;
    }

    private void readRow(ResultSet rs) throws SQLException {
        int cn = cols.size();
        Object[] row = new Object[cn];
        for (int i = 0; i < cn; i++) row[i] = Values.read(rs, i + 1, cols.get(i).sqlType, db);
        rows.add(row);
    }

    /** "더 가져오기"를 할 수 있는지. 커서가 닫혔어도 제한을 걸어 조회한 결과면 다시 실행해서 가져온다. */
    public boolean canFetchMore() {
        return hasMore && (rs != null || limited);
    }

    /** 제한을 늘려 다시 조회한 결과로 바꾼다 (컬럼과 코멘트는 그대로). 화면 스레드에서 부른다. */
    public void adopt(ResultData d) {
        rows = d.rows;
        hasMore = d.hasMore;
        truncated = d.truncated;
        stopped = d.stopped;
        lowMemory = d.lowMemory;
        limit = d.limit;
        limited = d.limited;
        ended = d.ended;
        st = d.st;
        rs = d.rs;
        d.abandon();
    }

    /** 컬럼 구성이 같은지. */
    public boolean sameColumns(ResultData d) {
        if (cols.size() != d.cols.size()) return false;
        for (int i = 0; i < cols.size(); i++) {
            if (!cols.get(i).label.equals(d.cols.get(i).label) || cols.get(i).sqlType != d.cols.get(i).sqlType) return false;
        }
        return true;
    }

    /** 앞쪽 행이 before 와 같은지 (같으면 화면에서는 뒤에 더하기만 하면 된다). */
    public boolean startsWith(List<Object[]> before) {
        if (rows.size() < before.size()) return false;
        for (int r = 0; r < before.size(); r++) {
            Object[] a = before.get(r);
            Object[] b = rows.get(r);
            for (int i = 0; i < a.length; i++) {
                if (!Objects.equals(a[i], b[i]) && !Objects.equals(Values.text(a[i]), Values.text(b[i]))) return false;
            }
        }
        return true;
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
        ended = false;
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
        boolean killed = hasMore && !ended && db == DbType.MARIADB && st != null && Conns.killMariaDbQuery(st);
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
