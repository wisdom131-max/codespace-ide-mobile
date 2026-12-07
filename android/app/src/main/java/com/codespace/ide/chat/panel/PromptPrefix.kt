package com.codespace.ide.chat.panel

/**
 * 2026-12-07 (VS Code prompt stack, stage E): the cached prefix, made true.
 *
 * The Anthropic adapter already puts `cache_control: ephemeral` on `systemInstruction` and keeps
 * `volatileSystemTail` outside it, and its comment says the static instruction is cached "while the
 * clock does not". The intent was right and the boundary was wrong: `systemInstruction` was the
 * WHOLE composed prompt, so the cached block carried this turn's tool offer, the workspace block,
 * the checkpoint and the remembered facts. All of those change between turns, so the breakpoint
 * missed almost every time.
 *
 * This splits the composed prompt at the one boundary that cannot move: the mode instruction, which
 * is a pure function of the mode. Everything after it stays volatile, in the same order and with the
 * same text as before, so the model reads exactly what it read yesterday and only the cache
 * boundary changed.
 *
 * [CACHE_MIN_CHARS] is the gate. A cached block below the provider's minimum is a no-op that costs
 * a cache write for nothing, so [cacheEligible] reports the truth and nothing is padded to reach it.
 * The figure is Anthropic's documented 1,024-token minimum at a deliberately conservative 4
 * characters per token: 4,096. It is a threshold, not a measurement of any particular prompt.
 */
internal object PromptPrefix {

    /** 1,024 tokens at 4 chars/token, the smallest block a provider will cache. */
    const val CACHE_MIN_CHARS = 4_096

    /**
     * The part of the instruction that depends only on the mode: no tool offer, no workspace, no
     * memory, no clock, no request. Two turns in the same mode produce the same bytes.
     */
    fun head(mode: ChatMode): String = ChatModePrompts.instruction(mode)

    /**
     * Split a composed prompt into (cached head, volatile rest).
     *
     * The boundary is never guessed: if the composed text does not start with [head], the whole
     * thing is returned as volatile and nothing is cached. A wrong boundary would cache the wrong
     * bytes, which is worse than a cache miss.
     */
    fun split(mode: ChatMode, composed: String): Pair<String, String> {
        val head = head(mode)
        return if (head.isNotEmpty() && composed.startsWith(head)) {
            head to composed.substring(head.length)
        } else {
            "" to composed
        }
    }

    /** True when the head is big enough for a provider to cache it at all. */
    fun cacheEligible(mode: ChatMode): Boolean = head(mode).length >= CACHE_MIN_CHARS

    /** The uncached system text: this turn's volatile remainder, then the clock, then nothing. */
    fun tail(rest: String, clock: String): String = when {
        rest.isBlank() -> clock
        clock.isBlank() -> rest
        else -> rest + "\n\n" + clock
    }
}
