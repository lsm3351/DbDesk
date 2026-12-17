package com.dbdesk.core;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 접속 하나의 메타데이터(스키마, 테이블, 컬럼, 코멘트, DDL) 조회.
 * 콘솔과 별도의 전용 커넥션을 쓰므로 쿼리 실행 중에도 트리와 코멘트를 읽을 수 있다. 결과는 캐시한다.
 */
public class MetaService {
    private final ConnectionInfo info;
    private Connection conn;
    private long lastUse;
    private String currentSchema;

    private List<String> schemas;
    private final Map<String, List<TableInfo>> tables = new HashMap<>();
    private final Map<String, List<ColumnInfo>> columns = new HashMap<>();
    private final Map<String, Map<String, String>> comments = new HashMap<>();

    public MetaService(ConnectionInfo info) {
        this.info = info;
    }

    public ConnectionInfo info() {
        return info;
    }

    public DbType type() {
        return info.type;
    }

    private interface SqlFn<T> {
        T apply(Connection c) throws SQLException;
    }

    private synchronized <T> T with(SqlFn<T> fn) throws SQLException {
        try {
            return fn.apply(connection());
        } catch (SQLException e) {
            if (!isConnError(e)) throw e;
            closeQuietly();
            return fn.apply(connection());
        }
    }

    private synchronized Connection connection() throws SQLException {
        long now = System.currentTimeMillis();
        if (conn != null && now - lastUse > 60_000) {
            try {
                if (!conn.isValid(3)) closeQuietly();
            } catch (SQLException e) {
                closeQuietly();
            }
        }
        if (conn == null || conn.isClosed()) {
            Connection c = DriverRegistry.connect(info);
            try {
                c.setAutoCommit(true);
                info.type.applySchema(c, info.defaultSchema);
                currentSchema = queryString(c, info.type.currentSchemaSql());
            } catch (SQLException e) {
                c.close();
                throw e;
            }
            conn = c;
        }
        lastUse = now;
        return conn;
    }

    public static boolean isConnError(SQLException e) {
        String s = e.getSQLState();
        return (s != null && s.startsWith("08")) || e instanceof SQLRecoverableException
                || e instanceof SQLNonTransientConnectionException;
    }

    public synchronized boolean isConnected() {
        return conn != null;
    }

    public synchronized String currentSchema() throws SQLException {
        connection();
        return currentSchema == null ? "" : currentSchema;
    }

    public synchronized String productInfo() throws SQLException {
        return with(c -> {
            DatabaseMetaData md = c.getMetaData();
            return md.getDatabaseProductName() + " " + md.getDatabaseProductVersion();
        });
    }

    public synchronized List<String> schemas() throws SQLException {
        if (schemas != null) return schemas;
        schemas = with(c -> {
            SQLException last = null;
            for (String sql : info.type.schemasSql()) {
                try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                    List<String> out = new ArrayList<>();
                    while (rs.next()) out.add(rs.getString(1));
                    return out;
                } catch (SQLException e) {
                    last = e;
                }
            }
            throw last;
        });
        // 현재 스키마가 목록에 없으면 (Oracle oracle_maintained 등) 추가
        String cur = currentSchema();
        if (!cur.isEmpty() && !schemas.contains(cur)) {
            List<String> l = new ArrayList<>(schemas);
            l.add(0, cur);
            schemas = l;
        }
        return schemas;
    }

    /** schema 가 null 이면 모든 스키마. */
    public synchronized List<TableInfo> tables(String schema) throws SQLException {
        String key = schema == null ? "\u0000ALL" : schema;
        List<TableInfo> cached = tables.get(key);
        if (cached != null) return cached;
        List<TableInfo> list = with(c -> {
            try (PreparedStatement ps = c.prepareStatement(info.type.tablesSql(schema == null))) {
                if (schema != null) ps.setString(1, schema);
                ps.setFetchSize(1000);
                List<TableInfo> out = new ArrayList<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String type = rs.getString(3);
                        String comment = rs.getString(4);
                        if ("VIEW".equals(type) && "VIEW".equals(comment)) comment = ""; // MariaDB 뷰 코멘트
                        out.add(new TableInfo(rs.getString(1), rs.getString(2), type, comment));
                    }
                }
                return out;
            }
        });
        tables.put(key, list);
        return list;
    }

    public synchronized List<ColumnInfo> columns(String schema, String table) throws SQLException {
        String key = schema + "\u0000" + table;
        List<ColumnInfo> cached = columns.get(key);
        if (cached != null) return cached;
        List<ColumnInfo> list = readColumns(schema, table);
        if (list.isEmpty() && info.type == DbType.ORACLE) {
            String[] syn = resolveSynonym(schema, table);
            if (syn != null) list = readColumns(syn[0], syn[1]);
        }
        columns.put(key, list);
        return list;
    }

    private List<ColumnInfo> readColumns(String schema, String table) throws SQLException {
        Map<String, String> cm = comments(schema, table);
        return with(c -> {
            DatabaseMetaData md = c.getMetaData();
            boolean cat = info.type == DbType.MARIADB;
            Set<String> pks = new HashSet<>();
            try (ResultSet rs = cat ? md.getPrimaryKeys(schema, null, table) : md.getPrimaryKeys(null, schema, table)) {
                while (rs.next()) pks.add(rs.getString("COLUMN_NAME"));
            } catch (SQLException ignored) {
                // 뷰 등은 PK 조회가 안 될 수 있음
            }
            String esc = md.getSearchStringEscape();
            String pattern = esc == null || esc.isEmpty() ? table
                    : table.replace(esc, esc + esc).replace("_", esc + "_").replace("%", esc + "%");
            List<ColumnInfo> out = new ArrayList<>();
            try (ResultSet rs = cat ? md.getColumns(schema, null, pattern, "%") : md.getColumns(null, schema, pattern, "%")) {
                while (rs.next()) {
                    String tn = rs.getString("TABLE_NAME");
                    if (tn != null && !tn.equals(table)) continue;
                    String name = rs.getString("COLUMN_NAME");
                    out.add(new ColumnInfo(name, rs.getString("TYPE_NAME"), rs.getInt("COLUMN_SIZE"),
                            rs.getInt("DECIMAL_DIGITS"), !"NO".equals(rs.getString("IS_NULLABLE")),
                            pks.contains(name), cm.get(name.toUpperCase(Locale.ROOT))));
                }
            }
            return out;
        });
    }

    /** 컬럼 코멘트 (키: 대문자 컬럼명). 없는 테이블이면 빈 맵. */
    public synchronized Map<String, String> comments(String schema, String table) throws SQLException {
        if (schema == null || schema.isEmpty()) schema = currentSchema();
        String key = schema + "\u0000" + table;
        Map<String, String> cached = comments.get(key);
        if (cached != null) return cached;
        Map<String, String> m = readComments(schema, table);
        if (m.isEmpty() && info.type == DbType.ORACLE) {
            String[] syn = resolveSynonym(schema, table);
            if (syn != null) m = readComments(syn[0], syn[1]);
        }
        comments.put(key, m);
        return m;
    }

    private Map<String, String> readComments(String schema, String table) throws SQLException {
        return with(c -> {
            Map<String, String> m = new LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement(info.type.columnCommentsSql())) {
                ps.setString(1, schema);
                ps.setString(2, table);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String v = rs.getString(2);
                        m.put(rs.getString(1).toUpperCase(Locale.ROOT), v == null ? "" : v.trim());
                    }
                }
            }
            return m;
        });
    }

    /** Oracle 시노님이면 [owner, table]. */
    public synchronized String[] resolveSynonym(String schema, String name) throws SQLException {
        if (info.type != DbType.ORACLE) return null;
        String owner = schema == null || schema.isEmpty() ? currentSchema() : schema;
        return with(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT table_owner, table_name FROM all_synonyms "
                    + "WHERE synonym_name = ? AND owner IN (?, 'PUBLIC') ORDER BY CASE owner WHEN 'PUBLIC' THEN 1 ELSE 0 END")) {
                ps.setString(1, name);
                ps.setString(2, owner);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? new String[]{rs.getString(1), rs.getString(2)} : null;
                }
            }
        });
    }

    public synchronized String ddl(TableInfo t) throws SQLException {
        switch (info.type) {
            case ORACLE:
                return oracleDdl(t);
            case MARIADB:
                return with(c -> {
                    try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SHOW CREATE "
                            + (t.isView() ? "VIEW " : "TABLE ") + info.type.quote(t.schema) + "." + info.type.quote(t.name))) {
                        return rs.next() ? rs.getString(2) + ";" : "";
                    }
                });
            case POSTGRESQL:
                return pgDdl(t);
            default:
                return genericDdl(t);
        }
    }

    private String oracleDdl(TableInfo t) throws SQLException {
        return with(c -> {
            try (CallableStatement cs = c.prepareCall("BEGIN "
                    + "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'STORAGE',false);"
                    + "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'SEGMENT_ATTRIBUTES',false);"
                    + "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'SQLTERMINATOR',true);"
                    + "DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM,'PRETTY',true); END;")) {
                cs.execute();
            } catch (SQLException ignored) {
                // 설정 실패해도 DDL 은 나온다
            }
            StringBuilder sb = new StringBuilder();
            try (PreparedStatement ps = c.prepareStatement("SELECT DBMS_METADATA.GET_DDL(?, ?, ?) FROM dual")) {
                ps.setString(1, t.isView() ? "VIEW" : "TABLE");
                ps.setString(2, t.name);
                ps.setString(3, t.schema);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) sb.append(rs.getString(1).trim());
                }
            }
            for (String dep : new String[]{"COMMENT", "INDEX"}) {
                try (PreparedStatement ps = c.prepareStatement("SELECT DBMS_METADATA.GET_DEPENDENT_DDL(?, ?, ?) FROM dual")) {
                    ps.setString(1, dep);
                    ps.setString(2, t.name);
                    ps.setString(3, t.schema);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) sb.append("\n\n").append(rs.getString(1).trim());
                    }
                } catch (SQLException ignored) {
                    // ORA-31608: 해당 객체 없음
                }
            }
            return sb.toString();
        });
    }

    private String pgDdl(TableInfo t) throws SQLException {
        String qn = info.type.quote(t.schema) + "." + info.type.quote(t.name);
        String reg = "(quote_ident(?) || '.' || quote_ident(?))::regclass";
        return with(c -> {
            StringBuilder sb = new StringBuilder();
            if (t.isView()) {
                try (PreparedStatement ps = c.prepareStatement("SELECT pg_get_viewdef(" + reg + ", true)")) {
                    ps.setString(1, t.schema);
                    ps.setString(2, t.name);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) sb.append("CREATE OR REPLACE VIEW ").append(qn).append(" AS\n").append(rs.getString(1).trim());
                    }
                }
            } else {
                sb.append("CREATE TABLE ").append(qn).append(" (\n");
                List<String> lines = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT a.attname, format_type(a.atttypid, a.atttypmod), "
                        + "a.attnotnull, pg_get_expr(d.adbin, d.adrelid) FROM pg_attribute a "
                        + "LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum "
                        + "WHERE a.attrelid = " + reg + " AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attnum")) {
                    ps.setString(1, t.schema);
                    ps.setString(2, t.name);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String l = "    " + info.type.quote(rs.getString(1)) + " " + rs.getString(2);
                            if (rs.getString(4) != null) l += " DEFAULT " + rs.getString(4);
                            if (rs.getBoolean(3)) l += " NOT NULL";
                            lines.add(l);
                        }
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("SELECT conname, pg_get_constraintdef(oid) FROM pg_constraint "
                        + "WHERE conrelid = " + reg + " ORDER BY CASE contype WHEN 'p' THEN 0 WHEN 'u' THEN 1 WHEN 'f' THEN 2 ELSE 3 END, conname")) {
                    ps.setString(1, t.schema);
                    ps.setString(2, t.name);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) lines.add("    CONSTRAINT " + info.type.quote(rs.getString(1)) + " " + rs.getString(2));
                    }
                }
                sb.append(String.join(",\n", lines)).append("\n);");
                try (PreparedStatement ps = c.prepareStatement("SELECT pg_get_indexdef(i.indexrelid) FROM pg_index i "
                        + "WHERE i.indrelid = " + reg + " AND NOT EXISTS (SELECT 1 FROM pg_constraint k WHERE k.conindid = i.indexrelid)")) {
                    ps.setString(1, t.schema);
                    ps.setString(2, t.name);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) sb.append("\n").append(rs.getString(1)).append(";");
                    }
                }
            }
            appendComments(sb, t, qn);
            return sb.toString();
        });
    }

    private String genericDdl(TableInfo t) throws SQLException {
        String qn = info.type.quote(t.schema) + "." + info.type.quote(t.name);
        List<ColumnInfo> cols = columns(t.schema, t.name);
        StringBuilder sb = new StringBuilder("CREATE TABLE ").append(qn).append(" (\n");
        List<String> lines = new ArrayList<>();
        List<String> pk = new ArrayList<>();
        for (ColumnInfo c : cols) {
            lines.add("    " + info.type.quote(c.name) + " " + c.typeDisplay() + (c.nullable ? "" : " NOT NULL"));
            if (c.pk) pk.add(info.type.quote(c.name));
        }
        if (!pk.isEmpty()) lines.add("    PRIMARY KEY (" + String.join(", ", pk) + ")");
        sb.append(String.join(",\n", lines)).append("\n);");
        appendComments(sb, t, qn);
        return sb.toString();
    }

    private void appendComments(StringBuilder sb, TableInfo t, String qn) throws SQLException {
        if (!t.comment.isEmpty()) {
            sb.append("\n\nCOMMENT ON ").append(t.isView() ? "VIEW " : "TABLE ").append(qn)
                    .append(" IS ").append(literal(t.comment)).append(";");
        }
        Map<String, String> cm = comments(t.schema, t.name);
        boolean first = t.comment.isEmpty();
        for (ColumnInfo c : columns(t.schema, t.name)) {
            String v = cm.get(c.name.toUpperCase(Locale.ROOT));
            if (v == null || v.isEmpty()) continue;
            sb.append(first ? "\n\n" : "\n").append("COMMENT ON COLUMN ").append(qn).append(".")
                    .append(info.type.quote(c.name)).append(" IS ").append(literal(v)).append(";");
            first = false;
        }
    }

    /** 테이블 행 수. */
    public synchronized long count(TableInfo t) throws SQLException {
        String sql = "SELECT COUNT(*) FROM " + info.type.quote(t.schema) + "." + info.type.quote(t.name);
        return with(c -> {
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        });
    }

    private static String literal(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    private static String queryString(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    /** 캐시를 비운다 (트리 새로고침). */
    public synchronized void invalidate() {
        schemas = null;
        tables.clear();
        columns.clear();
        comments.clear();
    }

    public synchronized void invalidateSchema(String schema) {
        tables.remove(schema);
        tables.remove("\u0000ALL");
        columns.keySet().removeIf(k -> k.startsWith(schema + "\u0000"));
        comments.keySet().removeIf(k -> k.startsWith(schema + "\u0000"));
    }

    private void closeQuietly() {
        if (conn != null) {
            try {
                conn.close();
            } catch (SQLException ignored) {
                // 무시
            }
            conn = null;
        }
    }

    public synchronized void close() {
        closeQuietly();
        invalidate();
    }

    /** 캐시된 테이블 목록 (없으면 빈 목록, 조회하지 않음). 자동완성에서 화면을 멈추지 않으려고 쓴다. */
    public synchronized List<TableInfo> cachedTables(String schema) {
        List<TableInfo> l = tables.get(schema);
        return l == null ? Collections.emptyList() : l;
    }

    public synchronized List<ColumnInfo> cachedColumns(String schema, String table) {
        return columns.get(schema + "\u0000" + table);
    }
}
