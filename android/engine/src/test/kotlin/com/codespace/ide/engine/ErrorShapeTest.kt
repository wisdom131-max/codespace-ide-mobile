package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-25 (owner: "Cover all the gaps with codex's shape fully"). Every rule here is read off
 * codex-rs: ERROR_MESSAGE_UI_MAX_BYTES, the 5s/60s doubling, the "Reconnecting... n/max" counter,
 * and the terminal set that is never retried.
 */
class ErrorShapeTest {

    @Test
    fun aShortErrorIsUntouched() {
        val s = "401 Unauthorized: check your key"
        assertEquals(s, ErrorShape.middleTruncate(s))
    }

    @Test
    fun aLongErrorKeepsItsHeadAndItsTail() {
        val head = "PROVIDER SAID: "
        val tail = " -> check your key and the base URL"
        val middle = "x".repeat(4000)
        val out = ErrorShape.middleTruncate(head + middle + tail)
        assertTrue("the start survives", out.startsWith(head))
        assertTrue("the end survives, which a tail cut lost", out.endsWith(tail))
        assertTrue("the cut is marked", out.contains("…"))
        assertTrue(out.toByteArray(Charsets.UTF_8).size < ErrorShape.MAX_UI_BYTES + 64)
    }

    @Test
    fun theCounterReadsLikeCodex() {
        assertEquals("Reconnecting... 2/5", ErrorShape.retryNotice(2, 5))
    }

    @Test
    fun theConnectionDelayDoublesAndStopsAtSixtySeconds() {
        var d = ErrorShape.CONNECTION_INITIAL_MS
        d = ErrorShape.nextConnectionDelay(d)
        assertEquals(10_000L, d)
        repeat(10) { d = ErrorShape.nextConnectionDelay(d) }
        assertEquals(ErrorShape.CONNECTION_MAX_MS, d)
    }

    @Test
    fun aServerDeadlineIsQuotedAndNoDeadlineGetsTheFallbackSentence() {
        val quoted = ErrorShape.exhaustedRateLimitSuffix(retryAtMs = 90_000L, nowMs = 30_000L)
        assertTrue(quoted.contains("Try again in 1m"))
        val none = ErrorShape.exhaustedRateLimitSuffix(retryAtMs = null, nowMs = 0L)
        assertTrue(none.contains("Try again later"))
        assertTrue(none.contains("rate limits"))
    }

    @Test
    fun aNetworkDropIsRetriedWithTheCounter() {
        val d = ErrorShape.autoRetry(ChatError.Network("connection reset"), attempt = 2)
        assertTrue(d.allowed)
        assertEquals("Reconnecting... 2/5", d.notice)
        assertEquals(ErrorShape.CONNECTION_INITIAL_MS, d.delayMs)
    }

    @Test
    fun theProviderWaitIsHonouredNotShortened() {
        val d = ErrorShape.autoRetry(ChatError.RateLimited(retryAfterSec = 30), attempt = 1)
        assertTrue(d.allowed)
        assertEquals(30_000L, d.delayMs)
    }

    @Test
    fun theCeilingStopsTheLadder() {
        assertTrue(ErrorShape.autoRetry(ChatError.Network("x"), attempt = 5).allowed)
        assertFalse(ErrorShape.autoRetry(ChatError.Network("x"), attempt = 6).allowed)
    }

    @Test
    fun terminalOutcomesAreNeverRetried() {
        listOf(
            ChatError.OutOfCredits("openai"),
            ChatError.SpendLimit("project"),
            ChatError.PolicyRefused("cyber"),
            ChatError.ResponseIncomplete("content_filter"),
            ChatError.Auth("bad key"),
            ChatError.PromptTooLarge(1000, 2000, "model", ""),
            ChatError.ModelNotFound("x"),
            ChatError.Cancelled(),
        ).forEach { err ->
            assertFalse(err::class.simpleName + " must not be retried", ErrorShape.autoRetry(err, 1).allowed)
        }
    }

    @Test
    fun aCapacitySurfacesAtOnceAndAServerFaultIsRetried() {
        // 2026-12-31, corrected to Codex: ServerOverloaded is RetryPolicy::ServerDirected
        // (protocol/src/error.rs:584-586), and ServerDirected with no server deadline is NOT retried
        // (core/src/responses_retry.rs:145-147). Our Capacity carries no deadline, so it surfaces.
        assertFalse(ErrorShape.autoRetry(ChatError.Capacity("overloaded"), 1).allowed)
        // InternalServerError stays Backoff in Codex, so a plain 500 still walks the ladder.
        assertTrue(ErrorShape.autoRetry(ChatError.Server(500), 1).allowed)
    }

    @Test
    fun aSpendLimitNamesItsScopeFromTheProvidersOwnWords() {
        assertEquals(ChatError.SpendLimit.PROJECT, ChatError.SpendLimit.scopeFrom("project spend limit reached"))
        assertEquals(ChatError.SpendLimit.ORGANIZATION, ChatError.SpendLimit.scopeFrom("your organization limit"))
        assertEquals(ChatError.SpendLimit.API_KEY, ChatError.SpendLimit.scopeFrom("this key is capped"))
        assertEquals(null, ChatError.SpendLimit.scopeFrom("rate limit exceeded"))
    }
}
