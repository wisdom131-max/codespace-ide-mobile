package com.codespace.ide.agent

/**
 * G40 (2026-12-21, owner: "Cover all the gaps"). Codex gives its model `get_context_remaining`: the
 * model can ask how much room is left and plan around it. This app measured context for the owner's
 * panel and told the MODEL nothing, so a copilot near the window limit kept piling work on instead
 * of summarising.
 *
 * Pure, so the wording is pinned without an engine.
 */
internal object ContextRemaining {

    fun describe(
        usedTokens: Int?,
        windowTokens: Int?,
        reportedPromptTokens: Int? = null,
        reportedCompletionTokens: Int? = null,
    ): String {
        if (usedTokens == null || windowTokens == null || windowTokens <= 0) {
            return "No context measurement yet in this conversation. Nothing has been sent, or the " +
                "provider has not reported usage."
        }
        val used = usedTokens.coerceAtLeast(0)
        val free = (windowTokens - used).coerceAtLeast(0)
        val percent = (used * 100 / windowTokens).coerceIn(0, 100)
        val sb = StringBuilder()
        sb.append("Context: ").append(percent).append("% used (").append(used).append(" of ")
            .append(windowTokens).append(" tokens), ").append(free).append(" tokens free.")
        if (reportedPromptTokens != null && reportedCompletionTokens != null) {
            sb.append(" The provider billed ").append(reportedPromptTokens).append(" in and ")
                .append(reportedCompletionTokens).append(" out for the last reply.")
        }
        if (percent >= 90) {
            sb.append(" Very little room is left: summarise what matters and finish, rather than " +
                "starting new work.")
        } else if (percent >= 75) {
            sb.append(" Room is running out: keep new reads small and prefer finishing over " +
                "exploring.")
        }
        return sb.toString()
    }
}
