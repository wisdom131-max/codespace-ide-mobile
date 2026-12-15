package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 2026-12-15 (owner): memctrl's third axis. A fact can stop being recalled and come back, which
 * deleting cannot do. File-based, so this runs on the local engine with no Android Context.
 */
class MemorySuspensionsTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun aMissingFileSuspendsNothing() {
        assertEquals(emptySet<String>(), MemorySuspensions.ids(tmp.root))
    }

    @Test
    fun suspendHidesAndResumeRestores() {
        val d = tmp.newFolder("mem")
        assertTrue(MemorySuspensions.suspend(d, "f1"))
        assertTrue(MemorySuspensions.isSuspended(d, "f1"))
        assertEquals(setOf("f1"), MemorySuspensions.ids(d))
        assertTrue(MemorySuspensions.resume(d, "f1"))
        assertFalse(MemorySuspensions.isSuspended(d, "f1"))
    }

    @Test
    fun suspendingTwiceKeepsOneEntry() {
        val d = tmp.newFolder("mem2")
        MemorySuspensions.suspend(d, "f1")
        MemorySuspensions.suspend(d, "f1")
        assertEquals(setOf("f1"), MemorySuspensions.ids(d))
    }

    @Test
    fun twoSuspensionsSurviveARestart() {
        val d = tmp.newFolder("mem3")
        MemorySuspensions.suspend(d, "b")
        MemorySuspensions.suspend(d, "a")
        // A fresh read is what a restart does: nothing cached in memory.
        assertEquals(setOf("a", "b"), MemorySuspensions.ids(d))
    }

    @Test
    fun aCorruptFileSuspendsNothingRatherThanCrashing() {
        val d = tmp.newFolder("mem4")
        File(d, MemorySuspensions.FILE_NAME).writeText("{not json")
        assertEquals(emptySet<String>(), MemorySuspensions.ids(d))
    }
}
