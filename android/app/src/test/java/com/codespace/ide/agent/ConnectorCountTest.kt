package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): "I asked my copilot the same question and he couldn't tell me". The count is a
 * compile-time constant, so it must be answerable with no tool, no sign-in and no network.
 */
class ConnectorCountTest {

    private val manager = File("src/main/java/com/codespace/ide/agent/AgentConnectorManager.kt").readText()
    private val prompts = File("src/main/java/com/codespace/ide/chat/panel/ChatModePrompts.kt").readText()

    @Test
    fun theRegistryIsTheNumberThePromptStates() {
        val count = AgentConnectorManager.SERVICES.size
        assertEquals("the prompt's stated count must match the registry", 23, count)
        assertTrue(
            "the prompt must state the count so it needs no tool",
            prompts.contains("connector registry holds " + count + " services"),
        )
    }

    @Test
    fun thePromptSaysACountNeedsNoTool() {
        assertTrue(prompts.contains("answer a count from that without calling a"))
        assertTrue("and what the tool is actually for", prompts.contains("use list_connectors only for what is connected"))
    }

    @Test
    fun theRegistryComesBackBeforeTheNetworkIsTouched() {
        val body = manager.substringAfter("fun listConnectors(")
        val registryAt = body.indexOf("val registry =")
        val tokenAt = body.indexOf("requireAccessToken(context)")
        assertTrue("the registry is built first", registryAt in 0 until tokenAt)
        assertTrue("a missing sign-in still answers the count", body.contains("complete and do not depend on the network"))
        assertTrue("a dead backend still answers the count", body.contains("counts above do not depend on the backend"))
    }

    @Test
    fun askModeCanReadTheInventoryAndItsMemory() {
        val meta = File("src/main/java/com/codespace/ide/chat/panel/ToolMeta.kt").readText()
        val ask = meta.substringAfter("private val ASK_CORE =").substringBefore("private val EDIT_CORE")
        // 2026-12-15 (owner): the core keeps only retrieve and save; read_memory and delete_memory
        // load on demand, so they are no longer expected here.
        for (tool in listOf("memory_search", "save_memory", "list_connectors")) {
            assertTrue("Ask must offer " + tool, ask.contains("\"" + tool + "\""))
        }
    }
}
