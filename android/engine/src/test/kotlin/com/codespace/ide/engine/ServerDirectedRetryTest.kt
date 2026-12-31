package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-31 (owner: "it's supposed to popup instantly if I'm rate limited not hide behind the 5 of 5
 * stuff"). Codex's ServerDirected policy, pinned: an HTTP 429 or an overloaded model is retried only
 * against the server's own deadline, and with no deadline it surfaces at once
 * (protocol/src/error.rs:584-586, core/src/responses_retry.rs:145-147).
 */
class ServerDirectedRetryTest {

    @Test
    fun aRateLimitWithNoServerDeadlineSurfacesAtOnce() {
        val r = ErrorShape.autoRetry(ChatError.RateLimited(null), attempt = 1)
        assertFalse("no invented ladder for a rate limit with no deadline", r.allowed)
        assertEquals("rate limited", r.detail)
    }

    @Test
    fun aRateLimitWithAServerDeadlineWaitsExactlyThatLong() {
        val r = ErrorShape.autoRetry(ChatError.RateLimited(30), attempt = 1)
        assertTrue(r.allowed)
        assertEquals("the server's own deadline, never shortened", 30_000L, r.delayMs)
        assertEquals("Reconnecting... 1/5", r.notice)
        assertEquals("rate limited", r.detail)
    }

    @Test
    fun anOverloadedModelWithNoDeadlineSurfacesAtOnce() {
        val r = ErrorShape.autoRetry(ChatError.Capacity("at capacity"), attempt = 1)
        assertFalse(r.allowed)
        assertEquals("model at capacity", r.detail)
    }

    @Test
    fun aDroppedConnectionStillWalksTheLadderAndSaysWhy() {
        val r = ErrorShape.autoRetry(ChatError.Network("socket closed"), attempt = 1)
        assertTrue("a network fault is retried", r.allowed)
        assertEquals("Reconnecting... 1/5", r.notice)
        assertEquals("network", r.detail)
    }

    @Test
    fun theCounterTextIsStillExactlyCodexs() {
        val r = ErrorShape.autoRetry(ChatError.Network("x"), attempt = 3, maxRetries = 8)
        assertEquals("Reconnecting... 3/8", r.notice)
    }
}
