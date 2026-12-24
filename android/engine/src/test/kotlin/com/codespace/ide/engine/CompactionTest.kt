package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24. Codex's compaction, as a rule set: when a model call is worth spending, what the model
 * is handed, and how its answer is pinned.
 */
class CompactionTest {

    @Test
    fun nothingRunsWhileTheWindowStillFits() {
        assertFalse(Compaction.shouldRun(historyChars = 5_000, budgetChars = 96_000,
            coveredThroughId = "", newestId = "m9"))
    }

    @Test
    fun theCallHappensOnlyWhenTheWindowOverflows() {
        assertTrue(Compaction.shouldRun(historyChars = 100_000, budgetChars = 96_000,
            coveredThroughId = "", newestId = "m9"))
    }

    @Test
    fun alreadyCompactedThroughTheNewestMessageIsNotPaidForTwice() {
        assertFalse(Compaction.shouldRun(historyChars = 100_000, budgetChars = 96_000,
            coveredThroughId = "m9", newestId = "m9"))
        assertTrue("one new message means new material", Compaction.shouldRun(
            historyChars = 100_000, budgetChars = 96_000, coveredThroughId = "m8", newestId = "m9"))
    }

    @Test
    fun anEmptyBudgetNeverSpendsACall() {
        assertFalse(Compaction.shouldRun(100, 0, "", "m1"))
    }

    @Test
    fun theTranscriptKeepsRoleAndOrder() {
        val t = Compaction.transcript(listOf(
            Triple("m1", "user", "build the parser"),
            Triple("m2", "assistant", "done, tests green"),
        ))
        assertEquals("USER: build the parser\n\nASSISTANT: done, tests green", t)
    }

    @Test
    fun aSilentModelPinsNothing() {
        assertEquals("", Compaction.normalise(null))
        assertEquals("", Compaction.normalise("   "))
    }

    @Test
    fun aLongSummaryIsCappedAndSaysSo() {
        val long = "x".repeat(Compaction.MAX_SUMMARY_CHARS + 500)
        val out = Compaction.normalise(long)
        assertTrue(out.length < long.length)
        assertTrue(out.endsWith("(truncated)"))
    }

    @Test
    fun thePinnedSummaryIsLabelledAsGenerated() {
        val h = Compaction.header("Summary of the conversation so far:", "we shipped batch four")
        assertTrue(h.startsWith("Summary of the conversation so far:"))
        assertTrue(h.contains("we shipped batch four"))
    }
}
