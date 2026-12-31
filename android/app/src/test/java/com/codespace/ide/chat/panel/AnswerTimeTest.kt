package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-31: the line that dropped the clock when a turn settled. Pinned so it cannot regress.
 */
class AnswerTimeTest {

    private fun answer(text: String, id: String, at: Long) =
        ChatRowModel.AssistantStream(text, cursorOn = false, replyId = id, atMs = at)

    @Test
    fun theFirstChunkTimeSurvivesTheTurnEnding() {
        val rows = listOf(answer("Hello", "r1", 1_000L))
        assertEquals(1_000L, AnswerTime.startedAt(rows, "r1", carried = false, nowMs = 9_999L))
    }

    @Test
    fun anAbsorbedContinuationKeepsTheTimeItStartedAt() {
        val rows = listOf(answer("First half", "old", 500L))
        assertEquals(500L, AnswerTime.startedAt(rows, "", carried = true, nowMs = 9_999L))
    }

    @Test
    fun aGenuinelyNewAnswerTakesNow() {
        val rows = listOf(answer("Previous turn", "old", 500L))
        assertEquals(9_999L, AnswerTime.startedAt(rows, "new", carried = false, nowMs = 9_999L))
    }

    @Test
    fun aRowWithNoTimeNeverWinsOverNow() {
        val rows = listOf(answer("Hello", "r1", 0L))
        assertEquals(9_999L, AnswerTime.startedAt(rows, "r1", carried = true, nowMs = 9_999L))
    }
}
