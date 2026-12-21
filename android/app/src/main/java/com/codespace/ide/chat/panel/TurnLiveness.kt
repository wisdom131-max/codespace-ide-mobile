package com.codespace.ide.chat.panel

/**
 * H1 (2026-12-19, owner: "the streaming button goes off even though work isn't done ... I don't
 * know if it is still continuing reply or just stopped").
 *
 * The composer's indicator was derived from ONE question: is a request still running? That is not
 * the unit the owner is watching. A turn is still working while any of three things is true: a
 * request is streaming, a tool round is executing the calls that request asked for, or an attempt
 * has not been finalised yet. Only when all three are false is the turn genuinely idle.
 *
 * This is a pure function so the rule can be tested without an Android session. It is deliberately
 * the ONLY place the three inputs are combined: the 700 ms self-healing sync used to read them
 * inline and, because the tool round ran outside the send job, it concluded "nothing is running"
 * for the whole of every tool round.
 */
internal object TurnLiveness {

    /**
     * True only when nothing can still produce work for this turn.
     *
     * @param requestActive the request job is still running (tokens may still arrive)
     * @param turnActive the tool round or its continuation is still running
     * @param attemptLive the current attempt exists and has not been finalised
     */
    fun nothingRunning(requestActive: Boolean, turnActive: Boolean, attemptLive: Boolean): Boolean =
        !requestActive && !turnActive && !attemptLive

    /**
     * What the owner should see while the turn is alive but no text is arriving: the honest label
     * for "still working, nothing to read yet". A tool round is not a stall and must not be shown
     * as one, and it is not an answer either.
     */
    /**
     * G32 (2026-12-21). Whether a path that is finishing ONE request may switch the indicator off.
     *
     * A provider stream ends before the work does: the tool round and its continuation run outside
     * that request, in their own job. The attempt's `finally` and the send confirmation both used
     * to clear the indicator the moment the request ended, so the sign went out while the tools it
     * asked for were still running - the owner's "mine stops showing the streaming sign even though
     * he's still working". Codex does not have this problem because its indicator is one boolean
     * owned by the turn: set at TurnStarted, cleared only at TurnComplete. This is that ownership
     * rule in one place, so both paths ask the same question.
     *
     * @param turnActive a tool round or its continuation still owns the turn
     * @param owned this path still owns the indicator (a stale attempt may not clear a newer one)
     */
    fun mayClearIndicator(turnActive: Boolean, owned: Boolean): Boolean = owned && !turnActive

    fun workingLabel(turnActive: Boolean, requestActive: Boolean): String? = when {
        turnActive && !requestActive -> "Running the tools this step asked for"
        requestActive -> null
        else -> null
    }
}
