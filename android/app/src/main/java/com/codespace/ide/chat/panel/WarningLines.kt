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


    /** Codex: FALLBACK_MODEL_METADATA_WARNING_PREFIX (tui/src/chatwidget/warnings.rs:13). */
    const val FALLBACK_METADATA_PREFIX = "Model metadata for `"

    /** Codex: FALLBACK_MODEL_METADATA_WARNING_SUFFIX (warnings.rs:14-15). */
    const val FALLBACK_METADATA_SUFFIX =
        "` not found. Defaulting to fallback metadata; this can degrade performance and cause issues."

    /** Codex's own warning for a model whose metadata it cannot find, word for word. */
    fun fallbackModelMetadata(modelId: String): String =
        FALLBACK_METADATA_PREFIX + modelId + FALLBACK_METADATA_SUFFIX

    /** The model name between prefix and suffix, or null when this is not that warning. */
    fun slugOf(message: String): String? {
        val t = message.trim()
        if (!t.startsWith(FALLBACK_METADATA_PREFIX)) return null
        if (!t.endsWith(FALLBACK_METADATA_SUFFIX)) return null
        return t.removePrefix(FALLBACK_METADATA_PREFIX).removeSuffix(FALLBACK_METADATA_SUFFIX)
    }

    fun composed(summary: String, details: String?): String =
        if (details.isNullOrBlank()) summary else summary + ": " + details

    fun guardian(message: String): String? =
        if (message.startsWith(GUARDIAN_APPROVED_PREFIX)) null else message

    fun authRecovered(message: String): String = AUTH_RECOVERED_MARK + message

    /**
     * Codex's dedupe, both halves (tui/src/chatwidget/warnings.rs:44-48): the message must not have
     * been shown before, and a fallback-metadata warning is additionally suppressed once per MODEL,
     * so the same model repeated is not shown twice while a different model is not swallowed.
     */
    fun shouldDisplay(
        message: String,
        seen: Set<String>,
        // A caller that does not track slugs still gets the message half; only the per-model half
        // needs state, so the default cannot silently suppress an ordinary warning.
        seenSlugs: MutableSet<String> = linkedSetOf(),
    ): Boolean {
        val text = message.trim()
        if (text.isEmpty()) return false
        if (text in seen) return false
        val slug = slugOf(text) ?: return true
        return seenSlugs.add(slug)
    }

    fun coalesced(startup: List<String>): String =
        startup.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}
