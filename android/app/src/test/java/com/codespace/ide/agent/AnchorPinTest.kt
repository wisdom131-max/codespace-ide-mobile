package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 2026-12-25 (owner: "I ask him a question, he gets stuck, I send hey, and he only remembers the hey
 * and the task_complete, not the stuff before it"). A ping carries no request, so it must continue
 * the ask that is pinned instead of replacing it, and the block must stop telling the model that its
 * own transcript is not the ask.
 */
class AnchorPinTest {

    @Before fun reset() = RequestAnchor.clear()
    @After fun clean() = RequestAnchor.clear()

    @Test
    fun aGreetingKeepsTheAskThatWasBeingWorkedOn() {
        RequestAnchor.anchor("install the rea skills and check the MCP server")
        RequestAnchor.anchor("hey")
        val block = RequestAnchor.block()
        assertTrue(block.contains("install the rea skills and check the MCP server"))
        assertTrue(block.contains("asks for nothing new"))
        assertTrue("the ping itself is named so the model knows what just happened", block.contains("hey"))
    }

    @Test
    fun aRealRequestStillReplacesIt() {
        RequestAnchor.anchor("install the rea skills")
        RequestAnchor.anchor("now fix the stop button")
        val block = RequestAnchor.block()
        assertTrue(block.contains("now fix the stop button"))
        assertFalse(block.contains("install the rea skills"))
        assertFalse(block.contains("asks for nothing new"))
    }

    @Test
    fun aConfirmationStillContinuesIt() {
        RequestAnchor.anchor("install the rea skills")
        RequestAnchor.anchor("yes")
        assertTrue(RequestAnchor.block().contains("install the rea skills"))
    }

    @Test
    fun theBlockNoLongerDismissesTheTranscript() {
        RequestAnchor.anchor("check the skills folder")
        val block = RequestAnchor.block()
        assertFalse(
            "the line that told the model to ignore earlier context is what erased the conversation",
            block.contains("is not the ask"),
        )
        assertTrue(block.contains("The transcript above is the record of this work"))
    }

    @Test
    fun everyPingShapeIsRecognised() {
        listOf("hey", "Hey!", "hello?", "hi there", "you there?", "still there", "good morning",
            "morning", "yo", "sup", "anyone", "?", "...").forEach {
            assertTrue("'$it' asks for nothing new", RequestAnchor.carriesNoAsk(it))
        }
        listOf("check the skills", "hey can you fix the button", "why did it stop", "install rea")
            .forEach { assertFalse("'$it' is a real ask", RequestAnchor.carriesNoAsk(it)) }
    }

    @Test
    fun clearingForgetsBothTheAskAndThePing() {
        RequestAnchor.anchor("install the rea skills")
        RequestAnchor.anchor("hey")
        RequestAnchor.clear()
        assertTrue(RequestAnchor.block().isEmpty())
    }
}
