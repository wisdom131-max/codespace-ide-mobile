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
        return describeServers(
            servers = servers.map { it.name to it.enabled },
            running = servers.map { it.name }.filter { McpClientManager.isRunning(it) }.toSet(),
            toolsFor = { name -> runCatching { McpClientManager.cachedToolsFor(name).size }.getOrDefault(0) },
        )
    }

    /**
     * 2026-12-15 (owner): "how many mcp servers available and works too". The counting and the
     * state wording are pure so they can be checked without a server, a device or a network. The
     * caller supplies the live facts: which are enabled, which are running, and how many tools
     * each has discovered.
     */
    fun describeServers(
        servers: List<Pair<String, Boolean>>,
        running: Set<String>,
        toolsFor: (String) -> Int,
    ): String {
        if (servers.isEmpty()) {
            return "MCP servers: none configured."
        }
        val enabled = servers.count { it.second }
        val lines = servers.map { (name, on) ->
            val state = when {
                !on -> "disabled"
                name in running -> "running"
                else -> "enabled, not running"
            }
            "  - " + name + " [" + state + ", " + toolsFor(name) + " tools discovered]"
        }
        return "MCP servers (" + servers.size + " configured, " + enabled + " enabled, " +
            running.size + " running):\n" + lines.joinToString("\n")
    }
}
