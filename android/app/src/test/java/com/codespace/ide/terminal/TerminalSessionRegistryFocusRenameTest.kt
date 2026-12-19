package com.codespace.ide.terminal

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T1/T2 (2026-12-19, Wave 3): the registry now hands over the live session behind a row, and can
 * select and rename a terminal by id. What is pinned here is the refusal side: an id the app did not
 * start is never acted on, and a pane that cannot do it says so instead of pretending.
 */
class TerminalSessionRegistryFocusRenameTest {

    @After
    fun cleanUp() {
        TerminalSessionRegistry.clear()
    }

    private fun row(id: String, name: String = "Ubuntu", active: Boolean = false) =
        TerminalSessionRegistry.Session(
            id = id,
            name = name,
            running = true,
            cwd = "/root",
            pid = 10,
            lockedRoot = null,
            isActive = active,
            updatedAtMs = 0L,
        )

    @Test
    fun withNoPaneAttachedFocusAndRenameReportNoCapability() {
        TerminalSessionRegistry.publish(listOf(row("1", active = true)))
        assertFalse(TerminalSessionRegistry.focus("1"))
        assertFalse(TerminalSessionRegistry.rename("1", "Build"))
        assertNull(TerminalSessionRegistry.session("1"))
    }

    @Test
    fun anUnknownIdIsNeverActedOnEvenWhenAPaneIsAttached() {
        var focused: String? = null
        var renamed: String? = null
        TerminalSessionRegistry.publish(
            listOf(row("1")),
            focus = { id -> focused = id; true },
            rename = { id, name -> renamed = id + "=" + name; true },
        )

        assertFalse("a terminal the app did not start must not be selected", TerminalSessionRegistry.focus("99"))
        assertFalse(TerminalSessionRegistry.rename("99", "Build"))
        assertNull(focused)
        assertNull(renamed)
    }

    @Test
    fun focusAndRenameReachThePaneForAKnownId() {
        var focused: String? = null
        var renamed: String? = null
        TerminalSessionRegistry.publish(
            listOf(row("1"), row("2")),
            focus = { id -> focused = id; true },
            rename = { id, name -> renamed = id + "=" + name; true },
        )

        assertTrue(TerminalSessionRegistry.focus("2"))
        assertEquals("2", focused)
        assertTrue(TerminalSessionRegistry.rename("1", "Build"))
        assertEquals("1=Build", renamed)
    }

    @Test
    fun anEmptyNameIsRefusedRatherThanBlanked() {
        var called = false
        TerminalSessionRegistry.publish(
            listOf(row("1")),
            rename = { _, _ -> called = true; true },
        )
        assertFalse(TerminalSessionRegistry.rename("1", "   "))
        assertFalse("a blank name must never reach the pane", called)
    }

    @Test
    fun aPaneThatThrowsIsReportedAsNotDone() {
        TerminalSessionRegistry.publish(
            listOf(row("1")),
            focus = { throw IllegalStateException("pane gone") },
            rename = { _, _ -> throw IllegalStateException("pane gone") },
        )
        assertFalse(TerminalSessionRegistry.focus("1"))
        assertFalse(TerminalSessionRegistry.rename("1", "Build"))
    }
}
