package com.dbdesk.ui;

import java.util.List;
import java.util.Locale;

/** 자체 시험(SelfTest)에서 패키지 안 기능을 부르기 위한 창구. */
public final class TestAccess {
    private TestAccess() {
    }

    public static List<String> identAt(String text, int caret) {
        return ObjectInfoPopup.identAt(text, caret);
    }

    public static int match(String name, String entered) {
        return SqlCompletionProvider.match(name, "", entered, entered.toLowerCase(Locale.ROOT), false);
    }
}