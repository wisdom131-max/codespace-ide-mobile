package com.codespace.ide.agent.guards

import org.json.JSONObject

/**
 * 2026-12-06 - reading the two values the guards need out of a tool's arguments.
 *
 * Kept apart from Guards so the decision stays a pure function of plain strings: this adapter is the
 * only part that touches JSONObject, and the decision it feeds is unit-tested without one.
 */
internal object GuardArgs {

    /** Argument names a write tool uses for its target, most specific first. */
    private val pathKeys = listOf("path", "filePath", "file", "target", "to", "from")

    /** Every path-looking argument value, deduplicated and trimmed. */
    internal fun pathsOf(args: JSONObject): List<String> {
        val out = LinkedHashSet<String>()
        for (key in pathKeys) {
            val raw = args.optString(key, "").trim()
            if (raw.isNotEmpty()) out.add(raw)
        }
        return out.toList()
    }

    /** The shell command a command tool would run, or null. */
    internal fun commandOf(args: JSONObject): String? {
        val raw = args.optString("command", "").ifBlank { args.optString("line", "") }.trim()
        return raw.ifEmpty { null }
    }
}
