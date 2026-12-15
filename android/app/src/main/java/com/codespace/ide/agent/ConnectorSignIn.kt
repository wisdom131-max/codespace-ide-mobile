package com.codespace.ide.agent

/**
 * 2026-12-15 (owner): "he always gets stuck while trying". A sign-in card could be shown and never
 * answered, and nothing recorded how long the copilot had been waiting: the next `use_connector`
 * went out regardless, failed with a bare 401, and the copilot either retried or waited on a card
 * the owner had long since abandoned.
 *
 * Hermes bounds this: `manage_connections` holds a connection for a 10-minute deadline and reports
 * the pending state instead of re-attempting (`tools/connectors/manage.py`). This is the same bound
 * with VN Code's own pieces: a start time recorded when the card is raised, and a deadline after
 * which the copilot is told the sign-in expired and given the way back in, rather than calling a
 * service it cannot reach.
 */
internal object ConnectorSignIn {

    /** How long a raised sign-in card stays live. Hermes uses the same ten minutes. */
    const val DEADLINE_MS = 10 * 60 * 1000L

    /** True once a raised card is too old to be waiting on. */
    fun expired(startedAtMs: Long?, nowMs: Long): Boolean {
        if (startedAtMs == null) return false
        return nowMs - startedAtMs >= DEADLINE_MS
    }

    /** Minutes left on a live card, for the message the model relays. */
    fun minutesLeft(startedAtMs: Long, nowMs: Long): Int {
        val left = DEADLINE_MS - (nowMs - startedAtMs)
        if (left <= 0L) return 0
        return ((left + 59_999L) / 60_000L).toInt()
    }

    /** Said when the card is still live, so the copilot waits instead of calling. */
    fun waiting(displayName: String, minutesLeft: Int): String =
        "The Connect $displayName card is still open, about $minutesLeft minute(s) left on it. " +
            "Do not call the service again yet and do not raise a second card: ask the owner to " +
            "finish the sign-in, then continue."

    /** Said when the card outlived its deadline. */
    fun expiredNotice(displayName: String): String =
        "The Connect $displayName sign-in expired after 10 minutes without being finished, so it " +
            "was not completed and nothing was called. If the owner still wants it, call " +
            "request_connector for $displayName once to raise a fresh card; otherwise say it was " +
            "not connected and move on."
}
