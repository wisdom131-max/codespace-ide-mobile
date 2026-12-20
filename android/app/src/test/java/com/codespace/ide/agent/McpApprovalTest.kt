package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G20 (2026-12-21): per-server MCP approval, ported from the per-server mode both Codex
 * (`mcp_types.rs`) and Antigravity (`mcp_config.json`: DISABLED / REQUEST_REVIEW) carry.
 *
 * The rule that must survive every case here: nothing widens by itself. REVIEW is the default,
 * an unreadable value reads as REVIEW, and only an explicit AUTO per server stops the card.
 */
class McpApprovalTest {

    @Test
    fun theDefaultIsToAskEveryTime() {
        assertEquals(McpApproval.REVIEW, McpApproval.normalize(null))
        assertEquals(McpApproval.REVIEW, McpApproval.normalize(""))
        assertEquals(McpApproval.REVIEW, McpApproval.normalize("review"))
        assertTrue(McpApproval.requiresReview(null))
    }

    @Test
    fun onlyAnExplicitAutoStopsAsking() {
        assertEquals(McpApproval.AUTO, McpApproval.normalize("auto"))
        assertEquals("case and padding are forgiven", McpApproval.AUTO, McpApproval.normalize("  AUTO "))
        assertFalse(McpApproval.requiresReview("auto"))
    }

    @Test
    fun aValueNobodyRecognisesReadsAsAsk() {
        assertEquals("a corrupted config can only make the app ask more", McpApproval.REVIEW, McpApproval.normalize("yolo"))
        assertEquals(McpApproval.REVIEW, McpApproval.normalize("automatic"))
        assertTrue(McpApproval.requiresReview("read-only"))
    }

    @Test
    fun theLabelSaysWhatWillHappen() {
        assertEquals("Asks every time", McpApproval.label(null))
        assertEquals("Runs without asking", McpApproval.label("auto"))
        assertEquals("Asks every time", McpApproval.label("nonsense"))
    }

    @Test
    fun aServerWrittenBeforeThisExistedLoadsAsReview() {
        val legacy = """[{"name":"rea","command":"/usr/bin/rea","enabled":true}]"""
        assertEquals(McpApproval.REVIEW, McpConfigJson.decode(legacy).single().approvalMode)
    }

    @Test
    fun theModeSurvivesASaveAndLoad() {
        val c = McpClientManager.McpServerConfig("rea", "/usr/bin/rea", true)
        c.approvalMode = McpApproval.AUTO
        val back = McpConfigJson.decode(McpConfigJson.encode(listOf(c))).single()
        assertEquals(McpApproval.AUTO, back.approvalMode)
    }

    @Test
    fun aCachedToolCarriesItsServersModeSoTheGateNeedsNoContext() {
        val tool = McpClientManager.ExternalTool(
            "rea", "search", "", org.json.JSONObject(), McpApproval.AUTO,
        )
        assertEquals(McpApproval.AUTO, tool.approvalMode)
        assertEquals(
            "and a tool cached without one is the old safe default",
            McpApproval.REVIEW,
            McpClientManager.ExternalTool("rea", "search", "", org.json.JSONObject()).approvalMode,
        )
    }

    @Test
    fun anUncachedNameIsNotTreatedAsApproved() {
        assertEquals("an unknown tool has no server to trust", null, McpClientManager.approvalModeOf("not_a_cached_tool"))
        assertTrue(McpApproval.requiresReview(McpClientManager.approvalModeOf("not_a_cached_tool")))
    }
}
