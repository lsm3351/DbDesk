package com.dbdesk.core;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** 접속 목록을 %USERPROFILE%\.dbdesk\connections.properties 에 저장한다. */
public final class ConnectionStore {
    private ConnectionStore() {
    }

    private static Path file() {
        return AppPaths.dataFile("connections.properties");
    }

    private static Properties read() {
        Properties p = new Properties();
        Path f = file();
        if (!Files.exists(f)) return p;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException ignored) {
            // 빈 목록
        }
        return p;
    }

    /** 폴더 목록 (빈 폴더도 남도록 따로 저장한다). 접속에만 적힌 폴더도 더한다. */
    public static List<String> loadFolders(List<ConnectionInfo> conns) {
        Properties p = read();
        List<String> out = new ArrayList<>();
        int n = parseInt(p.getProperty("folders", "0"), 0);
        for (int i = 0; i < n; i++) Folders.addWithParents(out, p.getProperty("folder" + i, ""));
        for (ConnectionInfo c : conns) Folders.addWithParents(out, c.folder);
        return out;
    }

    public static List<ConnectionInfo> load() {
        List<ConnectionInfo> list = new ArrayList<>();
        Properties p = read();
        int n = Integer.parseInt(p.getProperty("count", "0"));
        for (int i = 0; i < n; i++) {
            String k = "c" + i + ".";
            if (p.getProperty(k + "id") == null) continue;
            ConnectionInfo c = new ConnectionInfo();
            c.id = p.getProperty(k + "id");
            c.name = p.getProperty(k + "name", "");
            try {
                c.type = DbType.valueOf(p.getProperty(k + "type", "MARIADB"));
            } catch (IllegalArgumentException e) {
                c.type = DbType.MARIADB;
            }
            c.host = p.getProperty(k + "host", "");
            c.port = parseInt(p.getProperty(k + "port"), c.type.defaultPort);
            c.database = p.getProperty(k + "database", "");
            c.oracleSid = Boolean.parseBoolean(p.getProperty(k + "oracleSid"));
            c.user = p.getProperty(k + "user", "");
            c.savePassword = Boolean.parseBoolean(p.getProperty(k + "savePassword", "true"));
            c.password = c.savePassword ? Crypto.decrypt(p.getProperty(k + "password", "")) : "";
            c.url = p.getProperty(k + "url", "");
            c.defaultSchema = p.getProperty(k + "defaultSchema", "");
            c.props = p.getProperty(k + "props", "");
            c.autoCommit = Boolean.parseBoolean(p.getProperty(k + "autoCommit", "true"));
            c.production = Boolean.parseBoolean(p.getProperty(k + "production"));
            c.folder = Folders.clean(p.getProperty(k + "folder", ""));
            list.add(c);
        }
        return list;
    }

    public static void save(List<ConnectionInfo> list) throws IOException {
        save(list, loadFolders(list));
    }

    public static void save(List<ConnectionInfo> list, List<String> folders) throws IOException {
        Properties p = new Properties();
        p.setProperty("folders", String.valueOf(folders.size()));
        for (int i = 0; i < folders.size(); i++) p.setProperty("folder" + i, folders.get(i));
        p.setProperty("count", String.valueOf(list.size()));
        for (int i = 0; i < list.size(); i++) {
            ConnectionInfo c = list.get(i);
            String k = "c" + i + ".";
            p.setProperty(k + "id", c.id);
            p.setProperty(k + "name", c.name);
            p.setProperty(k + "type", c.type.name());
            p.setProperty(k + "host", nz(c.host));
            p.setProperty(k + "port", String.valueOf(c.port));
            p.setProperty(k + "database", nz(c.database));
            p.setProperty(k + "oracleSid", String.valueOf(c.oracleSid));
            p.setProperty(k + "user", nz(c.user));
            p.setProperty(k + "savePassword", String.valueOf(c.savePassword));
            p.setProperty(k + "password", c.savePassword ? Crypto.encrypt(c.password) : "");
            p.setProperty(k + "url", nz(c.url));
            p.setProperty(k + "defaultSchema", nz(c.defaultSchema));
            p.setProperty(k + "props", nz(c.props));
            p.setProperty(k + "autoCommit", String.valueOf(c.autoCommit));
            p.setProperty(k + "production", String.valueOf(c.production));
            p.setProperty(k + "folder", nz(c.folder));
        }
        Path tmp = file().resolveSibling("connections.properties.tmp");
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            p.store(w, "DbDesk connections");
        }
        Files.move(tmp, file(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static int parseInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
