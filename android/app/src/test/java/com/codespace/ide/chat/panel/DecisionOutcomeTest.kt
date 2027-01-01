package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-01 (owner: his read_diagnostics log showed "TOOL_DECISION FAILED ... verdict=ANSWER", and both
 * he and the copilot read the turn as failed and invented a token cap from it).
 *
 * Codex's rule: a turn is unsuccessful only when it carries an error (protocol.rs:2534-2537). An answer
 * is a successful ending. The old rule here was `decision is Run`, so EVERY normal answer was logged
 * FAILED. These cases pin the corrected contract.
 */
class DecisionOutcomeTest {

    @Test
    fun anAnswerIsASuccess() {
        assertTrue(
            "an answer ends the turn successfully and must never be logged as a failure",
            AgentToolWire.decisionSucceeded(ToolDecision.Answer("the answer")),
        )
    }

    @Test
    fun aToolCallIsASuccess() {
        assertTrue(AgentToolWire.decisionSucceeded(ToolDecision.Run("", emptyList())))
    }

    @Test
    fun aRefusalIsAFailure() {
        assertFalse(AgentToolWire.decisionSucceeded(ToolDecision.Refused("", "not allowed")))
    }

    @Test
    fun anIncompleteIsAFailure() {
        assertFalse(
            AgentToolWire.decisionSucceeded(
                ToolDecision.Incomplete("", "stopped without finishing", silentStop = true),
            ),
        )
    }
}
