package com.codespace.ide.agent.facts

import java.util.Calendar

/**
 * 2026-12-15 (owner): the fact panel should read as "today's summaries, yesterday's summaries, and
 * the daily history", with the day acting as an optional filter. The grouping is pure so the labels
 * are decided by a test rather than by whatever the phone clock happens to say at render time.
 */
internal object SummaryDays {

    /** "Today", "Yesterday", or a date like "13 Dec". */
    fun label(atMs: Long, nowMs: Long): String {
        val days = daysApart(atMs, nowMs)
        return when (days) {
            0L -> "Today"
            1L -> "Yesterday"
            else -> dayName(atMs)
        }
    }

    /** Newest day first, and inside a day the newest summary first. */
    fun group(entries: List<Pair<Long, String>>, nowMs: Long): List<Pair<String, List<String>>> {
        val ordered = entries.filter { it.second.isNotBlank() }.sortedByDescending { it.first }
        val out = LinkedHashMap<String, MutableList<String>>()
        for ((atMs, text) in ordered) {
            val label = label(atMs, nowMs)
            out.getOrPut(label) { mutableListOf() }.add(text)
        }
        return out.map { it.key to it.value.toList() }
    }

    /**
     * 2026-12-15 (owner): "session-conversation scoped history so you can know the summary of the
     * separate/all sessions". MemorySummary writes each summary under the topic `session:<id>`, so the
     * session is read back from the topic rather than stored a second time.
     */
    fun sessionOf(topic: String): String? {
        val t = topic.trim()
        if (!t.startsWith("session:")) return null
        return t.removePrefix("session:").trim().ifEmpty { null }
    }

    /** The last six characters are enough to tell two session ids apart inside a chip. */
    fun shortSession(id: String): String = if (id.length <= 6) id else "\u2026" + id.takeLast(6)

    /** Whole days between two instants, counted on local midnights. */
    fun daysApart(atMs: Long, nowMs: Long): Long {
        val a = midnight(atMs)
        val b = midnight(nowMs)
        return Math.round((b - a).toDouble() / 86_400_000.0)
    }

    private fun midnight(ms: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ms
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun dayName(ms: Long): String {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ms
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val month = cal.getDisplayName(Calendar.MONTH, Calendar.SHORT, java.util.Locale.getDefault())
        return "" + day + " " + month
    }
}
