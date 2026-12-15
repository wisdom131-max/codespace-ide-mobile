package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER DECISION (2026-12-03): a mode may admit more than one request-specific tool.
 * Ask was capped at one (core 9 / target 10) and now admits three; Edit and Agent admit six.
 * 2026-12-07: save_memory moved into ASK_CORE, so Ask moved by one; Edit and Agent are unchanged.
 */
class ToolOfferAllowanceTest {

    @Test
    fun everyModeGetsTheOwnersAllowance() {
        // 2026-12-07 (delete_memory): every core set moved by one; the extras did not change.
        // 2026-12-15 (owner): Ask gained memory_search, read_memory and list_connectors, so every
        // core moved by three. The extras did not change: still 3 / 6 / 6.
        assertEquals("Ask: 15 core + 3", 18, ToolMetaIndex.target(ChatMode.ASK))
        assertEquals("Edit: 21 core + 6", 27, ToolMetaIndex.target(ChatMode.EDIT))
        assertEquals("Agent: 30 core + 6", 36, ToolMetaIndex.target(ChatMode.AGENT))
    }

    @Test
    fun askAdmitsTwoRequestedToolsInOneTurn() {
        val core = ToolMetaIndex.core(ChatMode.ASK).toSet()
        val plan = ToolOffer.plan(ChatMode.ASK, "look inside the zip archive and read the csv file")
        val extras = plan.names.filterNot { it in core }
        assertTrue(
            "Ask must admit more than one request-specific tool, got " + extras,
            extras.size >= 2,
        )
    }

    @Test
    fun theOfferNeverExceedsTheTarget() {
        for (mode in ChatMode.entries) {
            val plan = ToolOffer.plan(mode, "zip the folder, read the csv, convert the image, commit and push")
            assertTrue(
                mode.name + " offered " + plan.names.size + " over target " + ToolMetaIndex.target(mode),
                plan.names.size <= ToolMetaIndex.target(mode),
            )
        }
    }
}
