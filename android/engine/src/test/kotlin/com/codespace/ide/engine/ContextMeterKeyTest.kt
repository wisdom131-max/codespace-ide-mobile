package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * OWNER REPORT (2026-12-03): "the context window panel ... seems like mine doesn't move at all".
 *
 * Cause: the engine filed every measurement under the PROJECT id while the panel read the
 * CONVERSATION id, so latestFor() always returned null. These tests pin the key resolution and
 * guard the one wiring line that makes the panel work.
 */
class ContextMeterKeyTest {

    @Test
    fun `a configured meter key wins over the session key`() {
        assertEquals("conv-1", ContextMeter.keyFor("conv-1", "proj-1"))
    }

    @Test
    fun `a blank meter key falls back to the session key`() {
        assertEquals("proj-1", ContextMeter.keyFor("", "proj-1"))
        assertEquals("proj-1", ContextMeter.keyFor(null, "proj-1"))
    }

    @Test
    fun `a missing key is empty, never null`() {
        assertEquals("", ContextMeter.keyFor(null, null))
    }

    @Test
    fun `a measurement is found only under the key it was filed with`() {
        val segments = ContextMeter.Segments(systemChars = 400, messageChars = 400)
        ContextMeter.record(ContextMeter.keyFor("conv-2", "proj-2"), segments, windowTokens = 1000)
        assertNotNull("the conversation that sent must find its own report",
            ContextMeter.latestFor("conv-2"))
        assertNull("a different conversation must not see it",
            ContextMeter.latestFor("proj-2"))
    }

    @Test
    fun `the app files the meter under the conversation id`() {
        // Guard: this single line is what makes the panel move. Removing it silently restores the
        // original defect, so the build fails instead.
        val session = File("src/main/java/com/codespace/ide/chat/panel/ChatSession.kt")
        if (!session.isFile) return // module-relative layout differs in some checkouts
        val text = session.readText()
        assert(text.contains("meterKey = conversationId")) {
            "ChatSession must pass meterKey = conversationId, or the context panel stays at zero"
        }
    }
}
