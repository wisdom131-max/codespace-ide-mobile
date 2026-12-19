package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A3/A10 (2026-12-19, owner: "collapse the instruction sources into one place, delete the duplicates
 * and the ones that contradict each other").
 *
 * The defect this pins shut: the rule numbers used to be typed by hand in six blocks, and they
 * collided. Ask mode sent "(1)..(7)" and then "(5) Memory", "(6) Research", "(7) Connectors", so
 * "rule 6" meant two different things in one prompt. The numbers are generated now, and this test
 * is the mechanism that keeps them generated: any hand-typed number shows up immediately as a
 * duplicate or a gap.
 */
class RuleNumberingTest {

    private val modes = ChatMode.entries

    private fun numbers(text: String): List<Int> =
        Regex("""\((\d+)\) """).findAll(text).map { it.groupValues[1].toInt() }.toList()

    @Test
    fun everyModeNumbersItsRulesOnceFromOneWithNoGaps() {
        for (mode in modes) {
            val found = numbers(ChatModePrompts.instruction(mode))
            assertTrue(mode.name + " must carry numbered rules", found.isNotEmpty())
            assertEquals(
                mode.name + " rule numbers must be 1..n in order, found " + found,
                (1..found.size).toList(),
                found,
            )
        }
    }

    @Test
    fun noRuleIsStatedTwiceInOnePrompt() {
        for (mode in modes) {
            val text = ChatModePrompts.instruction(mode)
            // The sentence that used to appear twice: once in the always block and once at the end
            // of the connector block.
            // The two halves of this rule live in one rule on purpose (see ALWAYS), so each half is
            // counted by its own wording: what must not happen is the same half stated twice, once
            // in the always block and once at the end of another block.
            assertEquals(
                mode.name + " must state the no-unconfirmed-claim rule once",
                1,
                Regex("Never claim a result a tool did not confirm").findAll(text).count(),
            )
            assertEquals(
                mode.name + " must state the no-evidence rule once",
                1,
                Regex("Never claim a result you have no tool output for").findAll(text).count(),
            )
            assertEquals(
                mode.name + " must state the forget rule once",
                1,
                Regex("If the user says not to remember").findAll(text).count(),
            )
        }
    }

    @Test
    fun memoryIsInEveryModeAndFilesAndMcpOnlyWhereTheyCanRun() {
        for (mode in modes) {
            val text = ChatModePrompts.instruction(mode)
            assertTrue(mode.name + " must carry memory", text.contains("record it with save_memory"))
            assertTrue(mode.name + " must carry the connector rules", text.contains("Connector approval"))
            if (mode == ChatMode.ASK) {
                assertFalse("Ask runs nothing, so it carries no file rule", text.contains("Ubuntu guest"))
                assertFalse("Ask installs nothing", text.contains("mcp_add_server"))
                assertFalse("Ask has no tool rounds, so no duplicate-reply rules", text.contains("One answer per turn"))
            } else {
                assertTrue(mode.name + " must carry the file rule", text.contains("Ubuntu guest"))
                assertTrue(mode.name + " must carry the MCP rule", text.contains("mcp_add_server"))
                assertTrue(mode.name + " must carry the duplicate-reply rule", text.contains("One answer per turn"))
            }
        }
    }

    @Test
    fun theAlwaysRulesAreInEveryMode() {
        // The numbers sit between the rules now, so the block cannot be matched as one string.
        // Each always-on rule is checked by the phrase that identifies it.
        val signatures = listOf(
            "repeat something already said",
            "a tool did not confirm",
            "what you will try instead",
            "Lead with the result",
            "Read a file once",
            "Three identical failures",
            "Never leave a todo item",
        )
        for (mode in modes) {
            val text = ChatModePrompts.instruction(mode)
            for (signature in signatures) {
                assertTrue(mode.name + " must carry the rule: " + signature, text.contains(signature))
            }
        }
    }

    @Test
    fun agentOnlyRulesStayOutOfAsk() {
        val ask = ChatModePrompts.instruction(ChatMode.ASK)
        val agent = ChatModePrompts.instruction(ChatMode.AGENT)
        assertTrue("Agent is told to look before installing", agent.contains("before installing or building"))
        assertFalse("Ask is not told to run anything first", ask.contains("before installing or building"))
    }
}
