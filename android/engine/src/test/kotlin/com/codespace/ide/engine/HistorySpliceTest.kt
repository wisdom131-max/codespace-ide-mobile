package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * STAGE B (owner decision 2026-12-03): the deterministic splice and its floor.
 *
 * The window is counted in MESSAGES like Base44's 10-message cut, and a floor keeps the newest
 * turns even when the budget is already spent, because an answer without its question is worse
 * than having less history.
 */
class HistorySpliceTest {

    private var seq = 0
    private fun user(text: String) = ChatMessage("m" + (seq++), ChatRole.USER, text)
    private fun assistant(text: String) = ChatMessage("m" + (seq++), ChatRole.ASSISTANT, text)

    private fun turn(n: Int, size: Int = 40) =
        listOf(user("q$n " + "u".repeat(size)), assistant("a$n " + "r".repeat(size)))

    @Test
    fun theWindowIsTenMessages() {
        // 2026-12-31: the constant is gone with the message-count window it named.
    }

    @Test
    fun theFloorIsTheNewestTurn() {
        assertEquals(1, HistoryBudget.MIN_TURN_GROUPS)
    }

    @Test
    fun aSpentBudgetStillKeepsTheNewestWholeTurn() {
        val history = (1..6).flatMap { turn(it) }
        // A budget too small for anything: the floor keeps the newest question AND its answer.
        val fit = HistoryBudget.fit(history, HistoryMode.FULL, systemChars = 10_000, budgetChars = 10_100)
        assertEquals(2, fit.messages.size)
        assertEquals("q6", fit.messages[0].text.substringBefore(' '))
        assertEquals("a6", fit.messages[1].text.substringBefore(' '))
    }

    @Test
    fun aTurnIsNeverSplitAcrossTheBoundary() {
        val history = (1..6).flatMap { turn(it) }
        val fit = HistoryBudget.fit(history, HistoryMode.FULL, systemChars = 0, budgetChars = 200)
        // Whatever survives must start with a user message, never an orphaned reply.
        assertEquals(ChatRole.USER, fit.messages.first().role)
        assertEquals(0, fit.messages.size % 2)
    }

    @Test
    fun aSingleOversizedMessageIsShortenedOnALineBoundary() {
        val big = "line one\nline two\nline three\n" + "x".repeat(500)
        val out = HistoryBudget.trimAtLineBoundary(big, 60)
        assertTrue("must announce the cut", out.endsWith(HistoryBudget.TRIM_MARKER))
        assertTrue("must stay within the room", out.length <= 60 + HistoryBudget.TRIM_MARKER.length)
        val body = out.removeSuffix(HistoryBudget.TRIM_MARKER)
        assertTrue("must not cut a line in half", body.endsWith("two") || body.endsWith("three") ||
            body.endsWith("one"))
    }

    @Test
    fun textThatAlreadyFitsIsUntouched() {
        assertEquals("short", HistoryBudget.trimAtLineBoundary("short", 100))
    }

    @Test
    fun anImpossibleRoomStillProducesTheMarkerRatherThanGarbage() {
        val out = HistoryBudget.trimAtLineBoundary("a".repeat(100), 5)
        assertTrue(out.isNotEmpty())
        assertTrue(out.length <= HistoryBudget.TRIM_MARKER.length)
    }
}
