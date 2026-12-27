package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SendStoppingStateTest {

    private fun mode(streaming: Boolean, hasText: Boolean, stopping: Boolean) =
        ChatSendState.resolve(
            streaming = streaming,
            needsSetup = false,
            modelBlank = false,
            hasText = hasText,
            stopping = stopping,
        )

    @Test
    fun aStopInFlightOutranksText() {
        val spec = mode(streaming = true, hasText = true, stopping = true)
        assertEquals(SendMode.STOPPING, spec.mode)
        assertEquals("Stopping", spec.label)
    }

    @Test
    fun stoppingIsNotOfferedWhenNothingIsRunning() {
        val spec = mode(streaming = false, hasText = false, stopping = false)
        assertEquals(SendMode.IDLE_EMPTY, spec.mode)
    }

    @Test
    fun anOrdinaryStreamStillReadsAsStreaming() {
        val spec = mode(streaming = true, hasText = false, stopping = false)
        assertEquals(SendMode.STREAMING, spec.mode)
        assertTrue(spec.showsStop)
    }

    @Test
    fun theStoppingControlIsDimmedButStillStops() {
        val spec = mode(streaming = true, hasText = false, stopping = true)
        assertTrue("still tappable to force the stop", spec.showsStop)
        assertTrue(spec.dimmed)
        assertFalse("no chevron while unwinding", spec.showsChevron)
    }
}
