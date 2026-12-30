package com.dbdesk.core;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 조회할 때 화면에 보일 만큼만 보내라고 서버에 알린다.
 * 알리지 않으면 PostgreSQL 은 결과를 통째로 보내고, MariaDB 는 결과를 닫을 때까지 조회를 끝내지 못한다.
 * Oracle 은 드라이버가 필요한 만큼씩만 받아 오므로 쓰지 않는다.
 */
public final class RowLimit {
    /** PostgreSQL 자동 커밋: 드라이버가 결과를 모두 메모리에 올리므로 이보다 많이 받지 않는다. */
    public static final int PG_MAX = 100_000;

    private RowLimit() {
    }

    /** 첫 조회에 걸 행 제한. 걸 수 없거나 걸면 안 되는 문장이면 0. */
    public static int first(Connection c, DbType t, String sql, int page) {
        return SqlTables.isPlainQuery(sql, t) && supported(c, t, sql) ? next(t, 0, page) : 0;
    }

    private static boolean supported(Connection c, DbType t, String sql) {
        try {
            switch (t) {
                case POSTGRESQL:
                    return c.getAutoCommit(); // 수동 커밋이면 드라이버가 한 페이지씩 받는다
                case MARIADB: {
                    if (SqlTables.hasOwnLimit(sql, t)) return false; // SQL 에 적힌 LIMIT 이 우선이라 소용없다
                    DatabaseMetaData md = c.getMetaData();
                    int major = md.getDatabaseMajorVersion();
                    return "MariaDB".equals(md.getDatabaseProductName())
                            && (major > 10 || major == 10 && md.getDatabaseMinorVersion() >= 1);
                }
                case H2:
                    return true;
                default:
                    return false;
            }
        } catch (SQLException | RuntimeException e) {
            return false;
        }
    }

    /**
     * loaded 행을 받은 뒤 n 행을 더 볼 때 걸 제한. 0 이면 제한 없음.
     * 누를 때마다 SQL 을 다시 실행하지 않도록 지금의 10배까지 넉넉히 받는다.
     */
    public static int next(DbType t, int loaded, int n) {
        long want = Math.max((long) loaded + n, loaded * 10L);
        if (t == DbType.POSTGRESQL) return (int) Math.min(want, PG_MAX);
        return want >= Integer.MAX_VALUE ? 0 : (int) want;
    }

    /** 제한을 걸고 실행한다. 결과 집합이면 true. */
    public static boolean execute(Statement st, DbType t, String sql, int limit) throws SQLException {
        if (limit <= 0) return st.execute(sql);
        if (t != DbType.MARIADB) {
            st.setMaxRows(limit);
            return st.execute(sql);
        }
        // 드라이버의 setMaxRows 는 서버가 제한을 따르지 않을 때 남은 행을 끝까지 읽으므로 쓰지 않는다
        try {
            return st.execute("SET STATEMENT SQL_SELECT_LIMIT=" + limit + " FOR " + sql);
        } catch (SQLException e) {
            if (e.getErrorCode() != 1064) throw e;
            return st.execute(sql); // 문법 오류: 제한 때문인지 SQL 이 틀렸는지 원래 문장으로 확인한다
        }
    }
}
