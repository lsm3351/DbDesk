package com.dbdesk.core;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * SQL 파일마다 마지막에 쓴 접속과 스키마. %USERPROFILE%\.dbdesk\file-connections.properties 에 둔다.
 * SQL 파일 자체에는 아무것도 적지 않는다.
 */
public final class FileLinks {
    /** 오래된 것부터 지워 이만큼만 남긴다. */
    private static final int MAX = 1000;

    public static final class Link {
        /** ConnectionInfo.id */
        public final String connId;
        /** 직접 고른 스키마. 고르지 않았으면 "". */
        public final String schema;
        private final long time;

        Link(String connId, String schema, long time) {
            this.connId = connId;
            this.schema = schema;
            this.time = time;
        }
    }

    private FileLinks() {
    }

    private static Path file() {
        return AppPaths.dataFile("file-connections.properties");
    }

    private static String key(Path p) {
        String s = p.toAbsolutePath().normalize().toString();
        return java.io.File.separatorChar == '\\' ? s.toLowerCase(Locale.ROOT) : s; // 윈도우는 대소문자를 가리지 않는다
    }

    private static Properties read() {
        Properties p = new Properties();
        if (Files.exists(file())) {
            try (Reader r = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (IOException | IllegalArgumentException ignored) {
                // 기억한 것이 없는 것으로 본다
            }
        }
        return p;
    }

    private static Link parse(String v) {
        if (v == null) return null;
        String[] f = v.split("\\|", 3); // 시각|접속|스키마
        if (f.length < 3 || f[1].isEmpty()) return null;
        try {
            return new Link(f[1], f[2], Long.parseLong(f[0]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 이 파일에 마지막으로 쓴 접속. 없으면 null. */
    public static synchronized Link get(Path sqlFile) {
        return parse(read().getProperty(key(sqlFile)));
    }

    /** 기억한다. 저장하지 못해도 하던 일을 막지 않는다. */
    public static synchronized void put(Path sqlFile, String connId, String schema) {
        Properties p = read(); // DbDesk 를 두 개 띄웠을 때 다른 쪽이 적은 것을 지우지 않게 매번 읽는다
        String k = key(sqlFile);
        String sc = schema == null ? "" : schema;
        Link old = parse(p.getProperty(k));
        if (old != null && old.connId.equals(connId) && old.schema.equals(sc) && System.currentTimeMillis() - old.time < 86_400_000L) return;
        p.setProperty(k, System.currentTimeMillis() + "|" + connId + "|" + sc);
        write(p);
    }

    /** 파일 이름을 바꿨을 때. */
    public static synchronized void move(Path from, Path to) {
        Properties p = read();
        Object v = p.remove(key(from));
        if (v == null) return;
        p.setProperty(key(to), v.toString());
        write(p);
    }

    private static void write(Properties p) {
        if (p.size() > MAX) {
            List<String> keys = new ArrayList<>(p.stringPropertyNames());
            keys.sort(Comparator.comparingLong(k -> {
                Link l = parse(p.getProperty(k));
                return l == null ? 0 : l.time;
            }));
            for (String k : keys.subList(0, p.size() - MAX)) p.remove(k);
        }
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            p.store(w, "SQL file -> connection");
        } catch (IOException ignored) {
            // 다음에 다시 적는다
        }
    }
}
