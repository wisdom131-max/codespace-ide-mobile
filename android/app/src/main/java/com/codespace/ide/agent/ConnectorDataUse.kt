package com.codespace.ide.agent

import java.io.File

/**
 * 2026-12-16 (owner): "get mails, do stuff connectors are supposed to do". Hermes records data use
 * per call (`tools/connectors/data_use.py`), so the agent can answer what it read and from where
 * instead of reconstructing it from memory. VN Code kept nothing, so "what did you read from my
 * mail" had no answer after the turn ended.
 *
 * Only the shape is stored: service, method, path and whether the call worked. The path loses its
 * query string and anything that looks like a credential, because a journal is still persistence.
 */
internal object ConnectorDataUse {

    data class Entry(
        val atMs: Long,
        val service: String,
        val method: String,
        val path: String,
        val outcome: String,
    )

    const val MAX = 400
    private const val SEP = "\u001f"

    fun file(dir: File): File = File(dir, "data-use.jsonl")

    /** Drop the query string and mask anything shaped like a credential. */
    fun redact(path: String): String {
        var p = path.trim()
        val cut = p.indexOfFirst { it == '?' || it == '#' }
        if (cut >= 0) p = p.substring(0, cut)
        p = p.replace(
            Regex("(?i)(token|key|secret|password|bearer)[=/ ]+[^/&\\s]+"),
            "$1=<redacted>",
        )
        return p.take(200)
    }

    fun record(
        dir: File,
        service: String,
        method: String,
        path: String,
        outcome: String,
        nowMs: Long,
    ): Boolean = runCatching {
        val line = listOf(
            nowMs.toString(),
            service.replace(SEP, " "),
            method.uppercase().take(8),
            redact(path),
            outcome.take(24),
        ).joinToString(SEP)
        val existing = runCatching { file(dir).readLines() }.getOrDefault(emptyList())
        val kept = (existing + line).takeLast(MAX)
        file(dir).parentFile?.mkdirs()
        file(dir).writeText(kept.joinToString("\n") + "\n")
        true
    }.getOrDefault(false)

    fun load(dir: File): List<Entry> = runCatching {
        file(dir).readLines().mapNotNull { line ->
            val parts = line.split(SEP, limit = 5)
            if (parts.size < 5) return@mapNotNull null
            val at = parts[0].toLongOrNull() ?: return@mapNotNull null
            Entry(at, parts[1], parts[2], parts[3], parts[4])
        }
    }.getOrDefault(emptyList())

    /** What one service has been asked for, in words the copilot can repeat. */
    fun summary(dir: File, service: String): String {
        val mine = load(dir).filter { it.service == service }
        if (mine.isEmpty()) return "No connector calls recorded for $service."
        val reads = mine.count { it.method == "GET" }
        val writes = mine.count { it.method != "GET" }
        val failed = mine.count { it.outcome != "ok" }
        return "$service: $reads read, $writes write, $failed failed, last ${mine.last().path}."
    }
}
