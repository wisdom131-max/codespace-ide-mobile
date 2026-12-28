package com.codespace.ide.chat.panel

/**
 * 2026-12-28 (owner: "how does their streaming button know to stop or wait").
 *
 * Claude Code never calls a turn stalled while something is running. Its stall function takes three
 * arguments and the third is literally `hasActiveTools || isThinking` - while either is true the
 * detector is SUPPRESSED, no matter how long the silence. (Verified line-level in cli.js 2.1.100:
 * `k87(secondsSinceLastToken, responseLength, hasActiveTools||isThinking||mode==="thinking", ...)`
 * returns `{isStalled, stalledIntensity}`.) OpenHands draws the same line from the other side: its
 * stuck state is a repeating-pattern detector over a 20-event window, not a clock, so a long tool
 * call is never "stuck".
 *
 * Ours counted silence on the request and said so after 30 s regardless of what else was true, which
 * is how a notice appeared while a command was running or while a retry wait was already open. The
 * rule belongs in one testable place, so it lives here and [ChatSession.checkStall] only asks.
 */
internal object StallPolicy {

    /**
     * Whether silence is even allowed to mean anything right now.
     *
     * @param runningTool the tool currently executing (empty when none)
     * @param retryWaiting a retry wait is open, so the silence is ours and already explained
     */
    fun mayCount(runningTool: String, retryWaiting: Boolean): Boolean =
        runningTool.isEmpty() && !retryWaiting

    /** The soft row, once per silent span. */
    fun softDue(silentMs: Long, alreadyNoted: Boolean): Boolean =
        silentMs >= StallNotice.SOFT_SILENCE_MS && !alreadyNoted

    /** The hard edge: the transport's own timeout, never a second number. */
    fun hardDue(silentMs: Long): Boolean =
        silentMs >= StreamProgressWatchdog.spanMs()
}
