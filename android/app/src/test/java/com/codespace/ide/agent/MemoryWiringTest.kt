package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): the four mechanisms were a tested layer with no caller, which is the same as
 * unimplemented. These guards fail if the wiring is removed again.
 */
class MemoryWiringTest {

    private fun src(rel: String): String =
        File("src/main/java/com/codespace/ide/" + rel).readText()

    @Test
    fun recallAndThePromptBothFilterSuspendedFacts() {
        val memory = src("agent/AgentMemory.kt")
        val uses = Regex("MemoryLifecycle\\.visible\\(").findAll(memory).count()
        assertTrue("every read path must filter suspended facts, found $uses", uses >= 3)
        assertTrue("suspension store must be consulted", memory.contains("MemorySuspensions.ids(d)"))
    }

    @Test
    fun aForgetReportsWhatRemains() {
        val memory = src("agent/AgentMemory.kt")
        assertTrue("a forget must not claim success it did not verify",
            memory.contains("MemoryLifecycle.forgetReceipt(1, remaining)"))
    }

    @Test
    fun suspendAndResumeExistAndAreReachable() {
        val memory = src("agent/AgentMemory.kt")
        assertTrue(memory.contains("fun suspendMemory("))
        assertTrue(memory.contains("fun resumeMemory("))
        val tools = src("agent/AgentTools.kt")
        assertTrue("delete_memory must route mode=suspend", tools.contains("\"suspend\" -> AgentMemory.suspendMemory("))
        assertTrue("delete_memory must route mode=resume", tools.contains("\"resume\" -> AgentMemory.resumeMemory("))
    }

    @Test
    fun readMemoryCanAskAQuestion() {
        val tools = src("agent/AgentTools.kt")
        assertTrue(tools.contains("activeProjectId(context), args.optString(\"query\"),"))
        assertTrue(src("agent/AgentMemory.kt").contains("MemoryLifecycle.route(query, all)"))
    }

    @Test
    fun thePromptNamesTheMechanisms() {
        val prompt = src("chat/panel/ChatModePrompts.kt")
        assertTrue(prompt.contains("delete_memory mode=suspend"))
        assertTrue(prompt.contains("read_memory with a query"))
    }
}
