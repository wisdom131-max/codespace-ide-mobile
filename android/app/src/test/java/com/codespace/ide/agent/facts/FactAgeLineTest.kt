package com.codespace.ide.agent.facts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C9 (2026-12-19, Wave 4): a remembered fact says when it was learned.
 *
 * What is pinned here: the date appears, its age is in plain words, an old fact warns about
 * itself, and a fact with no recorded time claims nothing at all - the oldest memories must not
 * look like the newest.
 */
class FactAgeLineTest {

    private val now = 1_766_000_000_000L // a fixed clock, so the wording cannot drift with today
    private val day = 86_400_000L

    private fun fact(updatedAt: Long, createdAt: Long = 0L) = Fact(
        id = "f1",
        content = "The owner's app is called VN Code.",
        scope = FactScope.USER,
        updatedAt = updatedAt,
        createdAt = createdAt,
    )

    @Test
    fun aFactSavedTodaySaysToday() {
        val line = fact(now - 3_600_000L).ageLine(now)
        assertTrue(line!!.startsWith("as of "))
        assertTrue(line.endsWith("(today)"))
    }

    @Test
    fun aFactSavedYesterdaySaysYesterday() {
        assertTrue(fact(now - day - 3_600_000L).ageLine(now)!!.endsWith("(yesterday)"))
    }

    @Test
    fun aFactOlderThanAMonthSaysHowManyMonths() {
        val line = fact(now - 95L * day).ageLine(now)!!
        assertTrue("got: " + line, line.contains("(3 months ago)"))
    }

    @Test
    fun anOldFactWarnsThatItMayBeOutOfDate() {
        val line = fact(now - 200L * day).ageLine(now)!!
        assertTrue("a fact past the stale threshold must warn", line.endsWith("may be out of date"))
    }

    @Test
    fun aRecentFactDoesNotWarn() {
        assertFalse(fact(now - 5L * day).ageLine(now)!!.contains("may be out of date"))
    }

    @Test
    fun aFactWithNoRecordedTimeClaimsNoDate() {
        assertNull(fact(updatedAt = 0L, createdAt = 0L).ageLine(now))
    }

    @Test
    fun createdAtIsUsedWhenUpdatedAtIsMissing() {
        val line = fact(updatedAt = 0L, createdAt = now - 2L * day).ageLine(now)!!
        assertTrue(line.contains("days ago") || line.contains("yesterday"))
    }

    @Test
    fun aFutureTimestampIsNotRenderedAsAnAge() {
        assertNull(fact(now + 5L * day).ageLine(now))
    }

    @Test
    fun thePromptLineCarriesTheDateBesideWhatBacksTheFact() {
        val line = fact(now - 2L * day).provenanceLine(now)
        assertTrue("it must still say who said it", line.contains("you said"))
        assertTrue("and when", line.contains("as of "))
    }

    @Test
    fun withNoClockTheLineIsExactlyWhatItWasBefore() {
        // Every existing caller that passes no clock keeps the old wording, so no prompt changes
        // silently for code that has not been taught about age.
        assertFalse(fact(now - 200L * day).provenanceLine().contains("as of"))
    }
}
