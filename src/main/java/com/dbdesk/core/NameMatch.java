package com.dbdesk.core;

import java.util.Locale;

/**
 * 테이블/컬럼 찾기의 규칙 (자동완성, 테이블 찾기, 트리와 F2 창의 거르기).
 * 이름은 대소문자와 _ 를 무시하고 (usernm → USER_NM), 코멘트는 띄어쓰기와 기호를 무시하고 (사원명 → "사원 명") 중간에 있어도 찾는다.
 */
public final class NameMatch {
    /** 안 맞음 / 중간에 있음 / _ 를 빼고 보면 그것으로 시작 / 그대로 시작. 클수록 위에 보여 준다. */
    public static final int NONE = 0;
    public static final int INSIDE = 1;
    public static final int STARTS_LOOSE = 2;
    public static final int STARTS = 3;

    private final String raw;
    private final String noBar;
    private final String letters;

    public NameMatch(String query) {
        raw = query.trim().toLowerCase(Locale.ROOT);
        noBar = raw.replace("_", "");
        letters = letters(raw);
    }

    /** 글자와 숫자만. */
    private static String letters(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) sb.append(s.charAt(i));
        return sb.toString();
    }

    public int name(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.startsWith(raw)) return STARTS;
        if (noBar.isEmpty()) return n.contains(raw) ? INSIDE : NONE; // _ 만 침
        String plain = n.replace("_", "");
        if (plain.startsWith(noBar)) return STARTS_LOOSE;
        return plain.contains(noBar) ? INSIDE : NONE;
    }

    public int comment(String comment) {
        if (comment == null || comment.isEmpty()) return NONE;
        String c = comment.toLowerCase(Locale.ROOT);
        if (c.startsWith(raw)) return STARTS;
        if (letters.isEmpty()) return c.contains(raw) ? INSIDE : NONE;
        String plain = letters(c);
        if (plain.startsWith(letters)) return STARTS_LOOSE;
        return plain.contains(letters) ? INSIDE : NONE;
    }

    /** 이름이나 코멘트에서 찾았는지. */
    public boolean matches(String name, String comment) {
        return raw.isEmpty() || name(name) != NONE || comment(comment) != NONE;
    }
}
