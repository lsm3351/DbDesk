package com.dbdesk.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 실행한 SQL 기록. %USERPROFILE%\.dbdesk\history.sql 에 계속 덧붙인다.
 * 형식: "--@ 시각|접속이름|소요ms|결과" 줄 다음에 SQL.
 */
public final class History {
    private static final String MARK = "--@ ";
    private static final int KEEP = 3000;

    public static final class Entry {
        public final long time;
        public final String conn;
        public final long ms;
        public final String status;
        public final String sql;

        public Entry(long time, String conn, long ms, String status, String sql) {
            this.time = time;
            this.conn = conn;
            this.ms = ms;
            this.status = status;
            this.sql = sql;
        }
    }

    private static List<Entry> cache;

    private History() {
    }

    private static Path file() {
        return AppPaths.dataFile("history.sql");
    }

    public static synchronized void add(String conn, long ms, String status, String sql) {
        Entry e = new Entry(System.currentTimeMillis(), conn, ms, status, sql);
        if (cache != null) cache.add(e);
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            w.write(MARK + e.time + "|" + clean(conn) + "|" + ms + "|" + clean(status) + "\n");
            w.write(sql.replace("\n" + MARK, "\n-- @ "));
            w.write("\n");
        } catch (IOException ignored) {
            // 기록 실패는 무시
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
    }

    /** 오래된 것부터. */
    public static synchronized List<Entry> all() {
        if (cache != null) return new ArrayList<>(cache);
        List<Entry> list = new ArrayList<>();
        Path f = file();
        if (Files.exists(f)) {
            try (BufferedReader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                String line;
                String[] head = null;
                StringBuilder sql = new StringBuilder();
                while ((line = r.readLine()) != null) {
                    if (line.startsWith(MARK)) {
                        if (head != null) list.add(entry(head, sql));
                        head = line.substring(MARK.length()).split("\\|", -1);
                        sql.setLength(0);
                    } else if (head != null) {
                        if (sql.length() > 0) sql.append('\n');
                        sql.append(line);
                    }
                }
                if (head != null) list.add(entry(head, sql));
            } catch (IOException ignored) {
                // 읽은 만큼만
            }
        }
        if (list.size() > KEEP * 2) {
            list = new ArrayList<>(list.subList(list.size() - KEEP, list.size()));
            rewrite(list);
        }
        cache = list;
        return new ArrayList<>(list);
    }

    private static Entry entry(String[] h, StringBuilder sql) {
        long time = 0;
        long ms = 0;
        try {
            time = Long.parseLong(h[0]);
            ms = Long.parseLong(h.length > 2 ? h[2] : "0");
        } catch (NumberFormatException ignored) {
            // 0
        }
        return new Entry(time, h.length > 1 ? h[1] : "", ms, h.length > 3 ? h[3] : "", sql.toString().trim());
    }

    private static void rewrite(List<Entry> list) {
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            for (Entry e : list) {
                w.write(MARK + e.time + "|" + clean(e.conn) + "|" + e.ms + "|" + clean(e.status) + "\n" + e.sql + "\n");
            }
        } catch (IOException ignored) {
            // 무시
        }
    }

    public static synchronized List<Entry> newestFirst() {
        List<Entry> l = all();
        Collections.reverse(l);
        return l;
    }
}
