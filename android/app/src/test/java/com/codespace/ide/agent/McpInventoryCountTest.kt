package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): the copilot must be able to say how many MCP servers it has and whether they
 * work. No server is configured on this workspace, so the count and the state wording are verified
 * here against synthetic facts; a live server remains unverified.
 */
class McpInventoryCountTest {

    @Test fun noneConfiguredSaysSo() {
        assertEquals("MCP servers: none configured.", McpInventory.describeServers(emptyList(), emptySet()) { 0 })
    }

    @Test fun theCountsSeparateConfiguredEnabledAndRunning() {
        val text = McpInventory.describeServers(
            servers = listOf("filesystem" to true, "github" to false, "sqlite" to true),
            running = setOf("filesystem"),
            toolsFor = { name -> if (name == "filesystem") 7 else 0 },
        )
        assertTrue("three configured", text.startsWith("MCP servers (3 configured, 2 enabled, 1 running):"))
        assertTrue("a running server is named running", text.contains("filesystem [running, 7 tools discovered]"))
        assertTrue("a disabled server says disabled", text.contains("github [disabled, 0 tools discovered]"))
        assertTrue(
            "enabled but not running is its own honest state",
            text.contains("sqlite [enabled, not running, 0 tools discovered]"),
        )
    }

    @Test fun anEnabledServerThatIsNotRunningIsNeverCalledWorking() {
        val text = McpInventory.describeServers(listOf("slow" to true), emptySet()) { 0 }
        assertTrue(text.contains("0 running"))
        assertFalse(text.contains("slow [running"))
    }

    @Test fun everyServerGetsOneLine() {
        val text = McpInventory.describeServers(
            servers = (1..4).map { "s" + it to true },
            running = setOf("s1", "s2"),
            toolsFor = { 1 },
        )
        assertEquals(4, text.lines().count { it.trimStart().startsWith("- ") })
        assertTrue(text.contains("4 configured, 4 enabled, 2 running"))
    }
}
