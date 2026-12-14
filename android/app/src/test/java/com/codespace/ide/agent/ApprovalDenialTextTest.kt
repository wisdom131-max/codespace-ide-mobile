package com.codespace.ide.agent

import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-14 (owner): the denial sentence must be actionable, not a bare "NOT RUN". */
class ApprovalDenialTextTest {

    @Test
    fun aDeclineTellsTheModelNotToRetry() {
        val text = ApprovalDenialText.forModel("use_connector", false)
        assertTrue("keeps the machine-readable marker", text.startsWith("NOT RUN"))
        assertTrue("names the tool", text.contains("use_connector"))
        assertTrue("says nothing changed", text.contains("nothing changed"))
        assertTrue("calls it consent, not a fault", text.contains("consent decision"))
        assertTrue("forbids the retry", text.contains("do not retry"))
        assertTrue("asks the owner", text.contains("ask how they want to proceed"))
    }

    @Test
    fun aTimeoutReadsDifferentlyFromADecline() {
        val timeout = ApprovalDenialText.forModel("use_connector", true)
        val decline = ApprovalDenialText.forModel("use_connector", false)
        assertTrue(timeout.contains("no answer in 10 minutes"))
        assertTrue(decline.contains("the owner declined"))
        assertTrue("a timeout is still not a retry cue", timeout.contains("do not retry"))
    }

    @Test
    fun theOwnerNoteStaysShort() {
        val note = ApprovalDenialText.forOwner("use_connector", false)
        assertTrue(note.startsWith("Skipped use_connector"))
        assertTrue("the transcript keeps the plain wording", note.contains("you declined"))
        assertTrue("no internal instruction leaks to the owner", !note.contains("do not retry"))
    }
}
