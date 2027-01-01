package com.dbdesk.core;

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/** 프로그램 설정 (%USERPROFILE%\.dbdesk\settings.properties). */
public final class Settings {
    public static boolean dark = false;
    public static String editorFont = "";
    public static int editorFontSize = 14;
    public static int pageSize = 500;
    /** 빈 줄을 문장 구분으로 쓴다 (Toad/Orange 방식). */
    public static boolean blankLineDelimiter = true;
    /** WHERE 없는 UPDATE/DELETE 실행 전 확인. */
    public static boolean confirmNoWhere = true;
    /** 입력 중에 SQL 을 검사해 틀린 곳에 빨간 밑줄을 긋는다. */
    public static boolean sqlCheck = true;
    /** 줄 오른쪽에 필드 코멘트 보기: 커서가 있는 문장 / 커서가 있는 줄만 / 끄기. */
    public static final String HINTS_STATEMENT = "statement";
    public static final String HINTS_LINE = "line";
    public static final String HINTS_OFF = "off";
    public static String fieldHints = HINTS_STATEMENT;
    public static String windowBounds = "";
    public static int treeWidth = 300;
    /** Files 패널에 붙인 폴더들. */
    public static final java.util.List<String> fileRoots = new java.util.ArrayList<>();
    /** DB 트리와 Files 패널 사이 칸막이 위치 (-1 이면 기본). */
    public static int filesSplit = -1;

    /** 마지막으로 CSV 를 저장한 폴더 (비어 있으면 문서 폴더). */
    public static String csvDir = "";

    private Settings() {
    }

    private static Path file() {
        return AppPaths.dataFile("settings.properties");
    }

    public static void load() {
        Properties p = new Properties();
        Path f = file();
        if (Files.exists(f)) {
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (IOException ignored) {
                // 기본값 사용
            }
        }
        dark = Boolean.parseBoolean(p.getProperty("dark", "false"));
        editorFont = p.getProperty("editorFont", "");
        editorFontSize = parse(p.getProperty("editorFontSize"), 14);
        pageSize = Math.max(50, parse(p.getProperty("pageSize"), 500));
        blankLineDelimiter = Boolean.parseBoolean(p.getProperty("blankLineDelimiter", "true"));
        confirmNoWhere = Boolean.parseBoolean(p.getProperty("confirmNoWhere", "true"));
        sqlCheck = Boolean.parseBoolean(p.getProperty("sqlCheck", "true"));
        fieldHints = p.getProperty("fieldHints", HINTS_STATEMENT);
        windowBounds = p.getProperty("windowBounds", "");
        treeWidth = parse(p.getProperty("treeWidth"), 300);
        filesSplit = parse(p.getProperty("filesSplit"), -1);
        csvDir = p.getProperty("csvDir", "");
        fileRoots.clear();
        int n = parse(p.getProperty("fileRoots"), 0);
        for (int i = 0; i < n; i++) {
            String r = p.getProperty("fileRoot" + i, "");
            if (!r.isEmpty() && !fileRoots.contains(r)) fileRoots.add(r);
        }
        if (editorFont.isEmpty() || !fontExists(editorFont)) editorFont = defaultEditorFont();
    }

    public static void save() {
        Properties p = new Properties();
        p.setProperty("dark", String.valueOf(dark));
        p.setProperty("editorFont", editorFont);
        p.setProperty("editorFontSize", String.valueOf(editorFontSize));
        p.setProperty("pageSize", String.valueOf(pageSize));
        p.setProperty("blankLineDelimiter", String.valueOf(blankLineDelimiter));
        p.setProperty("confirmNoWhere", String.valueOf(confirmNoWhere));
        p.setProperty("sqlCheck", String.valueOf(sqlCheck));
        p.setProperty("fieldHints", fieldHints);
        p.setProperty("windowBounds", windowBounds);
        p.setProperty("treeWidth", String.valueOf(treeWidth));
        p.setProperty("filesSplit", String.valueOf(filesSplit));
        p.setProperty("csvDir", csvDir);
        p.setProperty("fileRoots", String.valueOf(fileRoots.size()));
        for (int i = 0; i < fileRoots.size(); i++) p.setProperty("fileRoot" + i, fileRoots.get(i));
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            p.store(w, "DbDesk settings");
        } catch (IOException ignored) {
            // 저장 실패는 무시
        }
    }

    /** 한글이 나오는 고정폭 글꼴을 우선 고른다. 없으면 Java 논리 글꼴 Monospaced (한글 대체 글꼴 지원). */
    public static String defaultEditorFont() {
        for (String f : new String[]{"D2Coding", "D2Coding ligature", "NanumGothicCoding", "나눔고딕코딩"}) {
            if (fontExists(f)) return f;
        }
        return "Monospaced";
    }

    public static boolean fontExists(String name) {
        if (name.equals("Monospaced") || name.equals("Dialog")) return true;
        if (GraphicsEnvironment.isHeadless()) return false;
        List<String> all = Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        return all.contains(name);
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
