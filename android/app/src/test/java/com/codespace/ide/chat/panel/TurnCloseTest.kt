package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-25 (owner, screenshots: "the streaming button still doesn't stop when the work stops").
 * Codex clears its running flag where the turn's work ends; this is the rule that does the same.
 */
class TurnCloseTest {

    @Test
    fun anOpenTurnWithNothingLeftCloses() {
        assertTrue(TurnClose.owed(turnOpen = true, continuationInFlight = false, attemptActive = false))
    }

    @Test
    fun aLaunchedContinuationKeepsItOpen() {
        assertFalse(TurnClose.owed(turnOpen = true, continuationInFlight = true, attemptActive = false))
    }

    @Test
    fun aRunningRequestKeepsItOpen() {
        assertFalse(TurnClose.owed(turnOpen = true, continuationInFlight = false, attemptActive = true))
    }

    @Test
    fun aClosedTurnIsNeverClosedTwice() {
        assertFalse(TurnClose.owed(turnOpen = false, continuationInFlight = false, attemptActive = false))
    }
}
