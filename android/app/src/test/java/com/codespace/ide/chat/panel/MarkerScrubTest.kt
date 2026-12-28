package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-28 (owner: "sometimes the copilot leaks task complete out in the chat").
 *
 * Recognising a declaration and showing the marker were the same narrow test, so every shape the
 * test rejected stayed in the reply. These pin the separation: the reader never sees the marker,
 * and the decision is untouched.
 */
class MarkerScrubTest {

    @Test
    fun theBareMarkerIsRemovedWhereverItSits() {
        assertEquals("The build is green.", AgentToolWire.scrubMarkers("The build is green. task_complete"))
        assertEquals("The build is green.", AgentToolWire.scrubMarkers("task_complete\nThe build is green."))
        assertEquals("All tests pass.", AgentToolWire.scrubMarkers("All tests pass. <task_complete>"))
        assertEquals("All tests pass.", AgentToolWire.scrubMarkers("All tests pass. [task complete]"))
    }

    @Test
    fun aFencedExampleIsStillRemovedFromWhatHeReads() {
        val shown = AgentToolWire.scrubMarkers("Write it like this:\n```\n<task_complete/>\n```\nThat is all.")
        assertFalse("the marker never reaches the reader", shown.contains("task_complete"))
        assertTrue(shown.contains("That is all."))
    }

    @Test
    fun ordinaryProseIsLeftExactlyAsItWas() {
        val prose = "The task is complete and the build is green."
        assertEquals(prose, AgentToolWire.scrubMarkers(prose))
    }

    @Test
    fun anEmptyOrBlankReplyStaysBlank() {
        assertEquals("", AgentToolWire.scrubMarkers(""))
        assertEquals("", AgentToolWire.scrubMarkers("   \n "))
    }

    @Test
    fun theDecisionStillComesFromTheNarrowTrailingTest() {
        // Mid-sentence is prose for the DECISION (no refusal, no continuation), but never shown.
        val shown = AgentToolWire.scrubMarkers("The task_complete flag is a marker I no longer print.")
        assertFalse(shown.contains("task_complete"))
        assertTrue("the sentence survives", shown.contains("flag is a marker I no longer print"))
    }
}
