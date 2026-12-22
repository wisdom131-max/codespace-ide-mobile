package com.codespace.ide.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-22: repeats fold into one row, a snag never does. */
class TreeRowsTest {

    private fun step(id: String, label: String, ok: Boolean = true) =
        TreeStep(id = id, turnId = "t1", label = label, detail = "", ok = ok, command = "", output = "")

    @Test
    fun consecutiveSameLabelSuccessesCollapseWithACount() {
        val groups = TreeRows.collapse(
            listOf(step("1", "Reading a file"), step("2", "Reading a file"), step("3", "Reading a file")),
        )
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].steps.size)
        assertTrue(groups[0].collapsed)
        assertFalse(groups[0].hasSnag)
    }

    @Test
    fun differentActionsDoNotMerge() {
        val groups = TreeRows.collapse(
            listOf(step("1", "Reading a file"), step("2", "Searching the project")),
        )
        assertEquals(2, groups.size)
        assertFalse(groups[0].collapsed)
    }

    @Test
    fun aSnagAlwaysStandsAlone() {
        val groups = TreeRows.collapse(
            listOf(
                step("1", "Running a command"),
                step("2", "Running a command", ok = false),
                step("3", "Running a command"),
            ),
        )
        assertEquals(3, groups.size)
        assertTrue(groups[1].hasSnag)
        assertFalse("a failure is never folded", groups[1].collapsed)
    }

    @Test
    fun aRunIsBrokenByTheFailureNotSwallowedByIt() {
        val groups = TreeRows.collapse(
            listOf(step("1", "Reading a file"), step("2", "Reading a file", ok = false)),
        )
        assertEquals(2, groups.size)
        assertEquals(1, groups[0].steps.size)
        assertTrue(groups[1].hasSnag)
    }
}
