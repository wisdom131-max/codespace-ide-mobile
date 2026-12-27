package com.codespace.ide.agent.goal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoalBoardTest {

    private fun goal(status: String) = ThreadGoal(
        objective = "ship the fix", status = status,
    )

    @Test
    fun anAllCompleteBoardCompletesTheGoal() {
        val board = """[{"text":"a","status":"completed"},{"text":"b","status":"completed"}]"""
        val out = GoalBoard.reconcile(goal(ThreadGoal.ACTIVE), board)
        assertEquals(ThreadGoal.COMPLETE, out.status)
    }

    @Test
    fun anOpenBoardReopensAGoalThatClaimedComplete() {
        val board = """[{"text":"a","status":"completed"},{"text":"b","status":"pending"}]"""
        val out = GoalBoard.reconcile(goal(ThreadGoal.COMPLETE), board)
        assertEquals(ThreadGoal.ACTIVE, out.status)
    }

    @Test
    fun anInProgressBoardKeepsTheGoalActive() {
        val board = """[{"text":"a","status":"in-progress"}]"""
        val out = GoalBoard.reconcile(goal(ThreadGoal.ACTIVE), board)
        assertEquals(ThreadGoal.ACTIVE, out.status)
    }

    @Test
    fun noBoardLeavesTheGoalAlone() {
        assertNull(GoalBoard.verdict(null))
        assertNull(GoalBoard.verdict(""))
        assertNull(GoalBoard.verdict("[]"))
        assertEquals(ThreadGoal.ACTIVE, GoalBoard.reconcile(goal(ThreadGoal.ACTIVE), null).status)
    }

    @Test
    fun aBudgetLimitedGoalIsNeverReopened() {
        val board = """[{"text":"a","status":"pending"}]"""
        val out = GoalBoard.reconcile(goal(ThreadGoal.BUDGET_LIMITED), board)
        assertEquals(ThreadGoal.BUDGET_LIMITED, out.status)
    }

    @Test
    fun aPausedGoalIsNotOverriddenByTheBoard() {
        val board = """[{"text":"a","status":"completed"}]"""
        val out = GoalBoard.reconcile(goal(ThreadGoal.PAUSED), board)
        assertEquals(ThreadGoal.PAUSED, out.status)
    }
}
