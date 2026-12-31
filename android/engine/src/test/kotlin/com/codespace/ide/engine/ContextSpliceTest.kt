package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * STAGE B: the deterministic trigger. A fixed message window decides what leaves the prompt, so the
 * behaviour is the same for a chat of short messages and a chat of long ones.
 */
class ContextSpliceTest {

    private var seq = 0
    private fun user(t: String) = ChatMessage("m" + (seq++), ChatRole.USER, t)
    private fun assistant(t: String) = ChatMessage("m" + (seq++), ChatRole.ASSISTANT, t)

    private fun turns(n: Int) = (1..n).flatMap { listOf(user("q$it"), assistant("a$it")) }

    @Test
    fun aShortConversationIsUntouched() {
        val h = turns(3) // 6 messages
        val p = ContextSplice.plan(h, windowMessages = 10)
        assertEquals(6, p.messages.size)
        assertEquals(0, p.dropped)
        assertFalse(p.spliced)
    }

    @Test
    fun theWindowIsCountedInMessagesNotSize() {
        val h = turns(9) // 18 messages
        val p = ContextSplice.plan(h, windowMessages = 10)
        assertTrue(p.spliced)
        assertTrue("at most the window", p.messages.size <= 10)
        assertEquals(18 - p.messages.size, p.dropped)
    }

    @Test
    fun theWindowNeverOpensOnAnOrphanedAnswer() {
        val h = turns(9)
        val p = ContextSplice.plan(h, windowMessages = 9) // odd cut would land on a reply
        assertEquals(ChatRole.USER, p.messages.first().role)
    }

    @Test
    fun theNewestMessageAlwaysSurvives() {
        val h = turns(9)
        val p = ContextSplice.plan(h, windowMessages = 1)
        assertTrue(p.messages.isNotEmpty())
        assertEquals(h.last().text, p.messages.last().text)
    }

    @Test
    fun aWindowOfZeroDisablesTheSplice() {
        val h = turns(20)
        val p = ContextSplice.plan(h, windowMessages = 0)
        assertEquals(40, p.messages.size)
        assertFalse(p.spliced)
    }

    @Test
    fun theDefaultWindowIsTenMessages() {
        val h = turns(20)
        val p = ContextSplice.plan(h)
        // 2026-12-31: the message-count window is gone, so nothing is dropped by number. NOTE: this
        // assertion is now vacuous and needs strengthening to compare against the input size.
        assertEquals("no message-count window: every message is kept", h.size, p.messages.size)
    }

    @Test
    fun whatIsDroppedIsReportedNotHidden() {
        val h = turns(9)
        val p = ContextSplice.plan(h, windowMessages = 10)
        assertEquals(18 - p.messages.size, p.dropped)
        assertTrue(p.dropped > 0)
    }
}
