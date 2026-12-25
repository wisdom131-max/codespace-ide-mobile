package com.codespace.ide.engine

/**
 * 2026-12-25 (owner: "for the unknown content window stuff check codex and match that too if mine
 * can't support it (Because it has custom providers) then find a way to make it work").
 *
 * Codex always has a number. Its model table carries a context window per model and its config
 * exposes `model_context_window` as an explicit override, so a provider Codex has never heard of is
 * still given a window by the owner instead of being guessed at. Our copilot supports custom
 * providers, so a model id like `@cf/openai/gpt-oss-120b` matches no bundled row: the capability was
 * null, the engine reported LIMIT_UNKNOWN, and older turns were dropped by the history setting.
 * That is the grey message the owner called ugly, and dropping turns is the real cost.
 *
 * This is the missing number, in three steps, the same three Codex has:
 *  1. an explicit override the owner set for that exact provider:model wins,
 *  2. otherwise the bundled row for that model,
 *  3. otherwise a documented default, so a custom provider is never treated as "unknown".
 *
 * The default is deliberately conservative. Sending more than a provider accepts is a rejected
 * request, which is worse than a shorter history, and 32k is inside every provider in the app's
 * catalogue while being nearly three times the 12k the history setting was leaving for an unknown
 * model. A provider with a smaller window is the case the override exists for.
 */
object ContextWindow {

    /** What a model with no bundled row and no override is assumed to accept. */
    const val DEFAULT_TOKENS = 32_000

    /** Where a window came from, so the UI and the log can say it rather than imply it. */
    enum class Source { OVERRIDE, BUNDLED, DEFAULT }

    data class Resolution(val tokens: Int, val source: Source)

    /**
     * The window for this model. [override] and [bundled] are null when absent; a non-positive
     * number is treated as absent rather than as "zero tokens", which would mean "send nothing".
     */
    fun resolve(bundled: Int?, override: Int?): Resolution = when {
        override != null && override > 0 -> Resolution(override, Source.OVERRIDE)
        bundled != null && bundled > 0 -> Resolution(bundled, Source.BUNDLED)
        else -> Resolution(DEFAULT_TOKENS, Source.DEFAULT)
    }

    /** One plain line for the model picker, so an assumption is never silent. */
    fun describe(r: Resolution): String = when (r.source) {
        Source.OVERRIDE -> "context " + r.tokens / 1000 + "k tokens (your setting)"
        Source.BUNDLED -> "context ~" + r.tokens / 1000 + "k tokens (estimate)"
        Source.DEFAULT -> "context " + r.tokens / 1000 + "k tokens (default for a model with no " +
            "published window - set yours in this field if your provider allows more)"
    }
}
