package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REQUEST (2026-12-03): an MCP filesystem server that can be added without knowing its npm
 * package or flag order. These tests pin the command that is actually written to the config.
 */
class McpPresetsTest {

    @Test
    fun theFilesystemPresetRunsThePublishedServer() {
        val c = McpPresets.FILESYSTEM.command("/data/projects/demo")
        assertEquals("npx -y @modelcontextprotocol/server-filesystem /data/projects/demo", c)
    }

    @Test
    fun aMissingRootStillProducesARunnableCommand() {
        val c = McpPresets.FILESYSTEM.command(null)
        assertTrue(c, c.startsWith("npx -y @modelcontextprotocol/server-filesystem"))
        assertTrue("no stray trailing space", !c.endsWith(" "))
    }

    @Test
    fun aTrailingSlashIsNotDoubled() {
        val c = McpPresets.FILESYSTEM.command("/data/projects/demo/")
        assertTrue(c, !c.contains("demo//"))
    }

    @Test
    fun theGitPresetPassesTheRepositoryFlagBeforeTheRoot() {
        val c = McpPresets.GIT.command("/data/projects/demo")
        assertTrue(c, c.contains("--repository /data/projects/demo"))
    }

    @Test
    fun everyPresetNamesTheRuntimeItNeeds() {
        assertTrue(McpPresets.ALL.all { it.runtime.isNotBlank() })
        assertTrue(McpPresets.ALL.all { it.summary.isNotBlank() })
    }

    @Test
    fun presetsAreFoundByNameCaseInsensitively() {
        assertEquals(McpPresets.FILESYSTEM, McpPresets.byName(" FileSystem "))
        assertNull(McpPresets.byName("nope"))
    }
}
