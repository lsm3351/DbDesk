package com.dbdesk.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 설정/히스토리 저장 폴더와 프로그램 폴더 위치. */
public final class AppPaths {
    private AppPaths() {
    }

    /** 사용자 데이터 폴더: %USERPROFILE%\.dbdesk (시스템 속성 dbdesk.home 으로 바꿀 수 있음). */
    public static Path dataDir() {
        String custom = System.getProperty("dbdesk.home");
        Path p = custom != null && !custom.isBlank()
                ? Paths.get(custom)
                : Paths.get(System.getProperty("user.home"), ".dbdesk");
        try {
            Files.createDirectories(p);
        } catch (IOException ignored) {
            // 아래에서 파일을 쓸 때 오류가 난다
        }
        return p;
    }

    public static Path dataFile(String name) {
        return dataDir().resolve(name);
    }

    /** db-desk.jar 가 있는 폴더 (개발 중에는 classes 폴더). */
    public static Path appDir() {
        try {
            Path loc = Paths.get(AppPaths.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return Files.isDirectory(loc) ? loc : loc.getParent();
        } catch (Exception e) {
            return Paths.get("").toAbsolutePath();
        }
    }

    /** JDBC 드라이버 jar 를 찾을 폴더들. */
    public static List<Path> driverDirs() {
        Set<Path> set = new LinkedHashSet<>();
        String custom = System.getProperty("dbdesk.drivers");
        if (custom != null) {
            for (String s : custom.split(File.pathSeparator)) {
                if (!s.isBlank()) set.add(Paths.get(s.trim()).toAbsolutePath().normalize());
            }
        }
        Path app = appDir();
        set.add(app.resolve("drivers").normalize());
        if (app.getParent() != null) {
            set.add(app.getParent().resolve("drivers").normalize());
            if (app.getParent().getParent() != null) set.add(app.getParent().getParent().resolve("drivers").normalize());
        }
        set.add(Paths.get("drivers").toAbsolutePath().normalize());
        List<Path> out = new ArrayList<>();
        for (Path p : set) if (Files.isDirectory(p)) out.add(p);
        return out;
    }
}
