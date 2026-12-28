package com.dbdesk.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * 접속별로 저장된 SQL 콘솔. 콘솔 하나가 파일 하나다: 데이터 폴더\consoles\접속ID-번호.sql
 * 붙인 이름은 names.properties 에, 삭제한 콘솔은 _deleted 폴더에 있다.
 */
public final class Consoles {

    /** 저장된 콘솔 하나. */
    public static final class Saved {
        public final int number;
        public final long modified;
        /** 내용의 첫 줄. */
        public final String preview;

        Saved(int number, long modified, String preview) {
            this.number = number;
            this.modified = modified;
            this.preview = preview;
        }
    }

    private Consoles() {
    }

    public static Path dir() {
        return AppPaths.dataDir().resolve("consoles");
    }

    public static Path deletedDir() {
        return dir().resolve("_deleted");
    }

    public static Path file(String connId, int number) {
        return dir().resolve(connId + "-" + number + ".sql");
    }

    /** 내용이 있거나 이름을 붙인 콘솔 (번호 순). */
    public static List<Saved> list(String connId) {
        List<Saved> out = new ArrayList<>();
        String head = connId + "-";
        if (!Files.isDirectory(dir())) return out;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir(), "*.sql")) {
            for (Path p : ds) {
                String n = p.getFileName().toString();
                if (!n.startsWith(head)) continue;
                String num = n.substring(head.length(), n.length() - 4);
                if (!num.matches("[1-9][0-9]{0,5}")) continue;
                int number = Integer.parseInt(num);
                String first = firstLine(p);
                if (first.isEmpty() && name(connId, number) == null) continue;
                out.add(new Saved(number, Files.getLastModifiedTime(p).toMillis(), first));
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException ignored) {
            // 읽은 데까지만
        }
        out.sort(Comparator.comparingInt(s -> s.number));
        return out;
    }

    /** 새 콘솔에 쓸 번호: 열려 있지 않고, 저장된 내용도 이름도 없는 가장 작은 번호. */
    public static int freeNumber(String connId, Set<Integer> open) {
        int n = 1;
        while (open.contains(n) || name(connId, n) != null || !firstLine(file(connId, n)).isEmpty()) n++;
        return n;
    }

    /** 열린 콘솔이 없을 때 먼저 열 번호: 1번, 1번이 비어 있으면 가장 최근에 고친 것. */
    public static int defaultNumber(String connId) {
        List<Saved> l = list(connId);
        for (Saved s : l) if (s.number == 1) return 1;
        return l.isEmpty() ? 1 : Collections.max(l, Comparator.comparingLong(s -> s.modified)).number;
    }

    /** 글의 첫 줄 (빈 줄은 건너뜀). 없으면 "". */
    public static String preview(String text) {
        for (String line : text.split("\\R")) {
            String s = line.trim().replaceAll("\\s+", " ");
            if (!s.isEmpty()) return s.length() > 60 ? s.substring(0, 60) + "…" : s;
        }
        return "";
    }

    /** 파일의 첫 줄. 없거나 비어 있으면 "". 읽지 못하면 내용이 있는 것으로 본다 (빈 콘솔로 알고 덮어쓰지 않게). */
    private static String firstLine(Path p) {
        if (!Files.exists(p)) return "";
        try (InputStream in = Files.newInputStream(p)) {
            byte[] b = in.readNBytes(8192);
            String s = preview(new String(b, StandardCharsets.UTF_8));
            return s.isEmpty() && b.length == 8192 ? "…" : s;
        } catch (IOException e) {
            return "(읽지 못함)";
        }
    }

    // ------------------------------------------------------------------ 이름

    private static Path namesFile() {
        return dir().resolve("names.properties");
    }

    private static Properties names() {
        Properties p = new Properties();
        if (Files.exists(namesFile())) {
            try (Reader r = Files.newBufferedReader(namesFile(), StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (IOException | IllegalArgumentException ignored) {
                // 기본 이름을 쓴다
            }
        }
        return p;
    }

    /** 붙인 이름. 없으면 null. */
    public static String name(String connId, int number) {
        return names().getProperty(connId + "-" + number);
    }

    /** 이름을 붙인다. 비어 있으면 기본 이름으로 되돌린다. */
    public static void rename(String connId, int number, String name) throws IOException {
        Properties p = names();
        String key = connId + "-" + number;
        if (name == null || name.isBlank()) {
            if (p.remove(key) == null) return;
        } else {
            p.setProperty(key, name.trim());
        }
        Files.createDirectories(dir());
        try (Writer w = Files.newBufferedWriter(namesFile(), StandardCharsets.UTF_8)) {
            p.store(w, "console names");
        }
    }

    // ------------------------------------------------------------------ 옮기기 / 삭제

    /** 다른 접속의 콘솔로 옮긴다 (이름도 함께). */
    public static void move(String fromId, int from, String toId, int to) throws IOException {
        String name = name(fromId, from);
        if (Files.exists(file(fromId, from))) {
            Files.move(file(fromId, from), file(toId, to), StandardCopyOption.REPLACE_EXISTING);
        }
        if (name != null) {
            rename(toId, to, name);
            rename(fromId, from, null);
        }
    }

    /** 삭제: 파일을 _deleted 폴더로 옮긴다. 옮긴 곳을 돌려준다 (저장된 파일이 없었으면 null). */
    public static Path delete(String connId, int number) throws IOException {
        Path f = file(connId, number);
        Path to = null;
        if (Files.exists(f)) {
            Files.createDirectories(deletedDir());
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
            to = deletedDir().resolve(stamp + "-" + f.getFileName());
            for (int i = 2; Files.exists(to); i++) to = deletedDir().resolve(stamp + "-" + i + "-" + f.getFileName());
            Files.move(f, to);
        }
        rename(connId, number, null);
        return to;
    }
}
