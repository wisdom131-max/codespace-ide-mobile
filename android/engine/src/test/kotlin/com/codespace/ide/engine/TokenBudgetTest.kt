package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-28 (owner: "the codex's shape exactly like replica but for me"). Codex decides everything
 * from ONE comparison - tokens used against a limit - and has no message count anywhere. This pins
 * that arithmetic: the limit, the trigger, the remaining count and the estimate.
 */
class TokenBudgetTest {

    @Test
    fun theLimitIsAFractionOfTheResolvedWindow() {
        assertEquals(85_000, TokenBudget.limitFor(100_000))
        assertEquals(34_000, TokenBudget.limitFor(40_000))
    }

    @Test
    fun anExplicitOverrideWins() {
        assertEquals(12_000, TokenBudget.limitFor(100_000, overrideTokens = 12_000))
    }

    @Test
    fun anUnknownWindowMeansNoLimitRatherThanAGuess() {
        assertEquals(0, TokenBudget.limitFor(0))
        assertFalse("with no limit nothing is ever trimmed", TokenBudget.shouldTrim(999_999, 0))
    }

    @Test
    fun theTriggerIsReachingTheLimitNotExceedingIt() {
        assertFalse(TokenBudget.shouldTrim(84_999, 85_000))
        assertTrue("Codex: tokens >= limit", TokenBudget.shouldTrim(85_000, 85_000))
        assertTrue(TokenBudget.shouldTrim(85_001, 85_000))
    }

    @Test
    fun remainingNeverGoesNegative() {
        assertEquals(1_000, TokenBudget.tokensRemaining(85_000, 84_000))
        assertEquals(0, TokenBudget.tokensRemaining(85_000, 90_000))
    }

    @Test
    fun theEstimateIsTheSameOneTheRestOfTheEngineUses() {
        assertEquals(250, TokenBudget.tokensForText("x".repeat(1_000)))
        assertEquals(1_000, TokenBudget.charsFor(250))
    }
}
