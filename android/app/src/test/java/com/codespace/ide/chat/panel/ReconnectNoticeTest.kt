package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-27 (owner): one reconnecting box that updates its numbers and clears when the net is back. */
class ReconnectNoticeTest {

    private fun notes(rows: List<ChatRowModel>): List<String> =
        rows.filterIsInstance<ChatRowModel.InfoNote>().map { it.text }

    @Test
    fun attemptsReplaceOneBoxInsteadOfAddingFive() {
        var rows = listOf<ChatRowModel>(ChatRowModel.InfoNote("hello", ChatRowModel.NoticeKind.WORK_STEP))
        for (n in 1..5) rows = ReconnectNotice.apply(rows, "Reconnecting... $n/5")
        val seen = notes(rows).filter { it.startsWith(ReconnectNotice.PREFIX) }
        assertEquals("exactly one box survives", 1, seen.size)
        assertEquals("and it shows the newest attempt", "Reconnecting... 5/5", seen.first())
        assertEquals("the rest of the transcript is untouched", "hello", notes(rows).first())
    }

    @Test
    fun aRecoveredConnectionClearsIt() {
        var rows = listOf<ChatRowModel>(ChatRowModel.InfoNote("Reconnecting... 2/5", ChatRowModel.NoticeKind.ENGINE_NOTICE))
        rows = ReconnectNotice.apply(rows, null)
        assertTrue("the notice is gone, not left as history", rows.isEmpty())
    }

    @Test
    fun clearingWhenThereIsNothingToClearIsHarmless() {
        val rows = listOf<ChatRowModel>(ChatRowModel.InfoNote("answer", ChatRowModel.NoticeKind.WORK_STEP))
        assertEquals(rows, ReconnectNotice.apply(rows, null))
    }
}
