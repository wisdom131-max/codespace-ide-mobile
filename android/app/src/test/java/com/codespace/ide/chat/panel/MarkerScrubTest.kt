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
    fun anExplanationKeepsItsSubject() {
        // 2026-12-28 (owner: "what if I ask for something like that like an explanation... and he
        // strips it off"). A fenced example and a sentence ABOUT the marker are his subject, so they
        // survive. Only a declaration, which stands alone, is noise.
        val fenced = "Write it like this:\n```\n<task_complete/>\n```\nThat is all."
        assertTrue("a fenced example survives", AgentToolWire.scrubMarkers(fenced).contains("<task_complete/>"))

        val prose = "The task_complete flag is a marker I no longer print."
        assertTrue("prose about it survives", AgentToolWire.scrubMarkers(prose).contains("task_complete"))

        val inline = "Call it `task_complete` when you are done."
        assertTrue("an inline span survives", AgentToolWire.scrubMarkers(inline).contains("task_complete"))
    }

    @Test
    fun aDeclarationOnItsOwnLineIsRemovedButTheAnswerStays() {
        val shown = AgentToolWire.scrubMarkers("The build is green.\ntask_complete\n")
        assertEquals("The build is green.", shown)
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
        val reply = "The task_complete flag is a marker I no longer print."
        assertEquals("a sentence about the marker is prose, so it is untouched", reply, AgentToolWire.scrubMarkers(reply))
    }
}
