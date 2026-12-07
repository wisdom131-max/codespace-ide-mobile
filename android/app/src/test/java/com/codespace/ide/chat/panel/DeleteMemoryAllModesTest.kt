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
    fun deleteMemoryIsCoreInEveryMode() {
        // Offered-by-relevance is not the same as always reachable; the owner's rule is the latter.
        for (mode in ChatMode.values()) {
            assertTrue(mode.name + " must carry delete_memory in its core set",
                ToolMetaIndex.core(mode).contains("delete_memory"))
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
