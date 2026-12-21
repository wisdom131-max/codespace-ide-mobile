package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G32/G33 (2026-12-21). Owner: "mine stops showing the streaming sign even though he's still
 * working".
 *
 * Codex owns its indicator with one boolean, set at turn start and cleared only at turn complete,
 * and mirrors the composer from it. These cases pin our equivalent rule: the sign is the turn's own
 * state, and only a path that has closed the turn may switch it off.
 */
class TurnLivenessOwnershipTest {

    @Test
    fun anOpenTurnKeepsTheSignOnEvenWithNothingRunningYet() {
        // Between two requests of the same turn nothing is running for a moment. The turn is open,
        // so the sign stays: this is the exact window that used to blink.
        assertFalse(
            "an open turn must keep the sign on",
            TurnLiveness.mayClearIndicator(turnOpen = true, turnActive = false, owned = true),
        )
    }

    @Test
    fun aLiveToolRoundKeepsTheSignOn() {
        assertFalse(
            "a request ending while its tool round runs must not clear the sign",
            TurnLiveness.mayClearIndicator(turnOpen = false, turnActive = true, owned = true),
        )
    }

    @Test
    fun aClosedIdleTurnLetsTheSignGoOut() {
        assertTrue(TurnLiveness.mayClearIndicator(turnOpen = false, turnActive = false, owned = true))
    }

    @Test
    fun aStalePathNeverClearsANewerTurnsSign() {
        assertFalse(TurnLiveness.mayClearIndicator(turnOpen = false, turnActive = false, owned = false))
    }

    @Test
    fun theSignIsTheTurnsOwnState() {
        assertTrue("open turn reads as working", TurnLiveness.indicatorWanted(turnOpen = true))
        assertFalse("closed turn reads as idle", TurnLiveness.indicatorWanted(turnOpen = false))
    }

    @Test
    fun aTurnThatNeverClosedIsRepairedNotLeftStuck() {
        // Nothing can still produce work but the turn never closed: repair, and record it.
        assertTrue(TurnLiveness.needsRepair(turnOpen = true, nothingRunning = true))
        assertFalse(TurnLiveness.needsRepair(turnOpen = true, nothingRunning = false))
        assertFalse(TurnLiveness.needsRepair(turnOpen = false, nothingRunning = true))
    }
}
