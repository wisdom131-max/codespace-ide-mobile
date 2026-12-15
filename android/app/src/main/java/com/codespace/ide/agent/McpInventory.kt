package com.codespace.ide.agent

import android.content.Context

/**
 * 2026-12-15 (owner): "Make the copilot able to know how many mcp servers available and works too."
 *
 * Asked how many MCP servers it had, the copilot could not answer: `list_connectors` walks the
 * connector registry only, and nothing else exposes MCP at all. MCP is not a connector, it is a
 * separate category, so it needs its own inventory.
 *
 * Everything here is read from disk and from the live session map. No server is started, no network
 * is touched, so the answer cannot time out the way the connector status call can.
 */
internal object McpInventory {

    /**
     * One short block: how many are configured, how many are enabled, how many are actually running,
     * and per server the tools already discovered. "Works" is reported honestly: running is a live
     * fact, tools discovered is a cached fact, and a server that is enabled but not running says so.
     */
    fun describe(context: Context): String {
        val servers = runCatching { McpClientManager.loadConfig(context) }.getOrDefault(mutableListOf())
        if (servers.isEmpty()) {
            return "MCP servers: none configured. (An MCP server is added in Settings > MCP, and is " +
                "separate from the " + AgentConnectorManager.SERVICES.size + " connectors.)"
        }
        val enabled = servers.count { it.enabled }
        val running = servers.count { McpClientManager.isRunning(it.name) }
        val lines = servers.map { cfg ->
            val tools = runCatching { McpClientManager.cachedToolsFor(cfg.name).size }.getOrDefault(0)
            val state = when {
                !cfg.enabled -> "disabled"
                McpClientManager.isRunning(cfg.name) -> "running"
                else -> "enabled, not running"
            }
            "  - " + cfg.name + " [" + state + ", " + tools + " tools discovered]"
        }
        return "MCP servers (" + servers.size + " configured, " + enabled + " enabled, " + running +
            " running):\n" + lines.joinToString("\n")
    }
}
