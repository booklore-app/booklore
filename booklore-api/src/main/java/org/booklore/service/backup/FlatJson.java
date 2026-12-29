package org.booklore.service.backup;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reads and writes one flat JSON object per line: {"column":"text","other":null}.
 * <p>
 * Every database value is written as text (or null), and the database converts it back on restore,
 * so no number or date formatting can differ between drivers. Only strings and null are accepted when
 * reading, which keeps the parser small and strict.
 */
final class FlatJson {

    private FlatJson() {
    }

    static String write(Map<String, String> row) {
        StringBuilder sb = new StringBuilder(128);
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, String> entry : row.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            appendString(sb, entry.getKey());
            sb.append(':');
            if (entry.getValue() == null) {
                sb.append("null");
            } else {
                appendString(sb, entry.getValue());
            }
        }
        return sb.append('}').toString();
    }

    static Map<String, String> read(String line) {
        return new Parser(line).parseObject();
    }

    private static void appendString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        appendUnicodeEscape(sb, c);
                    } else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                        sb.append(c).append(s.charAt(++i));      // a real character outside the BMP, e.g. an emoji
                    } else if (Character.isSurrogate(c)) {
                        appendUnicodeEscape(sb, c);              // a lone surrogate would not survive UTF-8
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static void appendUnicodeEscape(StringBuilder sb, char c) {
        sb.append("\\u").append(String.format("%04x", (int) c));
    }

    private static final class Parser {
        private final String text;
        private int pos;

        Parser(String text) {
            this.text = text;
        }

        Map<String, String> parseObject() {
            Map<String, String> map = new LinkedHashMap<>();
            skipWhitespace();
            expect('{');
            skipWhitespace();
            if (peek() == '}') {
                pos++;
                finish();
                return map;
            }
            while (true) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                expect(':');
                skipWhitespace();
                String value;
                if (peek() == 'n') {
                    expectWord("null");
                    value = null;
                } else {
                    value = parseString();
                }
                if (map.containsKey(key)) {
                    throw error("duplicate column " + key);
                }
                map.put(key, value);
                skipWhitespace();
                char next = next();
                if (next == '}') {
                    break;
                }
                if (next != ',') {
                    throw error("expected ',' or '}'");
                }
            }
            finish();
            return map;
        }

        private void finish() {
            skipWhitespace();
            if (pos != text.length()) {
                throw error("unexpected text after the row");
            }
        }

        private String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') {
                    return sb.toString();
                }
                if (c < 0x20) {
                    throw error("raw control character in text");
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                char escape = next();
                switch (escape) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> sb.append(parseUnicode());
                    default -> throw error("unknown escape \\" + escape);
                }
            }
        }

        private char parseUnicode() {
            if (pos + 4 > text.length()) {
                throw error("truncated \\u escape");
            }
            String hex = text.substring(pos, pos + 4);
            for (int i = 0; i < 4; i++) {
                if (Character.digit(hex.charAt(i), 16) < 0) {
                    throw error("bad \\u escape");
                }
            }
            pos += 4;
            return (char) Integer.parseInt(hex, 16);
        }

        private void expectWord(String word) {
            if (!text.startsWith(word, pos)) {
                throw error("expected a text value or null");
            }
            pos += word.length();
        }

        private void expect(char expected) {
            if (pos >= text.length() || text.charAt(pos) != expected) {
                throw error("expected '" + expected + "'");
            }
            pos++;
        }

        private char peek() {
            return pos < text.length() ? text.charAt(pos) : '\0';
        }

        private char next() {
            if (pos >= text.length()) {
                throw error("row ends unexpectedly");
            }
            return text.charAt(pos++);
        }

        private void skipWhitespace() {
            while (pos < text.length() && (text.charAt(pos) == ' ' || text.charAt(pos) == '\t')) {
                pos++;
            }
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " (at character " + pos + ")");
        }
    }
}
