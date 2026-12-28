package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G32 (2026-12-21). Owner: "the copilot goes on to check the environment and stops several times
 * while I tested it and also I noticed a pattern in the app while he's doing work and the thinking
 * tree shows step 1 then step 2 the work automatically stops and then needs my follow up message".
 *
 * The gate only ever caught a model that SAID it was done. A model that simply stopped talking left
 * the loop as an answer, with the plan board still open, so the owner had to type "continue".
 */
class SilentStopGateTest {

    private val openPlan = listOf("run the build", "fix what it reports")

    @Test
    fun aStopMidWorkWithOpenStepsIsNotAnAnswer() {
        val d = AgentToolWire.decide(
            ChatMode.AGENT,
            "Step 1 is done and step 2 is done. Next I will run the tests.",
            round = 3,
            openPlanSteps = openPlan,
        )
        assertTrue("a silent stop over an open plan must continue, got " + d::class.simpleName,
            d is ToolDecision.Incomplete)
        d as ToolDecision.Incomplete
        assertTrue("it must be worded as a stop, not a false declaration", d.silentStop)
        assertTrue("the reason must name the open steps", d.reason.contains("run the build"))
        assertTrue("the reason must name the other step too", d.reason.contains("fix what it reports"))
    }

    @Test
    fun aQuestionThatRanNoToolIsStillAnswered() {
        // round 1 means no tool has run this turn, so this is an answer, not a stop.
        val d = AgentToolWire.decide(
            ChatMode.AGENT,
            "The build is configured in build.gradle.kts.",
            round = 1,
            openPlanSteps = openPlan,
        )
        assertTrue("a plain answer must be delivered, got " + d::class.simpleName, d is ToolDecision.Answer)
    }

    @Test
    fun askIsNeverTurnedIntoAContinuation() {
        // A board left over from earlier work must not make a read-and-answer keep going.
        val d = AgentToolWire.decide(
            ChatMode.ASK,
            "That file defines a Notes class.",
            round = 3,
            openPlanSteps = openPlan,
        )
        assertTrue("Ask must still answer, got " + d::class.simpleName, d is ToolDecision.Answer)
    }

    @Test
    fun aStopWithNothingOpenIsAnAnswer() {
        val d = AgentToolWire.decide(
            ChatMode.AGENT,
            "Everything you asked for is done.",
            round = 4,
            openPlanSteps = emptyList(),
        )
        assertTrue("no plan means nothing to hold it to, got " + d::class.simpleName,
            d is ToolDecision.Answer)
    }

    @Test
    fun theWordNoLongerChangesHowAStopIsTreated() {
        // 2026-12-28: this used to assert that a DECLARATION was worded differently from a silent
        // stop. There is no such difference any more - the declaration is not read at all - so the
        // assertion that matters is that the two are identical, which is what this now pins.
        val declared = AgentToolWire.decide(
            ChatMode.AGENT,
            "All done.<tool_call>{\"name\":\"task_complete\",\"arguments\":{}}</tool_call>",
            round = 3,
            openPlanSteps = openPlan,
        )
        val silent = AgentToolWire.decide(
            ChatMode.AGENT,
            "All done.",
            round = 3,
            openPlanSteps = openPlan,
        )
        assertTrue(declared is ToolDecision.Incomplete)
        assertTrue(silent is ToolDecision.Incomplete)
        assertEquals(
            "the evidence decides, so the word makes no difference",
            (silent as ToolDecision.Incomplete).reason,
            (declared as ToolDecision.Incomplete).reason,
        )
    }

    @Test
    fun realWorkIsStillRun() {
        val d = AgentToolWire.decide(
            ChatMode.AGENT,
            "Reading it.<tool_call>{\"name\":\"read_file\",\"arguments\":{\"path\":\"/tmp/a.kt\"}}</tool_call>",
            round = 3,
            openPlanSteps = openPlan,
        )
        assertTrue("a call must still run, got " + d::class.simpleName, d is ToolDecision.Run)
        assertEquals(1, (d as ToolDecision.Run).calls.size)
    }

    @Test
    fun aBlankReplyIsStillEmpty() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "   ", round = 3, openPlanSteps = openPlan)
        assertTrue("blank is its own case, got " + d::class.simpleName, d is ToolDecision.Empty)
    }
}
