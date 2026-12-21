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
        val life = TurnLifecycle()
        val events = life.start(7L)
        assertEquals(1, events.size)
        val started = events.single() as TurnEvent.Started
        assertEquals(7L, started.turnId)
        assertTrue("the turn is open after TurnStarted", life.isOpen)
        assertEquals(7L, life.currentTurnId)
    }

    @Test
    fun aCompletionClosesTheTurnOnce() {
        val (now, advance) = clock()
        val life = TurnLifecycle(now)
        life.start(1L)
        advance(2_500L)
        val done = life.complete(1L, lastAgentMessage = "all done")
        assertTrue(done != null)
        assertEquals(2_500L, done!!.durationMs)
        assertEquals("all done", done.lastAgentMessage)
        assertFalse("a completion closes the turn", life.isOpen)
        assertNull("a duplicate terminal event must not emit again", life.complete(1L))
        assertNull("nor may an abort arrive after a completion", life.abort(1L, TurnAbortReason.INTERRUPTED))
    }

    @Test
    fun aStopAbortsWithInterrupted() {
        val life = TurnLifecycle()
        life.start(3L)
        val aborted = life.abort(3L, TurnAbortReason.INTERRUPTED)
        assertEquals(TurnAbortReason.INTERRUPTED, aborted!!.reason)
        assertFalse(life.isOpen)
    }

    @Test
    fun aNewTurnClosesAnOpenOneAsReplaced() {
        val life = TurnLifecycle()
        life.start(1L)
        val events = life.start(2L)
        assertEquals("a predecessor is aborted, then the new turn starts", 2, events.size)
        val aborted = events[0] as TurnEvent.Aborted
        assertEquals(1L, aborted.turnId)
        assertEquals(TurnAbortReason.REPLACED, aborted.reason)
        assertEquals(2L, (events[1] as TurnEvent.Started).turnId)
        assertTrue(life.isOpen)
        assertEquals(2L, life.currentTurnId)
    }

    @Test
    fun aFailedTurnCompletesWithItsErrorRatherThanAborting() {
        // Codex: an unsuccessful turn is a TurnComplete carrying terminal_error, not a TurnAborted.
        val life = TurnLifecycle()
        life.start(4L)
        val done = life.complete(4L, error = "provider returned 429")
        assertEquals("provider returned 429", done!!.error)
        assertFalse(life.isOpen)
    }

    @Test
    fun anEventForTheWrongTurnIsIgnored() {
        val life = TurnLifecycle()
        life.start(5L)
        assertNull("a stale completion cannot close a newer turn", life.complete(4L))
        assertTrue(life.isOpen)
    }

    @Test
    fun aClearedSessionDropsTheTurnSilently() {
        val life = TurnLifecycle()
        life.start(6L)
        life.reset()
        assertFalse(life.isOpen)
        assertNull("nothing to complete after a reset", life.complete(6L))
    }
}
