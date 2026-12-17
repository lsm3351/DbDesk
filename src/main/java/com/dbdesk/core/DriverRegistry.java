package com.dbdesk.core;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * drivers 폴더의 JDBC 드라이버 jar 를 별도 클래스로더로 읽어 접속한다.
 * 드라이버를 바꾸거나 orai18n.jar 같은 보조 jar 를 넣을 때 프로그램을 다시 빌드하지 않아도 된다.
 */
public final class DriverRegistry {
    private static URLClassLoader loader;
    private static final List<Path> jars = new ArrayList<>();
    private static final Map<DbType, Driver> drivers = new HashMap<>();

    private DriverRegistry() {
    }

    public static synchronized ClassLoader loader() {
        if (loader == null) {
            List<URL> urls = new ArrayList<>();
            for (Path dir : AppPaths.driverDirs()) {
                try (Stream<Path> s = Files.list(dir)) {
                    s.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar")).sorted().forEach(p -> {
                        try {
                            urls.add(p.toUri().toURL());
                            jars.add(p);
                        } catch (MalformedURLException ignored) {
                            // 건너뜀
                        }
                    });
                } catch (IOException ignored) {
                    // 건너뜀
                }
            }
            loader = new URLClassLoader(urls.toArray(new URL[0]), DriverRegistry.class.getClassLoader());
        }
        return loader;
    }

    /** 읽어 들인 드라이버 jar 목록 (화면 표시용). */
    public static synchronized List<Path> jars() {
        loader();
        return new ArrayList<>(jars);
    }

    public static synchronized Driver driver(DbType t) throws SQLException {
        Driver d = drivers.get(t);
        if (d != null) return d;
        try {
            d = (Driver) Class.forName(t.driverClass, true, loader()).getDeclaredConstructor().newInstance();
        } catch (ClassNotFoundException e) {
            StringBuilder sb = new StringBuilder();
            for (Path p : AppPaths.driverDirs()) sb.append("\n  ").append(p);
            throw new SQLException(t.label + " JDBC 드라이버(" + t.driverClass + ")를 찾을 수 없습니다.\n"
                    + "drivers 폴더에 드라이버 jar 를 넣고 프로그램을 다시 시작하세요."
                    + (sb.length() == 0 ? "\n(drivers 폴더가 없습니다)" : "\n찾아본 폴더:" + sb));
        } catch (ReflectiveOperationException e) {
            throw new SQLException("드라이버 로드 실패: " + e, e);
        }
        drivers.put(t, d);
        return d;
    }

    public static Connection connect(ConnectionInfo ci) throws SQLException {
        Properties p = new Properties();
        if (ci.props != null) {
            for (String kv : ci.props.split("[;\\n]")) {
                int eq = kv.indexOf('=');
                if (eq > 0) p.setProperty(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
            }
        }
        ci.type.addDefaultProps(p);
        if (ci.user != null && !ci.user.isEmpty()) p.setProperty("user", ci.user);
        String pw = ci.effectivePassword();
        if (pw != null && !pw.isEmpty()) p.setProperty("password", pw);

        Driver d = driver(ci.type);
        String url = ci.jdbcUrl();
        Thread t = Thread.currentThread();
        ClassLoader old = t.getContextClassLoader();
        t.setContextClassLoader(loader());
        try {
            Connection c = d.connect(url, p);
            if (c == null) throw new SQLException("JDBC URL 형식이 " + ci.type.label + " 드라이버와 맞지 않습니다: " + url);
            return c;
        } finally {
            t.setContextClassLoader(old);
        }
    }

    /** 드라이버 폴더 설명 (오류 메시지용). */
    public static String describe() {
        StringBuilder sb = new StringBuilder();
        for (Path p : jars()) sb.append(p.getFileName()).append('\n');
        return sb.toString();
    }
}
