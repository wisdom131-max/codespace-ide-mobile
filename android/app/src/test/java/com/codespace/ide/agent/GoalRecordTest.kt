package com.codespace.ide.agent

import com.codespace.ide.agent.goal.ThreadGoal
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-25: the goal record on disk is Codex's object, and yesterday's one-line goal still reads. */
class GoalRecordTest {

    private fun dir(): File = File(System.getProperty("java.io.tmpdir"), "goal-" + System.nanoTime())

    @Test
    fun theWholeObjectSurvivesARoundTrip() {
        val d = dir()
        val goal = ThreadGoal(
            objective = "ship it",
            status = ThreadGoal.ACTIVE,
            tokenBudget = 40_000,
            tokensUsed = 1_500,
            timeUsedSeconds = 90,
            noProgressTurns = 1,
            createdAt = 111L,
        )
        assertTrue(GoalContext.save(d, "conv-1", goal))
        val back = GoalContext.load(d, "conv-1")!!
        assertEquals("ship it", back.objective)
        assertEquals(ThreadGoal.ACTIVE, back.status)
        assertEquals(40_000, back.tokenBudget)
        assertEquals(1_500L, back.tokensUsed)
        assertEquals(90L, back.timeUsedSeconds)
        assertEquals(1, back.noProgressTurns)
        assertEquals(111L, back.createdAt)
        assertTrue(back.updatedAt > 0L)
    }

    @Test
    fun yesterdaysOneLineGoalStillReads() {
        val d = dir()
        val f = File(d, "goals").apply { mkdirs() }
        File(f, "conv-old.txt").writeText("status=active\nfinish the audit\nand close the board")
        val back = GoalContext.load(d, "conv-old")!!
        assertEquals("finish the audit\nand close the board", back.objective)
        assertEquals(ThreadGoal.ACTIVE, back.status)
        assertNull(back.tokenBudget)
    }

    @Test
    fun usageAndTheNoProgressRunAreRecordedOnDisk() {
        val d = dir()
        GoalContext.save(d, "c", ThreadGoal(objective = "x", tokenBudget = 100, createdAt = 1L))
        val used = GoalContext.addUsage(d, "c", 80, 5)!!
        assertEquals(80L, used.tokensUsed)
        assertEquals(5L, used.timeUsedSeconds)
        assertEquals(ThreadGoal.ACTIVE, used.status)
        val capped = GoalContext.addUsage(d, "c", 40, 1)!!
        assertEquals(ThreadGoal.BUDGET_LIMITED, capped.status)
        GoalContext.save(d, "p", ThreadGoal(objective = "y", createdAt = 1L))
        GoalContext.afterTurn(d, "p", false)
        GoalContext.afterTurn(d, "p", false)
        val blocked = GoalContext.afterTurn(d, "p", false)!!
        assertEquals(ThreadGoal.BLOCKED, blocked.status)
    }

    @Test
    fun theBlockCarriesTheStatusAndTheBudgetWhenThereIsOne() {
        val d = dir()
        GoalContext.save(d, "c", ThreadGoal(objective = "x", tokenBudget = 10, tokensUsed = 4, createdAt = 1L))
        val text = GoalContext.render(GoalContext.load(d, "c")!!)
        assertTrue(text.contains("User set goal status: \"active\""))
        assertTrue(text.contains("Token budget: 10. Tokens used: 4. Tokens remaining: 6."))
    }
}
