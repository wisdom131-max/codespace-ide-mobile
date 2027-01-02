package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): "different types so the copilot gets to choose from whichever is best".
 *
 * 2027-01-02 (owner: "make everything work", plus his standing "no artificial limits"): the 16
 * minute pool shared by every poll in a turn is GONE. Codex has no turn-wide pool; its ceiling is
 * per call. write_stdin's yield_time_ms is documented in shell_spec.rs:129-133 as "empty polls wait
 * 5000-300000 ms by default". These cases pin the per-call contract that replaced the pool.
 */
class PollStrategyTest {

    @Test
    fun theCopilotCanPickAType() {
        assertEquals(PollStrategy.Kind.QUICK, PollStrategy.parse("quick"))
        assertEquals(PollStrategy.Kind.SHORT, PollStrategy.parse(" SHORT "))
        assertEquals(PollStrategy.Kind.LONG, PollStrategy.parse("long"))
        assertEquals(PollStrategy.Kind.UNTIL_DONE, PollStrategy.parse("until_done"))
        assertEquals("no type is a single look", PollStrategy.Kind.NONE, PollStrategy.parse(null))
        assertEquals("an unknown type must not wait", PollStrategy.Kind.NONE, PollStrategy.parse("forever"))
    }

    @Test
    fun theTypesAreALadder() {
        assertTrue(PollStrategy.Kind.QUICK.requestedMs < PollStrategy.Kind.SHORT.requestedMs)
        assertTrue(PollStrategy.Kind.SHORT.requestedMs < PollStrategy.Kind.LONG.requestedMs)
        assertTrue(PollStrategy.Kind.LONG.requestedMs < PollStrategy.Kind.UNTIL_DONE.requestedMs)
    }

    @Test
    fun aPollIsCappedPerCallAtCodexsCeiling() {
        assertEquals("Codex's own empty-poll ceiling", 300_000L, PollStrategy.MAX_CALL_MS)
        assertEquals(
            "asking for everything gets one call's worth, not a turn's",
            PollStrategy.MAX_CALL_MS,
            PollStrategy.allowedMs(PollStrategy.Kind.UNTIL_DONE),
        )
    }

    @Test
    fun everyTypeIsBoundedAndNoTypeNeverWaits() {
        assertEquals("a single look never waits", 0L, PollStrategy.allowedMs(PollStrategy.Kind.NONE))
        assertEquals(10_000L, PollStrategy.allowedMs(PollStrategy.Kind.QUICK))
        assertEquals(60_000L, PollStrategy.allowedMs(PollStrategy.Kind.SHORT))
        assertEquals(240_000L, PollStrategy.allowedMs(PollStrategy.Kind.LONG))
    }

    @Test
    fun aChangeStopsTheWaitEarly() {
        var reads = 0
        var clock = 0L
        val out = DeterministicPoll.run(
            rawKind = "long",
            read = { reads++; if (reads >= 3) "DONE" else "RUNNING" },
            sleepMs = { clock += it },
            now = { clock },
        )
        assertTrue("the changed state is returned", out.startsWith("DONE"))
        assertTrue(out.contains("state changed after"))
    }

    @Test
    fun noChangeWaitsExactlyWhatOneCallAskedFor() {
        var clock = 0L
        val out = DeterministicPoll.run(
            rawKind = "quick",
            read = { "RUNNING" },
            sleepMs = { clock += it },
            now = { clock },
        )
        assertTrue(out.startsWith("RUNNING"))
        assertTrue("must never imply the command stopped", out.contains("NOT stopped"))
        assertEquals("one call waits its own kind, with nothing carried over", 10_000L, clock)
    }

    @Test
    fun noTypeIsOneLookAndNoWait() {
        var clock = 0L
        val out = DeterministicPoll.run("", { "RUNNING" }, { clock += it }, { clock })
        assertEquals("RUNNING", out)
        assertEquals(0L, clock)
    }
}
