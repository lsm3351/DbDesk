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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 접속 하나의 메타데이터(스키마, 테이블, 컬럼, 코멘트, DDL) 조회.
 * 콘솔과 별도의 전용 커넥션을 쓰므로 쿼리 실행 중에도 트리와 코멘트를 읽을 수 있다. 결과는 캐시한다.
 *
 * <p>DB 에 다녀오는 일은 synchronized 로 한 번에 하나씩 하고, 캐시만 보는 메서드(cached..., isConnected, invalidate,
 * close)는 잠금 없이 바로 돌아온다. 화면 스레드에서는 잠금 없는 것만 불러야 화면이 멈추지 않는다.</p>
 */
public class MetaService {
    private final ConnectionInfo info;
    /** 서버가 이 시간 동안 아무 응답이 없으면 끊는다. */
    private static final int NET_TIMEOUT_MS = 120_000;
    /** 목록을 한 번에 받아 올 행 수. 정하지 않으면 Oracle 은 10행마다 서버에 다녀온다. */
    private static final int FETCH = 1000;

    private volatile Connection conn;
    private long lastUse;
    private volatile String currentSchema;
    /** invalidate 할 때마다 바뀐다. 그 전에 시작한 조회가 옛 내용을 캐시에 넣지 못하게 한다. */
    private volatile int epoch;

    private volatile List<String> schemas;
    private final Map<String, List<TableInfo>> tables = new ConcurrentHashMap<>();
    private final Map<String, List<ColumnInfo>> columns = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> comments = new ConcurrentHashMap<>();
    /** 컬럼 목록을 읽은 시각. */
    private final Map<String, Long> columnsAt = new ConcurrentHashMap<>();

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
        long t0 = System.currentTimeMillis();
        Connection c = connection();
        try {
            return fn.apply(c);
        } catch (SQLException e) {
            // 사용자가 끊었거나(conn 이 바뀜) 오래 기다린 끝의 오류면 다시 시도하지 않는다
            if (!isConnError(e) || conn != c || System.currentTimeMillis() - t0 > 10_000) {
                if (isConnError(e) && conn == c) closeQuietly();
                throw e;
            }
            closeQuietly();
            return fn.apply(connection());
        }
    }

    private synchronized Connection connection() throws SQLException {
        long now = System.currentTimeMillis();
        Connection old = conn;
        if (old != null && now - lastUse > 60_000) {
            try {
                // MariaDB 드라이버는 isValid 의 제한 시간을 지키지 않으므로 소켓 제한 시간을 잠깐 줄인다
                Conns.networkTimeout(old, 5_000);
                if (old.isValid(3)) Conns.networkTimeout(old, NET_TIMEOUT_MS);
                else closeQuietly();
            } catch (SQLException e) {
                closeQuietly();
            }
        }
        old = conn;
        if (old == null || old.isClosed()) {
            Connection c = DriverRegistry.connect(info);
            Conns.networkTimeout(c, NET_TIMEOUT_MS);
            try {
                c.setAutoCommit(true);
                info.type.applySchema(c, info.defaultSchema);
                currentSchema = queryString(c, info.type.currentSchemaSql());
            } catch (SQLException e) {
                c.close();
                throw e;
            }
            conn = c;
            old = c;
        }
        lastUse = System.currentTimeMillis();
        return old;
    }

    public static boolean isConnError(SQLException e) {
        String s = e.getSQLState();
        return (s != null && s.startsWith("08")) || e instanceof SQLRecoverableException
                || e instanceof SQLNonTransientConnectionException;
    }

    public boolean isConnected() {
        return conn != null;
    }

    public String currentSchema() throws SQLException {
        String s = currentSchema;
        if (s != null) return s;
        synchronized (this) {
            connection();
            return currentSchema == null ? "" : currentSchema;
        }
    }

    public synchronized String productInfo() throws SQLException {
        return with(c -> {
            DatabaseMetaData md = c.getMetaData();
            return md.getDatabaseProductName() + " " + md.getDatabaseProductVersion();
        });
    }

    public List<String> schemas() throws SQLException {
        List<String> s = schemas;
        return s != null ? s : loadSchemas();
    }

    private synchronized List<String> loadSchemas() throws SQLException {
        if (schemas != null) return schemas;
        int ep = epoch;
        List<String> list = with(c -> {
            SQLException last = null;
            for (String sql : info.type.schemasSql()) {
                try (Statement st = c.createStatement()) {
                    st.setFetchSize(FETCH);
                    List<String> out = new ArrayList<>();
                    try (ResultSet rs = st.executeQuery(sql)) {
                        while (rs.next()) out.add(rs.getString(1));
                    }
                    return out;
                } catch (SQLException e) {
                    last = e;
                }
            }
            throw last;
        });
        // 현재 스키마가 목록에 없으면 (Oracle oracle_maintained 등) 추가
        String cur = currentSchema();
        if (!cur.isEmpty() && !list.contains(cur)) {
            List<String> l = new ArrayList<>(list);
            l.add(0, cur);
            list = l;
        }
        if (ep == epoch) schemas = list;
        return list;
    }

    /** schema 가 null 이면 모든 스키마. */
    public List<TableInfo> tables(String schema) throws SQLException {
        List<TableInfo> cached = tables.get(schema == null ? "\u0000ALL" : schema);
        return cached != null ? cached : loadTables(schema);
    }

    private synchronized List<TableInfo> loadTables(String schema) throws SQLException {
        String key = schema == null ? "\u0000ALL" : schema;
        List<TableInfo> cached = tables.get(key);
        if (cached != null) return cached;
        int ep = epoch;
        List<TableInfo> list = with(c -> {
            try (PreparedStatement ps = c.prepareStatement(info.type.tablesSql(schema == null))) {
                if (schema != null) ps.setString(1, schema);
                ps.setFetchSize(FETCH);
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
        if (ep == epoch) tables.put(key, list);
        return list;
    }

    public List<ColumnInfo> columns(String schema, String table) throws SQLException {
        List<ColumnInfo> cached = columns.get(schema + "\u0000" + table);
        return cached != null ? cached : loadColumns(schema, table);
    }

    private synchronized List<ColumnInfo> loadColumns(String schema, String table) throws SQLException {
        String key = schema + "\u0000" + table;
        List<ColumnInfo> cached = columns.get(key);
        if (cached != null) return cached;
        int ep = epoch;
        List<ColumnInfo> list = readColumns(schema, table);
        if (list.isEmpty() && info.type == DbType.ORACLE) {
            String[] syn = resolveSynonym(schema, table);
            if (syn != null) list = readColumns(syn[0], syn[1]);
        }
        if (ep == epoch) {
            columns.put(key, list);
            columnsAt.put(key, System.currentTimeMillis() + 1); // 읽기 시작하기 전에 물은 것보다 뒤로
        }
        return list;
    }

    /** 컬럼 목록을 읽은 시각 (읽은 적 없으면 0). */
    public long columnsReadAt(String schema, String table) {
        Long at = columnsAt.get(schema + "\u0000" + table);
        return at == null ? 0 : at;
    }

    /** 컬럼 목록을 다시 읽는다. */
    public synchronized List<ColumnInfo> reloadColumns(String schema, String table) throws SQLException {
        columns.remove(schema + "\u0000" + table);
        comments.remove(schema + "\u0000" + table);
        return loadColumns(schema, table);
    }

    /**
     * 이런 이름의 테이블/뷰(Oracle 은 시노님, 함수, 패키지 등 모든 객체)가 DB 에 있는지. 한 행만 묻는 가벼운 조회.
     * schema 가 null 이면 current 에서 바로 부를 수 있는 것, anywhere 면 스키마를 가리지 않는다.
     */
    public boolean objectExists(String schema, String current, String name, boolean anywhere) throws SQLException {
        String sql = info.type.objectExistsSql(schema != null, anywhere);
        return with(c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, name);
                ps.setString(2, name);
                if (schema != null || !anywhere) ps.setString(3, schema != null ? schema : current);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() && rs.getInt(1) > 0;
                }
            }
        });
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
            List<ColumnInfo> loose = new ArrayList<>(); // 대소문자만 다른 테이블 (이름을 소문자로 저장하는 MariaDB 등)
            try (ResultSet rs = cat ? md.getColumns(schema, null, pattern, "%") : md.getColumns(null, schema, pattern, "%")) {
                while (rs.next()) {
                    String tn = rs.getString("TABLE_NAME");
                    if (tn != null && !tn.equalsIgnoreCase(table)) continue;
                    String name = rs.getString("COLUMN_NAME");
                    (tn == null || tn.equals(table) ? out : loose).add(new ColumnInfo(name, rs.getString("TYPE_NAME"), rs.getInt("COLUMN_SIZE"),
                            rs.getInt("DECIMAL_DIGITS"), !"NO".equals(rs.getString("IS_NULLABLE")),
                            pks.contains(name), cm.get(name.toUpperCase(Locale.ROOT))));
                }
            }
            return out.isEmpty() ? loose : out;
        });
    }

    /** 컬럼 코멘트 (키: 대문자 컬럼명). 없는 테이블이면 빈 맵. */
    public Map<String, String> comments(String schema, String table) throws SQLException {
        if (schema == null || schema.isEmpty()) schema = currentSchema();
        Map<String, String> cached = comments.get(schema + "\u0000" + table);
        return cached != null ? cached : loadComments(schema, table);
    }

    private synchronized Map<String, String> loadComments(String schema, String table) throws SQLException {
        String key = schema + "\u0000" + table;
        Map<String, String> cached = comments.get(key);
        if (cached != null) return cached;
        int ep = epoch;
        Map<String, String> m = readComments(schema, table);
        if (m.isEmpty() && info.type == DbType.ORACLE) {
            String[] syn = resolveSynonym(schema, table);
            if (syn != null) m = readComments(syn[0], syn[1]);
        }
        if (ep == epoch) comments.put(key, m);
        return m;
    }

    private Map<String, String> readComments(String schema, String table) throws SQLException {
        return with(c -> {
            Map<String, String> m = new LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement(info.type.columnCommentsSql())) {
                ps.setString(1, schema);
                ps.setString(2, table);
                ps.setFetchSize(FETCH);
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

    /** 테이블 행 수. 오래 걸릴 수 있으므로 따로 접속해서 센다 (그동안 트리와 자동완성이 막히지 않게). */
    public long count(TableInfo t, Stopper stop) throws SQLException {
        String sql = "SELECT COUNT(*) FROM " + info.type.quote(t.schema) + "." + info.type.quote(t.name);
        try (Connection c = DriverRegistry.connect(info)) {
            stop.attach(c);
            try (Statement st = c.createStatement()) {
                stop.attach(st);
                try (ResultSet rs = st.executeQuery(sql)) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            }
        }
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
    public void invalidate() {
        epoch++;
        schemas = null;
        tables.clear();
        columns.clear();
        columnsAt.clear();
        comments.clear();
    }

    public void invalidateSchema(String schema) {
        epoch++;
        tables.remove(schema);
        tables.remove("\u0000ALL");
        columns.keySet().removeIf(k -> k.startsWith(schema + "\u0000"));
        comments.keySet().removeIf(k -> k.startsWith(schema + "\u0000"));
    }

    private void closeQuietly() {
        Connection c = conn;
        conn = null;
        Conns.closeQuietly(c);
    }

    /** 바로 돌아온다. 조회 중이면 연결을 끊어 멈춘다. */
    public void close() {
        Connection c = conn;
        conn = null;
        Conns.kill(null, c);
        invalidate();
    }

    /** 캐시된 테이블 목록 (없으면 빈 목록, 조회하지 않음). 자동완성에서 화면을 멈추지 않으려고 쓴다. */
    public List<TableInfo> cachedTables(String schema) {
        List<TableInfo> l = tables.get(schema);
        return l == null ? Collections.emptyList() : l;
    }

    /** 이미 읽은 스키마 목록 (없으면 null). */
    public List<String> cachedSchemas() {
        return schemas;
    }

    /** 테이블 목록을 이미 읽었는지 (빈 스키마도 읽었으면 true). */
    public boolean hasTables(String schema) {
        return tables.containsKey(schema);
    }

    public List<ColumnInfo> cachedColumns(String schema, String table) {
        return columns.get(schema + "\u0000" + table);
    }
}
