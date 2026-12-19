package com.codespace.ide.terminal

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C1 (2026-12-19). Owner: "I need to know if my Copilot can create a terminal that can be visible".
 *
 * The registry is the only bridge between the copilot and the pane. What is pinned here is the
 * contract the tool relies on: no pane means no invention, a pane means the pane's own id.
 */
class TerminalSessionRegistryCreateTest {

    @After
    fun cleanUp() {
        TerminalSessionRegistry.clear()
    }

    @Test
    fun withNoPaneAttachedCreationReportsNoCapability() {
        TerminalSessionRegistry.clear()
        assertFalse(TerminalSessionRegistry.canCreate())
        assertNull(TerminalSessionRegistry.create("copilot"))
    }

    @Test
    fun anAttachedPaneOpensTheTabAndReturnsItsOwnId() {
        TerminalSessionRegistry.publish(emptyList(), create = { "tab-7" })
        assertTrue(TerminalSessionRegistry.canCreate())
        assertEquals("tab-7", TerminalSessionRegistry.create("copilot"))
    }

    @Test
    fun aPaneThatCannotOpenOneNowReturnsNullRatherThanAFakeId() {
        // This is the "Ubuntu is not installed yet" case: the pane declines.
        TerminalSessionRegistry.publish(emptyList(), create = { null })
        assertNull(TerminalSessionRegistry.create("copilot"))
    }

    @Test
    fun aPaneThatThrowsIsTreatedAsDeclining() {
        TerminalSessionRegistry.publish(emptyList(), create = { error("pane gone") })
        assertNull(TerminalSessionRegistry.create("copilot"))
    }

    @Test
    fun clearingThePaneRemovesTheCapability() {
        TerminalSessionRegistry.publish(emptyList(), create = { "tab-1" })
        TerminalSessionRegistry.clear()
        assertFalse(TerminalSessionRegistry.canCreate())
    }
}
