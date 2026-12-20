package com.codespace.ide.engine

/**
 * F3 (2026-12-20): what to do when the provider says the request is too large.
 *
 * The app used to dead-end here: PromptTooLarge was classified non-retryable, the card said
 * "shorten the history or continue in a new session", and nothing actually shortened anything. The
 * user was told to do work the app could do itself.
 *
 * Codex never retries an oversized request as-is (ContextWindowExceeded is RetryPolicy::Never) and
 * it does not dead-end either: it compacts the history and sends the smaller request. This is the
 * same move, using the history modes the engine already has, so it costs no model call and no new
 * machinery: the next smaller mode drops older turns and retries once.
 *
 * Deliberately NOT a loop: one step down per turn, and COMPACT is the floor. If the request is
 * still too large at the floor, the honest message comes back, because repeating a request that
 * cannot fit only wastes a round trip.
 */
object ContextReduction {

    const val FULL = "FULL"
    const val BALANCED = "BALANCED"
    const val COMPACT = "COMPACT"

    /** The next smaller history mode, or null when there is nothing left to drop. */
    fun next(current: String?): String? = when (current?.trim()?.uppercase()) {
        FULL -> BALANCED
        BALANCED -> COMPACT
        else -> null // COMPACT is the floor; an unknown mode is treated as already minimal
    }

    /** True when this failure is one a smaller history could plausibly fix. */
    fun canReduce(error: ChatError?): Boolean = error is ChatError.PromptTooLarge

    /** What the thinking tree says, so the reduction is never silent. */
    fun note(from: String?, to: String): String =
        "This conversation is larger than the model accepts, so older turns were dropped " +
            "(history " + (from ?: BALANCED) + " to " + to + ") and it was sent again. " +
            "Nothing was deleted from the transcript."
}
