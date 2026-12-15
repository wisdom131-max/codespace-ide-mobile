package com.codespace.ide.agent

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): "different types so the copilot gets to choose from whichever is best and then
 * have the ability to extend the poll duration but capped at a specific time 16min for all".
 */
class PollStrategyTest {

    @After
    fun reset() {
        PollWindow.beginTurn()
    }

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
    fun theWholeTurnIsCappedAtSixteenMinutes() {
        assertEquals(16L * 60L * 1000L, PollStrategy.TOTAL_CAP_MS)
        assertEquals(
            "asking for the whole window gets the whole window",
            PollStrategy.TOTAL_CAP_MS,
            PollStrategy.allowedMs(PollStrategy.Kind.UNTIL_DONE, PollStrategy.TOTAL_CAP_MS),
        )
    }

    @Test
    fun aSpentBudgetCannotBeExtendedByAsking() {
        assertEquals(0L, PollStrategy.allowedMs(PollStrategy.Kind.UNTIL_DONE, 0L))
        assertEquals(0L, PollStrategy.allowedMs(PollStrategy.Kind.LONG, -5_000L))
        assertEquals(
            "clamped to what is left, not what was asked",
            30_000L,
            PollStrategy.allowedMs(PollStrategy.Kind.LONG, 30_000L),
        )
    }

    @Test
    fun theWindowIsSharedByEveryPoll() {
        PollWindow.beginTurn()
        assertEquals(PollStrategy.TOTAL_CAP_MS, PollWindow.remainingMs())
        PollWindow.charge(10L * 60L * 1000L)
        assertEquals(6L * 60L * 1000L, PollWindow.remainingMs())
        PollWindow.charge(10L * 60L * 1000L)
        assertEquals("never negative", 0L, PollWindow.remainingMs())
        PollWindow.beginTurn()
        assertEquals("a new turn starts fresh", PollStrategy.TOTAL_CAP_MS, PollWindow.remainingMs())
    }

    @Test
    fun aChangeStopsTheWaitEarly() {
        PollWindow.beginTurn()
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
        assertEquals("the wait is charged to the turn", 2_000L, PollWindow.spentMs())
    }

    @Test
    fun noChangeSpendsTheAllowedWaitAndSaysSo() {
        PollWindow.beginTurn()
        var clock = 0L
        val out = DeterministicPoll.run(
            rawKind = "quick",
            read = { "RUNNING" },
            sleepMs = { clock += it },
            now = { clock },
        )
        assertTrue(out.startsWith("RUNNING"))
        assertTrue("must never imply the command stopped", out.contains("NOT stopped"))
        assertTrue(out.contains("poll budget remains"))
        assertEquals(PollStrategy.Kind.QUICK.requestedMs, PollWindow.spentMs())
    }

    @Test
    fun noTypeIsOneLookAndNoWait() {
        PollWindow.beginTurn()
        var clock = 0L
        val out = DeterministicPoll.run("", { "RUNNING" }, { clock += it }, { clock })
        assertEquals("RUNNING", out)
        assertEquals(0L, PollWindow.spentMs())
    }

    @Test
    fun aSpentWindowReturnsAtOnceInsteadOfWaiting() {
        PollWindow.beginTurn()
        PollWindow.charge(PollStrategy.TOTAL_CAP_MS)
        var clock = 0L
        val out = DeterministicPoll.run("until_done", { "RUNNING" }, { clock += it }, { clock })
        assertTrue(out.contains("NOT stopped"))
        assertEquals("no further waiting", 0L, clock)
    }

    /** The wait only saves tokens if the real tools use it and the window is reset per turn. */
    @Test
    fun bothPollToolsUseItAndTheTurnResetsIt() {
        val tools = File("src/main/java/com/codespace/ide/agent/AgentTools.kt").readText()
        assertTrue(tools.contains("args.optString(\"poll\"),"))
        assertEquals(2, Regex("DeterministicPoll\\.run\\(").findAll(tools).count())
        val session = File("src/main/java/com/codespace/ide/chat/panel/ChatSession.kt").readText()
        assertTrue(session.contains("PollWindow.beginTurn()"))
        assertTrue(
            "a refusal must be remembered past its turn",
            session.contains("FailureLedger.record(") &&
                session.contains("the owner declined this call"),
        )
    }
}
