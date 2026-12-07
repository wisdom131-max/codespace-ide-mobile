package com.codespace.ide.agent.facts

import com.codespace.ide.chat.panel.ChatModePrompts
import com.codespace.ide.chat.panel.ToolMetaIndex
import com.codespace.ide.chat.panel.ToolRegistry
import com.codespace.ide.chat.panel.ChatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-06 - the two halves of "memory has only remembered 3 things": who may be kept without a
 * second ask, and whether the copilot is told that saving is its job.
 */
class MemoryPromotionTest {

    private fun decide(text: String, kind: MemoryExtraction.Kind, scope: FactScope = FactScope.USER) =
        MemoryPromotion.decide(text, kind.name, scope)

    @Test
    fun aStatedPreferenceIsKeptWithoutAsking() {
        assertEquals(
            MemoryPromotion.Decision.AUTO_ACCEPT,
            decide("I prefer tabs over spaces in this project.", MemoryExtraction.Kind.PREFERENCE),
        )
    }

    @Test
    fun aStatedRuleIsKeptWithoutAsking() {
        assertEquals(
            MemoryPromotion.Decision.AUTO_ACCEPT,
            decide("Always run the full suite before pushing.", MemoryExtraction.Kind.RULE),
        )
    }

    @Test
    fun aStatedDecisionIsKeptWithoutAsking() {
        assertEquals(
            MemoryPromotion.Decision.AUTO_ACCEPT,
            decide("We decided to use Room for the local cache.", MemoryExtraction.Kind.DECISION),
        )
    }

    @Test
    fun aProjectStatementStillWaitsForAHuman() {
        // It can go stale and then mislead another repository, so it is not auto-kept.
        assertEquals(
            MemoryPromotion.Decision.REVIEW,
            decide("The project uses Kotlin and Gradle.", MemoryExtraction.Kind.PROJECT_CONTEXT),
        )
    }

    @Test
    fun aProjectScopedCandidateStillWaitsForAHuman() {
        assertEquals(
            MemoryPromotion.Decision.REVIEW,
            decide("I prefer tabs over spaces in this project.", MemoryExtraction.Kind.PREFERENCE, FactScope.PROJECT),
        )
    }

    @Test
    fun aQuestionIsNeverKeptAsAFact() {
        assertEquals(
            MemoryPromotion.Decision.REVIEW,
            decide("Do I prefer tabs or spaces?", MemoryExtraction.Kind.PREFERENCE),
        )
    }

    @Test
    fun anUnknownKindIsReviewedRatherThanGuessed() {
        assertEquals(MemoryPromotion.Decision.REVIEW, MemoryPromotion.decide("I prefer tabs over spaces.", "NONSENSE", FactScope.USER))
    }

    @Test
    fun textOutsideTheExtractionBoundsIsReviewed() {
        assertEquals(MemoryPromotion.Decision.REVIEW, decide("too short", MemoryExtraction.Kind.PREFERENCE))
    }

    // ── the prompt half ──────────────────────────────────────────────────────

    @Test
    fun everyModeIsToldHowToCheckWhatIsAlreadyKnown() {
        for (mode in ChatMode.entries) {
            val p = ChatModePrompts.instruction(mode)
            assertTrue(
                mode.name + " must name how to check what is already known",
                p.contains("read_memory") || p.contains("memory_search"),
            )
        }
    }

    @Test
    fun theActionModesAreToldWhenToSaveAndWhatNotToSave() {
        for (mode in listOf(ChatMode.EDIT, ChatMode.AGENT)) {
            val p = ChatModePrompts.instruction(mode)
            assertTrue(mode.name + " must name save_memory", p.contains("save_memory"))
            assertTrue(mode.name + " must say what not to save", p.contains("Do not save questions"))
        }
    }

    @Test
    fun noModeIsToldToCallAToolItCannotReach() {
        // The rule and the reachability must agree in BOTH directions: a named tool must be
        // offerable, and a mode that can save must be told that saving is its job.
        for (mode in ChatMode.entries) {
            val names = ChatModePrompts.instruction(mode).contains("save_memory")
            val reachable = ToolRegistry.allows(mode, "save_memory")
            assertTrue(
                mode.name + " names save_memory=" + names + " but reachable=" + reachable,
                names == reachable,
            )
        }
    }

    @Test
    fun theMemoryWriteIsCoreWhereItIsOffered() {
        // The old rule said "when it is listed", and memory was core in no mode, so it usually was
        // not listed. A rule the model cannot act on is not a rule.
        for (mode in ChatMode.entries) {
            assertTrue(
                mode.name + " must offer save_memory as core",
                ToolMetaIndex.core(mode).contains("save_memory"),
            )
            assertTrue(
                mode.name + " must expose save_memory at all",
                ToolRegistry.allows(mode, "save_memory"),
            )
        }
    }
}
