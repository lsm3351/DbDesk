package com.dbdesk.ui;

import com.dbdesk.core.DbType;
import com.dbdesk.core.Settings;
import com.dbdesk.core.SqlColorizer;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.modes.SQLTokenMaker;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Segment;
import java.util.List;
import java.util.function.Supplier;

/**
 * 에디터의 SQL 을 단어 종류별로 칠한다. RSyntaxTextArea 는 한 줄씩만 보므로 컬럼과 별칭을 가르지 못한다. 그래서 글 전체를
 * {@link SqlColorizer} 로 나눠 두고, 줄을 그릴 때 그 결과를 잘라 준다. 화면 스레드에서만 부른다.
 */
final class SqlColors {
    /** 컬럼, 바깥 조회의 컬럼을 나타내는 토큰 종류 (SQL 에서 쓰지 않는 것을 빌린다). 색은 Themes 에서 정한다. */
    static final int COLUMN = Token.ANNOTATION;
    static final int OUTER_COLUMN = Token.MARKUP_ENTITY_REFERENCE;

    /** 이보다 긴 글은 입력을 잠깐 멈췄을 때 뒤에서 나눈다. */
    private static final int QUICK = 60_000;

    private final RSyntaxTextArea ta;
    private final Supplier<DbType> type;
    private final Maker maker = new Maker();
    private final Timer later = new Timer(200, e -> background());

    private int[] starts = new int[0];
    private int[] ends = new int[0];
    private int[] kinds = new int[0];
    private int size;

    private int version;
    private boolean queued;

    private SqlColors(RSyntaxTextArea ta, Supplier<DbType> type) {
        this.ta = ta;
        this.type = type;
        later.setRepeats(false);
    }

    /** SQL 문법 스타일을 켠 에디터에 건다. */
    static SqlColors install(RSyntaxTextArea ta, Supplier<DbType> type) {
        SqlColors c = new SqlColors(ta, type);
        ta.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                c.inserted(e.getOffset(), e.getLength());
            }

            public void removeUpdate(DocumentEvent e) {
                c.removed(e.getOffset(), e.getLength());
            }

            public void changedUpdate(DocumentEvent e) { }
        });
        c.now();
        return c;
    }

    /** DB 종류나 문장 나누는 설정이 바뀌었을 때. */
    void refresh() {
        changed();
    }

    // ------------------------------------------------------------------ 고칠 때마다

    /** 다시 나누기 전까지 색이 엉뚱한 곳에 남지 않게 위치를 옮긴다. */
    private void inserted(int at, int len) {
        char c = 0;
        try {
            c = ta.getDocument().getText(at, 1).charAt(0);
        } catch (BadLocationException ignored) {
            // 무시
        }
        boolean word = Character.isLetterOrDigit(c) || c == '_';
        for (int i = 0; i < size; i++) {
            if (starts[i] >= at) {
                starts[i] += len;
                ends[i] += len;
            } else if (ends[i] > at || ends[i] == at && (word && kinds[i] != Token.LITERAL_CHAR || kinds[i] == Token.COMMENT_EOL && c != '\n')) {
                ends[i] += len; // 단어나 주석 끝에 이어 침
            }
        }
        changed();
    }

    private void removed(int at, int len) {
        for (int i = 0; i < size; i++) {
            starts[i] = starts[i] <= at ? starts[i] : Math.max(at, starts[i] - len);
            ends[i] = ends[i] <= at ? ends[i] : Math.max(at, ends[i] - len);
        }
        changed();
    }

    private void changed() {
        version++;
        if (ta.getDocument().getLength() > QUICK) {
            later.restart();
        } else if (!queued) { // 여러 줄을 한꺼번에 고쳐도 한 번만
            queued = true;
            SwingUtilities.invokeLater(() -> {
                queued = false;
                now();
            });
        }
    }

    private void now() {
        if (ta.getDocument().getLength() > QUICK) later.restart();
        else apply(SqlColorizer.classify(ta.getText(), type.get(), Settings.blankLineDelimiter));
    }

    private void background() {
        String text = ta.getText();
        DbType t = type.get();
        boolean blank = Settings.blankLineDelimiter;
        int v = version;
        Ui.bg(() -> SqlColorizer.classify(text, t, blank), l -> {
            if (v == version) apply(l);
        }, null);
    }

    private void apply(List<SqlColorizer.Span> l) {
        int n = l.size();
        int[] s = new int[n];
        int[] e = new int[n];
        int[] k = new int[n];
        for (int i = 0; i < n; i++) {
            SqlColorizer.Span x = l.get(i);
            s[i] = x.start;
            e[i] = x.end;
            k[i] = token(x.kind);
        }
        starts = s;
        ends = e;
        kinds = k;
        size = n;
        RSyntaxDocument doc = (RSyntaxDocument) ta.getDocument();
        if (doc.getDefaultRootElement().getElementCount() < 2) {
            doc.setSyntaxStyle(maker);
        } else { // 문서는 마지막에 그린 줄을 기억해 둔다. 두 줄을 차례로 읽어 새 결과로 바꾼다
            if (!maker.on) doc.setSyntaxStyle(maker);
            doc.getTokenListForLine(0);
            doc.getTokenListForLine(1);
        }
        maker.on = true;
        ta.repaint();
    }

    private static int token(SqlColorizer.Kind k) {
        switch (k) {
            case KEYWORD: return Token.RESERVED_WORD;
            case FUNCTION: return Token.FUNCTION;
            case COLUMN: return COLUMN;
            case OUTER_COLUMN: return OUTER_COLUMN;
            case STRING: return Token.LITERAL_CHAR;
            case NUMBER: return Token.LITERAL_NUMBER_DECIMAL_INT;
            case COMMENT: return Token.COMMENT_EOL;
            default: return Token.IDENTIFIER;
        }
    }

    // ------------------------------------------------------------------ 줄 그리기

    private final class Maker extends SQLTokenMaker {
        boolean on;

        /** 주석 단축키가 붙일 표시. */
        @Override
        public String[] getLineCommentStartAndEnd(int languageIndex) {
            return new String[]{com.dbdesk.core.SqlComments.lineMarker(type.get()), null};
        }

        /** 앞줄의 상태는 쓰지 않는다 (글 전체를 이미 나눠 두었다). */
        @Override
        public int getLastTokenTypeOnLine(Segment text, int initialTokenType) {
            return Token.NULL;
        }

        /** 커서가 있는 단어와 같은 단어 표시: 컬럼과 함수도 되게. */
        @Override
        public boolean getMarkOccurrencesOfTokenType(int t) {
            return t == Token.IDENTIFIER || t == Token.FUNCTION || t == COLUMN || t == OUTER_COLUMN;
        }

        @Override
        public Token getTokenList(Segment text, int initialTokenType, int startOffset) {
            resetTokenList();
            char[] a = text.array;
            int i = text.offset;
            int to = text.offset + text.count;
            int shift = startOffset - text.offset; // 글 위치 = 배열 위치 + shift
            int k = find(startOffset);
            while (i < to) {
                while (k < size && ends[k] <= i + shift) k++;
                int e;
                int t;
                if (k < size && starts[k] <= i + shift) {
                    e = Math.min(to, ends[k] - shift);
                    t = kinds[k];
                } else {
                    int limit = k < size ? Math.min(to, starts[k] - shift) : to;
                    char c = a[i];
                    e = i + 1;
                    if (Character.isWhitespace(c)) {
                        while (e < limit && Character.isWhitespace(a[e])) e++;
                        t = Token.WHITESPACE;
                    } else if ("()[]{}".indexOf(c) >= 0) {
                        t = Token.SEPARATOR; // 짝 괄호 찾기는 한 글자짜리 이 토큰만 본다
                    } else if (Character.isLetterOrDigit(c) || c == '_') { // 방금 쳐서 아직 나누지 않은 단어
                        while (e < limit && (Character.isLetterOrDigit(a[e]) || a[e] == '_')) e++;
                        t = Token.IDENTIFIER;
                    } else {
                        t = Token.OPERATOR;
                    }
                }
                addToken(a, i, e - 1, t, i + shift);
                i = e;
            }
            addNullToken();
            return firstToken;
        }

        /** 끝이 at 뒤에 있는 첫 단어. */
        private int find(int at) {
            int lo = 0;
            int hi = size;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (ends[mid] <= at) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }
    }
}
