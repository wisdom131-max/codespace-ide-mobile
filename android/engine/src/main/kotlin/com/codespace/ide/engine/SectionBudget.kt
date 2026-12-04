package com.codespace.ide.engine

/**
 * OWNER ITEM (2026-12-04): per-section budgets, the way Zed does it.
 *
 * A single cap answers "is the window full". It does not answer "which part is eating it", and it
 * lets one runaway part starve the others: a 20KB tool result can push out the instructions that
 * tell the model what it is allowed to do. This allocates the window per section up front, so each
 * part has a share it is measured against and an overrun is named rather than merely total.
 *
 * Pure arithmetic on purpose: no Android, no I/O, so the shares can be asserted in a unit test.
 *
 * The shares are not a hard refusal. A section over its share is REPORTED, because silently dropping
 * the instructions or the newest message to satisfy an allocation would be worse than being over.
 */
object SectionBudget {

    /** The four parts that actually grow, plus the space reserved for the reply. */
    data class Shares(
        val instructions: Int,
        val tools: Int,
        val history: Int,
        val toolResults: Int,
        val reserved: Int,
    ) {
        val total: Int get() = instructions + tools + history + toolResults + reserved
    }

    /** Percentages, in the order the panel lists them. They sum to 100 by construction. */
    private const val P_INSTRUCTIONS = 20
    private const val P_TOOLS = 25
    private const val P_HISTORY = 40
    private const val P_TOOL_RESULTS = 10
    private const val P_RESERVED = 5

    fun sharesFor(windowTokens: Int): Shares {
        val w = windowTokens.coerceAtLeast(0)
        fun pct(p: Int): Int = (w.toLong() * p / 100L).toInt()
        val s = Shares(
            instructions = pct(P_INSTRUCTIONS),
            tools = pct(P_TOOLS),
            history = pct(P_HISTORY),
            toolResults = pct(P_TOOL_RESULTS),
            reserved = pct(P_RESERVED),
        )
        // Rounding loses at most a few tokens; give the remainder to reserved rather than to a
        // section, so no part is quietly handed more room than its share says.
        val drift = w - s.total
        return if (drift > 0) s.copy(reserved = s.reserved + drift) else s
    }

    /**
     * The share a measured section is judged against, by its label. Unknown labels are judged
     * against nothing (null), so a section the panel adds later cannot silently look compliant.
     */
    fun shareFor(label: String, shares: Shares): Int? = when (label.trim().lowercase()) {
        "instructions", "system" -> shares.instructions
        "tools", "tool definitions" -> shares.tools
        "conversation", "history", "messages" -> shares.history
        "tool results", "results" -> shares.toolResults
        "reserved", "reply" -> shares.reserved
        else -> null
    }

    /** True when this section is over the share it was given. Unknown labels are never "over". */
    fun overShare(label: String, tokens: Int, shares: Shares): Boolean {
        val share = shareFor(label, shares) ?: return false
        if (share <= 0) return false
        return tokens > share
    }

    /** One line naming the sections that are over, for a report or a log. Empty when none are. */
    fun overShareLine(sections: List<ContextMeter.Section>, windowTokens: Int): String {
        if (windowTokens <= 0) return ""
        val shares = sharesFor(windowTokens)
        val over = sections.filter { overShare(it.label, it.tokens, shares) }
        if (over.isEmpty()) return ""
        return over.joinToString("; ") { s ->
            s.label + " " + ContextMeter.format(s.tokens) + " over its " +
                ContextMeter.format(shareFor(s.label, shares) ?: 0) + " share"
        }
    }
}
