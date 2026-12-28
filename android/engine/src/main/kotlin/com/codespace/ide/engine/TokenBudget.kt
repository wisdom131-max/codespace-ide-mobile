package com.codespace.ide.engine

/**
 * Codex's context arithmetic, copied as a replica (2026-12-28).
 *
 * Owner: "I want the codex's shape exactly like replica but for me". Codex keeps ONE number per
 * session - the tokens used against a limit - and that comparison is the only thing that decides
 * whether history is trimmed and whether compaction runs. There is no message count anywhere:
 *
 *   context_window.rs:  auto_compact_scope_tokens, auto_compact_scope_limit,
 *                       token_limit_reached = limit.is_some_and(|l| tokens >= l)
 *                       buffered form:   tokens + prefill >= buffered_limit
 *                       tokens_remaining(limit, used) = (limit - used).max(0)
 *
 * Ours trimmed by a COUNT of messages (HistoryMode.keepMessages and ContextSplice's fixed window), so
 * a long tool round could push the first exchanges out while the window was nowhere near full. That
 * was the "forgets within three lines" mechanism. This is the replacement.
 */
object TokenBudget {

    /**
     * Chars per token. The engine already estimates with this everywhere (BudgetGuard, ChatLog,
     * ChatEngineImpl), so keeping one number keeps every estimate comparable. Codex counts real
     * tokens; an estimate that is used consistently is honest and cheap, and the limit below carries
     * the headroom that a real count would not need.
     */
    const val CHARS_PER_TOKEN = 4

    /**
     * Codex's per-model `auto_compact_token_limit` defaults to a fraction of the window rather than
     * the whole window, so a request never leaves with nothing to spare. 0.85 of the resolved window
     * is what our own learned-budget code already assumed, so nothing shrinks by adopting it.
     */
    const val LIMIT_FRACTION_NUM = 85
    const val LIMIT_FRACTION_DEN = 100

    /** Tokens a text will cost, by the same estimate the rest of the engine uses. */
    fun tokensFor(chars: Int): Int = (chars / CHARS_PER_TOKEN).coerceAtLeast(0)

    fun tokensForText(text: String): Int = tokensFor(text.length)

    /**
     * The limit for this request: an explicit override when one exists (Codex's
     * `model_context_window` / `model_auto_compact_token_limit` config), else the fraction of the
     * resolved window. A window of 0 means "unknown", and then there is NO limit rather than a guess:
     * a guessed limit is what silently dropped his history on a custom provider.
     */
    fun limitFor(contextWindowTokens: Int, overrideTokens: Int = 0): Int = when {
        overrideTokens > 0 -> overrideTokens
        contextWindowTokens <= 0 -> 0
        else -> (contextWindowTokens.toLong() * LIMIT_FRACTION_NUM / LIMIT_FRACTION_DEN).toInt()
    }

    /** Codex: `tokens >= limit`. No limit means never. */
    fun shouldTrim(usedTokens: Int, limitTokens: Int): Boolean =
        limitTokens > 0 && usedTokens >= limitTokens

    /** Codex: `tokens_remaining(limit, used) = limit - used`, floored at zero. */
    fun tokensRemaining(limitTokens: Int, usedTokens: Int): Int =
        if (limitTokens <= 0) 0 else (limitTokens - usedTokens).coerceAtLeast(0)

    /** The same number in chars, which is the unit the fit works in. */
    fun charsFor(tokens: Int): Int = (tokens.toLong() * CHARS_PER_TOKEN).toInt()
}
