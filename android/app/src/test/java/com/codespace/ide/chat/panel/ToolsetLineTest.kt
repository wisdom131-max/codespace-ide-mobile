package com.codespace.ide.chat.panel

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REPORT (2026-12-04): asked how many tools it had loaded, the copilot answered 30, 12 and 21
 * - the design targets - instead of the tools it was actually given.
 *
 * The prompt now states its own count in one line and says that line is the answer. These cases
 * measure the assembled prompt, so they fail if the line goes missing, if the count drifts from the
 * offer, or if the target is ever what gets stated.
 */
class ToolsetLineTest {

    private val modes = listOf(ChatMode.ASK, ChatMode.EDIT, ChatMode.AGENT)
    private val stated = Regex("Tool set for this task: (?:all )?(\\d+)")

    @After
    fun cleanUp() {
        ToolLoadout.clear()
    }

    private fun promptFor(mode: ChatMode, request: String = "add a button to the panel"): Pair<String, Int> {
        ToolLoadout.clear()
        ToolLoadout.beginTask(mode)
        val offered = ToolOffer.plan(mode, request).names
        val prompt = ChatInstructions.build(mode, true, offered, "", "", emptySet(), "")
        return prompt to offered.size
    }

    @Test
    fun everyModeStatesItsExactToolCount() {
        for (mode in modes) {
            val (prompt, count) = promptFor(mode)
            val match = stated.find(prompt)
            assertNotNull("no tool set line in " + mode.name, match)
            assertEquals(mode.name, count, match!!.groupValues[1].toInt())
        }
    }

    @Test
    fun theStatedCountIsTheOfferNotTheTarget() {
        for (mode in modes) {
            val (prompt, count) = promptFor(mode)
            val match = stated.find(prompt)!!
            val said = match.groupValues[1].toInt()
            assertEquals(mode.name, count, said)
            // The target is the ceiling, never the answer: stating it would repeat the bug.
            assertTrue(mode.name + " stated the target " + ToolMetaIndex.target(mode) +
                " as its count", said <= ToolMetaIndex.target(mode))
        }
    }

    @Test
    fun theLineNamesItselfAsTheAnswer() {
        for (mode in modes) {
            val (prompt, _) = promptFor(mode)
            assertTrue(mode.name, prompt.contains("answer from this line"))
        }
    }

    @Test
    fun noToolSetLineWithoutTools() {
        // Ask with tools off is the voice path: nothing is offered, so nothing may be claimed.
        val prompt = ChatInstructions.build(ChatMode.ASK, false, emptyList(), "", "", emptySet(), "")
        assertTrue(prompt.contains("Tool set for this task").not())
    }
}
