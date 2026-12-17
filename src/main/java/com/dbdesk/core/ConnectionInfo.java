package com.dbdesk.core;

import java.util.UUID;

/** 저장된 접속 정보 하나. */
public class ConnectionInfo {
    public String id = UUID.randomUUID().toString();
    public String name = "";
    public DbType type = DbType.MARIADB;
    public String host = "localhost";
    public int port = DbType.MARIADB.defaultPort;
    /** MariaDB/PG: 데이터베이스, Oracle: 서비스명 또는 SID, H2: 경로 */
    public String database = "";
    public boolean oracleSid;
    public String user = "";
    /** 메모리에서는 평문. 파일에는 암호화해서 저장한다. */
    public String password = "";
    public boolean savePassword = true;
    /** 비어 있으면 host/port/database 로 만든다. */
    public String url = "";
    public String defaultSchema = "";
    /** 추가 JDBC 속성: key=value;key=value */
    public String props = "";
    public boolean autoCommit = true;
    /** 운영 DB: 변경 SQL 실행 전에 확인을 받고 화면을 빨갛게 표시한다. */
    public boolean production;
    /** 트리에서 들어 있는 폴더 경로 ("운영/결제" 처럼 / 로 구분, 최상위면 ""). */
    public String folder = "";

    /** 비밀번호를 저장하지 않을 때 이번 실행 동안만 기억하는 비밀번호. */
    public transient String sessionPassword;

    public String jdbcUrl() {
        return url == null || url.isBlank() ? type.buildUrl(this) : url.trim();
    }

    public String effectivePassword() {
        return savePassword ? password : sessionPassword;
    }

    /** 접속 전에 비밀번호를 물어봐야 하는지. */
    public boolean needsPasswordPrompt() {
        return !savePassword && sessionPassword == null;
    }

    public ConnectionInfo copy() {
        ConnectionInfo c = new ConnectionInfo();
        c.id = id;
        c.name = name;
        c.type = type;
        c.host = host;
        c.port = port;
        c.database = database;
        c.oracleSid = oracleSid;
        c.user = user;
        c.password = password;
        c.savePassword = savePassword;
        c.url = url;
        c.defaultSchema = defaultSchema;
        c.props = props;
        c.autoCommit = autoCommit;
        c.production = production;
        c.folder = folder;
        c.sessionPassword = sessionPassword;
        return c;
    }

    @Override
    public String toString() {
        return name;
    }
}
