package com.codespace.ide.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-31 (cluster C). The transcript Column keys rows by identity, never by position, so an
 * inserted row cannot pass its composition slot to the row below it. Juggler does the same with
 * ConversationItem.ItemID "for DOM diffing, tracking, context item identity"
 * (cmd/juggler/worker/messages.go:1103-1104).
 */
class RowKeysTest {

    private fun answer(replyId: String, text: String = "x") =
        ChatRowModel.AssistantStream(text = text, cursorOn = false, replyId = replyId)

    @Test
    fun anInsertedRowAboveDoesNotChangeTheKeysBelowIt() {
        val before = listOf(
            ChatRowModel.User(text = "hi", turnId = "t1"),
            answer("r1"),
        )
        val after = listOf(
            ChatRowModel.User(text = "hi", turnId = "t1"),
            ChatRowModel.DayDivider(label = "Today"),
            answer("r1"),
        )
        assertEquals(RowKeys.keysFor(before)[1], RowKeys.keysFor(after)[2])
        assertEquals(RowKeys.keysFor(before)[0], RowKeys.keysFor(after)[0])
    }

    @Test
    fun aReplacedRowKeepsItsOwnKey() {
        val first = listOf(ChatRowModel.User(text = "hi", turnId = "t1"), answer("r1", "partial"))
        val next = listOf(ChatRowModel.User(text = "hi", turnId = "t1"), answer("r1", "the whole answer"))
        assertEquals(RowKeys.keysFor(first), RowKeys.keysFor(next))
    }

    @Test
    fun twoAnswersSharingOneReplyIdStillGetUniqueKeys() {
        val keys = RowKeys.keysFor(listOf(answer("r1"), answer("r1")))
        assertEquals(2, keys.toSet().size)
    }

    @Test
    fun everyKeyInAMixedTranscriptIsUnique() {
        val rows = listOf(
            ChatRowModel.User(text = "a", turnId = "t1"),
            ChatRowModel.DayDivider(label = "Today"),
            answer("r1"),
            ChatRowModel.Thinking(seconds = 3, turnKey = "t1"),
            ChatRowModel.Failed(verdict = "stopped", detail = "", canRetry = true),
            ChatRowModel.InfoNote(text = "note"),
            ChatRowModel.Offline,
            ChatRowModel.NoCredits,
            ChatRowModel.User(text = "b", turnId = "t2"),
        )
        val keys = RowKeys.keysFor(rows)
        assertEquals(rows.size, keys.toSet().size)
        assertTrue(keys.none { it.isBlank() })
    }

    @Test
    fun rowsWithoutIdentityFallBackToPositionAndStayUnique() {
        val keys = RowKeys.keysFor(listOf(ChatRowModel.InfoNote(text = "a"), ChatRowModel.InfoNote(text = "b")))
        assertEquals(2, keys.toSet().size)
        assertNotEquals(keys[0], keys[1])
    }
}
