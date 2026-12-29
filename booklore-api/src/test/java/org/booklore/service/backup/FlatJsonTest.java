package org.booklore.service.backup;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlatJsonTest {

    private static Map<String, String> row(String... keysAndValues) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            row.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return row;
    }

    @Test
    void roundTripsAwkwardText() {
        String[] values = {
                "plain",
                "O'Reilly said \"hi\" \\ and \\n is not a newline",
                "line1\nline2\r\nline3\ttab",
                "unicode: \u00e9\u00e0\u00fc \u65e5\u672c\u8a9e \u0627\u0644\u0639\u0631\u0628\u064a\u0629",
                "emoji \uD83D\uDE00\uD83C\uDF89 and a clef \uD834\uDD1E",
                "nul \u0000 and bell \u0007 and escape \u001b",
                "line separators \u2028 \u2029 stay inside the row",
                "  leading and trailing  ",
                "{\"json\":\"inside\",\"n\":null}",
                "NULL",
                "",
                "\uD800 lone surrogate"
        };
        for (String value : values) {
            Map<String, String> original = row("a", value, "b", null);
            Map<String, String> back = FlatJson.read(FlatJson.write(original));
            assertEquals(original, back, "value: " + value);
        }
    }

    @Test
    void neverWritesARawLineBreak() {
        String json = FlatJson.write(row("a", "x\ny\rz\u2028", "b", "\n"));
        assertFalse(json.contains("\n"));
        assertFalse(json.contains("\r"));
    }

    @Test
    void keepsEmptyTextDifferentFromNull() {
        Map<String, String> back = FlatJson.read(FlatJson.write(row("empty", "", "none", null)));
        assertEquals("", back.get("empty"));
        assertNull(back.get("none"));
        assertTrue(back.containsKey("none"));
    }

    @Test
    void keepsTheColumnOrder() {
        Map<String, String> back = FlatJson.read(FlatJson.write(row("z", "1", "a", "2", "m", "3")));
        assertEquals(List.of("z", "a", "m"), List.copyOf(back.keySet()));
    }

    @Test
    void toleratesSpacesAroundTheStructure() {
        Map<String, String> back = FlatJson.read(" { \"a\" : \"b\" , \"c\" : null } ");
        assertEquals("b", back.get("a"));
        assertNull(back.get("c"));
    }

    @Test
    void readsAnEmptyObject() {
        assertTrue(FlatJson.read("{}").isEmpty());
    }

    @Test
    void rejectsAnythingThatIsNotAFlatRowOfTextAndNull() {
        List<String> bad = List.of(
                "", "{", "}", "[]", "\"text\"",
                "{\"a\":1}", "{\"a\":true}", "{\"a\":{\"b\":\"c\"}}", "{\"a\":[\"b\"]}",
                "{\"a\":\"x\"} trailing", "{\"a\":\"x\"",
                "{\"a\":\"x\",\"a\":\"y\"}",
                "{\"a\":\"\\q\"}", "{\"a\":\"\\u12\"}", "{\"a\":\"\\u12zz\"}",
                "{\"a\":\"raw\ttab\"}",
                "{\"a\":\"x\",}", "{a:\"x\"}"
        );
        for (String line : bad) {
            assertThrows(IllegalArgumentException.class, () -> FlatJson.read(line), "should reject: " + line);
        }
    }
}
