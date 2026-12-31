package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 2026-12-31: the day divider, pinned. Derived from message times, never stored.
 */
class ChatDayDividerTest {

    private val zone = ZoneId.of("Africa/Lagos")
    private fun at(day: Int, hour: Int) =
        ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun theLabelReadsAsADate() {
        assertEquals("Dec 31, 2026", ChatDayDivider.label(at(31, 9), zone))
        assertEquals("an unknown time has no date", "", ChatDayDivider.label(0L, zone))
    }

    @Test
    fun aNewDayOpensOnceAndAnUnknownTimeNeverDoes() {
        assertTrue("the first dated row opens a day", ChatDayDivider.opensDay(0L, at(31, 9), zone))
        assertFalse("same day", ChatDayDivider.opensDay(at(31, 9), at(31, 23), zone))
        assertTrue("next day", ChatDayDivider.opensDay(at(31, 23), at(1, 1).let { at(31, 23) + 86_400_000L }, zone))
        assertFalse("no time, no day", ChatDayDivider.opensDay(at(31, 9), 0L, zone))
    }

    @Test
    fun aConversationAcrossMidnightGetsOneDivider() {
        val rows = listOf(
            ChatRowModel.User("hi", atMs = at(30, 22)),
            ChatRowModel.AssistantStream("hello", false, atMs = at(30, 22)),
            ChatRowModel.User("hey", atMs = at(31, 9)),
            ChatRowModel.AssistantStream("hey!", false, atMs = at(31, 9)),
        )
        val out = ChatDayDivider.withDividers(rows, zone)
        val dividers = out.filterIsInstance<ChatRowModel.DayDivider>()
        assertEquals("one divider per day", 2, dividers.size)
        assertEquals(listOf("Dec 30, 2026", "Dec 31, 2026"), dividers.map { it.label })
        assertEquals("nothing else is added or removed", 4, out.count { it !is ChatRowModel.DayDivider })
    }

    @Test
    fun rowsWithNoTimeAddNoDivider() {
        val rows = listOf(ChatRowModel.User("hi"), ChatRowModel.AssistantStream("hello", false))
        assertEquals(rows, ChatDayDivider.withDividers(rows, zone))
    }
}
