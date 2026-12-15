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
