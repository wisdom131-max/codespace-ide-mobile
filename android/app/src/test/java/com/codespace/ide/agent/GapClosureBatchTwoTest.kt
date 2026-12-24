package com.codespace.ide.agent

import com.codespace.ide.chat.panel.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24, batch two. Table 3 (the waiting tools and resource listing) and the tool-name shape
 * the owner flagged twice.
 */
class GapClosureBatchTwoTest {

    @Test
    fun mcpToolNamesUseCodexShape() {
        assertEquals("mcp__github__create_issue", McpCatalog.key("github", "create_issue"))
    }

    @Test
    fun theResolverAcceptsBothShapes() {
        val servers = listOf("github", "git")
        val codex = McpLifecycle.resolve("mcp__github__create_issue", servers)
        assertNotNull(codex)
        assertEquals("github", codex!!.server)
        assertEquals("create_issue", codex.tool)

        val legacy = McpLifecycle.resolve("mcp_github_create_issue", servers)
        assertNotNull("a name written against the old shape must still resolve", legacy)
        assertEquals("github", legacy!!.server)
        assertEquals("create_issue", legacy.tool)

        assertNull(McpLifecycle.resolve("not_an_mcp_tool", servers))
    }

    @Test
    fun aServerNameThatIsAPrefixOfAnotherStillRoutesCorrectly() {
        // "git" is a prefix of "github": the longest match has to win in both shapes.
        val servers = listOf("git", "github")
        assertEquals("github", McpLifecycle.resolve("mcp__github__push", servers)!!.server)
        assertEquals("git", McpLifecycle.resolve("mcp__git__push", servers)!!.server)
        assertEquals("github", McpLifecycle.resolve("mcp_github_push", servers)!!.server)
    }

    @Test
    fun theWaitingToolsAndResourceListingAreAdvertised() {
        val names = ToolRegistry.ALL.map { it.name }.toSet()
        assertTrue("sleep", names.contains("sleep"))
        assertTrue("wait_for_environment", names.contains("wait_for_environment"))
        assertTrue("list_mcp_resources", names.contains("list_mcp_resources"))
    }
}
