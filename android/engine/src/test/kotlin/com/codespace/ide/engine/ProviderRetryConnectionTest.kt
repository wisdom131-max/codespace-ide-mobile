package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F5 (2026-12-20): a dropped connection gets its own budget, and retries stop arriving in lockstep.
 *
 * Both are Codex behaviours. The connection split exists because a phone that lost signal is not a
 * provider that refused three times; the jitter exists because every device waiting the same time
 * after an outage is what turns one blip into a stampede.
 */
class ProviderRetryConnectionTest {

    @Test
    fun aConnectionFailureIsNeverToldItGaveUp() {
        val network = ChatError.Network("connection reset")
        // Well past the provider-refusal ceiling of three.
        for (attempt in 3..12) {
            val d = ProviderRetry.decide(network, attempt, sideEffectDone = false)
            assertTrue("attempt $attempt must still be retryable", d.retry)
            assertFalse("must not claim it gave up", d.why.contains("Gave up"))
        }
    }

    @Test
    fun aDroppedStreamWithNoVerdictIsAConnectionFailureToo() {
        val d = ProviderRetry.decide(null, attempt = 9, sideEffectDone = false)
        assertTrue(d.retry)
        assertTrue(ProviderRetry.isConnectionFailure(null))
    }

    @Test
    fun aProviderRefusalStillStopsAtThree() {
        val server = ChatError.Server(503)
        assertTrue(ProviderRetry.decide(server, 2, sideEffectDone = false).retry)
        val d = ProviderRetry.decide(server, 3, sideEffectDone = false)
        assertFalse("a provider that keeps refusing is still capped", d.retry)
        assertTrue(d.why.contains("Gave up after 3 attempts"))
    }

    @Test
    fun aSideEffectStillWinsOverEverything() {
        val d = ProviderRetry.decide(ChatError.Network("reset"), 1, sideEffectDone = true)
        assertFalse(d.retry)
    }

    @Test
    fun theConnectionDelayIsCappedHigherButStillCapped() {
        val delay = ProviderRetry.backoff(attempt = 40, seed = 0L, connection = true)
        assertEquals(ProviderRetry.MAX_CONNECTION_DELAY_MS, delay)
        assertTrue(ProviderRetry.MAX_CONNECTION_DELAY_MS > ProviderRetry.MAX_DELAY_MS)
    }

    @Test
    fun theSameSeedGivesTheSameDelaySoItStaysTestable() {
        val a = ProviderRetry.backoff(attempt = 3, seed = 12345L)
        val b = ProviderRetry.backoff(attempt = 3, seed = 12345L)
        assertEquals(a, b)
    }

    @Test
    fun differentSeedsSpreadTheRetriesInsteadOfSynchronisingThem() {
        val delays = (1L..40L).map { ProviderRetry.backoff(attempt = 3, seed = it) }.toSet()
        assertTrue("jitter must actually vary the delay", delays.size > 3)
        assertNotEquals(
            ProviderRetry.backoff(3, seed = 1L),
            ProviderRetry.backoff(3, seed = 2L),
        )
    }

    @Test
    fun jitterNeverGoesBelowTheBaseOrAboveTheCeiling() {
        for (seed in 1L..200L) {
            for (attempt in 1..6) {
                val d = ProviderRetry.backoff(attempt, seed)
                assertTrue("seed $seed attempt $attempt gave $d", d >= ProviderRetry.BASE_DELAY_MS / 2)
                assertTrue(d <= ProviderRetry.MAX_DELAY_MS)
            }
        }
    }

    @Test
    fun aSeedOfZeroKeepsTheOldDeterministicCurveForCallersThatDoNotWantJitter() {
        assertEquals(500L, ProviderRetry.backoff(1, seed = 0L))
        assertEquals(1_000L, ProviderRetry.backoff(2, seed = 0L))
        assertEquals(2_000L, ProviderRetry.backoff(3, seed = 0L))
        assertEquals(8_000L, ProviderRetry.backoff(6, seed = 0L))
    }
}
