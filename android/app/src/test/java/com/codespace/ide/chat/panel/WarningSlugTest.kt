package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-29: Codex's second dedupe half, pinned. tui/src/chatwidget/warnings.rs:44-55 suppresses a
 * fallback-metadata warning once per MODEL, so the same model repeated is silent and a different
 * model still speaks.
 */
class WarningSlugTest {

    private val seen = linkedSetOf<String>()
    private val slugs = linkedSetOf<String>()

    @Test
    fun theWordingIsCodexS() {
        assertEquals(
            "Model metadata for `x-1` not found. Defaulting to fallback metadata; " +
                "this can degrade performance and cause issues.",
            WarningLines.fallbackModelMetadata("x-1"),
        )
    }

    @Test
    fun onlyThatWarningCarriesASlug() {
        assertEquals("x-1", WarningLines.slugOf(WarningLines.fallbackModelMetadata("x-1")))
        assertNull(WarningLines.slugOf("History was trimmed to fit the window"))
    }

    @Test
    fun theSameModelIsSaidOnce() {
        val msg = WarningLines.fallbackModelMetadata("x-1")
        assertTrue(WarningLines.shouldDisplay(msg, seen, slugs))
        seen.add(msg)
        assertFalse(WarningLines.shouldDisplay(msg, seen, slugs))
    }

    @Test
    fun aDifferentModelIsNotSwallowedByTheSameSlug() {
        assertTrue(WarningLines.shouldDisplay(WarningLines.fallbackModelMetadata("a"), seen, slugs))
        assertTrue(WarningLines.shouldDisplay(WarningLines.fallbackModelMetadata("b"), seen, slugs))
        assertEquals(setOf("a", "b"), slugs)
    }

    @Test
    fun anOrdinaryWarningStillUsesTheMessageSet() {
        assertTrue(WarningLines.shouldDisplay("Something to know", seen, slugs))
        seen.add("Something to know")
        assertFalse(WarningLines.shouldDisplay("Something to know", seen, slugs))
        assertTrue(slugs.isEmpty())
    }
}
