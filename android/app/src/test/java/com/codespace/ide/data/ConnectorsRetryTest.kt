package com.codespace.ide.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): "I don't want it to timeout at first". The retry rule is what makes a cold
 * backend survivable, so it is pinned here rather than left to a live server.
 */
class ConnectorsRetryTest {

    @Test
    fun aTransientGetFailureIsRetriedOnce() {
        assertTrue(ConnectorsRetry.shouldRetry(1, true, null, ioFailure = true))
        assertFalse("a second retry is not allowed", ConnectorsRetry.shouldRetry(2, true, null, ioFailure = true))
    }

    @Test
    fun aGatewayOrUnavailableStatusIsTransient() {
        for (code in listOf(502, 503, 504)) {
            assertTrue("HTTP " + code, ConnectorsRetry.shouldRetry(1, true, code, false))
        }
        assertFalse("404 is an answer, not a flake", ConnectorsRetry.shouldRetry(1, true, 404, false))
        assertFalse("401 is handled by refresh, not by retry", ConnectorsRetry.shouldRetry(1, true, 401, false))
    }

    @Test
    fun aPostIsNeverRetriedBlind() {
        // The uncertainty rule: a side effect whose answer was lost must not be repeated.
        assertFalse(ConnectorsRetry.shouldRetry(1, false, null, ioFailure = true))
        assertFalse(ConnectorsRetry.shouldRetry(1, false, 503, false))
    }
}
