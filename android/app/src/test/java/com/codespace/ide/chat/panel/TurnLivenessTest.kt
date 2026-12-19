package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * H1: the indicator's truth is the TURN, not the request.
 *
 * Owner, 2026-12-19: "the streaming button ... seems to go off even though work isn't done yet, so
 * I don't know if it is still continuing reply or just stopped". These tests pin the three inputs
 * that decide it, including the case that caused the bug: the request is complete and the attempt
 * is finalised, but the tool round it asked for is still running.
 */
class TurnLivenessTest {

    @Test
    fun aRunningToolRoundIsNotIdle() {
        // The exact bug: request finished, attempt finalised, tools still executing.
        assertFalse(TurnLiveness.nothingRunning(requestActive = false, turnActive = true, attemptLive = false))
    }

    @Test
    fun aStreamingRequestIsNotIdle() {
        assertFalse(TurnLiveness.nothingRunning(requestActive = true, turnActive = false, attemptLive = false))
    }

    @Test
    fun anUnfinalisedAttemptIsNotIdle() {
        assertFalse(TurnLiveness.nothingRunning(requestActive = false, turnActive = false, attemptLive = true))
    }

    @Test
    fun onlyThreeIdleInputsMeanIdle() {
        assertTrue(TurnLiveness.nothingRunning(requestActive = false, turnActive = false, attemptLive = false))
    }

    @Test
    fun aToolRoundIsLabelledAsWorkNotAsAStall() {
        assertTrue(TurnLiveness.workingLabel(turnActive = true, requestActive = false)!!.isNotEmpty())
        assertNull(TurnLiveness.workingLabel(turnActive = false, requestActive = false))
    }
}
