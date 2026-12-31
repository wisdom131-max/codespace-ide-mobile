package com.codespace.ide.engine

/**
 * History budget: how much of the session transcript rides along on a send.
 * Compact/Balanced/Full keep the most recent N messages within a char cap
 * (Compact 6 / 12k, Balanced 12 / 24k, Full 24 / 48k) — the surviving modes
 * from the archived engine, rebuilt without its history-budget code.
 * The newest messages always survive; oldest are dropped first.
 */
enum class HistoryMode(val limitPercent: Int) {
    // 2026-12-24 (owner: "close all the gaps"): 12 messages / 24,000 chars was about three
    // exchanges, and it was the real cause of "it forgot what we were discussing". Codex keeps the
    // whole rollout and compacts by token budget instead of by message count; until our compaction
    // runner exists, the window has to be wide enough that a normal conversation never hits it.
    // 2026-12-28 (owner: "What does the history mode stuff do if it is helpful leave it if it's not
    // match codex's own"). As a MESSAGE COUNT it was not helpful: it cut a conversation at 12/40/80
    // messages whatever the tokens weighed, which is the forgetting he reported. Codex has no such
    // setting; it has ONE limit - tokens used against `auto_compact_token_limit` - and that limit is
    // configurable. So the three modes now choose the LIMIT as a share of the model's real window,
    // which keeps his control, keeps the setting honest, and removes the artificial cap.
    COMPACT(60),
    BALANCED(85),
    FULL(100);

    companion object {
        fun parse(name: String?): HistoryMode =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: BALANCED

        /**
         * F1 (2026-12-20): the order the setting cycles through, smallest window first.
         *
         * The mode was already honoured by the engine and could only ever be BALANCED, because
         * nothing set it: the default was the only value that reached a request. This names the
         * cycle so the settings row is a one-liner and the order is testable.
         */
        fun cycle(name: String?): String = when (parse(name)) {
            COMPACT -> BALANCED
            BALANCED -> FULL
            FULL -> COMPACT
        }.name

        /** One line, in the user's terms: what the window holds, not the enum's name. */
        fun describe(name: String?): String {
            val m = parse(name)
            return when (m) {
                COMPACT -> "Compact - use " + m.limitPercent + "% of the context window"
                BALANCED -> "Balanced - use " + m.limitPercent + "% of the context window"
                FULL -> "Full - use " + m.limitPercent + "% of the context window (largest prompt)"
            }
        }
    }
}

object HistoryBudget {

    /**
     * STAGE B (owner decision 2026-12-03): the deterministic splice.
     *
     * Base44 cuts the conversation into fixed 10-MESSAGE windows. Counting messages is predictable
     * and costs no model call, which is why it is copied here rather than summarising per turn.
     * `HistoryMode.keepMessages` already bounds the window; this names the number so the trigger is
     * one constant instead of a number hidden in a mode table.
     */
    const val WINDOW_MESSAGES = 10

    /**
     * The floor: the newest turn is always kept, even when it alone exceeds the budget.
     *
     * It stays at ONE turn on purpose. Two turns looked safer, but it forced a second turn in when
     * the budget could not hold it, which is worse than having less history, and it broke the
     * existing contract that a dropped question takes its answer with it. One turn is the real
     * guarantee the engine already made; naming it makes that explicit instead of incidental.
     */
    const val MIN_TURN_GROUPS = 1

    /** Said plainly in the text when a single message had to be shortened. */
    const val TRIM_MARKER = "\n[... shortened to fit the context budget ...]"


    /**
     * Select the outgoing message window: last keepMessages messages, then the
     * oldest dropped until the char cap fits. Returns the same list instance
     * when it already fits (cheap path — allocation-free for typical sends).
     */
    /**
     * The result of fitting history to a HARD request budget (not the mode preference above).
     * Reported, not logged silently: the owner is entitled to know that older turns did not travel.
     */
    data class Fit(val messages: List<ChatMessage>, val droppedMessages: Int, val droppedChars: Int)

    /**
     * Fit the window inside a hard character budget, oldest turns dropped first.
     *
     * Priority, and the order is the point:
     *  1. The NEWEST message always travels, even alone and even if it busts the budget. Dropping
     *     the sentence the owner just typed would answer a question nobody asked; refusing and
     *     saying "too large" is the honest outcome, and that is a verdict we now have.
     *  2. A turn's assistant reply is dropped together with the user message that produced it, so
     *     the model never sees an answer to a question that is no longer in the window.
     *  3. Oldest goes first. Recent context is worth more than the start of the conversation.
     *
     * budgetChars <= 0 means "no hard budget": the call is a no-op and today's behaviour is kept
     * byte for byte, which is what every existing endpoint gets until a limit is actually learned.
     */
    fun fit(
        history: List<ChatMessage>,
        mode: HistoryMode,
        systemChars: Int,
        budgetChars: Int,
    ): Fit {
        val selected = select(history, mode)
        if (budgetChars <= 0) return Fit(selected, 0, 0)
        val space = (budgetChars - systemChars).coerceAtLeast(0)
        var total = selected.sumOf { it.text.length }
        if (total <= space) return Fit(selected, 0, 0)
        // Group into TURNS first: a user message and everything the model answered belong together.
        // Dropping one without the other leaves the model reading an answer to a question it can no
        // longer see, which is worse than having less history.
        val groups = ArrayList<MutableList<ChatMessage>>()
        for (m in selected) {
            if (m.role == ChatRole.USER || groups.isEmpty()) groups.add(mutableListOf(m))
            else groups.last().add(m)
        }
        val keptGroups = ArrayList<MutableList<ChatMessage>>()
        var chars = 0
        for (g in groups.indices.reversed()) {
            val gChars = groups[g].sumOf { it.text.length }
            val isNewest = keptGroups.isEmpty()
            if (!isNewest && chars + gChars > space) break
            keptGroups.add(groups[g])
            chars += gChars
        }
        keptGroups.reverse()
        val result: List<ChatMessage> = keptGroups.flatten()
        val droppedMessages = selected.size - result.size
        val droppedChars = selected.sumOf { it.text.length } - result.sumOf { it.text.length }
        return Fit(result, droppedMessages, droppedChars)
    }

    /**
     * STAGE B: cut [text] to at most [maxChars], ending on a line boundary when one exists in the
     * last fifth of the allowed room. A mid-line cut can split a string literal or a keyword, which
     * reads as corruption; a line boundary reads as truncation.
     */
    fun trimAtLineBoundary(text: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        val room = (maxChars - TRIM_MARKER.length).coerceAtLeast(0)
        if (room <= 0) return TRIM_MARKER.trimStart()
        val cut = text.lastIndexOf('\n', startIndex = (room - 1).coerceAtLeast(0))
        // Prefer ANY real line boundary over a mid-line cut; fall back to the exact room only when
        // the text has no newline at all.
        val keep = if (cut > 0) cut else room
        return text.substring(0, keep).trimEnd() + TRIM_MARKER
    }

    /**
     * 2026-12-28 (owner: "What does the history mode stuff do if it is helpful leave it if it's not
     * match codex's own"). It is not helpful as a count, and it is gone: no message cut, no separate
     * char cap per mode. The whole thread travels and the TOKEN limit decides what leaves
     * (TokenBudget, Codex's single number). `fit` below still owns the hard request budget, which is a
     * different and real bound - what a provider will actually accept.
     */
    fun select(history: List<ChatMessage>, mode: HistoryMode): List<ChatMessage> = history
}
