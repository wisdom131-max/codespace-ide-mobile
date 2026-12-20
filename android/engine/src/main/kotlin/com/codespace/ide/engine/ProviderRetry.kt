package com.codespace.ide.engine

/**
 * Item 36 - WHEN TO TRY AGAIN, decided once, in one place.
 *
 * The engine already knows whether a failure was retryable ([ChatError.retryable]) and whether a
 * stream was cut short ([FinishReason.INTERRUPTED]). What it did not have is a policy: the answer
 * to "again, or not?" was spread across the call site, which is how a rate limit becomes a busy
 * loop and how a completed tool call becomes a duplicated one.
 *
 * Three rules, in the order they are applied:
 *
 *  1. **A side effect already happened, so no.** If the turn executed a tool that changed
 *     something outside the app - a write, a push, a service call - a retry would run the same
 *     request again. The failure is reported instead. This is the rule that has to win over every
 *     other rule, because it is the only one whose mistake is invisible to the user.
 *  2. **The provider said no, so no.** A non-retryable error (bad key, model not served, out of
 *     credits, payload too large) does not become retryable by waiting.
 *  3. **Otherwise, bounded backoff.** At most [MAX_ATTEMPTS] tries, a growing delay, and a
 *     `Retry-After` from the provider honoured when it is short enough to wait for.
 *
 * Pure: no clock, no sleep, no network. It returns a decision; the caller waits. That is what makes
 * the policy testable with no provider stubbed at all.
 */
object ProviderRetry {

    const val MAX_ATTEMPTS = 3
    const val BASE_DELAY_MS = 500L
    const val MAX_DELAY_MS = 8_000L

    /**
     * F5 (2026-12-20): a connection failure is not the same failure as a provider that keeps
     * refusing, and Codex does not count it in the same budget (a phone coming out of a tunnel is
     * never told it has used up its attempts). So a dropped connection has no attempt ceiling here
     * either: the delay is capped instead, which bounds the cost without ever telling the user that
     * waiting is pointless when the only problem is that the signal is gone.
     */
    const val MAX_CONNECTION_DELAY_MS = 30_000L

    /** Longer than this and waiting is worse than telling the user to come back. */
    const val MAX_HONOURED_RETRY_AFTER_SEC = 60

    data class Decision(
        val retry: Boolean,
        val delayMs: Long,
        /** One sentence, shown to the user when [retry] is false. Never a raw provider body. */
        val why: String,
    )

    /**
     * @param error the classified failure, or null when the stream simply stopped
     *   ([FinishReason.INTERRUPTED] with no error body - a dropped connection).
     * @param attempt 1 for the first retry after the original request.
     * @param sideEffectDone true when a tool in this turn already changed something outside the app.
     */
    fun decide(
        error: ChatError?,
        attempt: Int,
        sideEffectDone: Boolean,
        /** Seed for the delay jitter. Same seed and attempt give the same delay, so it is testable. */
        seed: Long = 0L,
    ): Decision {
        if (sideEffectDone) {
            return Decision(
                retry = false,
                delayMs = 0,
                why = "A tool in this turn already changed something, so it is not retried automatically: " +
                    "check the result before asking again.",
            )
        }
        if (attempt < 1) return Decision(false, 0, "Nothing to retry.")
        // A connection failure has no attempt ceiling: the network coming back is not something a
        // count can decide, and "gave up after 3 attempts" is a lie about a phone in a lift.
        if (!isConnectionFailure(error) && attempt >= MAX_ATTEMPTS) {
            return Decision(
                retry = false,
                delayMs = 0,
                why = "Gave up after " + MAX_ATTEMPTS + " attempts." + (error?.let { " " + it.userVerdict } ?: ""),
            )
        }
        if (error != null && !error.retryable) {
            return Decision(retry = false, delayMs = 0, why = error.userVerdict)
        }
        // A dropped stream with no error body is a transport interruption: retry it, because no
        // provider verdict was received.
        val askedWait = (error as? ChatError.RateLimited)?.retryAfterSec ?: 0
        if (askedWait > MAX_HONOURED_RETRY_AFTER_SEC) {
            return Decision(
                retry = false,
                delayMs = 0,
                why = "The provider asked for a wait of " + askedWait + " seconds. That is too long to hold " +
                    "the message open; send it again when the wait is over.",
            )
        }
        val delay = when {
            askedWait > 0 -> askedWait * 1000L
            else -> backoff(attempt, seed, isConnectionFailure(error))
        }
        return Decision(retry = true, delayMs = delay, why = "Retrying")
    }

    /**
     * 500 ms, 1 s, 2 s, 4 s, capped - plus jitter.
     *
     * F5 (2026-12-20): the old version was deliberately jitter-free "because a jittered delay is
     * untestable", and the cost of that was real: every device retrying after the same outage waits
     * the same time and hits the provider together, which is the stampede jitter exists to break up.
     * Codex uses full jitter; this uses a +/-15% band instead, because full jitter can produce a
     * near-zero retry that looks to a user like the app hammering the provider.
     *
     * Still pure and still testable: the jitter is a function of the seed and the attempt, so a test
     * that passes a seed gets the same answer every time.
     */
    fun backoff(attempt: Int, seed: Long = 0L, connection: Boolean = false): Long {
        val ceiling = if (connection) MAX_CONNECTION_DELAY_MS else MAX_DELAY_MS
        var ms = BASE_DELAY_MS
        var i = 1
        while (i < attempt) {
            ms *= 2
            if (ms >= ceiling) {
                ms = ceiling
                break
            }
            i++
        }
        if (seed == 0L) return ms
        // A deterministic fraction in [0,1) from the seed and the attempt, then a 0.85..1.15 band.
        val mixed = (seed * 31L + attempt * 2_654_435_761L) and 0x7FFFFFFFL
        val fraction = (mixed % 1000L) / 1000.0
        val jittered = (ms * (0.85 + 0.30 * fraction)).toLong()
        return jittered.coerceAtMost(ceiling).coerceAtLeast(BASE_DELAY_MS / 2)
    }

    /**
     * A failure where no provider verdict was ever received, or one that names the connection
     * itself. Both mean the request may never have arrived, which is why they get their own budget.
     */
    fun isConnectionFailure(error: ChatError?): Boolean = error == null || error is ChatError.Network

    /**
     * Whether a finished turn may be retried at all, from the verdict alone. A ceiling is
     * CONTINUED (the answer exists, it is just incomplete), not retried - retrying a ceiling throws
     * away the part the user can already read.
     */
    fun retryableVerdict(finish: FinishReason): Boolean = when (finish) {
        FinishReason.INTERRUPTED, FinishReason.UNKNOWN -> true
        FinishReason.NATURAL, FinishReason.STOP_SEQUENCE, FinishReason.TOOL_CALLS -> false
        FinishReason.OUTPUT_LIMIT -> false
        FinishReason.CONTENT_FILTER, FinishReason.CANCELLED -> false
        // FAILED is a recorded outcome, and the verdict alone cannot say whether repeating it is
        // safe: an auth rejection must never be retried while a 429 should be. The failure's own
        // RecoveryPlan already answers that with the status code, so the verdict grants nothing.
        FinishReason.FAILED -> false
    }
}
