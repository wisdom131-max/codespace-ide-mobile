package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-07 (owner: "implement the delete_memory to all"). The requirement is that every mode can
 * recall AND save AND remove memory. delete_memory was the last one left Agent-only, which meant a
 * mode could record a fact it could not take back.
 *
 * These assert the three things that make a tool real here: it is offered, it is described in the
 * instruction (a tool nobody is told about counts as unimplemented in this project), and its
 * description tells the model to read before destroying.
 */
class DeleteMemoryAllModesTest {

    @Test
    fun everyModeOffersDeleteMemory() {
        for (mode in ChatMode.values()) {
            assertTrue(mode.name + " must offer delete_memory",
                ToolRegistry.exposedNames(mode).contains("delete_memory"))
        }
    }

    @Test
    /**
     * OWNER DECISION (2026-12-15): the core keeps only retrieve and save memory, so delete_memory
     * and read_memory load on demand. What must still hold in EVERY mode is that it can be reached,
     * which is what this now asserts instead of core membership.
     */
    fun deleteMemoryIsReachableInEveryMode() {
        for (mode in ChatMode.entries) {
            val plan = ToolOffer.plan(mode, "forget the memory about the build command")
            assertTrue(
                mode.name + " must be able to load delete_memory, got " + plan.names,
                plan.names.contains("delete_memory"),
            )
        }
    }

    @Test
    fun everyModeInstructionNamesIt() {
        for (mode in ChatMode.values()) {
            assertTrue(mode.name + " instruction must name delete_memory",
                ChatModePrompts.instruction(mode).contains("delete_memory"))
        }
    }

    @Test
    fun itsDescriptionSaysToReadFirst() {
        val spec = ToolRegistry.ALL.first { it.name == "delete_memory" }
        assertTrue("must open with when-to-use", spec.description.startsWith("USE THIS"))
        assertTrue("must say to read first", spec.description.contains("read_memory first"))
        assertTrue("must warn there is no undo", spec.description.contains("no undo"))
    }

    @Test
    fun theCoreSetsStillDifferByMode() {
        // A regression guard: making a memory tool core in every mode must not flatten the sets.
        assertTrue(ToolMetaIndex.core(ChatMode.ASK).size < ToolMetaIndex.core(ChatMode.EDIT).size)
        assertTrue(ToolMetaIndex.core(ChatMode.EDIT).size < ToolMetaIndex.core(ChatMode.AGENT).size)
    }
}
