package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24. Codex carries a user goal into every turn as internal context with a hard 700-byte
 * evidence limit (codex-rs/core/src/context/user_goal.rs). These are the rules of that block.
 */
class GoalContextTest {

    private fun dir(): java.io.File = java.nio.file.Files.createTempDirectory("goal").toFile()

    @Test
    fun theGoalIsStateThatSurvivesTurns() {
        val d = dir()
        assertTrue(GoalContext.set(d, "c1", "ship batch four green", "active"))
        val read = GoalContext.read(d, "c1")
        assertEquals("ship batch four green", read?.first)
        assertEquals("active", read?.second)
    }

    @Test
    fun aBlankObjectiveNeverClearsTheGoal() {
        val d = dir()
        GoalContext.set(d, "c1", "keep me", "active")
        assertFalse(GoalContext.set(d, "c1", "   ", "active"))
        assertEquals("keep me", GoalContext.read(d, "c1")?.first)
    }

    @Test
    fun clearingRemovesIt() {
        val d = dir()
        GoalContext.set(d, "c1", "temporary", "active")
        assertTrue(GoalContext.clear(d, "c1"))
        assertNull(GoalContext.read(d, "c1"))
    }

    @Test
    fun theObjectiveIsCarriedAsDataNotProse() {
        val out = GoalContext.render("fix the \"parser\" bug", "active")
        assertTrue(out.startsWith(GoalContext.OPEN_TAG))
        assertTrue(out.trimEnd().endsWith(GoalContext.CLOSE_TAG))
        assertTrue("quotes are escaped", out.contains("\\\"parser\\\""))
        assertTrue(out.contains("User set goal status: \"active\"."))
    }

    @Test
    fun anOversizedObjectiveIsOmittedRatherThanTruncated() {
        val huge = "x".repeat(GoalContext.MAX_OBJECTIVE_BYTES + 200)
        val out = GoalContext.render(huge, "active")
        assertTrue(out.contains("[objective omitted; exceeds the evidence limit]"))
        assertFalse("the objective must not be half-quoted", out.contains("xxxx"))
    }

    @Test
    fun aGoalInsideTheLimitIsKeptWhole() {
        val fits = "y".repeat(GoalContext.MAX_OBJECTIVE_BYTES - 40)
        val out = GoalContext.render(fits, "active")
        assertTrue(out.contains(fits))
    }

    @Test
    fun noGoalMeansNoBlockAtAll() {
        assertEquals("", GoalContext.block(null, "c1"))
        val d = dir()
        assertNull(GoalContext.read(d, "never-set"))
    }

    @Test
    fun aGoalIsScopedToItsConversation() {
        val d = dir()
        GoalContext.set(d, "c1", "one", "active")
        assertNull(GoalContext.read(d, "c2"))
        GoalContext.set(d, "c2", "two", "active")
        assertEquals("one", GoalContext.read(d, "c1")?.first)
        assertEquals("two", GoalContext.read(d, "c2")?.first)
    }
}
