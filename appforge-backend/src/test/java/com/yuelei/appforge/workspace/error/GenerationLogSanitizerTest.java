package com.yuelei.appforge.workspace.error;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class GenerationLogSanitizerTest {
    @Test
    void logCleaningRemovesControlSequencesButKeepsLineStructureAndCode() {
        String raw =
                "line1\r\n\u001b[31mline2\u001b[0m\nline3\nconst a = 1;\nconst b = 2;\n";
        String cleaned = GenerationLogSanitizer.cleanLog(raw);
        assertEquals("line1\r\nline2\nline3\nconst a = 1;\nconst b = 2;\n", cleaned);
        assertTrue(cleaned.contains("const a = 1;\nconst b = 2;"));
        assertEquals(raw.replace("\u001b[31m", "").replace("\u001b[0m", ""), cleaned);
    }

    @Test
    void sinkEscapingEncodesNewlinesAndControlCharactersWithoutTouchingRawSource() {
        String message = "bad\n2026-12-19 INFO forged\u001b[31m\r\ttab";
        String escaped = GenerationLogSanitizer.escapeForLog(message);
        assertEquals("bad\\n2026-12-19 INFO forged\\r\\ttab", escaped);
        assertFalse(escaped.contains("\n"));
        String source = "const label = 'a\\nb';\nif (x) {}\n";
        assertEquals(source, GenerationLogSanitizer.cleanLog(source));
    }

    @Test
    void redactionStillWorksOnLogTailAndSingleLineFields() {
        String raw =
                "Authorization: Bearer abcdefghijklmnop\n"
                        + "api_key=sk-abcdefghijklmnopqrstuvwx\n"
                        + "next line";
        String tail = GenerationLogSanitizer.tail(raw, 500);
        assertFalse(tail.contains("abcdefghijklmnop"));
        assertTrue(tail.contains("[REDACTED]"));
        assertTrue(tail.contains("\nnext line"));
        String escaped = GenerationLogSanitizer.escapeForLog(raw);
        assertFalse(escaped.contains("\n"));
        assertTrue(escaped.contains("[REDACTED]"));
    }
}
