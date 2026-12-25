package com.codespace.ide.agent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-25. A remembered MCP approval: one tool, or one server, and never anything else. */
class McpApprovalTemplateTest {

    private fun t(server: String, tool: String, scope: String = McpApprovalTemplate.SCOPE_TOOL) =
        McpApprovalTemplate.Template(server, tool, scope, 0L)

    @Test
    fun aToolTemplateCoversOnlyThatTool() {
        val rows = listOf(t("github", "create_issue"))
        assertTrue(McpApprovalTemplate.covers(rows, "github", "create_issue"))
        assertFalse(McpApprovalTemplate.covers(rows, "github", "delete_repo"))
        assertFalse(McpApprovalTemplate.covers(rows, "gitlab", "create_issue"))
    }

    @Test
    fun aServerTemplateCoversEveryToolOnThatServer() {
        val rows = listOf(t("github", "", McpApprovalTemplate.SCOPE_SERVER))
        assertTrue(McpApprovalTemplate.covers(rows, "github", "delete_repo"))
        assertFalse(McpApprovalTemplate.covers(rows, "gitlab", "delete_repo"))
    }

    @Test
    fun namesSplitInCodexsShape() {
        assertEquals("github" to "create_issue", McpApprovalTemplate.split("mcp__github__create_issue"))
        assertNull(McpApprovalTemplate.split("run_command"))
        assertNull(McpApprovalTemplate.split("mcp__github"))
        assertNull(McpApprovalTemplate.split("mcp____tool"))
    }

    @Test
    fun aNonMcpToolIsNeverCovered() {
        val rows = listOf(t("", "", McpApprovalTemplate.SCOPE_SERVER))
        // Even a blank-named server template cannot approve a plain tool.
        assertFalse(McpApprovalTemplate.covers(rows, "", "run_command"))
    }
}
