package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G2 (2026-12-19, owner: "duplicate replies ... it has become rampant").
 *
 * The growing reply was updated only when it happened to be the last row. Every row appended after
 * it - a tool card, a notice, a sources row - made the next chunk start a SECOND answer row. These
 * tests are the mechanism that stops that, with no transport involved.
 */
class ReplyRowPlacementTest {

    private fun answer(text: String, id: String, kind: ChatRowModel.StreamKind = ChatRowModel.StreamKind.ANSWER) =
        ChatRowModel.AssistantStream(text, cursorOn = true, kind = kind, replyId = id)

    private val card = ChatRowModel.InfoNote("read_file app/build.gradle", ChatRowModel.NoticeKind.WORK_STEP)

    private fun answers(rows: List<ChatRowModel>) = rows.filterIsInstance<ChatRowModel.AssistantStream>()
        .filter { it.kind == ChatRowModel.StreamKind.ANSWER }

    @Test
    fun aRowAppendedAfterTheReplyDoesNotStartASecondReply() {
        // The exact duplicate: the answer row is no longer last because a tool card arrived after it.
        val rows = listOf(ChatRowModel.User("build it"), answer("he", "r1"), card)
        val after = ReplyRowPlacement.extend(rows, "hello", "r1")
        assertEquals("one answer row, never two", 1, answers(after).size)
        assertEquals("hello", answers(after).first().text)
        assertEquals("the card keeps its place", 3, after.size)
    }

    @Test
    fun theReplyKeepsItsPlaceAboveWhatCameAfterIt() {
        val rows = listOf(ChatRowModel.User("build it"), answer("he", "r1"), card)
        val after = ReplyRowPlacement.extend(rows, "hello there", "r1")
        assertTrue("the answer stays above the card", after[1] is ChatRowModel.AssistantStream)
        assertEquals("the card is still last", card, after[2])
    }

    @Test
    fun progressNarrationIsNeverOverwrittenByTheAnswer() {
        // PROGRESS carries the same replyId but is work. Writing the answer over it would delete the
        // step from the tree and put narration in the chat.
        val rows = listOf(answer("Reading the manifest", "r1", ChatRowModel.StreamKind.PROGRESS))
        val after = ReplyRowPlacement.extend(rows, "Done.", "r1")
        assertEquals(2, after.size)
        assertEquals(ChatRowModel.StreamKind.PROGRESS, (after[0] as ChatRowModel.AssistantStream).kind)
        assertEquals(ChatRowModel.StreamKind.ANSWER, (after[1] as ChatRowModel.AssistantStream).kind)
    }

    @Test
    fun aDifferentReplyGetsItsOwnRow() {
        val rows = listOf(answer("first answer", "r1"))
        val after = ReplyRowPlacement.extend(rows, "second answer", "r2")
        assertEquals(2, answers(after).size)
    }

    @Test
    fun aRowWithoutAnIdKeepsTheOldRule() {
        // Restored rows written before ids existed. Extending the trailing row is all they support.
        val rows = listOf(answer("par", ""))
        val after = ReplyRowPlacement.extend(rows, "partial", "")
        assertEquals(1, after.size)
        assertEquals("partial", (after[0] as ChatRowModel.AssistantStream).text)
    }

    @Test
    fun theFirstChunkStartsTheRow() {
        val after = ReplyRowPlacement.extend(listOf(ChatRowModel.User("hi")), "he", "r1")
        assertEquals(2, after.size)
        assertEquals(1, ReplyRowPlacement.indexOf(after, "r1")) // after the User row
    }
}
