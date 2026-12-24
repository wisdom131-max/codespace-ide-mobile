package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** F1 (2026-12-20): the history window is a setting the user can change, in a fixed order. */
class HistoryModeCycleTest {

    @Test
    fun theCycleGoesSmallestToLargestAndBack() {
        assertEquals("BALANCED", HistoryMode.cycle("COMPACT"))
        assertEquals("FULL", HistoryMode.cycle("BALANCED"))
        assertEquals("COMPACT", HistoryMode.cycle("FULL"))
    }

    @Test
    fun anUnknownOrMissingModeCyclesFromTheDefault() {
        assertEquals("FULL", HistoryMode.cycle(null))
        assertEquals("FULL", HistoryMode.cycle("nonsense"))
    }

    @Test
    fun theCycleIsCaseInsensitive() {
        assertEquals("FULL", HistoryMode.cycle("balanced"))
    }

    @Test
    fun everyModeIsReachableAndTheCycleIsClosed() {
        var mode: String? = "COMPACT"
        val seen = LinkedHashSet<String>()
        repeat(3) {
            mode = HistoryMode.cycle(mode)
            seen.add(mode!!)
        }
        assertEquals(setOf("BALANCED", "FULL", "COMPACT"), seen)
        assertEquals("COMPACT", mode)
    }

    @Test
    fun theDescriptionNamesTheWindowRatherThanTheEnum() {
        assertTrue(HistoryMode.describe("COMPACT").startsWith("Compact"))
        assertTrue(HistoryMode.describe("COMPACT").contains("12 messages"))
        assertTrue(HistoryMode.describe("FULL").contains("80 messages"))
        assertTrue(HistoryMode.describe("BALANCED").contains("40 messages"))
    }
}
