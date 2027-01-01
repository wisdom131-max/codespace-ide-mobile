package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-01 (owner): a stop after a research round that still has evidence missing is not an answer.
 * The gate now continues with the searches the planner worked out, and it reads them from state.
 */
class ResearchStopGateTest {

    @Test
    fun aStopAfterAPartialResearchRoundContinuesWithTheNextSearches() {
        val d = AgentToolWire.decide(
            mode = ChatMode.AGENT,
            reply = "I found one source. Evidence is still incomplete.",
            round = 2,
            researchFollowUps = listOf("rea.tools pricing", "REA github"),
        )
        assertTrue("it is a stop, not a declaration", d is ToolDecision.Incomplete)
        d as ToolDecision.Incomplete
        assertTrue(d.silentStop)
        assertTrue("the searches are given as work", d.reason.contains("rea.tools pricing"))
        assertTrue(d.reason.contains("REA github"))
    }

    @Test
    fun askModeIsStillExempt() {
        val d = AgentToolWire.decide(
            mode = ChatMode.ASK,
            reply = "Here is what I found.",
            round = 2,
            researchFollowUps = listOf("rea.tools pricing"),
        )
        assertTrue("Ask answers questions and never runs the plan", d is ToolDecision.Answer)
    }

    @Test
    fun noResearchStateMeansTheAnswerIsDelivered() {
        val d = AgentToolWire.decide(
            mode = ChatMode.AGENT,
            reply = "Done.",
            round = 2,
        )
        assertTrue(d is ToolDecision.Answer)
    }
}
