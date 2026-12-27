package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The last four rows of the streaming comparison: tool window, waiting, elapsed, nudge. */
class WorkingStateTest {

    @Test
    fun theToolWindowNamesWhatIsRunning() {
        assertEquals("Running read_file", WorkingState.toolLabel("read_file"))
        assertNull(WorkingState.toolLabel(""))
        assertNull(WorkingState.toolLabel(null))
        assertNull(WorkingState.toolLabel("   "))
    }

    @Test
    fun waitingSaysWhyNothingHasAppeared() {
        assertEquals(
            "Waiting for gpt-oss-120b to start answering",
            WorkingState.waitingLine(queued = 0, awaitingFirstWord = true, modelLabel = "gpt-oss-120b"),
        )
        assertEquals(
            "Waiting for the model to start answering",
            WorkingState.waitingLine(0, true, ""),
        )
        assertNull(WorkingState.waitingLine(0, false, "any-model"))
    }

    @Test
    fun aQueueIsNamedBeforeTheWait() {
        assertEquals("One message is queued behind this turn", WorkingState.waitingLine(1, true, "m"))
        assertEquals("3 messages are queued behind this turn", WorkingState.waitingLine(3, true, "m"))
    }

    @Test
    fun elapsedRemovesThePausedSpan() {
        // 100 s of wall clock with 40 s spent waiting on a retry is 60 s of work.
        assertEquals(60L, WorkingState.elapsedSeconds(1_000L, 40_000L, 101_000L))
        assertEquals(0L, WorkingState.elapsedSeconds(0L, 0L, 9_999L))
        // A paused span longer than the turn cannot make the clock negative.
        assertEquals(0L, WorkingState.elapsedSeconds(1_000L, 90_000L, 2_000L))
    }

    @Test
    fun theNudgeOnlySpeaksWhenSomethingIsLeft() {
        assertNull(WorkingState.idleNudge(openSteps = 0, goalActive = false))
        assertEquals(
            "Not finished: 2 step(s) still open on the plan. Say continue.",
            WorkingState.idleNudge(2, false),
        )
        assertEquals("The goal is still open. Say continue.", WorkingState.idleNudge(0, true))
        assertEquals(
            "Not finished: 1 step(s) still open on the goal. Say continue.",
            WorkingState.idleNudge(1, true),
        )
    }
}
