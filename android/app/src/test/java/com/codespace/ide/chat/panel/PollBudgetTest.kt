package com.codespace.ide.chat.panel

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): a poll is free in steps and not in tokens, so the number of poll-only rounds
 * that may reach the provider in one turn is bounded.
 */
class PollBudgetTest {

    @Test
    fun ordinaryPollingIsNeverCutOff() {
        assertFalse(PollBudget.exhausted(0))
        assertFalse(PollBudget.exhausted(1))
        assertFalse(PollBudget.exhausted(PollBudget.MAX_CONSECUTIVE_ROUNDS))
    }

    @Test
    fun aStuckPollLoopIsStopped() {
        assertTrue(PollBudget.exhausted(PollBudget.MAX_CONSECUTIVE_ROUNDS + 1))
        assertTrue(PollBudget.exhausted(500))
    }

    @Test
    fun theBudgetIsGenerousButBounded() {
        assertTrue("must allow real builds to finish", PollBudget.MAX_CONSECUTIVE_ROUNDS >= 10)
        assertTrue("must not allow an unbounded bill", PollBudget.MAX_CONSECUTIVE_ROUNDS <= 20)
    }

    @Test
    fun theNoteTellsTheTruthAboutTheCommand() {
        assertTrue(PollBudget.EXHAUSTED_NOTE.contains("NOT stopped"))
        assertTrue(PollBudget.EXHAUSTED_NOTE.contains("check again"))
    }

    /** The budget only helps if the loop enforces it and still exempts polls from steps. */
    @Test
    fun theLoopEnforcesItAndKeepsPollsOutOfTheStepBudget() {
        val source = File("src/main/java/com/codespace/ide/chat/panel/ChatSession.kt").readText()
        assertTrue(source.contains("PollBudget.exhausted(pollRoundsInTurn)"))
        // E8 (2026-12-20) put the step counter and its owner-facing tally behind the same guard, so
        // the assertion now checks the guard and both of the things it protects rather than one
        // literal line: a poll must count as neither a step nor a step in the task's tally.
        assertTrue("polls must still not consume a step", source.contains("if (!pollOnly) {"))
        val guard = source.substringAfter("if (!pollOnly) {").take(240)
        assertTrue("a real round still advances the step", guard.contains("toolRound++"))
        assertTrue("a real round still counts in the tally", guard.contains("TaskCounters.noteStep"))
        assertTrue("the counter must reset with the turn", source.contains("pollRoundsInTurn = 0"))
    }
}
