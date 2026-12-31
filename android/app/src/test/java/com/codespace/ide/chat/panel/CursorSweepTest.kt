package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import com.codespace.ide.engine.ChatTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-31 (owner): asking again in the same chat made "the old thinking tree that belonged to the
 * old reply" stream again. settleOpenReplies already closed a row still marked live, but it was only
 * reached from a stop, so a row abandoned by any other path kept its cursor and blinked through the
 * next turn. These pin the sweep itself, which a new ask now runs before it adds anything.
 */
class CursorSweepTest {

    private class Silent : ChatTransport {
        override fun stream(url: String, headers: Map<String, String>, payloadJson: String): Flow<String> =
            flow { }
    }

    private fun session() = ChatSession(
        "proj", { "k" }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { Silent() },
    )

    @Test
    fun aLiveReplyIsClosedAndMarkedInterrupted() {
        val rows = listOf(ChatRowModel.AssistantStream("half an answer", cursorOn = true))
        val out = session().settleOpenReplies(rows)
        val row = out.single() as ChatRowModel.AssistantStream
        assertFalse("the cursor is off", row.cursorOn)
        assertTrue("a stopped reply is marked as interrupted", row.interrupted)
        assertEquals("the text is evidence and is never touched", "half an answer", row.text)
    }

    @Test
    fun aSettledReplyIsLeftExactlyAsItWas() {
        val rows = listOf(ChatRowModel.AssistantStream("done", cursorOn = false, interrupted = false))
        val out = session().settleOpenReplies(rows)
        val row = out.single() as ChatRowModel.AssistantStream
        assertFalse(row.cursorOn)
        assertFalse("a finished reply must not be relabelled as cut off", row.interrupted)
    }

    @Test
    fun everythingElseIsUntouched() {
        val rows = listOf(
            ChatRowModel.User("hi"),
            ChatRowModel.AssistantStream("answer", cursorOn = false),
            ChatRowModel.InfoNote("a note"),
        )
        assertEquals(rows, session().settleOpenReplies(rows))
    }

    @Test
    fun everyOpenReplyClosesNotJustTheLastOne() {
        val rows = listOf(
            ChatRowModel.AssistantStream("first", cursorOn = true),
            ChatRowModel.User("again"),
            ChatRowModel.AssistantStream("second", cursorOn = true),
        )
        val out = session().settleOpenReplies(rows)
        assertTrue("no row is left blinking", out.filterIsInstance<ChatRowModel.AssistantStream>().none { it.cursorOn })
    }
}
