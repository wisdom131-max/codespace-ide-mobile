package com.codespace.ide.chat.panel

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER INSTRUCTION (2026-11-29): a model must look at what it already has, then search, rather than
 * giving up. The offer is lean (Ask 10 of 58, Edit 16 of 92, Agent 25 of 122), so this rule is what
 * makes the unadvertised tools reachable at all.
 */
class ToolDiscoveryRuleTest {

    @Test
    fun `the rule is sent when tools are offered`() {
        val text = ToolDiscovery.suffix(true)
        assertTrue("must tell the model to use what it has first", text.contains("Use the tools you already have"))
        assertTrue("must name the search entry point", text.contains("tool_search"))
        assertTrue("must say how to load what it found", text.contains("load:["))
        assertTrue("must say not to stop after loading", text.contains("Do not stop after loading"))
        assertTrue("must forbid claiming a missing tool without searching",
            text.contains("Never say a capability is unavailable"))
    }

    @Test
    fun `a tool-less turn is never told to search`() {
        assertTrue("no tools offered means no discovery rule", ToolDiscovery.suffix(false).isEmpty())
    }

    @Test
    fun `the rule carries no credentials or paths`() {
        val text = ToolDiscovery.RULE
        assertTrue(!text.contains("http", ignoreCase = true))
        assertTrue(!text.contains("key", ignoreCase = true))
        assertTrue(!text.contains("/storage"))
    }

    /** STAGE C (2026-12-03): the anti-duplicate retry rule must actually be in the prompt. */
    @Test
    fun `the rule forbids retrying a side effect that may already have landed`() {
        val text = ToolDiscovery.RULE
        assertTrue(
            "the prompt must warn that a write, push or send may have succeeded",
            text.contains("check whether it already succeeded"),
        )
        assertTrue(
            "the prompt must say retrying a landed side effect is worse",
            text.contains("worse than reporting it as uncertain"),
        )
    }
}
