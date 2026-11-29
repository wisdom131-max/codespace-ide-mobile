package com.codespace.ide.chat.panel

/**
 * OWNER FIX (2026-11-29): the "/tools" catalogue was referenced by the panel but no source defined
 * it, so `:app:compileProdDebugKotlin` failed on `ChatPanelScreen.kt:659` and nothing could ship.
 *
 * This is a VIEW over the execution registry, never a second list: [entries] reads
 * [ToolRegistry.exposed] so the catalogue cannot drift from what the agent can actually call, and
 * grouping comes from [ToolMetaIndex.metaFor], the same metadata that ranks the lean offer.
 *
 * It answers "which tools do I have for X" without the reader scanning 120 names, and it is the
 * place a model-facing discovery surface reads from.
 */
internal object ToolCatalogue {

    /** One catalogue line. [origin] is "builtin" or the MCP server that provides it. */
    data class Entry(
        val name: String,
        val group: String,
        val title: String,
        val description: String,
        val origin: String,
        val destructive: Boolean,
    )

    /**
     * Every tool this mode may call, plus any MCP tools already cached for the session.
     * MCP tools are only listed when the caller passes them: an uncached server is never invented.
     */
    fun entries(mode: ChatMode, mcpCached: List<String> = emptyList()): List<Entry> {
        val builtin = ToolRegistry.exposed(mode).map { spec ->
            val meta = ToolMetaIndex.metaFor(spec)
            Entry(
                name = spec.name,
                group = meta.category.name.lowercase(),
                title = spec.displayName.ifBlank { spec.name },
                description = spec.description.ifBlank { spec.displayName.ifBlank { spec.name } },
                origin = "builtin",
                destructive = meta.destructive,
            )
        }
        val mcp = mcpCached.asSequence()
            .filter { it.startsWith("mcp_") }
            .distinct()
            .map { name ->
                val server = serverOf(name)
                Entry(
                    name = name,
                    group = "mcp",
                    title = name.removePrefix("mcp_").replace('_', ' '),
                    description = "Provided by the MCP server \"" + server + "\".",
                    origin = "mcp:" + server,
                    destructive = true,
                )
            }
            .toList()
        return builtin + mcp
    }

    /** `mcp_<server>_<tool>`: the server is the first segment after the prefix. */
    private fun serverOf(name: String): String =
        name.removePrefix("mcp_").substringBefore('_').ifBlank { "server" }

    /** Group name and how many tools sit in it, sorted, for a grouped picker or a summary line. */
    fun groups(entries: List<Entry>): List<Pair<String, Int>> =
        entries.groupBy { it.group }.map { it.key to it.value.size }.sortedBy { it.first }

    /**
     * Deterministic search over name, title, description and the tool's own keywords.
     * Bounded by [limit]: a phone cannot render 120 hits and a model does not need them.
     */
    fun search(entries: List<Entry>, query: String, limit: Int = 20): List<Entry> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || limit <= 0) return emptyList()
        return entries.asSequence()
            .filter { e -> matches(e, q) }
            .take(limit)
            .toList()
    }

    /**
     * A multi-word query is a set of words that must ALL appear somewhere in the entry, so
     * "json query" finds json_query. Matching the whole phrase as one substring did not, which is
     * how a tool that was never offered stayed undiscoverable.
     */
    private fun matches(e: Entry, q: String): Boolean {
        val tokens = q.split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return false
        val keywords = ToolRegistry.spec(e.name)?.let { ToolMetaIndex.metaFor(it).keywords } ?: emptyList()
        val haystack = (e.name + " " + e.title + " " + e.description + " " + e.group + " " +
            keywords.joinToString(" ")).lowercase()
        return tokens.all { haystack.contains(it) }
    }

    /**
     * The transcript answer for `/tools`: grouped, counted, bounded. Marked tools that change the
     * project so the reader knows which lines cost something.
     */
    fun describe(mode: ChatMode, mcpCached: List<String> = emptyList()): String {
        val list = entries(mode, mcpCached)
        val sb = StringBuilder()
        sb.append("Tools you can call in ").append(mode.name.lowercase()).append(": ")
            .append(list.size).append(" grouped by capability.\n")
        for ((group, items) in list.groupBy { it.group }.toList().sortedBy { it.first }) {
            sb.append("\n").append(group).append(" (").append(items.size).append(")\n")
            for (item in items) {
                sb.append("  ").append(item.name)
                if (item.title.isNotBlank() && item.title != item.name) {
                    sb.append(" - ").append(item.title)
                }
                if (item.destructive) sb.append(" [changes files or state]")
                if (item.origin != "builtin") sb.append(" (").append(item.origin).append(")")
                sb.append("\n")
            }
        }
        return sb.toString()
    }

    /** The advertised argument schema, on request only: it is large and most readers never need it. */
    fun schema(name: String): String? =
        ToolRegistry.spec(name)?.schema?.takeIf { it.isNotBlank() }
}
