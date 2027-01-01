package com.codespace.ide.agent.research

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-01 (owner: "I just want it back to the way it was, it worked fine before"). A search whose
 * every hit was already recorded for the task rendered "No usable results" while the sources were in
 * hand, so the model concluded the web had nothing. Hits are shown either way.
 */
class SearchShowsItsHitsTest {

    @Test
    fun aRoundWithOnlyKnownHitsShowsThem() {
        assertTrue(ResultQuality.showKnownInstead(hits = 8, picked = 0))
    }

    @Test
    fun aRoundWithNewHitsShowsThose() {
        assertFalse(ResultQuality.showKnownInstead(hits = 8, picked = 3))
    }

    @Test
    fun aRoundWithNoHitsSaysSoHonestly() {
        assertFalse(ResultQuality.showKnownInstead(hits = 0, picked = 0))
    }

    @Test
    fun aHitIsNeverHiddenBehindNoUsableResults() {
        val hit = WebResult("REA on GitHub", "https://github.com/example/rea", "github.com", "a repo")
        val rendered = ResultQuality.render(listOf(hit), listOf("ddg-html [ok]"))
        assertFalse(
            "one hit must never render as no results",
            rendered.startsWith("No usable results"),
        )
        assertTrue("the hit's own url must be there", rendered.contains("github.com/example/rea"))
    }
}
