package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 2026-12-31 (owner: "there's time under every message sent and replied and also at the end of the
 * day too... I want it too").
 *
 * Codex has no day separator in its TUI history cells - searched tui/src/history_cell.rs and
 * chatwidget.rs for date_separator, timestamp and format_local_time - so by his own rule this takes
 * his app's shape: a quiet dated line whenever the conversation crosses into a new day.
 *
 * Pure, so the rule is pinned without a device. A row with no time (0, restored from a record written
 * before times existed) never opens a day and never closes one, because a guessed date is worse than
 * none.
 */
internal object ChatDayDivider {

    private val FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)

    /** "Dec 31, 2026", or empty when the time is unknown. */
    fun label(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (atMs <= 0L) return ""
        return Instant.ofEpochMilli(atMs).atZone(zone).format(FORMAT)
    }

    /** True when [current] is the first dated row, or belongs to a later day than [previous]. */
    fun opensDay(previousMs: Long, currentMs: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (currentMs <= 0L) return false
        if (previousMs <= 0L) return true
        val a = Instant.ofEpochMilli(previousMs).atZone(zone).toLocalDate()
        val b = Instant.ofEpochMilli(currentMs).atZone(zone).toLocalDate()
        return b.isAfter(a)
    }

    /**
     * The rows with a divider inserted before the first message of each day. A divider is never
     * written to a transcript, so it can never be restored, counted or mistaken for something said.
     */
    fun withDividers(
        rows: List<ChatRowModel>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<ChatRowModel> {
        val out = ArrayList<ChatRowModel>(rows.size + 2)
        var previousMs = 0L
        for (row in rows) {
            val at = timeOf(row)
            if (at > 0L && opensDay(previousMs, at, zone)) {
                out.add(ChatRowModel.DayDivider(label(at, zone)))
            }
            if (at > 0L) previousMs = at
            out.add(row)
        }
        return out
    }

    private fun timeOf(row: ChatRowModel): Long = when (row) {
        is ChatRowModel.User -> row.atMs
        is ChatRowModel.AssistantStream -> row.atMs
        else -> 0L
    }
}
