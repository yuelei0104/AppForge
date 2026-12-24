package com.yuelei.appforge.workspace.vue;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class TextDiffTest {
    @Test
    void reportsChangedLinesAndPreservesContext() {
        var diff = TextDiff.compute("a\nb\nc\n", "a\nB\nc\n");
        assertEquals(1, diff.addedLines());
        assertEquals(1, diff.removedLines());
        assertTrue(diff.text().contains("-b"));
        assertTrue(diff.text().contains("+B"));
        assertTrue(diff.text().contains(" a"));
        assertTrue(diff.text().contains(" c"));
    }

    @Test
    void creationAndDeletionProduceOneSidedDiffs() {
        var created = TextDiff.compute(null, "one\ntwo\n");
        assertEquals(2, created.addedLines());
        assertEquals(0, created.removedLines());
        var deleted = TextDiff.compute("one\ntwo\n", null);
        assertEquals(0, deleted.addedLines());
        assertEquals(2, deleted.removedLines());
    }

    @Test
    void identicalContentHasNoDiff() {
        var diff = TextDiff.compute("same", "same");
        assertEquals(0, diff.addedLines());
        assertEquals(0, diff.removedLines());
        assertNull(diff.text());
    }
}
