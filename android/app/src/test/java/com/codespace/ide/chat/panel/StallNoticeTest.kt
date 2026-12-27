package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StallNoticeTest {

    private fun note(t: String) = ChatRowModel.InfoNote(t, ChatRowModel.NoticeKind.ENGINE_NOTICE)

    @Test
    fun oneSoftRowThatUpdatesInPlace() {
        var rows: List<ChatRowModel> = listOf(note("answer"))
        rows = StallNotice.apply(rows, StallNotice.softText(30_000))
        rows = StallNotice.apply(rows, StallNotice.softText(45_000))
        assertEquals("one row, not one per tick", 2, rows.size)
        val text = (rows.last() as ChatRowModel.InfoNote).text
        assertTrue("it counts up", text.contains("0:45"))
    }

    @Test
    fun theNoticeGoesWhenTextArrives() {
        var rows: List<ChatRowModel> = listOf(note("answer"))
        rows = StallNotice.apply(rows, StallNotice.softText(30_000))
        rows = StallNotice.apply(rows, null)
        assertEquals("removed, not left behind", 1, rows.size)
        assertEquals("answer", (rows[0] as ChatRowModel.InfoNote).text)
    }

    @Test
    fun clearingWithNothingToClearChangesNothing() {
        val rows = listOf(note("answer"))
        assertEquals(rows, StallNotice.apply(rows, null))
    }

    @Test
    fun theSoftStageIsWellBeforeTheHardEdge() {
        assertTrue(
            "a reader must be told before the request is given up",
            StallNotice.SOFT_SILENCE_MS < StreamProgressWatchdog.DEFAULT_TIMEOUT_MS,
        )
    }

    @Test
    fun durationsReadAsMinutesAndSeconds() {
        assertEquals("0:05", StallNotice.duration(5_000))
        assertEquals("0:35", StallNotice.duration(35_000))
        assertEquals("2:00", StallNotice.duration(120_000))
        assertEquals("0:00", StallNotice.duration(-1))
    }

    @Test
    fun theHardTextSaysWhatHappenedAndWhatToDo() {
        val t = StallNotice.hardText(120_000)
        assertTrue(t.contains("2:00"))
        assertTrue("says nothing was changed", t.contains("Nothing was changed"))
        assertTrue("says how to retry", t.contains("Send again"))
    }
}
