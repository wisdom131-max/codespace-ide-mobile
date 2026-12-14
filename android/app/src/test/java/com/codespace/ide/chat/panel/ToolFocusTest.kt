package com.codespace.ide.chat.panel

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): a task that needs only research should not pay for the core set, and the tools
 * must be back for the next message. Nothing is deleted: the narrowed tools stay loadable.
 */
class ToolFocusTest {

    @After
    fun reset() {
        ToolLoadout.resetToDefault()
    }

    private fun offered(request: String): Set<String> =
        ToolOffer.plan(ChatMode.AGENT, request).names.toSet()

    @Test
    fun aResearchOnlyTaskDropsTheCoreToolsItCannotNeed() {
        val offer = offered("we're going to be doing only research for this task so let's get to it")
        assertTrue("web research stays", offer.contains("web_search") || offer.contains("web_fetch"))
        assertFalse("writing must not be offered for research", offer.contains("write_file"))
        assertFalse("running commands must not be offered for research", offer.contains("run_command"))
        assertTrue("the load path must always stay", offer.contains("tool_search"))
    }

    @Test
    fun theNextMessageIsBackToTheNormalSet() {
        val narrowed = offered("only research for this task please")
        assertFalse(narrowed.contains("run_command"))
        val normal = offered("now run the tests and commit this")
        assertTrue("the narrowing must not survive its message", normal.contains("run_command"))
    }

    @Test
    fun anOrdinaryRequestIsNotNarrowed() {
        val offer = offered("add a logout button to the settings screen")
        assertTrue(offer.contains("write_file") || offer.contains("replace_string_in_file"))
    }

    @Test
    fun theNoteSaysTheOfferWasFocused() {
        val plan = ToolOffer.plan(ChatMode.AGENT, "only research for this task")
        assertTrue("the reader must be told why the set shrank",
            plan.note?.contains("Focused offer") == true)
        assertTrue("and that anything can still be loaded",
            plan.note?.contains("tool_search") == true)
    }
}
