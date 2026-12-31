package com.dbdesk.ui;

import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.DbType;
import com.dbdesk.core.NameMatch;
import com.dbdesk.core.SqlComments;
import com.dbdesk.core.SqlKeywords;
import com.dbdesk.core.SqlTables;
import com.dbdesk.core.TableInfo;
import org.fife.ui.autocomplete.BasicCompletion;
import org.fife.ui.autocomplete.Completion;
import org.fife.ui.autocomplete.DefaultCompletionProvider;

import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Element;
import javax.swing.text.JTextComponent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * SQL 자동완성: 스키마.테이블, 스키마.테이블.컬럼, 별칭.컬럼, 현재 문장의 테이블 컬럼, 현재 스키마 테이블, 스키마, 키워드.
 * 한글을 입력하면 테이블/컬럼 코멘트로 찾아 실제 이름을 넣는다.
 */
class SqlCompletionProvider extends DefaultCompletionProvider {
    private final ConsolePanel console;

    SqlCompletionProvider(ConsolePanel console) {
        this.console = console;
        setAutoActivationRules(true, ".");
    }

    @Override
    protected boolean isValidChar(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '$' || ch == '#';
    }

    /** 커서 앞 줄의 텍스트. */
    private String lineBefore(JTextComponent comp) {
        Document doc = comp.getDocument();
        int caret = comp.getCaretPosition();
        Element root = doc.getDefaultRootElement();
        Element line = root.getElement(root.getElementIndex(caret));
        try {
            return doc.getText(line.getStartOffset(), caret - line.getStartOffset());
        } catch (BadLocationException e) {
            return "";
        }
    }

    @Override
    public String getAlreadyEnteredText(JTextComponent comp) {
        String s = lineBefore(comp);
        int i = s.length();
        while (i > 0 && isValidChar(s.charAt(i - 1))) i--;
        return s.substring(i);
    }

    /**
     * 커서 앞의 점(.)으로 이어진 이름들. "hr.emp.na|" 이면 [hr, emp], "e.|" 이면 [e], 점이 없으면 빈 목록.
     * 따옴표 식별자("Emp", `emp`)는 따옴표를 뗀다.
     */
    private List<String> path(JTextComponent comp, String entered) {
        String s = lineBefore(comp);
        List<String> parts = new ArrayList<>();
        int end = s.length() - entered.length();
        while (end > 0 && s.charAt(end - 1) == '.') {
            int i = end - 1;
            String part;
            int st;
            if (i > 0 && (s.charAt(i - 1) == '"' || s.charAt(i - 1) == '`')) {
                char q = s.charAt(i - 1);
                st = s.lastIndexOf(q, i - 2);
                if (st < 0) break;
                part = s.substring(st + 1, i - 1);
            } else {
                st = i;
                while (st > 0 && isValidChar(s.charAt(st - 1))) st--;
                if (st == i) break;
                part = s.substring(st, i);
            }
            parts.add(0, part);
            end = st;
        }
        return parts;
    }

    @Override
    protected List<Completion> getCompletionsImpl(JTextComponent comp) {
        console.beginCompletion();
        String entered = getAlreadyEnteredText(comp);
        List<String> path = path(comp, entered);
        List<Completion> out = new ArrayList<>();
        DbType db = console.info.type;
        boolean korean = hasNonAscii(entered);
        String lower = entered.toLowerCase(Locale.ROOT);
        Matcher m = new Matcher(entered, korean);
        String schema = console.currentSchema();
        String statement = console.currentStatementText();
        List<SqlTables.TableRef> refs = SqlTables.extract(statement, db);
        // 점 바로 뒤(아직 입력 없음)나 한글을 쳤으면 앞 이름의 대소문자를, 그것도 없으면 문장 첫 단어(select)의 대소문자를 따른다
        String caseHint = !entered.isEmpty() && !korean ? entered : !path.isEmpty() ? path.get(path.size() - 1)
                : korean ? firstWord(SqlComments.stripLeading(statement, db)) : entered;

        if (path.size() >= 2) {
            // 스키마.테이블. → 컬럼 (앞에 카탈로그가 붙어도 마지막 두 개만 본다)
            String sc = schemaName(path.get(path.size() - 2), db);
            String tb = tableName(sc, path.get(path.size() - 1), db);
            for (ColumnInfo c : console.columnsFor(sc, tb)) addColumn(out, c, m, db, null, caseHint);
            return out;
        }
        if (path.size() == 1) {
            String qual = path.get(0);
            // 1) 이 문장의 별칭 또는 테이블 이름
            SqlTables.TableRef ref = null;
            for (SqlTables.TableRef r : refs) {
                if (r.alias != null && r.alias.equalsIgnoreCase(qual)) {
                    ref = r;
                    break;
                }
            }
            if (ref == null) {
                for (SqlTables.TableRef r : refs) if (r.alias == null && r.name.equalsIgnoreCase(qual)) ref = r;
            }
            if (ref != null) {
                String s = ref.schema == null ? schema : schemaName(ref.schema, db);
                String t = tableName(s, ref.name, db);
                for (ColumnInfo c : console.columnsFor(s, t)) addColumn(out, c, m, db, null, caseHint);
                if (!out.isEmpty()) return out;
            }
            // 2) 스키마 이름 → 그 스키마의 테이블/뷰
            String sc = findSchema(qual);
            if (sc != null) {
                for (TableInfo t : console.tablesWait(sc)) addTable(out, t, m, db, caseHint);
                return out;
            }
            // 3) 현재 스키마의 테이블 이름 → 컬럼
            String tb = tableName(schema, qual, db);
            for (ColumnInfo c : console.columnsFor(schema, tb)) addColumn(out, c, m, db, null, caseHint);
            return out;
        }

        Set<String> seen = new HashSet<>();
        for (SqlTables.TableRef r : refs) {
            // 적힌 대소문자와 실제 이름이 다를 수 있으므로 (MariaDB) 목록에서 실제 이름을 찾는다
            String s = r.schema == null ? schema : schemaName(r.schema, db);
            String t = tableName(s, r.nameQuoted ? r.name : r.normName(db), db);
            if (!seen.add(s + "." + t)) continue;
            String owner = r.alias != null ? r.alias : r.name;
            for (ColumnInfo c : console.columnsFor(s, t)) addColumn(out, c, m, db, owner, caseHint);
        }
        if (!entered.isEmpty() || out.isEmpty()) {
            for (TableInfo t : console.tablesFor(schema)) addTable(out, t, m, db, caseHint);
        }
        if (!korean && !entered.isEmpty()) {
            // 스키마 이름도 후보로 (고른 뒤 . 을 치면 그 스키마의 테이블이 나온다)
            for (String sc : console.schemaNames()) {
                int rank = m.rank(sc, null);
                if (rank > 0) {
                    BasicCompletion bc = new BasicCompletion(this, identCase(db.quote(sc), caseHint, db), "스키마");
                    bc.setRelevance(relevance(rank, 1));
                    out.add(bc);
                }
            }
            boolean lowerCase = entered.equals(lower);
            for (String k : SqlKeywords.COMPLETION) {
                if (m.names.name(k) >= NameMatch.STARTS_LOOSE && !k.equalsIgnoreCase(entered)) { // todate → TO_DATE
                    BasicCompletion bc = new BasicCompletion(this, lowerCase ? k.toLowerCase(Locale.ROOT) : k, "키워드");
                    bc.setRelevance(1);
                    out.add(bc);
                }
            }
        }
        return out;
    }

    /** 입력한 이름과 대소문자 무시로 같은 스키마 (없으면 null). */
    private String findSchema(String typed) {
        for (String sc : console.schemaNames()) if (sc.equalsIgnoreCase(typed)) return sc;
        return null;
    }

    /** 스키마 목록에 있으면 그 이름, 없으면 DB 규칙대로 바꾼 이름. */
    private String schemaName(String typed, DbType db) {
        String sc = findSchema(typed);
        return sc != null ? sc : db.normalize(typed, false);
    }

    /** 그 스키마 테이블 목록에 있으면 실제 이름, 없으면 DB 규칙대로 바꾼 이름. */
    private String tableName(String schema, String typed, DbType db) {
        List<TableInfo> tables = console.tablesWait(schema);
        for (TableInfo t : tables) if (t.name.equals(typed)) return t.name;
        for (TableInfo t : tables) if (t.name.equalsIgnoreCase(typed)) return t.name;
        return db.normalize(typed, false);
    }
    private void addColumn(List<Completion> out, ColumnInfo c, Matcher m, DbType db, String owner, String caseHint) {
        int rank = m.rank(c.name, c.comment);
        if (rank == 0) return;
        String text = identCase(db.quote(c.name), caseHint, db);
        String desc = c.typeDisplay() + (c.comment.isEmpty() ? "" : "  " + c.comment) + (owner == null ? "" : "  · " + owner);
        BasicCompletion bc = new BasicCompletion(this, text, desc);
        bc.setRelevance(relevance(rank, 3));
        out.add(bc);
    }

    private void addTable(List<Completion> out, TableInfo t, Matcher m, DbType db, String caseHint) {
        int rank = m.rank(t.name, t.comment);
        if (rank == 0) return;
        String text = identCase(db.quote(t.name), caseHint, db);
        String desc = (t.isView() ? "뷰" : "테이블") + (t.comment.isEmpty() ? "" : "  " + t.comment);
        BasicCompletion bc = new BasicCompletion(this, text, desc);
        bc.setRelevance(relevance(rank, 2));
        out.add(bc);
    }

    /** 시작하는 이름을 위에 보여 준다: 그대로 시작 > _ 를 빼면 시작 > 중간에 있음. 같으면 컬럼(3), 테이블(2), 스키마(1) 순. */
    private static int relevance(int rank, int kind) {
        return (rank - 1) * 10 + kind;
    }

    /** 친 글자와 이름을 견준다. 한글을 쳤으면 코멘트에서도 찾는다. */
    static final class Matcher {
        final NameMatch names;
        private final String entered;
        private final boolean korean;

        Matcher(String entered, boolean korean) {
            this.names = new NameMatch(entered);
            this.entered = entered;
            this.korean = korean;
        }

        int rank(String name, String comment) {
            if (entered.isEmpty()) return NameMatch.STARTS;
            if (korean) return Math.max(names.name(name), names.comment(comment));
            return name.equalsIgnoreCase(entered) ? 0 : names.name(name); // 다 친 이름은 권하지 않는다
        }
    }

    private static String firstWord(String s) {
        int i = 0;
        while (i < s.length() && Character.isLetter(s.charAt(i))) i++;
        return s.substring(0, i);
    }

    /** Oracle/PG 처럼 대소문자를 가리지 않는 DB 에서 소문자로 입력 중이면 소문자로 넣는다. */
    private static String identCase(String name, String hint, DbType db) {
        if (name.startsWith("\"") || name.startsWith("`")) return name;
        if (db.upperCase() && !hint.isEmpty() && hint.equals(hint.toLowerCase(Locale.ROOT)) && !hasNonAscii(hint)) {
            return name.toLowerCase(Locale.ROOT);
        }
        return name;
    }

    private static boolean hasNonAscii(String s) {
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) return true;
        return false;
    }
}
