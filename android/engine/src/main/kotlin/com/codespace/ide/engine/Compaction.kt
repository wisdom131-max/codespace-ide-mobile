package com.codespace.ide.engine


/**
 * 2026-12-24 (owner: "implement the remaining 14 rows"). Codex compacts a long thread by asking the
 * model for a handoff summary and pinning it at the head of the next request
 * (codex-rs/prompts/templates/compact/prompt.md). Ours summarised dropped turns mechanically in
 * SummaryLedger, so what left the window was a list of who said what, never a statement of what the
 * work IS. This is the model-call half: prompt, transcript, pinned result.
 *
 * Pure by construction: the sampler is a lambda, so every rule here is testable without a provider.
 */
object Compaction {

    /** A compaction is worth a model call only when the window is actually overflowing. */
    const val TRIGGER_RATIO = 1.0

    /**
     * Codex's ceiling for the compacted message, verified 2026-12-25 in
     * codex-rs/core/src/compact.rs: `COMPACT_USER_MESSAGE_MAX_TOKENS = 20_000`. Our engine counts
     * characters, and the usual four-characters-per-token ratio makes that 80,000. The caller's
     * budget share still binds first, so this is a ceiling and not a target.
     */
    const val MAX_SUMMARY_CHARS = 80_000

    data class Pinned(val summary: String, val coveredThroughId: String, val atMs: Long)

    /** Should this turn spend a model call compacting? */
    fun shouldRun(historyChars: Int, budgetChars: Int, coveredThroughId: String, newestId: String): Boolean {
        if (budgetChars <= 0) return false
        if (historyChars < (budgetChars * TRIGGER_RATIO).toInt()) return false
        // Already compacted through the newest message: nothing new to fold in.
        return coveredThroughId != newestId
    }

    /** The transcript handed to the model: role and text, oldest first, nothing invented. */
    fun transcript(rows: List<Triple<String, String, String>>): String =
        rows.joinToString("\n\n") { (_, role, text) -> role.uppercase() + ": " + text.trim() }

    /** The summary as it is pinned: trimmed, capped, and empty when the model said nothing usable. */
    fun normalise(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        return if (text.length <= MAX_SUMMARY_CHARS) text else text.take(MAX_SUMMARY_CHARS) + "\n(truncated)"
    }

    /** How the pinned summary is labelled at the head of the request. Never mistakable for a turn. */
    fun header(prefix: String, summary: String): String {
        val label = prefix.trim().ifEmpty { "Summary of the conversation so far:" }
        return label + "\n" + summary.trim()
    }
}

