package com.codespace.ide.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G15 (2026-12-20): a server that changes its tool list at runtime is believed.
 *
 * `notifications/tools/list_changed` is the spec's own mechanism and servers that expose tools
 * lazily use it. This app only wrote a log line, so the catalog stayed stale until a restart.
 * Codex and Antigravity both re-list on that notification.
 */
class McpToolsListChangedTest {

    private val server = "probe"

    @After
    fun tearDown() {
        McpClientManager.replaceToolsFor(server, JSONArray())
    }

    private fun tool(name: String, desc: String = "") = JSONObject()
        .put("name", name)
        .put("description", desc)
        .put("inputSchema", JSONObject().put("type", "object")
            .put("properties", JSONObject().put("q", JSONObject().put("type", "string"))))

    @Test
    fun aNewToolListReplacesTheOldCatalogForThatServerOnly() {
        McpClientManager.replaceToolsFor(server, JSONArray(listOf(tool("first"), tool("second"))))
        val before = McpClientManager.cachedToolsFor(server).map { it.name }
        assertEquals(listOf("first", "second"), before)

        McpClientManager.replaceToolsFor(server, JSONArray(listOf(tool("third"))))
        val after = McpClientManager.cachedToolsFor(server).map { it.name }
        assertEquals("the removed tools are gone, the new one is there", listOf("third"), after)
    }

    @Test
    fun anotherServersCatalogIsUntouched() {
        McpClientManager.replaceToolsFor("other", JSONArray(listOf(tool("keepme"))))
        McpClientManager.replaceToolsFor(server, JSONArray(listOf(tool("mine"))))
        assertEquals(listOf("keepme"), McpClientManager.cachedToolsFor("other").map { it.name })
        McpClientManager.replaceToolsFor("other", JSONArray())
    }

    @Test
    fun aChangedToolKeepsItsSchemaAndServerAttribution() {
        McpClientManager.replaceToolsFor(server, JSONArray(listOf(tool("search", "find things"))))
        val t = McpClientManager.cachedToolsFor(server).single()
        assertEquals(server, t.server)
        assertEquals("find things", t.description)
        assertTrue(t.inputSchema.optJSONObject("properties")!!.has("q"))
    }

    @Test
    fun aNamespacedOrBlankNameIsSkippedRatherThanDoublePrefixed() {
        McpClientManager.replaceToolsFor(
            server,
            JSONArray(listOf(tool("mcp_probe_already"), tool(""), tool("good"))),
        )
        val names = McpClientManager.cachedToolsFor(server).map { it.name }
        assertEquals(listOf("good"), names)
        assertFalse(names.any { it.startsWith("mcp_mcp_") })
    }

    @Test
    fun anEmptyListClearsTheServer() {
        McpClientManager.replaceToolsFor(server, JSONArray(listOf(tool("gone"))))
        McpClientManager.replaceToolsFor(server, JSONArray())
        assertTrue(McpClientManager.cachedToolsFor(server).isEmpty())
    }
}
