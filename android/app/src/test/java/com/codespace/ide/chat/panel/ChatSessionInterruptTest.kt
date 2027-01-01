package com.codespace.ide.chat.panel

import com.codespace.ide.chat.StoredMessage
import com.codespace.ide.chat.TranscriptLoad
import com.codespace.ide.chat.TranscriptSink
import com.codespace.ide.chat.ui.ChatRowModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M1 — leaving a session that is still streaming, and deleting one.
 *
 * 2027-01-01 (owner: "the stuck still happens", and his read_diagnostics log showed eight turns each
 * aborted after exactly one tool call). A session switch used to CANCEL the running turn, so every
 * visit to another conversation killed the work he was checking on. Codex's thread switch resets the
 * VIEW and sends no interrupt (tui/src/app/session_lifecycle.rs:1064-1068), so a switch here now
 * saves and leaves the turn running.
 *
 * The invariant that still matters: a reply that is not finished must never be stored as finished.
 * While the turn runs, `st.streaming` is true and the persistence mapping marks the last assistant row
 * incomplete (ChatSession.kt:769), so the partial is honest on disk without any interruption marker.
 *
 * An Unconfined scope makes the session's restore and its row collector run synchronously, so these
 * are real assertions rather than "wait a moment and hope".
 */
class ChatSessionInterruptTest {

    private class RecordingSink : TranscriptSink {
        val saves = ArrayList<List<StoredMessage>>()
        var loads = 0

        override suspend fun load(projectId: String, conversationId: String): TranscriptLoad {
            loads++
            return TranscriptLoad()
        }

        override fun save(
            projectId: String,
            conversationId: String,
            messages: List<StoredMessage>,
            onError: (String) -> Unit,
        ) {
            saves.add(messages)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var sink: RecordingSink

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun session(conversationId: String = "s_test"): ChatSession {
        sink = RecordingSink()
        return ChatSession(
            projectId = "p",
            keyFor = { null },
            scope = scope,
            conversationId = conversationId,
            transcripts = sink,
        )
    }

    private fun midStream(session: ChatSession) {
        session.ui.value = session.ui.value.copy(
            rows = listOf(
                ChatRowModel.User("write the parser"),
                ChatRowModel.AssistantStream("partial ans", cursorOn = false),
            ),
            streaming = true,
            lastUserText = "write the parser",
        )
    }

    /** The assistant message in the most recent save, or null. */
    private fun lastAssistant(): StoredMessage? =
        sink.saves.lastOrNull()?.lastOrNull { it.role == "assistant" }

    @Test
    fun `a session switch saves what the turn has and leaves it running`() {
        val s = session()
        midStream(s)

        val saved = s.persistForSwitch()

        assertTrue("a running turn must be saved before the view changes", saved)
        assertTrue(
            "the turn must still be running: a switch changes the view, never the work",
            s.ui.value.streaming,
        )
        assertEquals("partial ans", lastAssistant()?.text)
    }

    @Test
    fun `a partial reply is stored incomplete while the turn keeps running`() {
        val s = session()
        midStream(s)
        s.persistForSwitch()

        assertEquals(
            "an unfinished reply must never be written as finished",
            false,
            lastAssistant()?.complete,
        )
    }

    @Test
    fun `switching an idle session writes nothing`() {
        val s = session()
        s.ui.value = s.ui.value.copy(rows = listOf(ChatRowModel.User("idle")))
        val before = sink.saves.size

        assertFalse(s.persistForSwitch())
        assertEquals("nothing to save, nothing to write", before, sink.saves.size)
    }

    @Test
    fun `a deleted session cannot be recreated by a late save`() {
        val s = session()
        s.ui.value = s.ui.value.copy(rows = listOf(ChatRowModel.User("first")))
        val before = sink.saves.size
        assertTrue("precondition: the session saves while alive", before > 0)

        s.dispose()

        // The exact scenario: something still holds the object and changes its rows after the
        // delete. Without the guard this write recreates the transcript file.
        s.ui.value = s.ui.value.copy(rows = listOf(ChatRowModel.User("first"), ChatRowModel.User("late")))
        assertEquals("a disposed session must never write again", before, sink.saves.size)
    }

    @Test
    fun `a session carries the conversation id it was built with`() {
        assertEquals("s_alpha", session("s_alpha").conversationId)
    }
}
