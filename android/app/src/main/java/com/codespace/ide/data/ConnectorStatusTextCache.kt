package com.codespace.ide.data

import android.content.Context

/**
 * 2026-12-15 (owner): a slow or sleeping backend must not erase an answer the app already had.
 *
 * Separate from [ConnectorStatusCache], which the Connectors Hub uses for its list. This one keeps
 * the last good status TEXT and when it was seen, so a failed refresh can say "last known 4 minutes
 * ago" instead of nothing. It is a cache, never a substitute for a fresh read: the age is always
 * printed alongside it, so stale state cannot be presented as current.
 */
object ConnectorStatusTextCache {

    private const val PREFS = "vncode_connector_status_text"
    private const val KEY_TEXT = "text"
    private const val KEY_AT = "at"

    fun save(context: Context, text: String, nowMs: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_TEXT, text).putLong(KEY_AT, nowMs).apply()
        }
    }

    /** The last good status and when it was seen, or null when nothing was ever cached. */
    fun load(context: Context): Pair<String, Long>? {
        val prefs = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }.getOrNull() ?: return null
        val text = prefs.getString(KEY_TEXT, null)?.takeIf { it.isNotBlank() } ?: return null
        val at = prefs.getLong(KEY_AT, 0L)
        if (at <= 0L) return null
        return text to at
    }

    /** The sentence that makes staleness explicit, so it can never read as current. */
    fun agedNote(seenAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val minutes = ((nowMs - seenAtMs).coerceAtLeast(0L)) / 60_000L
        return if (minutes <= 0L) "last known less than a minute ago"
        else "last known " + minutes + " minute" + (if (minutes == 1L) "" else "s") + " ago"
    }
}
