package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G35 (2026-12-21). The channel: Codex's EventMsg reaches its TUI, its app-server protocol and its
 * telemetry through one published stream. Here the ledger and the turn profile are subscribers, so
 * nothing in the session has to know about them.
 */
class TurnEventBusTest {

    private fun started(id: String = "t1") = TurnEvent.Started(id, "gen-1", 0L)

    @Test
    fun everySinkSeesEveryEventInOrder() {
        val a = ArrayList<String>()
        val b = ArrayList<String>()
        val bus = TurnEventBus(sinks = listOf({ a.add(it.turnId) }, { b.add(it.turnId) }))
        bus.publish(started("one"))
        bus.publish(started("two"))
        assertEquals(listOf("one", "two"), a)
        assertEquals(listOf("one", "two"), b)
    }

    @Test
    fun aBrokenSubscriberCannotBreakTheTurn() {
        val seen = ArrayList<String>()
        val bus = TurnEventBus(
            sinks = listOf(
                { throw IllegalStateException("ledger on fire") },
                { seen.add(it.turnId) },
            ),
        )
        bus.publish(started("survivor"))
        assertEquals("a throwing sink must not stop the next one", listOf("survivor"), seen)
    }

    @Test
    fun theRingBufferKeepsTheNewestWithinItsCeiling() {
        val bus = TurnEventBus(historySize = 3)
        repeat(5) { bus.publish(started("t" + it)) }
        assertEquals(3, bus.recent().size)
        assertEquals("t4", bus.recent().last().turnId)
        assertEquals(listOf("t2", "t3", "t4"), bus.recent().map { it.turnId })
        bus.clear()
        assertTrue(bus.recent().isEmpty())
    }

    @Test
    fun onlyTerminalEventsCloseATurn() {
        assertTrue(!started().terminal)
        assertTrue(
            TurnEvent.Completed("t", null, 0L, 10L, 10L, null, "hi", null).terminal,
        )
        assertTrue(
            TurnEvent.Aborted("t", null, 0L, 10L, 10L, TurnAbortReason.INTERRUPTED, null).terminal,
        )
    }
}
