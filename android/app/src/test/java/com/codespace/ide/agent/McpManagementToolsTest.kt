package com.codespace.ide.agent

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2026-12-18 (owner): "he tried researching it over again instead of using the information he had
 * and installing the mcp".
 *
 * The install path already existed for the settings panel. What was missing was any way for the
 * copilot to call it, so this pins the three things that have to agree for a tool to exist at all:
 * the name is advertised, the executor accepts it, and it carries a spec and metadata. A tool that
 * is advertised but not dispatchable is the exact defect the registry comments warn about, and a
 * dispatch branch with no spec is invisible to the model.
 */
class McpManagementToolsTest {

    private fun source(path: String): String {
        val candidates = listOf(File(path), File("android/$path"), File("app/$path"))
        return candidates.firstOrNull { it.isFile }?.readText() ?: error("$path not found")
    }

    private val tools = source("src/main/java/com/codespace/ide/agent/AgentTools.kt")
    private val registry = source("src/main/java/com/codespace/ide/chat/panel/ToolRegistry.kt")
    private val meta = source("src/main/java/com/codespace/ide/chat/panel/ToolMeta.kt")

    private val names = listOf("mcp_add_server", "mcp_list_servers", "mcp_remove_server")

    @Test
    fun everyManagementToolIsAdvertised() {
        for (name in names) {
            assertTrue("$name must be in the advertised tool list", tools.contains("\"$name\""))
        }
    }

    @Test
    fun everyManagementToolHasADispatchBranch() {
        for (name in names) {
            assertTrue(
                "$name must have an executor branch",
                tools.contains("\"$name\" ->") || tools.contains("\"$name\" -> com."),
            )
        }
    }

    @Test
    fun everyManagementToolHasASpec() {
        for (name in names) {
            assertTrue("$name must have a ToolSpec", registry.contains("name = \"$name\""))
        }
    }

    @Test
    fun everyManagementToolHasMetadata() {
        for (name in names) {
            assertTrue("$name must have ToolMeta", meta.contains("\"$name\" to ToolMeta("))
        }
    }

    @Test
    fun installingReusesThePanelPathRatherThanItsOwnRules() {
        // One validation path, so a name or command the panel refuses cannot be accepted here.
        assertTrue(tools.contains("McpClientManager.addServerChecked(context, name, command, env, headers)"))
        assertTrue(tools.contains("McpClientManager.refreshTools(context)"))
    }

    @Test
    fun removingChecksTheServerExistsBeforeTouchingAnything() {
        assertTrue(tools.contains("McpClientManager.removeServer(context, name)"))
        assertTrue(
            "a remove of a name that is not configured must report that, not silently succeed",
            tools.contains("so nothing was removed"),
        )
    }

    @Test
    fun listingReportsWhatTheServersReallyExpose() {
        for (fragment in listOf("cachedToolsFor", "cachedPrompts", "cachedResources", "isRunning")) {
            assertTrue("the listing must report $fragment", tools.contains(fragment))
        }
    }

    @Test
    fun theMissingRuntimeIsNamedRatherThanPromisedAway() {
        assertTrue(tools.contains("requiredRuntime"))
        assertTrue(tools.contains("runtimePresent"))
        assertTrue(
            "a server whose runtime is missing must not be described as working",
            tools.contains("do not claim the tools work yet"),
        )
    }
}
