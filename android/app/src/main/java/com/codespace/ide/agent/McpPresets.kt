package com.codespace.ide.agent

/**
 * OWNER REQUEST (2026-12-03): "implement the optional stuff like the mcp filesystem stuff".
 *
 * VN Code already runs external stdio MCP servers: `McpClientManager` saves the config, starts the
 * process, and lists its tools. What was missing was a way to get a working server without knowing
 * the npm package, the flag order and which folder to pass. These are presets: a name, a command
 * built from the project root, and the runtime it needs, so the UI can say why it will not start
 * instead of failing silently after Add.
 *
 * The commands are the published server entry points, not invented ones. Nothing here installs
 * anything: a preset that needs a runtime that is missing is reported as missing.
 */
internal object McpPresets {

    data class Preset(
        val name: String,
        val packageName: String,
        val summary: String,
        val runtime: String,
        /** Appended after the package. A trailing space means the root goes there. */
        val args: String,
        val wantsProjectRoot: Boolean,
    ) {
        fun command(projectRoot: String?): String {
            val base = "npx -y " + packageName + (if (args.isBlank()) "" else " " + args.trimEnd())
            if (!wantsProjectRoot) return base
            val root = projectRoot?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }
            return if (root == null) base else base + " " + root
        }
    }

    val FILESYSTEM = Preset(
        name = "filesystem",
        packageName = "@modelcontextprotocol/server-filesystem",
        summary = "Read and write files inside the open project folder only.",
        runtime = "Node.js (npx)",
        args = "",
        wantsProjectRoot = true,
    )

    val GIT = Preset(
        name = "git",
        packageName = "@modelcontextprotocol/server-git",
        summary = "Inspect the repository: log, diff and status through MCP.",
        runtime = "Node.js (npx)",
        args = "--repository",
        wantsProjectRoot = true,
    )

    val ALL: List<Preset> = listOf(FILESYSTEM, GIT)

    fun byName(name: String): Preset? =
        ALL.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
}
