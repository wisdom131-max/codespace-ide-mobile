package com.codespace.ide.chat.panel

/**
 * Codex's warning family, ported rule for rule.
 *
 * Read from codex-rs on 2026-12-29:
 *  - types: app-server-protocol/src/protocol/v2/notification.rs:31 (WarningNotification{thread_id,
 *    message}), :41 (GuardianWarningNotification{thread_id, message}), protocol/v2/config.rs:1304
 *    (ConfigWarningNotification{summary, details, path, range}), notification.rs:51
 *    (StrictReviewRequiredNotification), plus DeprecationNotice{summary, details} and
 *    AuthRecoveryCompleted{message}.
 *  - rendering: runtime warnings go through on_warning (tui/src/chatwidget/turn_runtime.rs:646-653),
 *    dedupe then history_cell::new_warning_event. Before startup completes they coalesce into one
 *    StartupWarningsCell (tui/src/chatwidget/protocol.rs:436-447, :465-476).
 *  - guardian: suppressed when the message starts with "Automatic approval review approved ("
 *    (protocol.rs:449-454).
 *  - config and deprecation: summary plus ": " plus details (protocol.rs:465-469).
 *  - strict review: one fixed sentence (protocol.rs:455-461).
 *  - auth recovery: a plain history line, the tick plus the message (protocol.rs:428-432).
 *  - dedupe: should_display (tui/src/chatwidget/warnings.rs:44-48).
 *
 * Pure, so every rule is pinned without a session.
 */
internal object WarningLines {

    const val GUARDIAN_APPROVED_PREFIX = "Automatic approval review approved ("

    const val STRICT_REVIEW =
        "This request requires additional safety checks, some tool calls might take extra time"

    const val AUTH_RECOVERED_MARK = "\u2713 "

    fun composed(summary: String, details: String?): String =
        if (details.isNullOrBlank()) summary else summary + ": " + details

    fun guardian(message: String): String? =
        if (message.startsWith(GUARDIAN_APPROVED_PREFIX)) null else message

    fun authRecovered(message: String): String = AUTH_RECOVERED_MARK + message

    fun shouldDisplay(message: String, seen: Set<String>): Boolean =
        message.isNotBlank() && message !in seen

    fun coalesced(startup: List<String>): String =
        startup.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}
