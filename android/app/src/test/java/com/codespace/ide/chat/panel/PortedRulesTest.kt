package com.codespace.ide.chat.panel

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REQUEST (2026-12-04): four rules ported from the reference instruction after verifying each
 * was absent here. A rule the prompt does not carry is not implemented, so this pins the text into
 * every mode rather than trusting that it was added once.
 */
class PortedRulesTest {

    private val modes = ChatMode.entries

    @Test
    fun everyModeCarriesTheRecallRuleAndNamesTheTools() {
        for (mode in modes) {
            val text = ChatModePrompts.instruction(mode)
            assertTrue(mode.name + " must forbid asking for a repeat", text.contains("repeat something already said"))
            assertTrue(mode.name + " must name recall_context", text.contains("recall_context"))
            assertTrue(mode.name + " must name search_conversation", text.contains("search_conversation"))
        }
    }

    @Test
    fun everyModeForbidsClaimingWhatAToolDidNotConfirm() {
        for (mode in modes) {
            assertTrue(mode.name, ChatModePrompts.instruction(mode).contains("a tool did not confirm"))
        }
    }

    @Test
    fun everyModeRequiresReportingAFailure() {
        for (mode in modes) {
            val text = ChatModePrompts.instruction(mode)
            assertTrue(mode.name + " must forbid a silent retry", text.contains("do not silently"))
            assertTrue(mode.name + " must ask what will be tried", text.contains("what you will try instead"))
        }
    }

    @Test
    fun everyModeLeadsWithTheResult() {
        for (mode in modes) {
            assertTrue(mode.name, ChatModePrompts.instruction(mode).contains("Lead with the result"))
        }
    }

    @Test
    fun theConstraintsStayLastSoTheyAreNotBuried() {
        for (mode in modes) {
            val text = ChatModePrompts.instruction(mode)
            assertTrue(mode.name, text.trimEnd().endsWith(ChatModePrompts.constraints(mode).trimEnd()))
        }
    }

    @Test
    fun thePortedBlockStaysSmall() {
        // Every character is charged to every send. This is a tripwire, not a target.
        assertTrue("ported rules grew to " + ChatModePrompts.PORTED_RULES.length,
            ChatModePrompts.PORTED_RULES.length < 700)
    }
}
