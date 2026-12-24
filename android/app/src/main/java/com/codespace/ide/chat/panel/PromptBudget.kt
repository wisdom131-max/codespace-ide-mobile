package com.codespace.ide.chat.panel

/**
 * OUR CAPS, REBUILT ON VS CODE'S METHOD (owner request 2026-11-25).
 *
 * Ours was a fixed character count per mode: Ask 5000, everything else 12500. That is deterministic
 * and cheap, but it is blind to the model - a 200k-window model was given the same room as an 8k one,
 * and nothing bounded the tool loop at all.
 *
 * VS Code does two different things and they are both better here:
 *  - the prompt is bounded by the MODEL'S OWN WINDOW, not by a number we invented;
 *  - the agent loop is bounded by chat.agent.maxRequests, default 25.
 *
 * So this keeps our floors as the fallback (byte-identical behaviour when the window is unknown, which
 * is why no existing budget test moves) and scales between floor and ceiling once a window is known.
 * Ask stays deliberately smaller than Agent: it answers, it does not act.
 */
internal object PromptBudget {

    /** The selected model's window in tokens, or 0 when nobody has told us. */
    @Volatile private var windowTokens: Int = 0

    fun observeWindow(tokens: Int) {
        if (tokens > 0) windowTokens = tokens
    }

    internal fun windowForTest(): Int = windowTokens

    private const val ASK_FRACTION = 0.12
    private const val AGENT_FRACTION = 0.25
    /**
     * DEVICE REPORT (2026-12-04): the floor must leave room for something other than the fixed
     * prompt. Ask's fixed text (mode rules, the tool protocol, the connector and failure paragraphs)
     * grew to within a few dozen characters of 5,000, so `fitMemory` was handed a negative room and
     * returned "" - the remembered facts were silently dropped from every Ask prompt while the tests
     * that only measured the total still passed. 5,600 is the fixed prompt plus ~450 for memory.
     *
     * This costs nothing on a real provider: the floor only binds below a ~11.7k-token window
     * (0.12 * window * 4 >= 5,600), and every window at or above that is capped by the ceiling.
     */
    /**
     * 2026-12-07: the memory rule was added to Ask (all modes may now save), and the tool definition
     * that makes the rule reachable is part of the fixed prompt, so the measured Ask fixed text is
     * 5,543 chars. At the old 5,600 floor that left 57 chars for facts and `fitMemory` dropped every
     * one of them - the exact silent failure this floor exists to prevent, and the reason the number
     * is raised to leave the same ~450 the comment below describes.
     */
    // 2026-12-18 (owner): the two rules he reported as broken (look in THIS conversation before
    // external memory; connector approval once per session) put Ask's fixed text at 8,452. A floor
    // that cannot hold that plus the memory reserve silently drops every saved fact, which is the
    // opposite of the fix, so the floor moves with it rather than the rule being trimmed away.
    // 2026-12-23 (audit): 6,500/8,000 -> 9,700/10,600. The memory decision boundary put Ask's
    // fixed text near 9,100, ABOVE the ceiling, so on any real model window the cap clamped to
    // 8,000 and memory was dropped - the rule would have deleted the facts it governs. Both ends
    // move together so the reserve is reachable at every window size, not just when no window is
    // known.
    // 2026-12-24: 9,700/10,600 -> 11,400/12,600, and the Agent pair 16,500/26,000 ->
    // 23,600/34,000. Codex's own sections were added verbatim on the owner's order, so the floors
    // and ceilings move together again: a floor below the fixed text silently deletes memory.
    private const val ASK_FLOOR = 11_400
    private const val ASK_CEILING = 12_600
    // 2026-12-18 (owner): Agent gained the filesystem and MCP rules (guest paths, no silent
    // fallback, use the guest terminal, never research an MCP twice). Its fixed text no longer fits
    // under the old floor with memory, so the floor rises with it; the ceiling is unchanged.
    // 2026-12-23: the Agent floor rises with the citation rule so the reserve is reachable at
    // every window size; the ceiling still has room above the new fixed text.
    private const val AGENT_FLOOR = 23_600
    private const val AGENT_CEILING = 34_000
    /** Characters per token, the same rough ratio the context panel already uses. */
    private const val CHARS_PER_TOKEN = 4

    /**
     * The instruction cap for [mode]. [fallback] is returned untouched while no window is known, so
     * every existing test keeps the exact numbers it was written against.
     */
    fun capFor(mode: ChatMode, fallback: Int): Int {
        val window = windowTokens
        if (window <= 0) return fallback
        val ask = mode == ChatMode.ASK
        val scaled = (window.toDouble() * CHARS_PER_TOKEN * (if (ask) ASK_FRACTION else AGENT_FRACTION)).toInt()
        return scaled.coerceIn(if (ask) ASK_FLOOR else AGENT_FLOOR, if (ask) ASK_CEILING else AGENT_CEILING)
    }

    /** VS Code's chat.agent.maxRequests default. One turn may not exceed it. */
    const val MAX_TOOL_REQUESTS = 25

    private var requestsThisTurn = 0

    fun beginTurn() {
        requestsThisTurn = 0
    }

    /** Counts one tool request; false when this turn has already spent its ceiling. */
    @Synchronized
    fun toolRequest(): Boolean {
        if (requestsThisTurn >= MAX_TOOL_REQUESTS) return false
        requestsThisTurn++
        return true
    }

    internal fun spentForTest(): Int = requestsThisTurn

    fun exhaustedMessage(): String = "STOP - this turn has used its " + MAX_TOOL_REQUESTS +
        " tool requests, which is VS Code's default ceiling. Do not call another tool. Summarise what " +
        "you have, say exactly what is left, and ask the owner to continue."
}
