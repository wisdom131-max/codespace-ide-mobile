package com.codespace.ide.chat.panel

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-02 (owner: "this is not for only web search it's for all"). A turn that ran ANY tool and
 * then announced it was waiting left the loop as a finished answer, which is how a successful
 * web_fetch ended a turn with the result only in the thinking tree and the copilot explaining it was
 * "waiting for direction". OpenHands allows waiting only after an actual ask
 * (conversation/goal/controller.py:96 GoalAsked); this is that rule for the sentences a pausing
 * model writes.
 */
class StopWithNothingTest {

    @Test
    fun aStopThatAnnouncesItIsWaitingContinues() {
        val d = AgentToolWire.decide(
            ChatMode.AGENT, "I fetched the article. I am waiting for your next instruction.",
            round = 2,
        )
        assertTrue("a pause after a tool is not an answer, got " + d::class.simpleName,
            d is ToolDecision.Incomplete)
        d as ToolDecision.Incomplete
        assertTrue("it must be worded as a stop", d.silentStop)
        assertTrue("and say what to do", d.reason.contains("present what the tool returned"))
    }

    @Test
    fun aPauseThatAsksAQuestionIsDelivered() {
        val d = AgentToolWire.decide(
            ChatMode.AGENT, "I can summarise it or extract the version. Which do you want?",
            round = 2,
        )
        assertTrue("a real ask must be delivered, got " + d::class.simpleName,
            d is ToolDecision.Answer)
    }

    @Test
    fun aCompletionIsNotTreatedAsAPause() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "All tests pass.", round = 2)
        assertTrue("a completion is an answer, got " + d::class.simpleName,
            d is ToolDecision.Answer)
    }

    @Test
    fun aPauseWithNoToolRunIsUntouched() {
        val d = AgentToolWire.decide(ChatMode.AGENT, "I am waiting for your next instruction.", round = 1)
        assertTrue("no tool ran, so nothing is held up, got " + d::class.simpleName,
            d is ToolDecision.Answer)
    }

    @Test
    fun askModeIsExempt() {
        val d = AgentToolWire.decide(ChatMode.ASK, "Waiting for your next instruction.", round = 2)
        assertTrue("Ask never continues, got " + d::class.simpleName, d is ToolDecision.Answer)
    }
}
