package com.codespace.ide.chat.panel

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-25 (owner: "exactly Codex's shape"). Codex never parses a word to decide a turn ended, and
 * a model that stops without saying "done" leaves exactly the same failed step behind. The gate that
 * refuses a finish over a step whose own tool result failed is therefore judged on the evidence, not
 * on a declaration.
 */
class DoneEvidenceGateTest {

    @Test
    fun aFailedStepIsRefusedEvenWhenTheModelNeverSaidDone() {
        val d = AgentToolWire.decide(
            mode = ChatMode.AGENT,
            reply = "The skills are installed and everything is in place.",
            round = 2,
            openPlanSteps = emptyList(),
            unsupportedDoneSteps = listOf("install the rea skills"),
        )
        assertTrue("expected a refusal, got $d", d is ToolDecision.Incomplete)
        assertTrue((d as ToolDecision.Incomplete).reason.contains("install the rea skills"))
    }

    @Test
    fun anOrdinaryAnswerOverAFailedToolStillLands() {
        val d = AgentToolWire.decide(
            mode = ChatMode.AGENT,
            reply = "That file is not in the project, so there is nothing to open.",
            round = 2,
            lastToolFailed = true,
        )
        assertTrue("a plain answer must not be refused by evidence it does not have", d is ToolDecision.Answer)
    }

    @Test
    fun aCleanFinishIsAnAnswer() {
        val d = AgentToolWire.decide(
            mode = ChatMode.AGENT,
            reply = "Done: the build is green and pushed.",
            round = 2,
            unsupportedDoneSteps = emptyList(),
        )
        assertTrue(d is ToolDecision.Answer)
    }

    @Test
    fun askModeStillJustAnswers() {
        val d = AgentToolWire.decide(
            mode = ChatMode.ASK,
            reply = "The skills folder is empty, so nothing is installed.",
            round = 2,
            unsupportedDoneSteps = listOf("install the rea skills"),
        )
        assertTrue("a question must not be turned into a continuation", d is ToolDecision.Answer)
    }
}
