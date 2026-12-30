package com.dbdesk.core;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * 지원 DB 종류. DB 마다 다른 URL, 식별자 규칙, 메타데이터 조회 SQL 을 한곳에 모은다.
 */
public enum DbType {
    MARIADB("MariaDB / MySQL", "org.mariadb.jdbc.Driver", 3306),
    ORACLE("Oracle", "oracle.jdbc.OracleDriver", 1521),
    POSTGRESQL("PostgreSQL", "org.postgresql.Driver", 5432),
    H2("H2 (내장/테스트)", "org.h2.Driver", 0);

    public final String label;
    public final String driverClass;
    public final int defaultPort;

    private static final Pattern SIMPLE_IDENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_$#]*");

    DbType(String label, String driverClass, int defaultPort) {
        this.label = label;
        this.driverClass = driverClass;
        this.defaultPort = defaultPort;
    }

    @Override
    public String toString() {
        return label;
    }

    // ------------------------------------------------------------------ 접속

    public String buildUrl(ConnectionInfo c) {
        String db = c.database == null ? "" : c.database.trim();
        switch (this) {
            case MARIADB:
                return "jdbc:mariadb://" + c.host + ":" + c.port + "/" + db;
            case ORACLE:
                return c.oracleSid
                        ? "jdbc:oracle:thin:@" + c.host + ":" + c.port + ":" + db
                        : "jdbc:oracle:thin:@//" + c.host + ":" + c.port + "/" + db;
            case POSTGRESQL:
                return "jdbc:postgresql://" + c.host + ":" + c.port + "/" + db;
            default:
                return "jdbc:h2:" + (db.isEmpty() ? "mem:" : db);
        }
    }

    /** 사용자가 지정하지 않았을 때 넣는 기본 접속 속성 (타임아웃, 프로그램 이름). */
    public void addDefaultProps(Properties p) {
        switch (this) {
            case MARIADB:
                p.putIfAbsent("connectTimeout", "10000");
                p.putIfAbsent("tcpKeepAlive", "true");
                break;
            case ORACLE:
                p.putIfAbsent("oracle.net.CONNECT_TIMEOUT", "10000");
                p.putIfAbsent("v$session.program", "DbDesk");
                p.putIfAbsent("oracle.net.keepAlive", "true");
                break;
            case POSTGRESQL:
                p.putIfAbsent("connectTimeout", "10");
                p.putIfAbsent("ApplicationName", "DbDesk");
                p.putIfAbsent("tcpKeepAlive", "true");
                break;
            default:
                break;
        }
    }

    /** 접속 후 기본 스키마 적용. */
    public void applySchema(Connection c, String schema) throws SQLException {
        if (schema == null || schema.isBlank()) return;
        schema = schema.trim();
        if (this == MARIADB) {
            c.setCatalog(schema);
            return;
        }
        String sql;
        switch (this) {
            case ORACLE:
                sql = "ALTER SESSION SET CURRENT_SCHEMA = " + quote(schema);
                break;
            case POSTGRESQL:
                sql = "SET search_path TO " + quote(schema) + (schema.equals("public") ? "" : ", public");
                break;
            default:
                sql = "SET SCHEMA " + quote(schema);
                break;
        }
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    // ------------------------------------------------------------------ 식별자

    /** 대문자로 저장하는 DB (따옴표 없는 식별자를 대문자로 바꿈). */
    public boolean upperCase() {
        return this == ORACLE || this == H2;
    }

    /** SQL 에 적힌 식별자를 데이터 사전에 저장된 형태로 바꾼다. */
    public String normalize(String ident, boolean quoted) {
        if (ident == null || quoted) return ident;
        if (upperCase()) return ident.toUpperCase(Locale.ROOT);
        if (this == POSTGRESQL) return ident.toLowerCase(Locale.ROOT);
        return ident;
    }

    public char quoteChar() {
        return this == MARIADB ? '`' : '"';
    }

    /** 필요할 때만 따옴표로 감싼다. */
    public String quote(String name) {
        if (name == null) return "";
        if (!needsQuote(name)) return name;
        String q = String.valueOf(quoteChar());
        return q + name.replace(q, q + q) + q;
    }

    private boolean needsQuote(String name) {
        if (!SIMPLE_IDENT.matcher(name).matches()) return true;
        if (upperCase() && !name.equals(name.toUpperCase(Locale.ROOT))) return true;
        if (this == POSTGRESQL && !name.equals(name.toLowerCase(Locale.ROOT))) return true;
        return SqlKeywords.isReserved(name);
    }

    /** schema 가 현재 스키마와 같으면 생략한 테이블 이름. */
    public String qualified(String schema, String name, String currentSchema) {
        if (schema == null || schema.isEmpty() || schema.equalsIgnoreCase(currentSchema)) return quote(name);
        return quote(schema) + "." + quote(name);
    }

    // ------------------------------------------------------------------ 메타데이터 SQL

    public String currentSchemaSql() {
        switch (this) {
            case ORACLE: return "SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM dual";
            case POSTGRESQL: return "SELECT current_schema()";
            case MARIADB: return "SELECT DATABASE()";
            default: return "SELECT CURRENT_SCHEMA";
        }
    }

    /** 스키마 목록. 첫 번째가 실패하면 두 번째를 쓴다 (Oracle 11g 에는 oracle_maintained 가 없음). */
    public String[] schemasSql() {
        switch (this) {
            case ORACLE:
                return new String[]{
                        "SELECT username FROM all_users WHERE oracle_maintained = 'N' ORDER BY username",
                        "SELECT username FROM all_users ORDER BY username"};
            case POSTGRESQL:
                return new String[]{"SELECT nspname FROM pg_namespace WHERE nspname NOT LIKE 'pg\\_%' "
                        + "AND nspname <> 'information_schema' ORDER BY nspname"};
            default:
                return new String[]{"SELECT schema_name FROM information_schema.schemata ORDER BY schema_name"};
        }
    }

    /** 결과 컬럼: schema, name, type(TABLE/VIEW), comment. all=false 이면 파라미터 1개(schema). */
    public String tablesSql(boolean all) {
        switch (this) {
            case ORACLE:
                return "SELECT owner, table_name, table_type, comments FROM all_tab_comments WHERE "
                        + (all ? "owner NOT IN ('SYS','SYSTEM','XDB','MDSYS','CTXSYS','ORDSYS','WMSYS','OLAPSYS',"
                        + "'LBACSYS','DVSYS','GSMADMIN_INTERNAL','OUTLN','DBSNMP','APPQOSSYS','ORDDATA','AUDSYS',"
                        + "'OJVMSYS','DVF','ORDPLUGINS','SI_INFORMTN_SCHEMA','REMOTE_SCHEDULER_AGENT','DBSFWUSER')"
                        : "owner = ?")
                        + " AND table_name NOT LIKE 'BIN$%' ORDER BY owner, table_name";
            case POSTGRESQL:
                return "SELECT n.nspname, c.relname, CASE WHEN c.relkind IN ('v','m') THEN 'VIEW' ELSE 'TABLE' END, "
                        + "obj_description(c.oid, 'pg_class') FROM pg_class c "
                        + "JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relkind IN ('r','p','v','m','f') AND "
                        + (all ? "n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg\\_toast%'"
                        : "n.nspname = ?")
                        + " ORDER BY n.nspname, c.relname";
            case MARIADB:
                return "SELECT table_schema, table_name, CASE WHEN table_type LIKE '%VIEW%' THEN 'VIEW' ELSE 'TABLE' END, "
                        + "table_comment FROM information_schema.tables WHERE "
                        + (all ? "table_schema NOT IN ('information_schema','performance_schema','mysql','sys')"
                        : "table_schema = ?")
                        + " ORDER BY table_schema, table_name";
            default:
                return "SELECT table_schema, table_name, CASE WHEN table_type LIKE '%VIEW%' THEN 'VIEW' ELSE 'TABLE' END, "
                        + "remarks FROM information_schema.tables WHERE "
                        + (all ? "table_schema <> 'INFORMATION_SCHEMA'" : "table_schema = ?")
                        + " ORDER BY table_schema, table_name";
        }
    }

    /** 컬럼 코멘트. 파라미터: schema, table. 결과: column_name, comment. */
    public String columnCommentsSql() {
        switch (this) {
            case ORACLE:
                return "SELECT column_name, comments FROM all_col_comments WHERE owner = ? AND table_name = ?";
            case POSTGRESQL:
                return "SELECT a.attname, col_description(a.attrelid, a.attnum) FROM pg_attribute a "
                        + "JOIN pg_class c ON c.oid = a.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace "
                        + "WHERE n.nspname = ? AND c.relname = ? AND a.attnum > 0 AND NOT a.attisdropped";
            case MARIADB:
                return "SELECT column_name, column_comment FROM information_schema.columns "
                        + "WHERE table_schema = ? AND table_name = ?";
            default:
                return "SELECT column_name, remarks FROM information_schema.columns "
                        + "WHERE table_schema = ? AND table_name = ?";
        }
    }

    /** 객체가 있는지. 파라미터: 이름, 같은 이름, (anywhere 가 아니면) 스키마. qualified: SQL 에 스키마를 적었는지. */
    String objectExistsSql(boolean qualified, boolean anywhere) {
        boolean any = anywhere && !qualified;
        switch (this) {
            case ORACLE:
                return "SELECT COUNT(*) FROM all_objects WHERE object_name IN (?, UPPER(?))" + (any ? "" : qualified ? " AND owner = ?" : " AND owner IN (?, 'PUBLIC')");
            case POSTGRESQL:
                return "SELECT COUNT(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relname IN (?, LOWER(?))"
                        + (any ? "" : qualified ? " AND n.nspname = ?" : " AND (n.nspname IN (?, 'public', 'pg_catalog') OR n.nspname LIKE 'pg\\_temp%')");
            case MARIADB:
                return "SELECT COUNT(*) FROM information_schema.tables WHERE table_name IN (?, ?)" + (any ? "" : " AND table_schema = ?");
            default:
                return "SELECT COUNT(*) FROM information_schema.tables WHERE UPPER(table_name) IN (?, UPPER(?))" + (any ? "" : " AND UPPER(table_schema) = UPPER(?)");
        }
    }

    /** 조회 성격의 문장인지 (운영 DB 확인, 트랜잭션 표시에 사용). */
    public static boolean isReadOnlySql(String sql) {
        String w = SqlTables.firstWord(sql);
        return w.equals("SELECT") || w.equals("WITH") || w.equals("SHOW") || w.equals("DESC")
                || w.equals("DESCRIBE") || w.equals("EXPLAIN") || w.equals("VALUES") || w.equals("TABLE");
    }
}
