package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-28 (owner: "the permanent fix other projects are actually adopting").
 *
 * The prose declaration is out of the decision path. These pin the consequence: the same evidence
 * decides with the word, without it, and with it printed inside an explanation.
 */
class NoMarkerGateTest {

    private fun decide(reply: String, open: List<String> = emptyList(), round: Int = 2) =
        AgentToolWire.decide(
            mode = ChatMode.EDIT,
            reply = reply,
            round = round,
            openPlanSteps = open,
        )

    @Test
    fun aStopWithAClearBoardIsAnAnswerWithOrWithoutTheWord() {
        val plain = decide("All tests pass.")
        val worded = decide("All tests pass.\ntask_complete")
        assertTrue(plain is ToolDecision.Answer)
        assertTrue("the word adds nothing", worded is ToolDecision.Answer)
        assertEquals((plain as ToolDecision.Answer).text, (worded as ToolDecision.Answer).text)
    }

    @Test
    fun aStopOverAnOpenPlanContinuesEvenWhenTheModelSaysItIsDone() {
        // The old gate needed the model to SAY it was done before the board was consulted, so a model
        // that simply stopped walked out as an answer. Now the board is consulted either way.
        val silent = decide("That should be it.", open = listOf("install rea"))
        val declared = decide("That should be it.\ntask_complete", open = listOf("install rea"))
        assertTrue(silent is ToolDecision.Incomplete)
        assertTrue(declared is ToolDecision.Incomplete)
        assertTrue((silent as ToolDecision.Incomplete).reason.contains("install rea"))
        assertTrue((declared as ToolDecision.Incomplete).reason.contains("install rea"))
    }

    @Test
    fun theWordNoLongerReachesTheReader() {
        val d = decide("All tests pass.\ntask_complete")
        assertFalse((d as ToolDecision.Answer).text.contains("task_complete"))
    }

    @Test
    fun theInstructionNoLongerAsksForIt() {
        val instruction = AgentToolWire.doneInstruction()
        assertFalse("the marker is retired at its source", instruction.contains(AgentToolWire.DONE_TOOL))
        assertTrue("the board is still the thing to check", instruction.contains("todo board"))
        assertTrue("stopping is still allowed", instruction.contains("stop"))
    }
}
