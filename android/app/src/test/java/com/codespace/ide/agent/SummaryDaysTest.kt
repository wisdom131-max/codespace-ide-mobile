package com.codespace.ide.agent

import com.codespace.ide.agent.facts.SummaryDays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-15 (owner): today, yesterday and the daily history, with the day as the filter. */
class SummaryDaysTest {

    private val day = 86_400_000L

    @Test fun todayAndYesterdayAreNamedNotDated() {
        val now = System.currentTimeMillis()
        assertEquals("Today", SummaryDays.label(now, now))
        assertEquals("Yesterday", SummaryDays.label(now - day, now))
    }

    @Test fun olderDaysCarryTheirDate() {
        val now = System.currentTimeMillis()
        val older = SummaryDays.label(now - 5 * day, now)
        assertTrue("a date, not a relative word: " + older, older != "Today" && older != "Yesterday")
        assertTrue(older.contains(" "))
    }

    @Test fun groupsComeNewestFirst() {
        val now = System.currentTimeMillis()
        val groups = SummaryDays.group(
            listOf(
                now - 3 * day to "three days ago",
                now to "today work",
                now - day to "yesterday work",
            ),
            now,
        )
        assertEquals("Today", groups[0].first)
        assertEquals("Yesterday", groups[1].first)
        assertEquals(listOf("today work"), groups[0].second)
        assertEquals(listOf("yesterday work"), groups[1].second)
    }

    @Test fun theSessionIsReadBackFromTheTopic() {
        assertEquals("abc123", SummaryDays.sessionOf("session:abc123"))
        assertEquals("abc123", SummaryDays.sessionOf("  session:abc123  "))
        assertTrue("a plain topic is not a session", SummaryDays.sessionOf("project:vn-code") == null)
        assertTrue("an empty session is not a session", SummaryDays.sessionOf("session:") == null)
    }

    @Test fun aShortSessionLabelStillTellsThemApart() {
        assertEquals("abc", SummaryDays.shortSession("abc"))
        assertEquals(7, SummaryDays.shortSession("0123456789abcdef").length)
        assertTrue(SummaryDays.shortSession("0123456789abcdef").endsWith("abcdef"))
        assertTrue(
            "two ids differing only at the end still differ",
            SummaryDays.shortSession("aaaaaaaaaaaaaa1") != SummaryDays.shortSession("aaaaaaaaaaaaaa2"),
        )
    }

    @Test fun blankSummariesAreDropped() {
        val now = System.currentTimeMillis()
        assertTrue(SummaryDays.group(listOf(now to "   ", now to ""), now).isEmpty())
    }
}
