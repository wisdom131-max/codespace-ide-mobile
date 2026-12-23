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
        // 2026-12-23: 1,000 -> 2,500. The owner ordered Codex's memory decision boundary and its
        // citation protocol as rules in every mode; both live in this block. The real budget is the
        // prompt cap (moved deliberately in the same change), and this stays a tripwire so a future
        // rule cannot arrive by accident.
        assertTrue("ported rules grew to " + ChatModePrompts.PORTED_RULES.length,
            ChatModePrompts.PORTED_RULES.length < 2_500)
    }

    /**
     * OWNER REPORT (2026-12-04): "doesn't save stuff unless I ask him to". Nothing in the instruction
     * ever told the model to persist its own work, so it only did so when told. Rule 5 is that gap
     * closed in one line: the checkpoint and the facts store already exist and are already injected,
     * what was missing was the instruction to USE them without being asked.
     */
    @Test
    fun theModesThatCanWriteSaveWithoutBeingAsked() {
        for (mode in ChatMode.entries) {
            val text = ChatModePrompts.instruction(mode)
            // 2026-12-06: the clause used to say "Save as you go ... when it is listed", which the
            // model could not act on because memory was core in no mode. It now names the
            // situation, the tool and what not to save.
            assertTrue(mode.name, text.contains("record it with save_memory without being asked"))
            // The rule must name the mechanism: a capability that is available but not described in
            // the instruction is treated as unimplemented.
            assertTrue(mode.name, text.contains("save_memory"))
        }
        // 2026-12-07: Ask can reach save_memory now, so it carries the same rule. The old assertion
        // that Ask must NOT name it existed only while the tool was unreachable there.
        assertTrue(ChatMode.ASK.name,
            ChatModePrompts.instruction(ChatMode.ASK).contains("read_memory"))
    }

    /**
     * The examples block is a budget decision as much as a prompt one: it is paid for on every Edit
     * and Agent send. This pins its size so a future edit has to notice the cost, and pins its
     * absence from Ask, whose fixed text is already close to its cap.
     */
    @Test
    fun canonicalExamplesArePresentOnlyWhereTheyCanBeAfforded() {
        val examples = ChatModePrompts.EXAMPLES
        assertTrue("examples must be under 500 chars, was " + examples.length, examples.length < 500)
        for (mode in listOf(ChatMode.EDIT, ChatMode.AGENT)) {
            assertTrue(mode.name + " must carry the examples", ChatModePrompts.instruction(mode).contains(examples))
        }
        assertTrue(
            "Ask must not carry the examples: its cap has no room for them",
            !ChatModePrompts.instruction(ChatMode.ASK).contains(examples),
        )
    }

    /**
     * The examples must not contradict the write rule they sit beside: Edit stages a write for
     * review, so "call the write tool" there is a proposal, and the text says so above.
     */
    @Test
    fun theExamplesDoNotClaimAWriteIsApplied() {
        val examples = ChatModePrompts.EXAMPLES
        assertTrue(examples.contains("tool result is the only evidence"))
        assertTrue(!examples.contains("saved") && !examples.contains("applied"))
    }

    // ── 2026-12-07 (VS Code prompt stack, read at 133ed4ce): three drift controls ──────────────
    // VS Code states these in its instruction; Hermes and OpenClaw enforce the same outcomes in
    // code (repetition_guard, RunawayStreamWatch, estop). This app already refuses a repeated call
    // through TurnCallLedger and verifies before retrying through SideEffectRecovery, so the model
    // was reaching the right outcome without being told the rule. These assert it is now told.

    @Test
    fun everyModeStatesTheReadBudget() {
        for (mode in ChatMode.values()) {
            assertTrue(mode.name + " must state the read budget",
                ChatModePrompts.instruction(mode).contains("ask again with the offset"))
        }
    }

    /**
     * 2026-12-18 (owner): "anytime the copilot starts working he stops halfway through and needs a
     * follow up message to continue". The old rule capped three failed attempts and told it to stop
     * and ask, which it applied to whole tasks. The cap stays, because a loop is still a loop; what
     * changed is that a stuck STEP no longer licenses abandoning the request.
     */
    @Test
    fun everyModeCapsTheSameCallWithoutAbandoningTheTask() {
        for (mode in ChatMode.values()) {
            val text = ChatModePrompts.instruction(mode)
            assertTrue(mode.name + " must cap a repeated call", text.contains("SAME call"))
            assertTrue(mode.name + " must say the task continues",
                text.contains("do the rest") || text.contains("carry on"))
            assertFalse(mode.name + " must not license abandoning the task",
                text.contains("instead of trying a fourth"))
        }
    }

    @Test
    fun everyModeForbidsAnAmbiguousTodo() {
        for (mode in ChatMode.values()) {
            assertTrue(mode.name + " must forbid an ambiguous todo",
                ChatModePrompts.instruction(mode).contains("unchecked or ambiguous"))
        }
    }
}
