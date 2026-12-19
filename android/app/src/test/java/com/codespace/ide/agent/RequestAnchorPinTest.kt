package com.codespace.ide.agent

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E2 (2026-12-19). Owner: "when I say continue he doesn't know what to continue".
 *
 * The anchor was written on every send and never read: block() returned a second copy of the
 * orientation paragraph instead of the ask. So the pin existed, was tested, and never reached the
 * model. These tests assert what the model is actually given.
 */
class RequestAnchorPinTest {

    @After fun clean() = RequestAnchor.clear()

    @Test
    fun theAskIsInTheBlockTheModelReceives() {
        RequestAnchor.anchor("add the Slack connector and prove it works")
        val block = RequestAnchor.block()
        assertTrue("the ask must be sent, not just stored", block.contains("add the Slack connector"))
        assertTrue(block.contains("THE ASK, PINNED"))
    }

    @Test
    fun whatIsAlreadyDoneIsSentSoAContinueDoesNotStartOver() {
        RequestAnchor.anchor("unzip 1.zip into the project root")
        RequestAnchor.note("zip_list", JSONObject("""{"path":"1.zip"}"""))
        RequestAnchor.note("run_command", JSONObject("""{"command":"unzip 1.zip"}"""))
        val block = RequestAnchor.block()
        assertTrue(block.contains("Already done this turn"))
        assertTrue(block.contains("zip_list"))
        assertTrue(block.contains("run_command"))
        assertTrue(block.contains("Do not repeat a step that is listed as done"))
    }

    @Test
    fun noAskMeansNoBlockSoThePromptIsUnchangedBeforeASend() {
        assertTrue(RequestAnchor.block().isEmpty())
    }

    @Test
    fun theOrientationParagraphIsNotPaidForTwice() {
        // Orientation.block() carries WHERE THINGS ARE. The anchor used to carry a second copy, and
        // both were appended to every Agent prompt.
        RequestAnchor.anchor("build the app")
        assertFalse(RequestAnchor.block().contains("WHERE THINGS ARE"))
        assertTrue(Orientation.block().contains("WHERE THINGS ARE"))
    }

    @Test
    fun aConfirmationStillPinsTheRealAskAndItsProgress() {
        RequestAnchor.anchor("set up the Figma connector")
        RequestAnchor.note("list_connectors", JSONObject("{}"))
        RequestAnchor.anchor("continue")
        val block = RequestAnchor.block()
        assertTrue(block.contains("set up the Figma connector"))
        assertTrue(block.contains("list_connectors"))
    }
}
