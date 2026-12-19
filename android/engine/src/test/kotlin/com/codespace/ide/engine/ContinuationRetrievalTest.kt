package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E1 (2026-12-19). Owner: "when I say continue he doesn't know what to continue".
 *
 * Measured before this change, with a dropped turn about the Slack connector: "continue" retrieved 0
 * lines, "go on" 0, "yes" 0, and a full sentence 2. Scoring used the current message's words only,
 * so a one-word continuation could never retrieve anything.
 */
class ContinuationRetrievalTest {

    private fun msg(id: String, role: ChatRole, text: String) = ChatMessage(id, role, text)

    private val dropped = listOf(
        msg("m1", ChatRole.USER, "give me the slack connector tool so I can post to the workspace"),
        msg("m2", ChatRole.ASSISTANT, "The slack connector needs an install to the workspace first."),
        msg("m3", ChatRole.USER, "now do the notion connector one please"),
    )

    @Test
    fun aBareContinueFindsNothingOnItsOwn() {
        val alone = HistoryRetriever.retrieve(
            query = "continue",
            candidates = dropped,
            excludeIds = emptySet(),
            budgetChars = 800,
        )
        assertEquals(0, alone.lines.size)
    }

    @Test
    fun aBareContinueRetrievesTheTurnItContinues() {
        val withFallback = HistoryRetriever.retrieve(
            query = "continue",
            candidates = dropped,
            excludeIds = emptySet(),
            budgetChars = 800,
            fallbackQuery = "give me the slack connector tool so I can post to the workspace",
        )
        assertTrue("the slack turn must come back", withFallback.lines.isNotEmpty())
        assertTrue(withFallback.render().contains("slack connector"))
    }

    @Test
    fun aRealQuestionIsNotHijackedByTheFallback() {
        // The fallback is only for a message with no words of its own. A real question must still
        // score on its own words, never on the previous turn's.
        val r = HistoryRetriever.retrieve(
            query = "notion",
            candidates = dropped,
            excludeIds = emptySet(),
            budgetChars = 800,
            fallbackQuery = "give me the slack connector tool so I can post to the workspace",
        )
        assertTrue(r.render().contains("notion"))
        assertTrue("slack must not be dragged in by the fallback", !r.render().contains("slack"))
    }

    @Test
    fun noFallbackAndNoWordsStillMeansNoRetrieval() {
        val r = HistoryRetriever.retrieve(
            query = "ok",
            candidates = dropped,
            excludeIds = emptySet(),
            budgetChars = 800,
        )
        assertEquals(0, r.lines.size)
    }
}
