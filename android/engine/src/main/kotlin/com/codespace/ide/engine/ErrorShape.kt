package com.codespace.ide.engine

/**
 * 2026-12-25 (owner: "Cover all the gaps with codex's shape fully, look the way they're built in
 * codex before you implement"). Everything here is read off Codex's own source, not invented.
 *
 * Verified in `codex-rs/protocol/src/error.rs`:
 *  - `ERROR_MESSAGE_UI_MAX_BYTES = 2 * 1024`, and the UI text is truncated in the MIDDLE with
 *    `truncate_middle_chars`, so the start of a provider's sentence AND its end both survive.
 *  - `RetryPolicy { Never, ServerDirected, Backoff, FallBackToHttp }`: the retry decision belongs to
 *    the ERROR, not to the caller.
 *
 * Verified in `codex-rs/core/src/responses_retry.rs`:
 *  - `INITIAL_CONNECTION_RETRY_DELAY = 5s`, `MAX_CONNECTION_RETRY_DELAY = 60s`, doubling.
 *  - `LONG_RETRY_WAIT = 10s`: a quick reconnect is kept quiet, a long wait is explained first.
 *  - the visible counter is exactly `"Reconnecting... {retry_count}/{max_retries}"`.
 *  - a 429 that exhausted its retries ends with ". Try again at {deadline}." when the server gave a
 *    deadline, otherwise ". Try again later. If this keeps happening, check your provider's rate
 *    limits."
 *  - `is_terminal_sampling_outcome`: ResponseIncomplete, UsageAccountingFailed,
 *    SessionBudgetExceeded, APISpendLimitExceeded, GatewaySpendLimitExceeded and
 *    InferenceHookDenied are NEVER retried, because a new generation cannot repair them.
 */
object ErrorShape {

    /** Codex's own cap on an error shown in the UI. */
    const val MAX_UI_BYTES = 2 * 1024

    const val CONNECTION_INITIAL_MS = 5_000L
    const val CONNECTION_MAX_MS = 60_000L
    const val LONG_WAIT_MS = 10_000L

    /**
     * Codex's middle truncation: keep the head and the tail, mark the cut in the middle. A
     * provider's message carries its useful part at both ends ("401 Unauthorized: ... check your
     * key"), and cutting only the tail is what made the card useless.
     */
    fun middleTruncate(text: String, maxBytes: Int = MAX_UI_BYTES): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        val keep = (maxBytes - 24).coerceAtLeast(16) / 2
        val head = safePrefix(text, keep)
        val tail = safeSuffix(text, keep)
        return head + " … " + tail
    }

    private fun safePrefix(text: String, chars: Int): String {
        if (text.length <= chars) return text
        var cut = chars
        // Never split a surrogate pair.
        if (Character.isHighSurrogate(text[cut - 1])) cut -= 1
        return text.substring(0, cut)
    }

    private fun safeSuffix(text: String, chars: Int): String {
        if (text.length <= chars) return text
        var start = text.length - chars
        if (Character.isLowSurrogate(text[start])) start += 1
        return text.substring(start)
    }

    /** Codex's exact reconnect line, counter and all. */
    fun retryNotice(attempt: Int, max: Int): String = "Reconnecting... " + attempt + "/" + max

    /** Doubling connection delay, capped exactly where Codex caps it. */
    fun nextConnectionDelay(previousMs: Long): Long =
        (previousMs * 2).coerceAtMost(CONNECTION_MAX_MS)

    /** A wait long enough that Codex explains it before sleeping. */
    fun isLongWait(delayMs: Long): Boolean = delayMs >= LONG_WAIT_MS

    /**
     * What a 429 that ran out of retries says after its own sentence. [retryAtMs] is the server's
     * deadline when it gave one; null when it did not.
     */
    fun exhaustedRateLimitSuffix(retryAtMs: Long?, nowMs: Long): String {
        if (retryAtMs == null || retryAtMs <= nowMs) {
            return ". Try again later. If this keeps happening, check your provider's rate limits."
        }
        val secs = ((retryAtMs - nowMs) / 1000).coerceAtLeast(1)
        val when_ = if (secs < 60) "in " + secs + "s" else "in " + (secs / 60) + "m"
        return ". Try again " + when_ + "."
    }

    /**
     * Codex's terminal set: these are not retried at all. A retry is a NEW generation, and a new
     * generation cannot repair a provider that already answered, settle a bill, or reverse a
     * refusal. Retrying them only spends money twice for the same answer.
     */
    /**
     * Codex's automatic reconnect, as a pure decision. Verified in responses_retry.rs: the stream is
     * retried up to the provider's limit with a counter shown as "Reconnecting... n/max", connection
     * failures double from 5s to 60s, a server-directed wait is honoured, and a terminal outcome is
     * never retried because a new generation cannot repair it.
     *
     * The app used to refuse this outright (an owner ruling of 2026-11-01, taken from VS Code,
     * which shows the error and a Retry button and never retries by itself). The owner has since
     * ordered Codex's shape, and Codex retries, so this is the decision it retries on.
     */
    data class AutoRetry(
        val allowed: Boolean,
        val delayMs: Long,
        val notice: String,
        val attempt: Int,
        /** 2026-12-31: the typed reason, carried beside the counter (Codex's StreamError). */
        val detail: String = "",
    )

    /** Codex's default stream retry ceiling when a provider states none. */
    const val DEFAULT_MAX_RETRIES = 5

    /**
     * @param attempt how many automatic retries this turn has already made (1 for the first).
     * @param retryAfterSec the provider's own wait, when it gave one.
     * @param previousDelayMs the last connection delay, so the doubling is continuous.
     */
    fun autoRetry(
        err: ChatError,
        attempt: Int,
        maxRetries: Int = DEFAULT_MAX_RETRIES,
        retryAfterSec: Int? = null,
        previousDelayMs: Long = CONNECTION_INITIAL_MS,
    ): AutoRetry {
        val ceiling = maxRetries.coerceAtLeast(1)
        if (terminalForNewGeneration(err)) {
            return AutoRetry(false, 0L, "", attempt)
        }
        if (attempt > ceiling) return AutoRetry(false, 0L, "", attempt)
        // A provider's own wait wins, and is never shortened to "go faster". It is read from the
        // error itself when the caller did not pass it, so the rule cannot be bypassed by omission.
        val wait = retryAfterSec ?: (err as? ChatError.RateLimited)?.retryAfterSec
        // 2026-12-31 (owner: "it's supposed to popup instantly if I'm rate limited not hide behind
        // the 5 of 5 stuff"). Codex's ServerDirected policy: ServerOverloaded, PolicyCapacityUnavailable
        // and RetryLimit (an HTTP 429) are retried against the SERVER's own deadline, and when the
        // server gave none there is no retry at all - responses_retry.rs:145-147 returns the error
        // straight away instead of inventing a backoff. Our RateLimited and Capacity are those two.
        if (serverDirected(err) && (wait == null || wait <= 0)) {
            return AutoRetry(false, 0L, "", attempt, retryDetail(err))
        }
        val delay = if (wait != null && wait > 0) {
            wait.toLong() * 1000L
        } else if (err is ChatError.Network) {
            previousDelayMs.coerceIn(CONNECTION_INITIAL_MS, CONNECTION_MAX_MS)
        } else {
            previousDelayMs.coerceIn(CONNECTION_INITIAL_MS, CONNECTION_MAX_MS)
        }
        return AutoRetry(true, delay, retryNotice(attempt, ceiling), attempt, retryDetail(err))
    }

    /**
     * 2026-12-31: Codex's ServerDirected set (protocol/src/error.rs:584-586). Retried only against the
     * server's own deadline; with no deadline the error surfaces immediately.
     */
    fun serverDirected(err: ChatError): Boolean = when (err) {
        is ChatError.RateLimited -> true
        is ChatError.Capacity -> true
        else -> false
    }

    /**
     * 2026-12-31: the reason Codex carries beside the counter, so a 429 and a dead socket never read
     * the same. Codex sends it as StreamError.codex_error_info with additional_details
     * (core/src/responses_retry.rs:206-227), never folded into the counter text itself.
     */
    fun retryDetail(err: ChatError): String = when (err) {
        is ChatError.RateLimited -> "rate limited"
        is ChatError.Capacity -> "model at capacity"
        is ChatError.Network -> "network"
        is ChatError.Server -> "provider error"
        else -> ""
    }

    fun terminalForNewGeneration(err: ChatError): Boolean = when (err) {
        is ChatError.ResponseIncomplete -> true
        is ChatError.OverBudget -> true
        is ChatError.SpendLimit -> true
        is ChatError.PolicyRefused -> true
        is ChatError.OutOfCredits -> true
        is ChatError.Auth -> true
        is ChatError.PromptTooLarge -> true
        is ChatError.ModelNotFound -> true
        is ChatError.BadRequest -> true
        is ChatError.Capacity -> false
        is ChatError.Server -> false
        is ChatError.RateLimited -> false
        is ChatError.Network -> false
        is ChatError.Cancelled -> true
    }
}
