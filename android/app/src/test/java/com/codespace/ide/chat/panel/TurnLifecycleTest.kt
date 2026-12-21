package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G34 (2026-12-21). Owner: "implement the event types to the app to its fullest and then match codex
 * completely".
 *
 * Codex publishes TurnStarted, TurnComplete and TurnAborted from ONE emitter and reads its running
 * flag from them, with TurnAbortReason Interrupted | Replaced | ReviewEnded | BudgetLimited. These
 * cases pin the same contract: one open turn, exactly one terminal event, and a new turn closes any
 * predecessor as REPLACED so a turn can never be left open.
 */
class TurnLifecycleTest {

    private fun clock(start: Long = 1_000L): Pair<() -> Long, (Long) -> Unit> {
        var now = start
        return Pair({ now }, { delta -> now += delta })
    }

    @Test
    fun aTurnOpensWithTurnStarted() {
        val life = TurnLifecycle(newId = { "turn-7" })
        val events = life.start(clientTurnId = "gen-7")
        assertEquals(1, events.size)
        val started = events.single() as TurnEvent.Started
        assertEquals("the turn has its own id", "turn-7", started.turnId)
        assertEquals("the caller's id travels beside it", "gen-7", started.clientTurnId)
        assertTrue("the turn is open after TurnStarted", life.isOpen)
        assertEquals("turn-7", life.currentTurnId)
        assertEquals("gen-7", life.currentClientTurnId)
    }

    @Test
    fun aCompletionClosesTheTurnOnce() {
        val (now, advance) = clock()
        val life = TurnLifecycle(now, newId = { "turn-1" })
        life.start(clientTurnId = "gen-1")
        advance(2_500L)
        val done = life.complete("turn-1", lastAgentMessage = "all done")
        assertTrue(done != null)
        assertEquals(2_500L, done!!.durationMs)
        assertEquals("all done", done.lastAgentMessage)
        assertFalse("a completion closes the turn", life.isOpen)
        assertNull("a duplicate terminal event must not emit again", life.complete("turn-1"))
        assertNull(
            "nor may an abort arrive after a completion",
            life.abort("turn-1", TurnAbortReason.INTERRUPTED),
        )
    }

    @Test
    fun aStopAbortsWithInterrupted() {
        val life = TurnLifecycle(newId = { "turn-3" })
        life.start()
        val aborted = life.abort("turn-3", TurnAbortReason.INTERRUPTED)
        assertEquals(TurnAbortReason.INTERRUPTED, aborted!!.reason)
        assertFalse(life.isOpen)
    }

    @Test
    fun aNewTurnClosesAnOpenOneAsReplaced() {
        var n = 0
        val life = TurnLifecycle(newId = { "turn-" + (++n) })
        life.start()
        val events = life.start()
        assertEquals("a predecessor is aborted, then the new turn starts", 2, events.size)
        val aborted = events[0] as TurnEvent.Aborted
        assertEquals("turn-1", aborted.turnId)
        assertEquals(TurnAbortReason.REPLACED, aborted.reason)
        assertEquals("turn-2", (events[1] as TurnEvent.Started).turnId)
        assertTrue(life.isOpen)
        assertEquals("turn-2", life.currentTurnId)
    }

    @Test
    fun aFailedTurnCompletesWithItsErrorRatherThanAborting() {
        // Codex: an unsuccessful turn is a TurnComplete carrying terminal_error, not a TurnAborted.
        val life = TurnLifecycle(newId = { "turn-4" })
        life.start()
        val done = life.complete("turn-4", error = "provider returned 429")
        assertEquals("provider returned 429", done!!.error)
        assertFalse(life.isOpen)
    }

    @Test
    fun anEventForTheWrongTurnIsIgnored() {
        val life = TurnLifecycle(newId = { "turn-5" })
        life.start()
        assertNull("a stale completion cannot close a newer turn", life.complete("turn-4"))
        assertTrue(life.isOpen)
    }

    @Test
    fun aClearedSessionDropsTheTurnSilently() {
        val life = TurnLifecycle(newId = { "turn-6" })
        life.start()
        life.reset()
        assertFalse(life.isOpen)
        assertNull("nothing to complete after a reset", life.complete("turn-6"))
    }
}
