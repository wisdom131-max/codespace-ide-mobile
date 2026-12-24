package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24. Codex's persistent mode requires a follow-up to carry its scope, outcome, evidence,
 * stopping condition and next check, and to survive a restart. These are the rules of that state.
 */
class FollowUpStoreTest {

    private fun dir(): java.io.File = java.nio.file.Files.createTempDirectory("fu").toFile()

    private fun sample(target: String = "watch the build") = FollowUpStore.FollowUp(
        target = target,
        outcome = "CI reports green",
        evidence = "the run's conclusion",
        stopping = "the run finishes or the user cancels",
        nextCheckAtMs = 1_700_000_000_000,
        lastKnownState = "queued",
        active = true,
    )

    @Test
    fun aFollowUpSurvivesTheTurnThatWroteIt() {
        val d = dir()
        assertTrue(FollowUpStore.write(d, "c1", sample()))
        val read = FollowUpStore.read(d, "c1")
        assertEquals("watch the build", read?.target)
        assertEquals("CI reports green", read?.outcome)
        assertEquals("the run finishes or the user cancels", read?.stopping)
        assertEquals(1_700_000_000_000, read?.nextCheckAtMs)
        assertTrue(read?.active == true)
    }

    @Test
    fun aTargetIsRequired() {
        val d = dir()
        assertFalse(FollowUpStore.write(d, "c1", sample(target = "   ")))
        assertNull(FollowUpStore.read(d, "c1"))
    }

    @Test
    fun clearingRemovesIt() {
        val d = dir()
        FollowUpStore.write(d, "c1", sample())
        assertTrue(FollowUpStore.clear(d, "c1"))
        assertNull(FollowUpStore.read(d, "c1"))
    }

    @Test
    fun anInactiveFollowUpDoesNotRideTheTurn() {
        assertEquals("", FollowUpStore.render(null))
        assertEquals("", FollowUpStore.render(sample().copy(active = false)))
        val rendered = FollowUpStore.render(sample())
        assertTrue(rendered.contains("watch the build"))
        assertTrue(rendered.contains("CI reports green"))
        assertTrue(rendered.contains("is not"))
    }

    @Test
    fun newlinesCannotBreakTheRecord() {
        val d = dir()
        FollowUpStore.write(d, "c1", sample(target = "line one\nline two"))
        assertEquals("line one line two", FollowUpStore.read(d, "c1")?.target)
    }

    @Test
    fun itIsScopedToItsConversation() {
        val d = dir()
        FollowUpStore.write(d, "c1", sample("one"))
        FollowUpStore.write(d, "c2", sample("two"))
        assertEquals("one", FollowUpStore.read(d, "c1")?.target)
        assertEquals("two", FollowUpStore.read(d, "c2")?.target)
    }

    @Test
    fun noFollowUpMeansNoBlock() {
        assertEquals("", FollowUpStore.block(null, "c1"))
        assertNull(FollowUpStore.read(dir(), "never"))
    }
}
