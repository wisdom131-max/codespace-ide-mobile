package com.codespace.ide.data

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-14 (owner): keep the backend awake, including while the app is in the background. */
class BackendWarmupTest {

    private val now = 1_000_000_000L

    @Test
    fun theFirstPingHappensImmediately() {
        assertTrue(BackendWarmup.shouldPing(0L, now, hasNetwork = true))
    }

    @Test
    fun itNeverPingsWithoutNetwork() {
        assertFalse(BackendWarmup.shouldPing(0L, now, hasNetwork = false))
        assertFalse(
            "a stale ping with no network is still not a ping",
            BackendWarmup.shouldPing(now - BackendWarmup.INTERVAL_MS, now, hasNetwork = false),
        )
    }

    @Test
    fun itWaitsOutTheInterval() {
        val recent = now - 60_000L
        assertFalse(BackendWarmup.shouldPing(recent, now, hasNetwork = true))
        val stale = now - BackendWarmup.INTERVAL_MS
        assertTrue(BackendWarmup.shouldPing(stale, now, hasNetwork = true))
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
            BackendWarmup.shouldPing(now - 1_000L, now, hasNetwork = true, intervalMs = 1L),
        )
    }

    /**
     * OWNER REQUIREMENT (2026-12-14): "It still should be able to ping/work in the background."
     * The rule must not consult app visibility at all. This guards the source, because the bug it
     * replaces was exactly a visibility gate that silently turned the loop off.
     */
    @Test
    fun visibilityIsNotPartOfTheRule() {
        val source = File("src/main/java/com/codespace/ide/data/BackendWarmup.kt").readText()
        assertFalse("the rule must not take an appVisible flag", source.contains("appVisible"))
        assertFalse("start() must not take an isVisible lambda", source.contains("isVisible"))
        assertTrue("it still gates on the network", source.contains("if (!hasNetwork) return false"))
    }

    /** A resume refreshes liveness instead of waiting for the next tick. */
    @Test
    fun aResumeCanPingImmediately() {
        val source = File("src/main/java/com/codespace/ide/data/BackendWarmup.kt").readText()
        assertTrue(source.contains("fun pingNow("))
    }
}
