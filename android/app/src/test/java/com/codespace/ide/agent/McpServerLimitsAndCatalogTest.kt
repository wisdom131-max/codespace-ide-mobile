package com.codespace.ide.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G16 and G17 (2026-12-20), ported from Codex.
 *
 * G16 - `enabled_tools` allow-list plus `startup_timeout_sec` / `tool_timeout_sec` per server
 * (codex-rs/config/src/mcp_types.rs).
 * G17 - a cached tool catalog that can satisfy startup while the live connection starts
 * (codex-mcp/src/connection_manager/tool_catalog.rs, McpStartupReadiness::Catalog).
 *
 * Everything here runs without an Android Context: the rules live in McpCatalog and McpConfigJson,
 * and the manager keeps only the file IO.
 */
class McpServerLimitsAndCatalogTest {

    private fun cfg(
        name: String = "rea",
        enabled: Boolean = true,
    ) = McpClientManager.McpServerConfig(name, "/usr/bin/rea", enabled)

    private fun tool(server: String, name: String, schema: JSONObject = JSONObject().put("type", "object")) =
        McpClientManager.ExternalTool(server, name, "$name does things", schema)

    // ── G16: timeouts ────────────────────────────────────────────────────────

    @Test
    fun aServerWithNoTimeoutConfiguredGetsTheOldDefaults() {
        val c = cfg()
        assertNull("null means 'unset', not zero", c.startupTimeoutSec)
        assertEquals(30_000L, McpClientManager.startupTimeoutMs(c))
        assertEquals(60_000L, McpClientManager.toolTimeoutMs(c))
    }

    @Test
    fun aConfiguredTimeoutIsHonouredInMilliseconds() {
        val c = cfg()
        c.startupTimeoutSec = 120
        c.toolTimeoutSec = 900
        assertEquals(120_000L, McpClientManager.startupTimeoutMs(c))
        assertEquals(900_000L, McpClientManager.toolTimeoutMs(c))
    }

    @Test
    fun aNonsenseTimeoutIsClampedRatherThanRefused() {
        val c = cfg()
        c.startupTimeoutSec = 0
        c.toolTimeoutSec = 99_999
        assertEquals("a zero would mean 'no wait at all'", 1_000L, McpClientManager.startupTimeoutMs(c))
        assertEquals("an hour is the ceiling for one call", 3_600_000L, McpClientManager.toolTimeoutMs(c))
    }

    @Test
    fun theNewConfigFieldsSurviveASaveAndLoad() {
        val c = cfg()
        c.enabledTools.addAll(listOf("search", "fetch"))
        c.disabledTools.add("delete_everything")
        c.startupTimeoutSec = 45
        c.toolTimeoutSec = 300
        val back = McpConfigJson.decode(McpConfigJson.encode(listOf(c))).single()
        assertEquals(listOf("search", "fetch"), back.enabledTools)
        assertEquals(listOf("delete_everything"), back.disabledTools)
        assertEquals(45, back.startupTimeoutSec)
        assertEquals(300, back.toolTimeoutSec)
    }

    @Test
    fun aConfigWrittenBeforeTheseFieldsExistedStillLoadsUnchanged() {
        val legacy = """[{"name":"rea","command":"/usr/bin/rea","enabled":true,
            "disabledTools":["a"],"envKeys":{},"headers":{},"samplingModels":[]}]"""
        val back = McpConfigJson.decode(legacy).single()
        assertEquals("rea", back.name)
        assertTrue(back.enabled)
        assertEquals(listOf("a"), back.disabledTools)
        assertTrue("no allow-list means every tool", back.enabledTools.isEmpty())
        assertNull(back.startupTimeoutSec)
        assertNull(back.toolTimeoutSec)
    }

    // ── G16: the allow-list, applied in Codex's order ────────────────────────

    @Test
    fun anEmptyAllowListMeansEveryTool() {
        val c = cfg()
        assertTrue(McpCatalog.allowed(c, "anything"))
    }

    @Test
    fun anAllowListRegistersOnlyWhatItNames() {
        val c = cfg()
        c.enabledTools.addAll(listOf("search", "fetch"))
        assertTrue(McpCatalog.allowed(c, "search"))
        assertTrue(McpCatalog.allowed(c, "fetch"))
        assertFalse(McpCatalog.allowed(c, "rm_rf"))
    }

    @Test
    fun theDenyListIsAppliedAfterTheAllowList() {
        val c = cfg()
        c.enabledTools.addAll(listOf("search", "fetch"))
        c.disabledTools.add("fetch")
        assertTrue(McpCatalog.allowed(c, "search"))
        assertFalse("deny wins over allow", McpCatalog.allowed(c, "fetch"))
    }

    @Test
    fun aDisabledServerOffersNothingEvenWhenItsToolsAreAllowed() {
        val c = cfg(enabled = false)
        val tools = mapOf(McpCatalog.key("rea", "search") to tool("rea", "search"))
        assertTrue(McpCatalog.visible(tools, listOf(c)).isEmpty())
    }

    @Test
    fun visibleRespectsBothListsAndKeepsOtherServersAlone() {
        val allow = cfg("rea").apply { enabledTools.add("search") }
        val other = cfg("probe")
        val tools = mapOf(
            McpCatalog.key("rea", "search") to tool("rea", "search"),
            McpCatalog.key("rea", "hidden") to tool("rea", "hidden"),
            McpCatalog.key("probe", "anything") to tool("probe", "anything"),
        )
        assertEquals(
            listOf("mcp__probe__anything", "mcp__rea__search"),
            McpCatalog.visible(tools, listOf(allow, other)),
        )
    }

    // ── G17: the cached catalog ──────────────────────────────────────────────

    @Test
    fun theCatalogSurvivesARoundTripWithSchemasIntact() {
        val schema = JSONObject().put("type", "object")
            .put("properties", JSONObject().put("q", JSONObject().put("type", "string")))
        val encoded = McpCatalog.encode(listOf(tool("rea", "search", schema)))
        val back = McpCatalog.decode(encoded, setOf("rea")).single()
        assertEquals("rea", back.server)
        assertEquals("search", back.name)
        assertEquals("search does things", back.description)
        assertTrue(back.inputSchema.optJSONObject("properties")!!.has("q"))
    }

    @Test
    fun aCatalogRowForAServerThatIsNoLongerEnabledIsDropped() {
        val encoded = McpCatalog.encode(listOf(tool("gone", "search"), tool("rea", "search")))
        val back = McpCatalog.decode(encoded, setOf("rea"))
        assertEquals(1, back.size)
        assertEquals("rea", back.single().server)
    }

    @Test
    fun aCorruptCatalogDecodesToNothingRatherThanThrowing() {
        assertTrue(McpCatalog.decode("{not json", setOf("rea")).isEmpty())
        assertTrue(McpCatalog.decode("[]", setOf("rea")).isEmpty())
    }

    @Test
    fun aBlankRowIsSkippedInsteadOfBecomingAWeirdToolName() {
        val encoded = """[{"server":"rea","name":""},{"server":"","name":"x"},
            {"server":"rea","name":"good","description":"","schema":{"type":"object"}}]"""
        val back = McpCatalog.decode(encoded, setOf("rea"))
        assertEquals(listOf("good"), back.map { it.name })
    }

    @Test
    fun aCachedOversizedSchemaIsCompactedOnTheWayBackIn() {
        val props = JSONObject()
        for (i in 0 until 40) {
            props.put("argument$i", JSONObject().put("type", "string")
                .put("description", "a long explanation ".repeat(20)))
        }
        val huge = JSONObject().put("type", "object").put("properties", props)
        assertTrue(huge.toString().length > 5_000)
        val encoded = McpCatalog.encode(listOf(tool("rea", "big", huge)))
        val back = McpCatalog.decode(encoded, setOf("rea")).single()
        assertTrue(
            "G14's budget applies to a catalog read too",
            back.inputSchema.toString().toByteArray().size <= McpSchemaCompaction.DEFAULT_MAX_BYTES,
        )
        assertEquals("but every argument name survives", 40, back.inputSchema.optJSONObject("properties")!!.length())
    }
}
