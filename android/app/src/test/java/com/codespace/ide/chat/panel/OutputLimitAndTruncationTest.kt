package com.codespace.ide.chat.panel

import com.codespace.ide.engine.FinishReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-31: the two lines that were implemented without a test, now pinned.
 *
 * Both exist because the copilot stopped and never told him: a reply that hit the provider's output
 * limit ended in silence, and a tool result with its middle removed read like a finished document.
 */
class OutputLimitAndTruncationTest {

    @Test
    fun theOutputLimitLineNamesTheReasonAndTheWayForward() {
        val line = ChatSession.outputLimitNotice(FinishReason.OUTPUT_LIMIT)
        assertTrue("names the limit: " + line, line.contains("output limit"))
        assertTrue("names the reason in the provider's own word: " + line, line.contains("output_limit"))
        assertTrue("says what to do next: " + line, line.contains("continue"))
    }

    @Test
    fun aCutToolResultSaysItIsIncompleteAndHowMuchIsMissing() {
        val whole = "a".repeat(100)
        assertEquals("a result inside its ceiling is untouched", whole, com.codespace.ide.agent.AgentTools.trimTo(whole, 200))
        val cut = com.codespace.ide.agent.AgentTools.trimTo("b".repeat(500), 200)
        assertTrue("states incompleteness: " + cut, cut.contains("INCOMPLETE"))
        assertTrue("states the count: " + cut, cut.contains("characters were not returned"))
        assertTrue("forbids treating it as whole: " + cut, cut.contains("Do not treat it as the whole answer"))
        assertTrue("stays inside the ceiling it claims: " + cut.length, cut.length <= 200)
    }
}
