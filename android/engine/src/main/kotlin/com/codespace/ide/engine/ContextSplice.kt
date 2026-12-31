package com.codespace.ide.engine

/**
 * STAGE B (owner authorization 2026-12-03): the deterministic splice.
 *
 * VN Code already summarised whatever the CHARACTER budget forced out (`Summariser` plus the summary
 * ledger at the head of the request). What it never had was a fixed window: the trigger was "when
 * the budget runs out", which depends on message size, so two chats of the same length behaved
 * differently and nothing could be said about when a turn leaves the prompt.
 *
 * This makes the trigger a count. Base44 slices every 10 messages; the same number is used here, so
 * "turn eleven" is when the first turn is summarised, every time. The budget still applies
 * afterwards, as a second bound rather than the only one.
 *
 * Two rules carried over from `HistoryBudget`, because they are already tested invariants:
 * a turn is never split, and the newest message is never dropped.
 */
object ContextSplice {

    data class Plan(
        val messages: List<ChatMessage>,
        val dropped: Int,
        val spliced: Boolean,
    )

    /**
     * Apply the message-count window. [windowMessages] <= 0 disables it, which keeps every existing
     * caller byte-identical until it opts in.
     */
    fun plan(
        history: List<ChatMessage>,
        // 2026-12-31: 0 means NO message-count window. Codex has none - it trims on the token budget
        // alone (auto_compact_token_limit) - and a count was the artificial limit that made a long
        // conversation lose its opening. The budget still decides; this no longer cuts by number.
        windowMessages: Int = 0,
    ): Plan {
        if (windowMessages <= 0 || history.size <= windowMessages) {
            return Plan(history, 0, false)
        }
        var start = history.size - windowMessages
        // Never open the window on an answer whose question was dropped: move forward to the first
        // user message. If there is none (a transcript of replies only), keep the plain cut.
        val firstUser = (start until history.size).firstOrNull { history[it].role == ChatRole.USER }
        if (firstUser != null) start = firstUser
        // The newest message always survives, even if the window is smaller than one turn.
        if (start >= history.size) start = history.size - 1
        val kept = history.subList(start, history.size)
        return Plan(kept, start, start > 0)
    }
}
