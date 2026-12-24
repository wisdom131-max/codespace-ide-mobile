package com.codespace.ide.diagnostics

import java.util.concurrent.ConcurrentHashMap

/**
 * 2026-12-24 (owner: "complete the remaining 8"). Codex instruments its own work with named OTel
 * metrics (codex-rs/otel/src/metrics, names verified in source: codex.conversation.turn.count,
 * codex.api_request, codex.api_request.duration_ms, codex.agent_response, codex.approval.requested,
 * codex.additional_context.value_bytes, codex.artifact.operation.started). The app had turn profiles
 * and a diag log but no instrument a number could be read from.
 *
 * This is the instrument set. Names that Codex already uses keep Codex's exact name, so the two
 * sides can be read side by side; anything Codex does not name carries a vn. prefix rather than a
 * made-up codex.* name, because a false codex.* name would make the comparison lie.
 *
 * The aggregate is pure and lives in memory, so it is testable without Android; the file sink is
 * attached once with a directory and appends JSONL with a size cap, so a session's numbers survive
 * a restart without growing without bound.
 */
object Otel {

    const val MAX_FILE_BYTES = 256 * 1024

    /** One instrument's running numbers. */
    data class Agg(
        var count: Long = 0,
        var sum: Double = 0.0,
        var min: Double = Double.MAX_VALUE,
        var max: Double = -Double.MAX_VALUE,
        var last: Double = 0.0,
    ) {
        fun add(v: Double) {
            count++
            sum += v
            if (v < min) min = v
            if (v > max) max = v
            last = v
        }
        val avg: Double get() = if (count == 0L) 0.0 else sum / count
    }

    private val aggs = ConcurrentHashMap<String, Agg>()
    private val attrCounts = ConcurrentHashMap<String, Long>()

    @Volatile private var sink: java.io.File? = null

    /** Attach the file sink. Called once; passing null detaches it. */
    fun attach(dir: java.io.File?) {
        sink = dir?.let { java.io.File(it, "otel-metrics.jsonl") }
    }

    fun counter(name: String, attrs: Map<String, String> = emptyMap(), value: Double = 1.0) {
        record(name, value, attrs)
    }

    fun histogram(name: String, value: Double, attrs: Map<String, String> = emptyMap()) {
        record(name, value, attrs)
    }

    private fun record(name: String, value: Double, attrs: Map<String, String>) {
        if (name.isBlank()) return
        aggs.computeIfAbsent(name) { Agg() }.add(value)
        val key = if (attrs.isEmpty()) name else name + "{" + attrs.toSortedMap()
            .entries.joinToString(",") { it.key + "=" + it.value } + "}"
        attrCounts.merge(key, 1L, Long::plus)
        append(name, value, attrs)
    }

    private fun append(name: String, value: Double, attrs: Map<String, String>) {
        val file = sink ?: return
        runCatching {
            if (file.isFile && file.length() > MAX_FILE_BYTES) {
                // One rotation generation: the older half is dropped, never the whole file.
                val keep = file.readLines().takeLast(2_000)
                file.writeText(keep.joinToString("\n") + "\n")
            }
            file.appendText(
                "{\"name\":\"" + name + "\",\"value\":" + value +
                    (if (attrs.isEmpty()) "" else ",\"attrs\":" +
                        attrs.toSortedMap().entries.joinToString(",", "{", "}") {
                            "\"" + it.key + "\":\"" + it.value + "\""
                        }) + "}\n",
            )
        }
    }

    /** The numbers, one line per instrument, worst-first by count. */
    fun summary(limit: Int = 40): String {
        if (aggs.isEmpty()) return "No instruments have recorded anything yet."
        val rows = aggs.entries.sortedByDescending { it.value.count }.take(limit)
        return buildString {
            append("Instruments (").append(aggs.size).append("):")
            for ((name, a) in rows) {
                append("\n  ").append(name).append(": count=").append(a.count)
                append(" avg=").append(fmt(a.avg)).append(" min=").append(fmt(a.min))
                append(" max=").append(fmt(a.max))
            }
        }
    }

    /** The per-attribute tallies, for "how many approvals, per tool". */
    fun breakdown(name: String, limit: Int = 20): String {
        val rows = attrCounts.entries.filter { it.key.startsWith(name) }
            .sortedByDescending { it.value }.take(limit)
        if (rows.isEmpty()) return "Nothing recorded for " + name + "."
        return rows.joinToString("\n") { "  " + it.key + ": " + it.value }
    }

    fun value(name: String): Agg? = aggs[name]

    fun reset() {
        aggs.clear()
        attrCounts.clear()
    }

    private fun fmt(v: Double): String =
        if (v == Double.MAX_VALUE || v == -Double.MAX_VALUE) "0"
        else if (v == v.toLong().toDouble()) v.toLong().toString()
        else String.format("%.1f", v)
}
