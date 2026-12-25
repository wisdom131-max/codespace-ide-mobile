package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-25 (owner: "if mine can't support it ... find a way to make it work"). */
class ContextWindowTest {

    @Test
    fun anOverrideBeatsEverything() {
        val r = ContextWindow.resolve(bundled = 128_000, override = 200_000)
        assertEquals(200_000, r.tokens)
        assertEquals(ContextWindow.Source.OVERRIDE, r.source)
    }

    @Test
    fun theBundledRowIsUsedWhenThereIsNoOverride() {
        val r = ContextWindow.resolve(bundled = 131_072, override = null)
        assertEquals(131_072, r.tokens)
        assertEquals(ContextWindow.Source.BUNDLED, r.source)
    }

    @Test
    fun aCustomProviderAlwaysGetsANumber() {
        val r = ContextWindow.resolve(bundled = null, override = null)
        assertEquals(ContextWindow.DEFAULT_TOKENS, r.tokens)
        assertEquals(ContextWindow.Source.DEFAULT, r.source)
        assertTrue("32k must beat the 12k history setting", r.tokens > 12_000)
    }

    @Test
    fun aZeroOrNegativeNumberIsTreatedAsAbsent() {
        assertEquals(ContextWindow.Source.DEFAULT, ContextWindow.resolve(null, 0).source)
        assertEquals(ContextWindow.Source.DEFAULT, ContextWindow.resolve(0, -5).source)
        assertEquals(131_072, ContextWindow.resolve(131_072, 0).tokens)
    }

    @Test
    fun theDefaultLineSaysWhereTheNumberCameFrom() {
        val line = ContextWindow.describe(ContextWindow.resolve(null, null))
        assertTrue(line.contains("32k"))
        assertTrue(line.contains("default"))
    }
}
