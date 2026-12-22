package com.codespace.ide.agent

import org.json.JSONObject

/**
 * 2026-12-22 (owner): the shape a call should have, rendered from the tool's own schema so a
 * refusal can teach instead of only naming a field.
 *
 * Lives in the app because it needs org.json; the engine's ToolArgCheck stays a pure text check and
 * takes the rendered shape as a string, so there is one schema reader and no second copy of a tool's
 * arguments in prose.
 */
object ToolShape {

    /** `{"path": string, "content"?: string}` - required first, "?" on the optional ones. */
    fun of(schema: String?): String? {
        if (schema.isNullOrBlank()) return null
        val obj = runCatching { JSONObject(schema) }.getOrNull() ?: return null
        val props = obj.optJSONObject("properties") ?: return null
        if (props.length() == 0) return null
        val required = HashSet<String>()
        obj.optJSONArray("required")?.let { arr ->
            for (i in 0 until arr.length()) required.add(arr.optString(i))
        }
        val names = props.keys().asSequence().sortedWith(
            compareByDescending<String> { it in required }.thenBy { it },
        ).toList()
        val parts = names.map { n ->
            val type = props.optJSONObject(n)?.optString("type").orEmpty().ifBlank { "value" }
            "\"" + n + "\": " + type + (if (n in required) "" else "?")
        }
        return "{" + parts.joinToString(", ") + "}"
    }
}
