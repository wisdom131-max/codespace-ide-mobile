package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-28 (owner: "I just sent hi and the copilot showed the streaming button for a split second
 * and didn't give a reply at all"). A turn may not end in silence.
 */
class SilentEndingTest {

    @Test
    fun anAnswerWithNoTextIsAStatedFailure() {
        assertEquals(SilentEnding.DETAIL, SilentEnding.errorFor(isAnswer = true, visibleText = ""))
        assertEquals(SilentEnding.DETAIL, SilentEnding.errorFor(isAnswer = true, visibleText = "   \n "))
    }

    @Test
    fun aRealAnswerIsLeftAlone() {
        assertNull(SilentEnding.errorFor(isAnswer = true, visibleText = "Hi. What are we building?"))
    }

    @Test
    fun aRefusalOrWrapUpKeepsItsOwnRow() {
        assertNull("only an answer can be silently empty here", SilentEnding.errorFor(isAnswer = false, visibleText = ""))
    }

    @Test
    fun theRowIsAVerdictNotAGreyNote() {
        val row = SilentEnding.row()
        assertTrue("a failure row is drawn, a note is not", row is ChatRowModel.Failed)
        assertEquals(SilentEnding.VERDICT, (row as ChatRowModel.Failed).verdict)
        assertTrue("the reason is on the row", row.detail.contains("without any text"))
        assertTrue("the reader is offered the way forward", row.canRetry)
        // 2026-12-28 (owner: "the no reply for previous message stuff ... I don't want it"): the row
        // states the turn's own outcome and carries no advice and no claim about an earlier message.
        assertFalse("no advice to send again", row.detail.lowercase().contains("send again"))
        assertFalse("nothing about a previous message", row.detail.lowercase().contains("previous"))
    }
}
