package com.codespace.ide.agent.realtime

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24. Codex's three realtime prompt files, consumed: opening rules once, backend rules on
 * every routed utterance, closing rules on the one turn after the session ends.
 */
class RealtimePromptsTest {

    @After
    fun reset() = RealtimePrompts.setActive(false)

    @Test
    fun nothingIsAddedWhileNoVoiceSessionIsOpen() {
        assertEquals("", RealtimePrompts.compose("", ""))
        assertEquals("", RealtimePrompts.block(null))
    }

    @Test
    fun bothRulesRideOneLabelledBlock() {
        val block = RealtimePrompts.compose("opening rules", "backend rules")
        assertTrue(block.contains("<codex_internal_context source=\"realtime\">"))
        assertTrue(block.contains("opening rules"))
        assertTrue(block.contains("backend rules"))
        assertTrue(block.trimEnd().endsWith("</codex_internal_context>"))
    }

    @Test
    fun theOpeningRulesAreSentOncePerSession() {
        RealtimePrompts.setActive(true)
        assertFalse(RealtimePrompts.closingOwed)
        RealtimePrompts.noteUtterance()
        RealtimePrompts.noteUtterance()
        assertEquals(2, RealtimePrompts.routedUtterances)
        RealtimePrompts.setActive(false)
        assertEquals(0, RealtimePrompts.routedUtterances)
    }

    @Test
    fun aSessionThatEndedAfterSpeechOwesExactlyOneClosingTurn() {
        RealtimePrompts.setActive(true)
        RealtimePrompts.noteUtterance()
        RealtimePrompts.setActive(false)
        assertTrue("a session that routed speech owes the closing rules", RealtimePrompts.closingOwed)
        RealtimePrompts.block(null)
        assertTrue(RealtimePrompts.closingOwed)
    }

    @Test
    fun aSessionThatNeverRoutedSpeechOwesNothing() {
        RealtimePrompts.setActive(true)
        RealtimePrompts.setActive(false)
        assertFalse(RealtimePrompts.closingOwed)
        assertEquals("", RealtimePrompts.block(null))
    }

    @Test
    fun settingTheSameStateTwiceChangesNothing() {
        RealtimePrompts.setActive(true)
        RealtimePrompts.noteUtterance()
        RealtimePrompts.setActive(true)
        assertEquals(1, RealtimePrompts.routedUtterances)
    }
}
