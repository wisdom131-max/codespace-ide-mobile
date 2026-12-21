package com.codespace.ide.agent

import org.json.JSONObject

/**
 * G42 (2026-12-21): where a send_input message goes when a delegated step starts.
 *
 * A step runs one tool with a JSON argument object. A message can only be delivered if that tool
 * declares a free-text field to put it in, so this picks the field from the tool's own schema and
 * refuses when there is none - never inventing a property the executor would ignore.
 */
internal object SteeringArgs {

    /** In preference order: the fields a tool would read as "what to do". */
    private val PREFERRED = listOf(
        "prompt", "instruction", "instructions", "question", "query",
        "task", "text", "message", "command", "goal", "objective",
    )

    /** The string property to carry a message, or null when the tool takes no instruction. */
    fun keyFor(schema: String?): String? {
        if (schema.isNullOrBlank()) return null
        val props = runCatching {
            JSONObject(schema).optJSONObject("properties") ?: return null
        }.getOrNull() ?: return null
        val keys = props.keys().asSequence().toList()
        PREFERRED.firstOrNull { want ->
            keys.any { it.equals(want, ignoreCase = true) && isString(props.optJSONObject(it)) }
        }?.let { want -> return keys.firstOrNull { it.equals(want, ignoreCase = true) } }
        // Nothing preferred: refuse. A tool whose only string field is `path` would be broken by
        // an instruction written into it, so a single string property is NOT treated as a place
        // for a message.
        return null
    }

    private fun isString(prop: JSONObject?): Boolean {
        val t = prop?.optString("type").orEmpty()
        return t == "string" || t.contains("string")
    }

    /** The arguments to run with: the message appended to the chosen field, never replacing it. */
    fun apply(args: String, schema: String?, message: String): JSONObject {
        val base = runCatching { JSONObject(args.ifBlank { "{}" }) }.getOrElse { JSONObject() }
        if (message.isBlank()) return base
        val key = keyFor(schema) ?: return base
        val existing = base.optString(key).orEmpty()
        base.put(key, if (existing.isBlank()) message else existing + "\n" + message)
        return base
    }

    fun canCarry(schema: String?): Boolean = keyFor(schema) != null
}
