package com.codespace.ide.chat.panel

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): "I could ask 'read my mail' he should know what to do". A service named in
 * plain words must reach the connector trio, and a request about ordinary work must not, because a
 * false positive costs a real tool its slot.
 */
class ConnectorIntentTest {

    @After
    fun reset() {
        ToolLoadout.resetToDefault()
    }

    private fun offered(mode: ChatMode, request: String): Set<String> =
        ToolOffer.plan(mode, request).names.toSet()

    @Test
    fun `plain service words reach the connector tools in agent mode`() {
        for (request in listOf(
            "read my latest mail",
            "check my email for the invoice",
            "what is on my calendar tomorrow",
            "add a row to my sheets",
            "post this in slack",
        )) {
            assertTrue(
                "connector tools must be offered for: $request",
                offered(ChatMode.AGENT, request).any { it == "use_connector" || it == "list_connectors" },
            )
        }
    }

    @Test
    fun `ordinary work does not drag the connectors in`() {
        for (request in listOf(
            "commit this change and push it",
            "rename the function and run the tests",
            "why does the build fail",
        )) {
            assertFalse(
                "connector tools must not take a slot for: $request",
                offered(ChatMode.AGENT, request).contains("use_connector"),
            )
        }
    }

    @Test
    fun `the rule tells the copilot a service name is a connector request`() {
        val text = ChatModePrompts.instruction(ChatMode.AGENT)
        assertTrue("the rule must name list_connectors", text.contains("list_connectors"))
        assertTrue("the rule must forbid claiming unavailability", text.contains("Never claim a connector tool is unavailable"))
        assertTrue("the rule must cover a finished sign-in", text.contains("After a sign-in finishes"))
    }
}
