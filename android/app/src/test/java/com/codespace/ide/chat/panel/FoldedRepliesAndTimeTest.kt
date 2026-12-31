package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * 2026-12-31, two things the owner reported together.
 *
 * 1. "I sent hi and hey 4 times... when I closed the app and came back all the replies from the Hi's
 *    has been folded into one." A settled answer row must never be extended by a later turn.
 * 2. "there's time under every message... I want it too."
 */
class FoldedRepliesAndTimeTest {

    private fun settled(text: String) = ChatRowModel.AssistantStream(text, cursorOn = false)

    @Test
    fun aNewTurnNeverWritesOverThePreviousTurnsAnswer() {
        val rows = listOf(ChatRowModel.User("hi"), settled("Hey! How can I help you today?"))
        val after = ReplyRowPlacement.extend(rows, "Hello again", replyId = "", atMs = 1_000L)
        assertEquals("a second answer, not an edit", 3, after.size)
        assertEquals(
            "the first greeting survives untouched",
            "Hey! How can I help you today?",
            (after[1] as ChatRowModel.AssistantStream).text,
        )
        assertEquals("Hello again", (after[2] as ChatRowModel.AssistantStream).text)
    }

    @Test
    fun fourGreetingsStayFourReplies() {
        var rows: List<ChatRowModel> = emptyList()
        for (greeting in listOf("one", "two", "three", "four")) {
            rows = ReplyRowPlacement.extend(rows, greeting, replyId = "", atMs = 0L)
            // The turn ends before the next greeting arrives: the row settles, cursor off. That is
            // the sequence on the device, and it is the one that must produce four separate replies.
            rows = rows.dropLast(1) + (rows.last() as ChatRowModel.AssistantStream).copy(cursorOn = false)
        }
        assertEquals(4, rows.size)
        assertEquals(listOf("one", "two", "three", "four"), rows.map { (it as ChatRowModel.AssistantStream).text })
    }

    @Test
    fun aGrowingAnswerStillGrowsInPlace() {
        var rows: List<ChatRowModel> = listOf(ChatRowModel.AssistantStream("Hel", cursorOn = true))
        rows = ReplyRowPlacement.extend(rows, "Hello", replyId = "", atMs = 0L)
        assertEquals("one bubble while streaming", 1, rows.size)
        assertEquals("Hello", (rows[0] as ChatRowModel.AssistantStream).text)
    }

    @Test
    fun theFirstChunkKeepsTheTimeTheAnswerStarted() {
        var rows: List<ChatRowModel> = emptyList()
        rows = ReplyRowPlacement.extend(rows, "Hel", replyId = "", atMs = 5_000L)
        rows = ReplyRowPlacement.extend(rows, "Hello", replyId = "", atMs = 9_000L)
        assertEquals("the time is when it started, not when it ended", 5_000L, (rows[0] as ChatRowModel.AssistantStream).atMs)
    }

    @Test
    fun theTimeReadsAsHourAndMinuteAndNeverInventsOne() {
        val zone = ZoneId.of("Africa/Lagos")
        val at = java.time.ZonedDateTime.of(2026, 12, 31, 9, 5, 0, 0, zone).toInstant().toEpochMilli()
        // 2026-12-31 (owner): "mine doesn't have the am and pm stuff" - 12 hour with AM/PM, his
        // screenshot's shape. Morning is AM, and midnight reads 12 not 0.
        assertEquals("9:05 AM", ChatTimeLabel.format(at, zone))
        val noon = java.time.ZonedDateTime.of(2026, 12, 31, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("12:00 PM", ChatTimeLabel.format(noon, zone))
        val midnight = java.time.ZonedDateTime.of(2026, 12, 31, 0, 7, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("12:07 AM", ChatTimeLabel.format(midnight, zone))
        assertEquals("unknown time draws nothing", "", ChatTimeLabel.format(0L, zone))
        assertTrue("a negative time is unknown too", ChatTimeLabel.format(-1L, zone).isEmpty())
    }
}
