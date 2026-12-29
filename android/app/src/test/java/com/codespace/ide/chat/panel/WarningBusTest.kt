package com.codespace.ide.chat.panel

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-29: the warning family's first real producer. Codex's WarningNotification may be global
 * (thread_id None) and AuthRecoveryCompleted renders as the tick plus the message, so this pins the
 * delivery, the wording and the fact that one broken sink cannot silence the rest.
 */
class WarningBusTest {

    private val got = mutableListOf<String>()

    @After
    fun cleanUp() {
        // Every test detaches its own sink; the bus is process-wide.
        WarningBus.detach(sink)
    }

    private val sink: (String) -> Unit = { got.add(it) }

    @Test
    fun aRecoveredSignInReachesTheSessionAsCodexWritesIt() {
        WarningBus.attach(sink)
        WarningBus.authRecovered("Signed in again")
        assertEquals(listOf("\u2713 Signed in again"), got)
    }

    @Test
    fun aBrokenSinkCannotSilenceAnother() {
        WarningBus.attach { throw IllegalStateException("sink failed") }
        WarningBus.attach(sink)
        WarningBus.authRecovered("Signed in again")
        assertTrue("the good sink still received it", got.size == 1)
    }

    @Test
    fun detachingStopsDelivery() {
        WarningBus.attach(sink)
        WarningBus.detach(sink)
        WarningBus.authRecovered("Signed in again")
        assertTrue("nothing arrives after detach", got.isEmpty())
    }
}
