package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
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

    /**
     * OWNER REPORT (2026-12-04): "doesn't save stuff unless I ask him to". Nothing in the instruction
     * ever told the model to persist its own work, so it only did so when told. Rule 5 is that gap
     * closed in one line: the checkpoint and the facts store already exist and are already injected,
     * what was missing was the instruction to USE them without being asked.
     */
    @Test
    fun theModesThatCanWriteSaveWithoutBeingAsked() {
        for (mode in listOf(ChatMode.EDIT, ChatMode.AGENT)) {
            val text = ChatModePrompts.instruction(mode)
            assertTrue(mode.name, text.contains("Save as you go"))
            // The rule must name the mechanism: a capability that is available but not described in
            // the instruction is treated as unimplemented.
            assertTrue(mode.name, text.contains("save_memory"))
        }
        // Ask is read-only: a save rule there would contradict its own constraint line, and Ask's
        // prompt sits on the tightest budget, so the rule is deliberately not charged to it.
        assertFalse(ChatMode.ASK.name,
            ChatModePrompts.instruction(ChatMode.ASK).contains("Save as you go"))
    }
}
