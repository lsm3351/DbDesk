package com.dbdesk.ui;

import com.dbdesk.core.Settings;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import com.formdev.flatlaf.themes.FlatMacLightLaf;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.RSyntaxUtilities;
import org.fife.ui.rsyntaxtextarea.Style;
import org.fife.ui.rsyntaxtextarea.SyntaxScheme;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rtextarea.Gutter;

import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Insets;
import java.util.HashMap;
import java.util.Map;

/**
 * 라이트/다크 테마. FlatLaf 의 macOS 스타일 테마를 바탕으로 둥근 모서리, 얇은 스크롤바,
 * 줄무늬 그리드를 쓴다. SQL 에디터 색은 DataGrip 기본 테마(Light, Dark)를 따른다.
 */
public final class Themes {
    private Themes() {
    }

    /** 에디터 색 팔레트. */
    private static final class Palette {
        Color bg, fg, currentLine, selection, caret, gutterBg, gutterFg, bracket, occurrence, found;
        Color keyword, function, column, outerColumn, string, number, comment;
        boolean italicComments, boldOuter;
    }

    private static Palette palette(boolean dark) {
        Palette p = new Palette();
        if (dark) {
            p.bg = new Color(0x1E1F22);
            p.fg = new Color(0xBCBEC4);
            p.currentLine = new Color(0x26282E);
            p.selection = new Color(0x214283);
            p.caret = new Color(0xCED0D6);
            p.gutterBg = new Color(0x1E1F22);
            p.gutterFg = new Color(0x4B5059);
            p.bracket = new Color(0x3B514D);
            p.occurrence = new Color(0x373B41);
            p.found = new Color(0x6B5A1E); // 찾은 단어: 밝은 글자가 읽히는 어두운 노랑
            p.keyword = new Color(0xCF8E6D);
            p.function = new Color(0x57AAF7);
            p.column = new Color(0xC77DBB);
            p.outerColumn = new Color(0x9876AA);
            p.string = new Color(0x6AAB73);
            p.number = new Color(0x2AACB8);
            p.comment = new Color(0x7A7E85);
        } else {
            p.bg = Color.WHITE;
            p.fg = new Color(0x080808);
            p.currentLine = new Color(0xF5F8FE);
            p.selection = new Color(0xA6D2FF);
            p.caret = new Color(0x000000);
            p.gutterBg = Color.WHITE;
            p.gutterFg = new Color(0xAEB3C2);
            p.bracket = new Color(0xD7E6FF);
            p.occurrence = new Color(0xEDEBFC);
            p.found = new Color(0xFFE27A);
            p.keyword = new Color(0x0033B3);
            p.function = new Color(0x00627A);
            p.column = new Color(0x871094);
            p.outerColumn = new Color(0x660E7A);
            p.string = new Color(0x067D17);
            p.number = new Color(0x1750EB);
            p.comment = new Color(0x8C8C8C);
            p.italicComments = true;
            p.boldOuter = true;
        }
        return p;
    }

    public static void apply(boolean dark) {
        Map<String, String> extra = new HashMap<>();
        extra.put("@accentColor", dark ? "#3D7EFF" : "#2F6FED");
        FlatLaf.setGlobalExtraDefaults(extra);
        if (dark) FlatMacDarkLaf.setup(); else FlatMacLightLaf.setup();

        UIManager.put("Component.arc", 8);
        UIManager.put("Button.arc", 8);
        UIManager.put("TextComponent.arc", 8);
        UIManager.put("CheckBox.arc", 4);
        UIManager.put("Component.focusWidth", 1);
        UIManager.put("Component.arrowType", "chevron");
        UIManager.put("ScrollBar.showButtons", false);
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("ScrollBar.thumbInsets", new Insets(2, 2, 2, 2));
        UIManager.put("ScrollBar.trackArc", 999);
        UIManager.put("SplitPane.dividerSize", 5);
        UIManager.put("SplitPaneDivider.style", "plain");
        UIManager.put("TabbedPane.tabHeight", 32);
        UIManager.put("TabbedPane.showTabSeparators", false);
        UIManager.put("TabbedPane.tabSelectionHeight", 2);
        UIManager.put("TabbedPane.tabInsets", new Insets(4, 12, 4, 12));
        UIManager.put("ToolBar.margin", new Insets(2, 4, 2, 4));
        UIManager.put("Tree.rowHeight", 24);
        UIManager.put("Tree.showDefaultIcons", false);
        UIManager.put("Table.rowHeight", 24);
        UIManager.put("Table.showVerticalLines", true);
        UIManager.put("Table.showHorizontalLines", true);
        UIManager.put("Table.intercellSpacing", new Dimension(1, 1));
        UIManager.put("Table.gridColor", res(dark ? 0x2E3035 : 0xEBECF0));
        UIManager.put("Table.alternateRowColor", res(dark ? 0x232428 : 0xF7F8FA));
        UIManager.put("TableHeader.height", 40);
        UIManager.put("TableHeader.separatorColor", res(dark ? 0x393B40 : 0xDFE1E5));
        UIManager.put("TableHeader.bottomSeparatorColor", res(dark ? 0x393B40 : 0xDFE1E5));
        UIManager.put("List.cellHeight", 26);
        UIManager.put("PopupMenu.borderCornerRadius", 8);
        UIManager.put("Popup.borderCornerRadius", 8);
    }

    /** 테마를 바꿀 때 컴포넌트 색이 같이 바뀌도록 UIResource 로 넣는다. */
    private static Color res(int rgb) {
        return new javax.swing.plaf.ColorUIResource(rgb);
    }

    /** 실행 중 테마 바꾸기. */
    public static void switchTo(boolean dark) {
        apply(dark);
        FlatLaf.updateUI();
    }

    /** 에디터 줄 오른쪽 필드 코멘트의 색 (진짜 주석과 구별되게 초록). */
    static Color hintColor() {
        return new Color(Ui.dark() ? 0x629755 : 0x4F8A5B);
    }

    public static Font editorFont() {
        return new Font(Settings.editorFont, Font.PLAIN, Settings.editorFontSize);
    }

    /** SQL 에디터 색과 글꼴. 스크롤 패인(RTextScrollPane)에 넣은 뒤에 불러야 줄번호 영역도 칠해진다. */
    public static void styleEditor(RSyntaxTextArea ta) {
        Palette p = palette(Ui.dark());
        Font base = editorFont();
        ta.setFont(base);
        ta.setBackground(p.bg);
        ta.setForeground(p.fg);
        ta.setCaretColor(p.caret);
        ta.setCurrentLineHighlightColor(p.currentLine);
        ta.setFadeCurrentLineHighlight(false);
        ta.setSelectionColor(p.selection);
        ta.setUseSelectedTextColor(false);
        ta.setMatchedBracketBGColor(p.bracket);
        ta.setMatchedBracketBorderColor(p.bracket);
        ta.setMarkOccurrencesColor(p.occurrence);
        ta.setMarkAllHighlightColor(p.found);
        ta.setPaintMatchedBracketPair(true);

        SyntaxScheme s = new SyntaxScheme(base);
        Font bold = base.deriveFont(Font.BOLD);
        Font italic = base.deriveFont(Font.ITALIC);
        for (int i = 0; i < s.getStyleCount(); i++) {
            if (s.getStyle(i) == null) s.setStyle(i, new Style(p.fg));
            else s.getStyle(i).foreground = p.fg;
        }
        Font comment = p.italicComments ? italic : null;
        set(s, Token.RESERVED_WORD, p.keyword, null);
        set(s, Token.RESERVED_WORD_2, p.keyword, null);
        set(s, Token.FUNCTION, p.function, italic);
        set(s, SqlColors.COLUMN, p.column, null);
        set(s, SqlColors.OUTER_COLUMN, p.outerColumn, p.boldOuter ? bold : null);
        s.getStyle(SqlColors.OUTER_COLUMN).underline = true;
        set(s, Token.DATA_TYPE, p.keyword, null);
        set(s, Token.LITERAL_STRING_DOUBLE_QUOTE, p.string, null);
        set(s, Token.LITERAL_CHAR, p.string, null);
        set(s, Token.LITERAL_BACKQUOTE, p.fg, null);
        set(s, Token.LITERAL_NUMBER_DECIMAL_INT, p.number, null);
        set(s, Token.LITERAL_NUMBER_FLOAT, p.number, null);
        set(s, Token.LITERAL_NUMBER_HEXADECIMAL, p.number, null);
        set(s, Token.LITERAL_BOOLEAN, p.keyword, null);
        set(s, Token.COMMENT_EOL, p.comment, comment);
        set(s, Token.COMMENT_MULTILINE, p.comment, comment);
        set(s, Token.COMMENT_DOCUMENTATION, p.comment, comment);
        set(s, Token.OPERATOR, p.fg, null);
        set(s, Token.SEPARATOR, p.fg, null);
        set(s, Token.IDENTIFIER, p.fg, null);
        set(s, Token.VARIABLE, p.number, null);
        set(s, Token.PREPROCESSOR, p.comment, null);
        set(s, Token.ERROR_IDENTIFIER, p.fg, null);
        set(s, Token.ERROR_STRING_DOUBLE, p.string, null);
        set(s, Token.ERROR_CHAR, p.string, null);
        ta.setSyntaxScheme(s);

        Gutter g = RSyntaxUtilities.getGutter(ta);
        if (g != null) {
            g.setBackground(p.gutterBg);
            g.setLineNumberColor(p.gutterFg);
            g.setLineNumberFont(base.deriveFont(Math.max(10f, base.getSize2D() - 1)));
            g.setBorderColor(p.gutterBg);
            g.setCurrentLineNumberColor(p.fg);
        }
        ta.revalidate();
        ta.repaint();
    }

    private static void set(SyntaxScheme s, int token, Color c, Font f) {
        Style st = s.getStyle(token);
        if (st == null) {
            st = new Style();
            s.setStyle(token, st);
        }
        st.foreground = c;
        st.background = null;
        st.font = f;
        st.underline = false;
    }
}
