package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-29 (owner: "1/5 is a dialog we removed ... it counts up to 5/5 ... I think the code still
 * exists"). Codex never puts the retry counter in the transcript: it emits EventMsg::StreamError and
 * draws it in the bottom pane status line. These tests pin that our notice can no longer become a row,
 * and that a row written by an older build is removed instead of aging in the transcript.
 */
class ReconnectNoticeTest {

    private fun notice(text: String) = ChatRowModel.InfoNote(text, ChatRowModel.NoticeKind.ENGINE_NOTICE)

    @Test
    fun itCanNoLongerAddARow() {
        val rows = listOf(ChatRowModel.User("hi"))
        val after = ReconnectNotice.apply(rows, "Reconnecting... 1/5")
        assertEquals("nothing may be added to the transcript", 1, after.size)
        assertTrue(after.none { it is ChatRowModel.InfoNote })
    }

    @Test
    fun aRowFromAnOlderBuildIsRemoved() {
        val rows = listOf(
            ChatRowModel.User("hi"),
            notice("Reconnecting... 2/5"),
            ChatRowModel.AssistantStream("Hello!", false),
        )
        val after = ReconnectNotice.apply(rows, null)
        assertEquals(2, after.size)
        assertFalse(after.any { it is ChatRowModel.InfoNote })
    }

    @Test
    fun aRealNoteIsNeverTouched() {
        val real = ChatRowModel.InfoNote("Saved the file", ChatRowModel.NoticeKind.WORK_STEP)
        val after = ReconnectNotice.apply(listOf(real), "Reconnecting... 3/5")
        assertEquals(listOf(real), after)
    }
}
