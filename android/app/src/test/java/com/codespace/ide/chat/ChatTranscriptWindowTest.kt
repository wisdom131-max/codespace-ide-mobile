package com.codespace.ide.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-06 - the transcript window.
 *
 * The rule is one sentence and easy to get wrong: a kept window may not begin with a tool result,
 * because the call that produced it is gone and every provider rejects a result that answers
 * nothing. These tests pin the cut, the pathological case, and the ordinary case that must not
 * change behaviour at all.
 */
class ChatTranscriptWindowTest {

    private fun msg(role: String, text: String = "x") = StoredMessage(role = role, text = text)

    @Test
    fun aConversationInsideTheCapIsUntouched() {
        val messages = listOf(msg("user"), msg("assistant"))
        assertEquals(0, ChatTranscript.windowStart(messages, 300))
        assertEquals(messages, ChatTranscript.cap(messages))
    }

    @Test
    fun theWindowNeverBeginsWithAToolResult() {
        val messages = listOf(
            msg("user", "ask"),
            msg("assistant", "calling"),
            msg("tool", "result one"),
            msg("tool", "result two"),
            msg("assistant", "done"),
        )
        // A cap of 3 would start at the second tool result, which answers a call that was dropped.
        val start = ChatTranscript.windowStart(messages, 3)
        assertEquals("the window starts after the orphaned results", 4, start)
        val kept = ChatTranscript.cap(messages).let { messages.drop(start) }
        assertTrue("no kept message is a bare tool result", kept.none { it.role == "tool" })
    }

    @Test
    fun anOrphanedResultIsSkippedButTheAskBehindItIsNot() {
        val messages = listOf(
            msg("user", "the ask"),
            msg("tool", "orphan"),
            msg("assistant", "the answer"),
        )
        assertEquals(2, ChatTranscript.windowStart(messages, 2))
    }

    @Test
    fun aWindowOfOnlyToolResultsFallsBackToThePlainCut() {
        val messages = (1..5).map { msg("tool", "r$it") }
        val start = ChatTranscript.windowStart(messages, 2)
        assertEquals("an imperfect window beats an empty conversation", 3, start)
        assertTrue(start < messages.size)
    }

    @Test
    fun aZeroCapKeepsNothingRatherThanEverything() {
        assertEquals(2, ChatTranscript.windowStart(listOf(msg("user"), msg("assistant")), 0))
    }
}
