package com.codespace.ide.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-14 (owner): keep the backend awake, but only while the app is open and online. */
class BackendWarmupTest {

    private val now = 1_000_000_000L

    @Test
    fun theFirstPingHappensImmediately() {
        assertTrue(BackendWarmup.shouldPing(0L, now, appVisible = true, hasNetwork = true))
    }

    @Test
    fun itNeverPingsWithoutNetworkOrInTheBackground() {
        assertFalse(BackendWarmup.shouldPing(0L, now, appVisible = true, hasNetwork = false))
        assertFalse(BackendWarmup.shouldPing(0L, now, appVisible = false, hasNetwork = true))
        assertFalse(BackendWarmup.shouldPing(0L, now, appVisible = false, hasNetwork = false))
    }

    @Test
    fun itWaitsOutTheInterval() {
        val recent = now - 60_000L
        assertFalse(BackendWarmup.shouldPing(recent, now, appVisible = true, hasNetwork = true))
        val stale = now - BackendWarmup.INTERVAL_MS
        assertTrue(BackendWarmup.shouldPing(stale, now, appVisible = true, hasNetwork = true))
    }

    @Test
    fun theIntervalBeatsRendersFifteenMinuteSleep() {
        assertTrue(
            "must ping before Render's 15 minute idle sleep",
            BackendWarmup.INTERVAL_MS < 15L * 60L * 1000L,
        )
        assertTrue("and not faster than a minute", BackendWarmup.MIN_INTERVAL_MS >= 60_000L)
        assertFalse(
            "a caller cannot ask for a tighter loop than the floor",
            BackendWarmup.shouldPing(now - 1_000L, now, true, true, intervalMs = 1L),
        )
    }
}
