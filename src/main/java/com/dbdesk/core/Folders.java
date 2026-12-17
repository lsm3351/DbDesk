package com.dbdesk.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 접속 폴더 경로 다루기. 경로는 "운영/결제" 처럼 / 로 구분하고, 최상위는 "" 이다.
 * 폴더 목록(List)은 화면에 보이는 순서이며, 부모 폴더가 자식보다 앞에 온다.
 */
public final class Folders {
    private Folders() {
    }

    /** 앞뒤 공백, 빈 칸, 겹친 / 를 정리한다. */
    public static String clean(String path) {
        if (path == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String part : path.split("/")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append('/');
            sb.append(p);
        }
        return sb.toString();
    }

    public static String parent(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }

    public static String name(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    public static String join(String parent, String name) {
        return parent.isEmpty() ? name : parent + "/" + name;
    }

    /** path 가 ancestor 자신이거나 그 아래인지. */
    public static boolean isUnder(String path, String ancestor) {
        return path.equals(ancestor) || path.startsWith(ancestor + "/");
    }

    /** 폴더 이름으로 쓸 수 있는지 (오류 문구, 괜찮으면 null). */
    public static String checkName(String name) {
        if (name == null || name.trim().isEmpty()) return "이름을 입력하세요.";
        if (name.contains("/")) return "폴더 이름에 / 는 쓸 수 없습니다.";
        return null;
    }

    /** 목록에 경로와 그 부모들을 (없으면) 더한다. 부모는 자식보다 앞에 온다. */
    public static void addWithParents(List<String> folders, String path) {
        path = clean(path);
        if (path.isEmpty()) return;
        addWithParents(folders, parent(path));
        if (!folders.contains(path)) folders.add(path);
    }

    /** from 아래의 경로들을 to 아래로 옮긴 경로. from 아래가 아니면 그대로. */
    public static String move(String path, String from, String to) {
        if (!isUnder(path, from)) return path;
        return to + path.substring(from.length());
    }

    /**
     * 폴더 from 을 to 로 옮기거나 이름을 바꾼다 (하위 폴더, 접속 포함).
     * beforeFolder 가 있으면 그 폴더 앞에 놓는다. 같은 경로가 이미 있으면 합쳐진다.
     */
    public static void moveFolder(List<String> folders, List<ConnectionInfo> conns, String from, String to, String beforeFolder) {
        List<String> moved = new ArrayList<>();
        List<String> rest = new ArrayList<>();
        for (String f : folders) (isUnder(f, from) ? moved : rest).add(f);
        List<String> renamed = new ArrayList<>();
        for (String f : moved) {
            String n = move(f, from, to);
            if (!rest.contains(n) && !renamed.contains(n)) renamed.add(n);
        }
        int at = beforeFolder == null ? -1 : rest.indexOf(beforeFolder);
        if (at < 0) rest.addAll(renamed); else rest.addAll(at, renamed);
        folders.clear();
        for (String f : rest) addWithParents(folders, f);
        for (ConnectionInfo c : conns) c.folder = move(c.folder, from, to);
    }

    /** 폴더 삭제: 안의 접속과 하위 폴더는 한 단계 위로 올린다. */
    public static void deleteFolder(List<String> folders, List<ConnectionInfo> conns, String path) {
        String up = parent(path);
        List<String> out = new ArrayList<>();
        for (String f : folders) {
            if (f.equals(path)) continue;
            String n = f.startsWith(path + "/") ? join(up, f.substring(path.length() + 1)) : f;
            if (!out.contains(n)) out.add(n);
        }
        folders.clear();
        for (String f : out) addWithParents(folders, f);
        for (ConnectionInfo c : conns) {
            if (c.folder.equals(path)) c.folder = up;
            else if (c.folder.startsWith(path + "/")) c.folder = join(up, c.folder.substring(path.length() + 1));
        }
    }
}
