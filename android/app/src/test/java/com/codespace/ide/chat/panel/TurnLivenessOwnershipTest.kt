package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G32 (2026-12-21). Owner: "mine stops showing the streaming sign even though he's still working".
 *
 * Codex owns its indicator with one boolean, set at TurnStarted and cleared only at TurnComplete.
 * Our equivalent rule: a path that is finishing ONE request may clear the sign only when no tool
 * round or continuation still owns the turn.
 */
class TurnLivenessOwnershipTest {

    @Test
    fun aLiveToolRoundKeepsTheSignOn() {
        assertFalse(
            "a request ending while its tool round runs must not clear the sign",
            TurnLiveness.mayClearIndicator(turnActive = true, owned = true),
        )
    }

    @Test
    fun anIdleTurnLetsTheSignGoOut() {
        assertTrue(TurnLiveness.mayClearIndicator(turnActive = false, owned = true))
    }

    @Test
    fun aStalePathNeverClearsANewerTurnsSign() {
        assertFalse(TurnLiveness.mayClearIndicator(turnActive = false, owned = false))
    }
}
