package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-06 - the edit fallbacks.
 *
 * Two narrow rescues, both meaning-preserving, both requiring a UNIQUE hit. The tests that matter
 * most are the refusals: a fallback that fires on an ambiguous or a genuinely different text would
 * turn a safe edit into a wrong one.
 */
class ReplaceTextFallbackTest {

    @Test
    fun anExactMatchIsPreferredAndSaysSo() {
        val out = ReplaceText.apply("a\nb\nc", "b", "B", replaceAll = false)
        assertTrue(out is ReplaceOutcome.Ok)
        assertEquals(MATCH_EXACT, (out as ReplaceOutcome.Ok).via)
        assertEquals("a\nB\nc", out.updated)
    }

    @Test
    fun aLineEndingDifferenceIsRescuedAndNamed() {
        val file = "one\r\ntwo\r\nthree"
        val out = ReplaceText.apply(file, "two\nthree", "TWO\r\nTHREE", replaceAll = false)
        assertTrue("a CRLF file with an LF needle must still edit", out is ReplaceOutcome.Ok)
        val ok = out as ReplaceOutcome.Ok
        assertEquals(MATCH_LINE_ENDINGS, ok.via)
        assertTrue("the untouched line keeps its own endings", ok.updated.startsWith("one\r\n"))
        assertTrue(ok.updated.contains("TWO\r\nTHREE"))
    }

    @Test
    fun trailingSpacesAreIgnoredOnlyWhenTheHitIsUnique() {
        val file = "val a = 1   \nval b = 2\n"
        val out = ReplaceText.apply(file, "val a = 1\n", "val a = 10\n", replaceAll = false)
        assertTrue(out is ReplaceOutcome.Ok)
        assertEquals(MATCH_TRAILING_SPACE, (out as ReplaceOutcome.Ok).via)
    }

    @Test
    fun anAmbiguousFallbackIsRefusedRatherThanGuessed() {
        val file = "x = 1  \ny = 2\nx = 1  \n"
        val out = ReplaceText.apply(file, "x = 1\n", "x = 9\n", replaceAll = false)
        assertTrue("two candidate hits must not be resolved by picking one", out is ReplaceOutcome.Refused)
        assertTrue((out as ReplaceOutcome.Refused).reason.contains("No match for old_string"))
        assertTrue("the refusal says what was tried", out.reason.contains("trailing spaces"))
    }

    @Test
    fun textThatIsGenuinelyAbsentIsStillRefused() {
        val out = ReplaceText.apply("a\nb\n", "nothing like this\n", "x\n", replaceAll = false)
        assertTrue(out is ReplaceOutcome.Refused)
    }

    @Test
    fun theFallbackReportsTheRealSubstringSoEndingsSurvive() {
        val file = "alpha\r\nbeta\r\ngamma"
        val match = ReplaceText.fallback(file, "beta\ngamma")
        assertNotNull(match)
        assertEquals("beta\r\ngamma", match!!.matched)
        assertNull("an exact match needs no fallback", ReplaceText.fallback(file, "alpha\r\nbeta"))
        assertNull("a blank needle never falls back", ReplaceText.fallback(file, "   "))
    }
}
