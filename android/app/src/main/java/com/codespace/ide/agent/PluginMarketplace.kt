package com.codespace.ide.agent

import android.content.Context
import org.json.JSONObject

/** One installable plugin from the bundled catalogue. */
data class CatalogPlugin(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val command: String,
    val notes: String,
    val needsKey: Boolean,
)

/**
 * 2026-12-21 (owner): the plugin marketplace, the last of the two gaps against the competitors.
 *
 * How they do it, read from their source first:
 * - Codex serves a REMOTE paginated catalogue from its own backend (`/backend-api/ps/plugins/list`,
 *   `/backend-api/ps/plugins/suggested/codex`, `/backend-api/ps/plugins/installed`), verifies a
 *   signed bundle (RSA-SHA256 plus sha256) and unpacks it into `~/.codex/plugins/cache`. Two tools
 *   face the model: `list_available_plugins_to_install` and `request_plugin_install`.
 * - Antigravity is RPC-backed against `marketplace.corp.google.com` with bundles, per-plugin and
 *   per-tool toggles, and a declared-permissions review before install.
 *
 * STATED DIVERGENCE, and why: this app has no plugin server of its own to sign or serve bundles,
 * so the catalogue ships IN the app as assets/plugin_catalog.json and each entry installs through
 * the same MCP path the owner already uses by hand (McpClientManager.addServerChecked). Nothing
 * is downloaded from a third party at install time and nothing is executed unverified: the command
 * is visible in the catalogue and the same approval applies. The model-facing tool names follow
 * Codex exactly, so a model that knows Codex knows these.
 */
object PluginMarketplace {

    const val ASSET = "plugin_catalog.json"

    data class Entry(val plugin: CatalogPlugin, val installed: Boolean)

    fun parse(json: String): List<CatalogPlugin> {
        val out = ArrayList<CatalogPlugin>()
        try {
            val arr = JSONObject(json).optJSONArray("plugins") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val name = o.optString("name").trim()
                val command = o.optString("command").trim()
                if (id.isEmpty() || name.isEmpty() || command.isEmpty()) continue
                val notes = o.optString("notes").trim()
                val lower = notes.lowercase()
                out.add(
                    CatalogPlugin(
                        id = id,
                        name = name,
                        category = o.optString("category").trim().ifEmpty { "Other" },
                        description = o.optString("description").trim(),
                        command = command,
                        notes = notes,
                        // Said in the catalogue's own words rather than guessed at install time.
                        needsKey = lower.contains("needs a") || lower.contains("api key") ||
                            lower.contains("token"),
                    )
                )
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return out
    }

    /** The bundled catalogue. A missing or broken asset yields an empty list, never a crash. */
    fun load(context: Context): List<CatalogPlugin> = try {
        context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * Catalogue rows with their installed state. A plugin counts as installed when a server with
     * the same command already exists, because the owner may have added it by hand under another
     * name and offering it again would install a duplicate.
     */
    fun merge(catalog: List<CatalogPlugin>, installedCommands: List<String>): List<Entry> {
        val have = installedCommands.map { normalise(it) }.filter { it.isNotEmpty() }.toSet()
        return catalog.map { Entry(it, normalise(it.command) in have) }
    }

    private fun normalise(command: String): String =
        command.trim().replace(Regex("\\s+"), " ")

    fun find(catalog: List<CatalogPlugin>, idOrName: String): CatalogPlugin? {
        val q = idOrName.trim().lowercase()
        if (q.isEmpty()) return null
        catalog.firstOrNull { it.id.lowercase() == q }?.let { return it }
        catalog.firstOrNull { it.name.lowercase() == q }?.let { return it }
        // A unique prefix is enough to tap an entry by its beginning, but an ambiguous one finds
        // nothing rather than guessing which plugin the owner meant.
        val prefixed = catalog.filter { it.id.lowercase().startsWith(q) || it.name.lowercase().startsWith(q) }
        return if (prefixed.size == 1) prefixed.first() else null
    }

    fun search(catalog: List<CatalogPlugin>, query: String): List<CatalogPlugin> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return catalog
        return catalog.filter {
            it.id.lowercase().contains(q) || it.name.lowercase().contains(q) ||
                it.description.lowercase().contains(q) || it.category.lowercase().contains(q)
        }
    }

    /** Plain words for the model and the owner: what exists, what is installed, what needs a key. */
    fun render(entries: List<Entry>): String {
        if (entries.isEmpty()) return "The plugin catalogue is empty in this build."
        val sb = StringBuilder()
        sb.append(entries.size).append(" plugins in the catalogue:\n")
        entries.forEach { e ->
            sb.append("- ").append(e.plugin.name)
                .append(" (").append(e.plugin.id).append(", ").append(e.plugin.category).append(")")
            if (e.installed) sb.append(" [installed]")
            if (e.plugin.needsKey) sb.append(" [needs a key]")
            sb.append("\n  ").append(e.plugin.description)
            if (e.plugin.notes.isNotBlank()) sb.append("\n  ").append(e.plugin.notes)
            sb.append("\n  command: ").append(e.plugin.command).append("\n")
        }
        return sb.toString().trimEnd()
    }
}
