package com.codespace.ide.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * G17 (2026-12-20): the pure core of the cached MCP tool catalog and of the visibility rules that
 * decide which of those tools a server may actually offer.
 *
 * Split out from McpClientManager on purpose: everything here is testable without an Android
 * Context, and the manager keeps only the file IO. The behaviour is Codex's, verified in source:
 *  - the catalog is cached and can satisfy startup while the live connection starts
 *    (codex-mcp/src/connection_manager/tool_catalog.rs, McpStartupReadiness::Catalog);
 *  - `enabled_tools` registers ONLY the named tools, and `disabled_tools` is applied after it
 *    (codex-rs/config/src/mcp_types.rs);
 *  - a tool hidden from the model is not the same as a tool deleted from the server.
 */
internal object McpCatalog {

    /**
     * 2026-12-24 (owner, twice: "a tool that's supposed to have _"): Codex exposes MCP tools as
     * mcp__<server>__<tool>, ours were mcp_<server>_<tool>, so the same server produced two
     * different names on the two agents. Codex's shape wins; McpLifecycle.resolve still accepts the
     * old one so a cached or hand-written name keeps working.
     */
    fun key(server: String, tool: String): String = "mcp__${server}__$tool"

    fun encode(tools: Collection<McpClientManager.ExternalTool>): String {
        val arr = JSONArray()
        for (t in tools.sortedWith(compareBy({ it.server }, { it.name }))) {
            arr.put(
                JSONObject().put("server", t.server).put("name", t.name)
                    .put("description", t.description).put("schema", t.inputSchema),
            )
        }
        return arr.toString()
    }

    /**
     * Decode what [encode] wrote. Rows for servers that are no longer enabled, or that no longer
     * exist, are dropped: the catalog must never resurrect a server the owner removed.
     */
    fun decode(text: String, enabledServers: Set<String>): List<McpClientManager.ExternalTool> {
        val out = ArrayList<McpClientManager.ExternalTool>()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val server = o.optString("server")
            val name = o.optString("name")
            if (server.isBlank() || name.isBlank() || server !in enabledServers) continue
            out.add(
                McpClientManager.ExternalTool(
                    server, name, o.optString("description"),
                    McpLifecycle.modelSchema(o.optJSONObject("schema")),
                ),
            )
        }
        return out
    }

    /**
     * Which cached tools a server may offer right now.
     *
     * Order matters and matches Codex: the server must exist and be enabled, then the allow-list
     * (if any) decides what is registered, then the deny-list removes from that. A server that is
     * disabled offers nothing at all.
     */
    fun visible(
        tools: Map<String, McpClientManager.ExternalTool>,
        cfgs: List<McpClientManager.McpServerConfig>,
    ): List<String> = tools.entries
        .filter { entry ->
            val cfg = cfgs.firstOrNull { it.name == entry.value.server }
            cfg != null && cfg.enabled && allowed(cfg, entry.value.name)
        }
        .map { it.key }
        .sorted()

    fun allowed(cfg: McpClientManager.McpServerConfig, tool: String): Boolean {
        if (cfg.disabledTools.contains(tool)) return false
        return cfg.enabledTools.isEmpty() || cfg.enabledTools.contains(tool)
    }
}
