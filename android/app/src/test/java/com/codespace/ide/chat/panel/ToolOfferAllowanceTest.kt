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
        // 2026-12-07 (web_fetch): core 12/18/27; extras unchanged at 3/6/6.
        assertEquals("Ask: 12 core + 3", 15, ToolMetaIndex.target(ChatMode.ASK))
        assertEquals("Edit: 18 core + 6", 24, ToolMetaIndex.target(ChatMode.EDIT))
        assertEquals("Agent: 27 core + 6", 33, ToolMetaIndex.target(ChatMode.AGENT))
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
