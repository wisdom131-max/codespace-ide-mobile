package com.codespace.ide.chat.panel

import java.time.Instant
import java.time.ZoneId

/**
 * 2026-12-31 (owner: "there's time under every message sent and replied... I want it too").
 *
 * Codex has no per-message timestamp or date separator in its TUI history cells, verified by
 * searching tui/src/history_cell.rs and chatwidget.rs for timestamp, date_separator and format_local_time.
 * So by his own rule this takes his app's shape instead: the hour and minute under each message.
 *
 * Pure so the wording is pinned without a device. Unknown time (0) is never drawn, because a made-up
 * clock reading is worse than none.
 */
internal object ChatTimeLabel {

    /** "14:05" for a message, empty when the time is unknown. */
    fun format(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (atMs <= 0L) return ""
        val t = Instant.ofEpochMilli(atMs).atZone(zone)
        val hh = if (t.hour < 10) "0" + t.hour else t.hour.toString()
        val mm = if (t.minute < 10) "0" + t.minute else t.minute.toString()
        // 2026-12-31 (owner: "mine doesn't have the am and pm stuff"): 12 hour with AM/PM.
        val suffix = if (t.hour < 12) " AM" else " PM"
        val h12 = when { t.hour == 0 -> 12; t.hour > 12 -> t.hour - 12; else -> t.hour }
        return h12.toString() + ":" + mm + suffix
    }
}
