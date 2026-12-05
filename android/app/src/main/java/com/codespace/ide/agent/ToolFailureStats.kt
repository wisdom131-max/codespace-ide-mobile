package com.codespace.ide.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * GAP (2026-12-05, the video's failure-handling step and Anthropic's tool-design guidance): VN Code
 * classified one failure at a time and never counted them, so "which tool is failing, and is the
 * description or the tool at fault?" had no answer that was not a guess. Rewriting argument text
 * from a guess is how a description gets longer without getting better.
 *
 * What this records is deliberately thin: the tool name, the failure kind the policy already
 * assigned, a count, and ONE redacted line. Full outputs never land here (security rule: no raw
 * tool output is persisted), so this file is safe to keep in app-private storage.
 *
 * Bounded on purpose: at most [MAX_TOOLS] entries, each message cut to [MAX_MESSAGE] characters, so
 * the file cannot grow without limit and the report cannot crowd the prompt.
 */
internal object ToolFailureStats {

    const val MAX_TOOLS = 60
    const val MAX_MESSAGE = 120
    private const val FILE_NAME = "tool-failure-stats.json"

    data class Entry(
        val tool: String,
        val kind: String,
        val count: Int,
        val lastMessage: String,
        val lastAtMs: Long,
    )

    private val lock = Any()

    private fun file(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    /** One failure, counted. Never throws: telemetry must not break the turn it is measuring. */
    fun record(context: Context?, tool: String, kind: String, message: String, nowMs: Long = System.currentTimeMillis()) {
        if (context == null || tool.isBlank()) return
        runCatching {
            synchronized(lock) {
                val all = load(context).toMutableMap()
                val key = tool + "|" + kind
                val previous = all[key]
                all[key] = Entry(
                    tool = tool,
                    kind = kind,
                    count = (previous?.count ?: 0) + 1,
                    lastMessage = redact(message),
                    lastAtMs = nowMs,
                )
                write(context, all.values.sortedByDescending { it.count }.take(MAX_TOOLS))
            }
        }
    }

    fun snapshot(context: Context): List<Entry> = runCatching { load(context).values.sortedByDescending { it.count } }
        .getOrDefault(emptyList())

    /** The model-facing report: short, ordered, and honest about an empty history. */
    fun report(context: Context, limit: Int = 8): String {
        val entries = snapshot(context).take(limit)
        if (entries.isEmpty()) return "No tool failures recorded in this install yet."
        val total = snapshot(context).sumOf { it.count }
        return buildString {
            append("Tool failures recorded so far: ").append(total).append(" across ")
            append(snapshot(context).size).append(" tool/kind pairs. Most frequent:\n")
            for (e in entries) {
                append("- ").append(e.tool).append(" (").append(e.kind).append(") x").append(e.count)
                if (e.lastMessage.isNotBlank()) append(": ").append(e.lastMessage)
                append('\n')
            }
        }.trimEnd()
    }

    fun clear(context: Context?) {
        if (context == null) return
        runCatching { file(context).delete() }
    }

    /**
     * One line, credentials removed. A failure message can quote a path, a URL or a header, so the
     * shapes that carry secrets are cut before anything is written to disk.
     */
    internal fun redact(message: String): String {
        val firstLine = message.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val scrubbed = firstLine
            .replace(Regex("(?i)(bearer|token|api[_-]?key|password|secret)\\s*[:=]\\s*\\S+"), "$1=[redacted]")
            .replace(Regex("(?i)(https?://)[^\\s/@]+:[^\\s/@]+@"), "$1[redacted]@")
        return if (scrubbed.length <= MAX_MESSAGE) scrubbed else scrubbed.take(MAX_MESSAGE - 1) + "\u2026"
    }

    private fun load(context: Context): Map<String, Entry> = runCatching {
        val f = file(context)
        if (!f.exists()) return@runCatching emptyMap()
        val arr = JSONArray(f.readText())
        val out = HashMap<String, Entry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tool = o.optString("tool")
            val kind = o.optString("kind")
            if (tool.isBlank()) continue
            out[tool + "|" + kind] = Entry(
                tool = tool,
                kind = kind,
                count = o.optInt("count"),
                lastMessage = o.optString("lastMessage"),
                lastAtMs = o.optLong("lastAtMs"),
            )
        }
        out
    }.getOrDefault(emptyMap())

    private fun write(context: Context, entries: Collection<Entry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("tool", e.tool)
                    .put("kind", e.kind)
                    .put("count", e.count)
                    .put("lastMessage", e.lastMessage)
                    .put("lastAtMs", e.lastAtMs),
            )
        }
        file(context).writeText(arr.toString())
    }
}
