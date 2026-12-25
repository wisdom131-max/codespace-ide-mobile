package com.codespace.ide.agent.goal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-25 (owner: "Codex's shape implement it"). Codex continues a goal because the goal OBJECT
 * says Active, not because a prompt asked it not to stop. These pin the rules that decide that.
 */
class ThreadGoalTest {

    private fun goal(status: String = ThreadGoal.ACTIVE, budget: Int? = null, used: Long = 0L) =
        ThreadGoal(objective = "ship the goal machinery", status = status, tokenBudget = budget, tokensUsed = used)

    @Test
    fun onlyAnActiveGoalContinues() {
        assertTrue(ThreadGoal.shouldContinue(goal(), toolsAvailable = true, liveThread = true))
        listOf(ThreadGoal.PAUSED, ThreadGoal.BLOCKED, ThreadGoal.COMPLETE,
            ThreadGoal.BUDGET_LIMITED, ThreadGoal.USAGE_LIMITED).forEach {
            assertFalse("$it must not continue", ThreadGoal.shouldContinue(goal(it), true, true))
        }
        assertFalse(ThreadGoal.shouldContinue(null, true, true))
        assertFalse(ThreadGoal.shouldContinue(goal(), toolsAvailable = false, liveThread = true))
        assertFalse(ThreadGoal.shouldContinue(goal(), toolsAvailable = true, liveThread = false))
        assertFalse(ThreadGoal.shouldContinue(goal(), true, true, deferral = true))
    }

    @Test
    fun statusesUseCodexWireNamesAndReadOlderWords() {
        assertEquals(ThreadGoal.ACTIVE, ThreadGoal.normalise("Active"))
        assertEquals(ThreadGoal.BUDGET_LIMITED, ThreadGoal.normalise("budget-limited"))
        assertEquals(ThreadGoal.COMPLETE, ThreadGoal.normalise("done"))
        assertEquals(ThreadGoal.ACTIVE, ThreadGoal.normalise(""))
        assertEquals(ThreadGoal.ACTIVE, ThreadGoal.normalise("running"))
        assertEquals(ThreadGoal.ACTIVE, ThreadGoal.normalise("something else entirely"))
    }

    @Test
    fun aBlockedClaimWaitsForTheAuditThreshold() {
        var g = goal()
        val (r1, why1) = ThreadGoal.update(g, "blocked")
        assertTrue("refused under the threshold", why1 != null)
        assertEquals(ThreadGoal.ACTIVE, r1.status)
        g = g.copy(noProgressTurns = ThreadGoal.BLOCKED_AUDIT_TURNS)
        val (r2, why2) = ThreadGoal.update(g, "blocked")
        assertNull(why2)
        assertEquals(ThreadGoal.BLOCKED, r2.status)
    }

    @Test
    fun aModelCannotPauseOnItsOwn() {
        val (kept, why) = ThreadGoal.update(goal(), "paused")
        assertEquals(ThreadGoal.ACTIVE, kept.status)
        assertTrue(why!!.contains("only when the owner asks"))
        val (paused, none) = ThreadGoal.update(goal(), "paused", userAskedToPause = true)
        assertEquals(ThreadGoal.PAUSED, paused.status)
        assertNull(none)
    }

    @Test
    fun theBudgetOutranksEverythingAndTheModelCannotFakeIt() {
        assertEquals(ThreadGoal.BUDGET_LIMITED, ThreadGoal.withBudget(goal(budget = 100, used = 100)).status)
        assertEquals(ThreadGoal.ACTIVE, ThreadGoal.withBudget(goal(budget = 100, used = 99)).status)
        val (kept, why) = ThreadGoal.update(goal(), "budget_limited")
        assertEquals(ThreadGoal.ACTIVE, kept.status)
        assertTrue(why!!.contains("set by the budget"))
    }

    @Test
    fun threeTurnsWithoutProgressBlockTheGoal() {
        var g = goal()
        g = ThreadGoal.afterTurn(g, madeProgress = false)
        g = ThreadGoal.afterTurn(g, madeProgress = false)
        assertEquals(ThreadGoal.ACTIVE, g.status)
        g = ThreadGoal.afterTurn(g, madeProgress = false)
        assertEquals(ThreadGoal.BLOCKED, g.status)
        val reset = ThreadGoal.afterTurn(goal().copy(noProgressTurns = 2), madeProgress = true)
        assertEquals(0, reset.noProgressTurns)
        assertEquals(ThreadGoal.ACTIVE, reset.status)
    }

    @Test
    fun theContinuationPromptFillsCodexsPlaceholders() {
        val text = GoalContinuation.continuation(goal(budget = 50_000, used = 1_234))
        assertTrue(text.startsWith("Continue working toward the active thread goal."))
        assertTrue(text.contains("- Tokens used: 1234"))
        assertTrue(text.contains("- Token budget: 50000"))
        assertTrue(text.contains("- Tokens remaining: 48766"))
        assertTrue(text.contains("Blocked audit:"))
        val unbudgeted = GoalContinuation.continuation(goal())
        assertTrue(unbudgeted.contains("- Token budget: none"))
        assertTrue(unbudgeted.contains("- Tokens remaining: unbounded"))
        val limit = GoalContinuation.budgetLimit(goal(budget = 10, used = 10))
        assertTrue(limit.contains("<objective>\nship the goal machinery\n</objective>"))
        assertTrue(limit.contains("marked the goal as budget_limited"))
    }

    @Test
    fun remainingTokensNeverGoNegative() {
        assertEquals(0L, goal(budget = 10, used = 99).remainingTokens())
        assertNull(goal().remainingTokens())
        assertEquals(1f, goal(budget = 10, used = 99).spentFraction())
    }
}
