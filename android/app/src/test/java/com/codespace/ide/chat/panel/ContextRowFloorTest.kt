package com.codespace.ide.chat.panel

import com.codespace.ide.engine.ContextMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER AUDIT (2026-12-04): VS Code hides a prompt part under 0.05% of the window so the breakdown
 * does not fill with rows reading 0.0%. This is the one genuine difference the audit found; the other
 * four it claimed (reserve band, legend, quality warning, one-decimal share) already existed.
 */
class ContextRowFloorTest {

    private fun section(label: String, tokens: Int) = ContextMeter.Section(label, tokens, tokens * 100 / 4000)

    @Test
    fun aPartBelowTheFloorIsNotListed() {
        val rows = visibleSections(listOf(section("tiny", 1)), window = 100_000)
        assertTrue("1 token in a 100K window is 0.001%", rows.isEmpty())
    }

    @Test
    fun aPartAtTheFloorIsListed() {
        // 0.05% of 100,000 is 50 tokens.
        assertEquals(1, visibleSections(listOf(section("edge", 50)), window = 100_000).size)
        assertTrue(visibleSections(listOf(section("under", 49)), window = 100_000).isEmpty())
    }

    @Test
    fun aPartWithNoTokensIsNeverListed() {
        assertTrue(visibleSections(listOf(section("empty", 0)), window = 100_000).isEmpty())
    }

    @Test
    fun anUnknownWindowDoesNotHideEverything() {
        val rows = visibleSections(listOf(section("history", 10)), window = 0)
        assertEquals(1, rows.size)
    }

    @Test
    fun bigPartsAreUntouched() {
        val rows = visibleSections(
            listOf(section("history", 40_000), section("tools", 20_000)),
            window = 100_000,
        )
        assertEquals(listOf("history", "tools"), rows.map { it.label })
    }
}
