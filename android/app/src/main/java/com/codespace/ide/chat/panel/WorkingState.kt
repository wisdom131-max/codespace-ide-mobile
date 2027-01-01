package com.codespace.ide.chat.panel

/**
 * 2026-12-27 (owner: "Fill all the remaining gaps"), the last four rows of the streaming-indicator
 * comparison with Claude Code (audit items 24-50).
 *
 * Each one answers a question the reader actually asks while work is slow:
 *  - what is running right now, and for how long   (Claude: toolWindowStartedAt, hasActiveTools)
 *  - why nothing has appeared yet                  (Claude: waitingLines, isResponseHeld)
 *  - how long have I really been waiting           (Claude: elapsedMs with totalPausedMsRef)
 *  - it stopped: is anything left                  (Claude: idleNudge, lastQueryCompletionTime)
 *
 * Pure and clock-injected, so every rule is testable without a socket or a real delay.
 */
internal object WorkingState {

    /** The tool window: the name of the call executing now, or null when none is. */
    fun toolLabel(toolName: String?): String? {
        val n = toolName?.trim().orEmpty()
        return if (n.isEmpty()) null else "Running " + n
    }

    /**
     * Why nothing is on screen yet. A queue is the reader's own doing and is named as such; waiting
     * for a first word is the provider's, and names the model so a slow model is identifiable.
     */
    /**
     * 2027-01-01: how long a turn must sit silent before the waiting line is worth drawing. A fast
     * turn is never narrated at; a slow provider is, which is the whole point of the line.
     */
    const val WAIT_LINE_AFTER_MS: Long = 3_000L

    /** Whether the waiting line should be drawn at all. A queue always is; silence only after a while. */
    fun waitingLineVisible(queued: Int, awaitingFirstWord: Boolean, waitedMs: Long): Boolean =
        queued > 0 || (awaitingFirstWord && waitedMs >= WAIT_LINE_AFTER_MS)

    fun waitingLine(queued: Int, awaitingFirstWord: Boolean, modelLabel: String): String? = when {
        queued > 0 && queued == 1 -> "One message is queued behind this turn"
        queued > 1 -> queued.toString() + " messages are queued behind this turn"
        awaitingFirstWord && modelLabel.isNotBlank() -> "Waiting for " + modelLabel + " to start answering"
        awaitingFirstWord -> "Waiting for the model to start answering"
        else -> null
    }

    /**
     * Elapsed time with the paused spans removed. A retry wait is not work, and counting it makes
     * every slow provider look slower than it is (Claude keeps totalPausedMsRef for this).
     */
    fun elapsedSeconds(startedMs: Long, pausedMs: Long, nowMs: Long): Long {
        if (startedMs <= 0L) return 0L
        return ((nowMs - startedMs - pausedMs.coerceAtLeast(0L)) / 1000L).coerceAtLeast(0L)
    }

    /**
     * The nudge after a turn closes with work still open. One line, only when there is something
     * left, and it says what: an open board, an active goal, or both.
     */
    fun idleNudge(openSteps: Int, goalActive: Boolean): String? {
        if (openSteps <= 0 && !goalActive) return null
        if (openSteps > 0 && goalActive) {
            return "Not finished: " + openSteps + " step(s) still open on the goal. Say continue."
        }
        if (openSteps > 0) {
            return "Not finished: " + openSteps + " step(s) still open on the plan. Say continue."
        }
        return "The goal is still open. Say continue."
    }
}
