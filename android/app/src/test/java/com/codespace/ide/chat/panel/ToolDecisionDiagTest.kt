package com.codespace.ide.chat.panel

import com.codespace.ide.chat.panel.ChatMode
import org.junit.Assert.assertTrue
import org.junit.Test

/** OWNER RULE (2026-11-28): the boundary must be able to say what it saw, without leaking content. */
class ToolDecisionDiagTest {

    @Test
    fun `a run verdict is named with its call count`() {
        val reply = "<tool_call>{\"name\":\"read_file\",\"arguments\":{\"path\":\"a\"}}</tool_call>"
        val d = AgentToolWire.decide(ChatMode.AGENT, reply, 0, toolsOffered = true)
        val line = AgentToolWire.describeDecision("AGENT", true, reply, d)
        assertTrue("was: " + line, line.contains("verdict=RUN:1"))
        assertTrue("the mode is recorded", line.contains("mode=AGENT"))
        assertTrue("tool support is recorded", line.contains("offered=true"))
    }

    @Test
    fun `prose with no call is recorded as an answer, with its markup count`() {
        val reply = "I'll search that for you now."
        val d = AgentToolWire.decide(ChatMode.AGENT, reply, 0, toolsOffered = true)
        val line = AgentToolWire.describeDecision("AGENT", true, reply, d)
        assertTrue("was: " + line, line.contains("verdict=ANSWER"))
        assertTrue("no markup must be visible as markup=0", line.contains("markup=0"))
    }

    @Test
    fun `a fenced call is recorded with its fence and markup counts`() {
        val reply = "```json\n<tool_call>{\"name\":\"read_file\",\"arguments\":{\"path\":\"a\"}}</tool_call>\n```"
        val d = AgentToolWire.decide(ChatMode.AGENT, reply, 0, toolsOffered = true)
        val line = AgentToolWire.describeDecision("AGENT", true, reply, d)
        assertTrue("was: " + line, line.contains("fences=1"))
        assertTrue("was: " + line, line.contains("markup=1"))
    }

    @Test
    fun `no content ever reaches the diagnostic line`() {
        val secret = "sk-live-do-not-log-this"
        val reply = "Use " + secret + " to read it."
        val d = AgentToolWire.decide(ChatMode.AGENT, reply, 0, toolsOffered = true)
        val line = AgentToolWire.describeDecision("AGENT", true, reply, d)
        assertTrue("the line must carry counts, never the reply", !line.contains(secret))
    }
}
