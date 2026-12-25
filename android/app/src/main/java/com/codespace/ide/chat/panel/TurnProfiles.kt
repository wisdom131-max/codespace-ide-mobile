package com.codespace.ide.chat.panel

import java.io.File

/**
 * G35 (2026-12-21). The per-turn timing profile Codex records and this app did not.
 *
 * Codex, in the same block that emits the terminal turn event (core/src/tasks/mod.rs:900-960):
 * takes `started_at_unix_secs`, `complete_profile_and_duration_ms()` and
 * `time_to_first_token_ms()`, records a turn profile (`record_terminal_turn_profile`,
 * TurnProfileFact), and derives a `ThreadIdleCause` of Completed / Interrupted / Failed from that
 * same event. The profile is what makes "why did that turn feel slow" answerable after the fact
 * instead of only while it is happening.
 *
 * Here the profile is a line of JSON per finished turn in the app's own files directory, capped so
 * it can never grow without bound. It is written from a bus subscriber, so it costs the turn
 * nothing and cannot fail the turn: every write is contained by the caller.
 *
 * The JSON is written and read by hand rather than through org.json, because this store is covered
 * by plain JVM tests and Android's org.json is a stub there. It is a flat object of our own fields,
 * so the small reader below is all the parsing this format will ever need.
 */
internal data class TurnProfile(
    val turnId: String,
    val clientTurnId: String?,
    val startedAtMs: Long,
    val completedAtMs: Long,
    val durationMs: Long,
    val timeToFirstTokenMs: Long?,
    val idleCause: TurnIdleCause,
    val outcome: String,
    val error: String?,
)

internal object TurnProfiles {

    /** The store's file name inside the app's files directory. */
    const val FILE = "turn-profiles.jsonl"

    /** Rows kept. Old rows are dropped by rotation, so the file has a ceiling. */
    const val MAX_ROWS = 500

    /** A profile for a finished turn; null for anything that is not a terminal event. */
    fun of(event: TurnEvent): TurnProfile? = when (event) {
        is TurnEvent.Started -> null
        is TurnEvent.Completed -> TurnProfile(
            turnId = event.turnId,
            clientTurnId = event.clientTurnId,
            startedAtMs = event.startedAtMs,
            completedAtMs = event.completedAtMs,
            durationMs = event.durationMs,
            timeToFirstTokenMs = event.timeToFirstTokenMs,
            idleCause = event.idleCause,
            outcome = "completed",
            error = event.error,
        )
        is TurnEvent.Aborted -> TurnProfile(
            turnId = event.turnId,
            clientTurnId = event.clientTurnId,
            startedAtMs = event.startedAtMs,
            completedAtMs = event.completedAtMs,
            durationMs = event.durationMs,
            timeToFirstTokenMs = null,
            idleCause = event.idleCause,
            outcome = "aborted:" + event.reason.name.lowercase(),
            error = event.error,
        )
    }

    /** Append one row, rotating to the newest [MAX_ROWS] when the file grows past twice that. */
    fun append(file: File, profile: TurnProfile) {
        runCatching {
            file.parentFile?.mkdirs()
            val line = encode(profile)
            file.appendText(line + "\n")
            val rows = file.readLines().filter { it.isNotBlank() }
            // The ceiling is exactly MAX_ROWS: one rotation past it drops the oldest rows, so the
            // file can never grow without bound.
            if (rows.size > MAX_ROWS) {
                file.writeText(rows.takeLast(MAX_ROWS).joinToString("\n") + "\n")
            }
        }
    }

    /** The newest [count] profiles, newest last. Unreadable rows are skipped, never fatal. */
    fun recent(file: File, count: Int = 20): List<TurnProfile> = runCatching {
        if (!file.exists()) return emptyList()
        file.readLines()
            .mapNotNull { parse(it) }
            .takeLast(count)
    }.getOrDefault(emptyList())

    /** How many turns were recorded, and how they ended. For a panel line or a device check. */
    fun summary(file: File): String = runCatching {
        val rows = if (file.exists()) file.readLines().mapNotNull { parse(it) } else emptyList()
        if (rows.isEmpty()) return "No turns recorded yet"
        val completed = rows.count { it.outcome == "completed" && it.error == null }
        val failed = rows.count { it.outcome == "completed" && it.error != null }
        val aborted = rows.count { it.outcome.startsWith("aborted") }
        val median = rows.map { it.durationMs }.sorted().let { it[it.size / 2] }
        "$completed completed, $failed failed, $aborted stopped, median " + (median / 1000) + "s"
    }.getOrDefault("Turn profile unavailable")

    fun encode(profile: TurnProfile): String = buildString {
        append('{')
        appendField("turnId", profile.turnId)
        append(',')
        appendField("clientTurnId", profile.clientTurnId)
        append(',')
        appendNumber("startedAtMs", profile.startedAtMs)
        append(',')
        appendNumber("completedAtMs", profile.completedAtMs)
        append(',')
        appendNumber("durationMs", profile.durationMs)
        append(',')
        appendField("timeToFirstTokenMs", profile.timeToFirstTokenMs?.toString())
        append(',')
        appendField("idleCause", profile.idleCause.name.lowercase())
        append(',')
        appendField("outcome", profile.outcome)
        append(',')
        // 2026-12-25 (Part 24): a provider's error body can echo the request, key included.
        appendField("error", profile.error?.let { com.codespace.ide.agent.CopilotDiag.redact(it) })
        append('}')
    }

    fun parse(line: String): TurnProfile? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val fields = readFlatObject(trimmed) ?: return null
        val turnId = fields["turnId"] ?: return null
        return TurnProfile(
            turnId = turnId,
            clientTurnId = fields["clientTurnId"],
            startedAtMs = fields["startedAtMs"]?.toLongOrNull() ?: 0L,
            completedAtMs = fields["completedAtMs"]?.toLongOrNull() ?: 0L,
            durationMs = fields["durationMs"]?.toLongOrNull() ?: 0L,
            timeToFirstTokenMs = fields["timeToFirstTokenMs"]?.toLongOrNull(),
            idleCause = when (fields["idleCause"]?.uppercase()) {
                "INTERRUPTED" -> TurnIdleCause.INTERRUPTED
                "FAILED" -> TurnIdleCause.FAILED
                else -> TurnIdleCause.COMPLETED
            },
            outcome = fields["outcome"] ?: "completed",
            error = fields["error"],
        )
    }

    // ---- the smallest reader/writer this flat format needs ----

    private fun StringBuilder.appendField(name: String, value: String?) {
        append('"').append(name).append("\":")
        if (value == null) append("null") else append('"').append(escape(value)).append('"')
    }

    private fun StringBuilder.appendNumber(name: String, value: Long) {
        append('"').append(name).append("\":").append(value)
    }

    private fun escape(value: String): String = buildString {
        value.forEach { ch ->
            when {
                ch == '\\' -> append("\\\\")
                ch == '"' -> append("\\\"")
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch < ' ' -> append(' ')
                else -> append(ch)
            }
        }
    }

    /** Reads one flat JSON object into name to value, with null for JSON null. */
    private fun readFlatObject(text: String): Map<String, String?>? {
        val out = HashMap<String, String?>()
        var i = 1
        val end = text.length - 1
        while (i < end) {
            while (i < end && (text[i] == ',' || text[i].isWhitespace())) i++
            if (i >= end) break
            if (text[i] != '"') return null
            val (name, afterName) = readString(text, i) ?: return null
            i = afterName
            while (i < end && text[i].isWhitespace()) i++
            if (i >= end || text[i] != ':') return null
            i++
            while (i < end && text[i].isWhitespace()) i++
            if (i >= end) return null
            if (text[i] == '"') {
                val (value, afterValue) = readString(text, i) ?: return null
                out[name] = value
                i = afterValue
            } else {
                val start = i
                while (i < end && text[i] != ',' && text[i] != '}') i++
                val raw = text.substring(start, i).trim()
                out[name] = if (raw == "null") null else raw
            }
        }
        return out
    }

    private fun readString(text: String, from: Int): Pair<String, Int>? {
        if (text[from] != '"') return null
        val sb = StringBuilder()
        var i = from + 1
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '\\' -> {
                    if (i + 1 >= text.length) return null
                    when (val next = text[i + 1]) {
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        else -> sb.append(next)
                    }
                    i += 2
                }
                ch == '"' -> return sb.toString() to (i + 1)
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return null
    }
}
