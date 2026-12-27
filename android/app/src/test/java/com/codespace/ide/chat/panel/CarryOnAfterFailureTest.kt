package com.codespace.ide.chat.panel

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-27 (owner's device log: several runs, each stopping at the second step). The old rule only
 * continued a silent stop when a todo board had open steps, so a copilot that never wrote a board
 * stopped for good right after a failed call.
 */
class CarryOnAfterFailureTest {

    @Test
    fun aStopRightAfterAFailedToolIsContinuedEvenWithNoBoard() {
        val d = AgentToolWire.decide(
            mode = ChatMode.AGENT,
            reply = "I could not unpack it.",
            round = 2,
            lastToolFailed = true,
        )
        assertTrue("a stop over a failed call is not an answer", d is ToolDecision.Incomplete)
        assertTrue("and it is worded as a stop, not a false done", (d as ToolDecision.Incomplete).silentStop)
    }

    @Test
    fun aCleanStopWithNoFailureIsStillAnAnswer() {
        val d = AgentToolWire.decide(
            mode = ChatMode.AGENT,
            reply = "The file is there and here is what it contains.",
            round = 2,
            lastToolFailed = false,
        )
        assertTrue(d is ToolDecision.Answer)
    }
}
