package com.codespace.ide.agent

import com.codespace.ide.data.ConnectorStatusTextCache
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): keep only retrieve and save memory in the core, make the MCP count visible, and
 * stop the copilot claiming things it has no tool output for.
 */
class MemoryAndMcpInventoryTest {

    private val meta = File("src/main/java/com/codespace/ide/chat/panel/ToolMeta.kt").readText()
    private val askCore = meta.substringAfter("private val ASK_CORE =").substringBefore("private val EDIT_CORE")
    private val prompts = File("src/main/java/com/codespace/ide/chat/panel/ChatModePrompts.kt").readText()

    @Test
    fun theCoreKeepsOnlyRetrieveAndSaveMemory() {
        assertTrue("retrieve stays in the core", askCore.contains("\"memory_search\""))
        assertTrue("save stays in the core", askCore.contains("\"save_memory\""))
        assertFalse("read loads on demand", askCore.contains("\"read_memory\""))
        assertFalse("delete loads on demand", askCore.contains("\"delete_memory\""))
    }

    @Test
    fun theRemovedOnesAreStillRegisteredSoTheyCanBeLoaded() {
        for (tool in listOf("memory_search", "save_memory", "read_memory", "delete_memory")) {
            assertTrue(tool + " must still be a registered tool", meta.contains("\"" + tool + "\" to ToolMeta"))
        }
    }

    @Test
    fun theInventoryCarriesTheMcpCount() {
        val manager = File("src/main/java/com/codespace/ide/agent/AgentConnectorManager.kt").readText()
        assertTrue("list_connectors must include the MCP inventory", manager.contains("McpInventory.describe(context)"))
        val inv = File("src/main/java/com/codespace/ide/agent/McpInventory.kt").readText()
        assertTrue("the count comes from the local config", inv.contains("loadConfig(context)"))
        assertTrue("and says whether it actually runs", inv.contains("isRunning("))
        assertTrue("and how many tools were discovered", inv.contains("cachedToolsFor("))
    }

    @Test
    fun aSavedMemoryHandsBackAReceipt() {
        val memory = File("src/main/java/com/codespace/ide/agent/MemoryTools.kt").readText()
        assertTrue(memory.contains("under key '\" + r.fact.id + \"'"))
        assertTrue("and names the recall path", memory.contains("Recall it with"))
    }

    @Test
    fun thePromptForbidsClaimsWithoutEvidence() {
        assertTrue(prompts.contains("Never claim a result you have no tool output for"))
        assertTrue(prompts.contains("never say something is saved, written or done on the strength of intent"))
    }

    @Test
    fun aStaleStatusIsAlwaysLabelled() {
        val now = 1_000_000_000L
        assertTrue(ConnectorStatusTextCache.agedNote(now, now).contains("less than a minute"))
        assertEquals("last known 1 minute ago", ConnectorStatusTextCache.agedNote(now - 60_000L, now))
        assertEquals("last known 5 minutes ago", ConnectorStatusTextCache.agedNote(now - 5 * 60_000L, now))
        val manager = File("src/main/java/com/codespace/ide/agent/AgentConnectorManager.kt").readText()
        assertTrue("a failed refresh must fall back to the cache", manager.contains("ConnectorStatusTextCache.load(context)"))
    }
}
