package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER ITEM (2026-12-04): per-section budgets. A single cap says the window is full; these shares
 * say which part filled it, so one runaway section cannot quietly starve the instructions.
 */
class SectionBudgetTest {

    @Test
    fun theSharesSumToTheWholeWindow() {
        listOf(0, 1, 999, 8_192, 128_000).forEach { w ->
            assertEquals("window " + w, w, SectionBudget.sharesFor(w).total)
        }
    }

    @Test
    fun historyGetsTheLargestShare() {
        val s = SectionBudget.sharesFor(100_000)
        assertEquals(40_000, s.history)
        assertTrue(s.history > s.tools)
        assertTrue(s.tools > s.instructions)
        assertTrue(s.instructions > s.toolResults)
    }

    @Test
    fun roundingDriftGoesToReservedNotToASection() {
        // 10 tokens cannot be split exactly; the remainder must not inflate a measured section.
        val s = SectionBudget.sharesFor(10)
        assertEquals(10, s.total)
        assertEquals(4, s.history)
        assertTrue(s.reserved >= 0)
    }

    @Test
    fun aSectionIsOverOnlyAgainstItsOwnShare() {
        val s = SectionBudget.sharesFor(100_000)
        assertTrue(SectionBudget.overShare("tools", 25_001, s))
        assertFalse(SectionBudget.overShare("tools", 25_000, s))
        // The same count is fine for history, which has a bigger share.
        assertFalse(SectionBudget.overShare("history", 25_001, s))
    }

    @Test
    fun anUnknownLabelIsNeverCalledCompliant() {
        val s = SectionBudget.sharesFor(100_000)
        assertEquals(null, SectionBudget.shareFor("something new", s))
        assertFalse(SectionBudget.overShare("something new", 999_999, s))
    }

    @Test
    fun theOverShareLineNamesWhatOverranAndByHowMuch() {
        val sections = listOf(
            ContextMeter.Section("tools", 40_000, 40),
            ContextMeter.Section("history", 1_000, 1),
        )
        val line = SectionBudget.overShareLine(sections, 100_000)
        assertTrue(line, line.contains("tools"))
        assertTrue("history is inside its share", !line.contains("history"))
        assertTrue(line, line.contains("share"))
    }

    @Test
    fun aWindowWithNothingOverSaysNothing() {
        val sections = listOf(ContextMeter.Section("history", 1_000, 1))
        assertEquals("", SectionBudget.overShareLine(sections, 100_000))
        assertEquals("", SectionBudget.overShareLine(sections, 0))
    }
}
