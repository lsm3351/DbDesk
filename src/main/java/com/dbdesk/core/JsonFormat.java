package com.dbdesk.core;

/**
 * JSON 을 보기 좋게 줄을 나누고 들여쓴다. 값은 해석하지 않고 원문 그대로 옮기므로
 * 키 순서, 중복 키, 큰 숫자, 이스케이프가 바뀌지 않는다.
 */
public final class JsonFormat {
    private static final int MAX_DEPTH = 1000;

    private JsonFormat() {
    }

    /** 객체({...})나 배열([...])이고 문법이 맞으면 정렬한 글, 아니면 null. */
    public static String format(String text) {
        if (text == null) return null;
        int start = !text.isEmpty() && text.charAt(0) == '\uFEFF' ? 1 : 0;
        while (start < text.length() && ws(text.charAt(start))) start++;
        if (start >= text.length() || text.charAt(start) != '{' && text.charAt(start) != '[') return null;
        Writer w = new Writer(text, start);
        if (!w.value(0)) return null;
        w.space();
        return w.i == text.length() ? w.out.toString() : null;
    }

    private static boolean ws(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private static final class Writer {
        final String s;
        final StringBuilder out;
        int i;

        Writer(String s, int i) {
            this.s = s;
            this.i = i;
            this.out = new StringBuilder(s.length() + s.length() / 2);
        }

        void space() {
            while (i < s.length() && ws(s.charAt(i))) i++;
        }

        char peek() {
            return i < s.length() ? s.charAt(i) : 0;
        }

        void line(int depth) {
            out.append('\n');
            for (int k = 0; k < depth; k++) out.append("  ");
        }

        boolean value(int depth) {
            if (depth > MAX_DEPTH) return false;
            char c = peek();
            if (c == '{' || c == '[') return group(c, c == '{' ? '}' : ']', depth);
            if (c == '"') return string();
            if (c == '-' || c >= '0' && c <= '9') return number();
            return word("true") || word("false") || word("null");
        }

        boolean group(char open, char close, int depth) {
            out.append(open);
            i++;
            space();
            if (peek() == close) { // 빈 {} [] 는 한 줄로
                out.append(close);
                i++;
                return true;
            }
            while (true) {
                line(depth + 1);
                if (open == '{') {
                    if (peek() != '"' || !string()) return false;
                    space();
                    if (peek() != ':') return false;
                    i++;
                    out.append(": ");
                    space();
                }
                if (!value(depth + 1)) return false;
                space();
                char c = peek();
                i++;
                if (c == ',') {
                    out.append(',');
                    space();
                } else if (c == close) {
                    line(depth);
                    out.append(close);
                    return true;
                } else {
                    return false;
                }
            }
        }

        boolean string() {
            int from = i++;
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    out.append(s, from, i);
                    return true;
                } else if (c == '\n' || c == '\r') {
                    return false;
                }
            }
            return false;
        }

        boolean number() {
            int from = i;
            if (peek() == '-') i++;
            if (!digits()) return false;
            if (peek() == '.') {
                i++;
                if (!digits()) return false;
            }
            if (peek() == 'e' || peek() == 'E') {
                i++;
                if (peek() == '+' || peek() == '-') i++;
                if (!digits()) return false;
            }
            out.append(s, from, i);
            return true;
        }

        boolean digits() {
            int from = i;
            while (peek() >= '0' && peek() <= '9') i++;
            return i > from;
        }

        boolean word(String w) {
            if (!s.startsWith(w, i)) return false;
            out.append(w);
            i += w.length();
            return true;
        }
    }
}
