package com.codespace.ide.chat.panel

import com.codespace.ide.agent.ToolResultCheck

/**
 * TURN-SCOPED REPEAT DETECTION.
 *
 * Why this exists when [DispatchReservations] already refuses duplicates:
 *
 * DispatchReservations keys a claim on the PAIR (execution id, call id), which is correct for what
 * it protects - one dispatch inside one request must not run twice. A continuation is a NEW
 * execution, so the same call asked again in the next round of the SAME turn is not covered by it.
 * Measured shape of the failure this leaves open: the model runs a command, reads the result, then
 * re-issues the identical command in the following round, burning a round and a full request each
 * time. Nothing refused it, and nothing told the model it had already been done.
 *
 * Precedent for the shape (note first, then hold, never hold after an error) is the Hermes
 * community plugin `repeat-pause` (plugin-catalog/repeat-pause.yaml, sha dbf36857), which does this
 * for repeated cron RESULTS: "appends one notice to that run saying further identical results will
 * be held, then holds later identical results until the output changes", and "a run with an observed
 * tool error is never held". Hermes core has no tool-call repeat guard; this is VN Code's own
 * implementation of that shape for tool CALLS.
 *
 * Deliberate differences from a blanket block:
 *  - Only CONSECUTIVE repeats count. Any different call in between resets the streak, so the
 *    legitimate pattern "build, edit, build again" is never touched.
 *  - A failed attempt is never held. Retrying after an error is how a model recovers, and holding
 *    it would trap the turn.
 *  - Poll tools are exempt. Waiting on a running build is not a loop.
 *  - Thresholds are 2 (note) and 3 (hold), not 3 and 5: an exact repeat has no information value,
 *    so the first repeat already deserves a word and the second deserves a refusal.
 *
 * Scope: in-process, one turn. Reset by [reset] when a new user message starts a turn. It does not
 * survive process death and makes no claim to exactly-once across a crash.
 */
internal object TurnCallLedger {

    /** A repeated identical call earns a word here. */
    const val NOTE_AT: Int = 2

    /** ...and is refused here. */
    const val BLOCK_AT: Int = 3

    /** What to do with the call being judged. Exactly one of the two is set. */
    data class Verdict(val note: String?, val blocked: String?)

    private val lock = Any()
    private var lastKey: String? = null
    private var streak: Int = 0
    private var previousFailed: Boolean = false

    /** A new user turn starts with no history, so a repeat from the last turn is not punished. */
    fun reset() = synchronized(lock) {
        lastKey = null
        streak = 0
        previousFailed = false
    }

    /**
     * Identity of a call: what it asks for, not how it was spelled in prose.
     *
     * Whitespace is stripped because a model re-indents JSON between rounds and that must not look
     * like a different request. WriteCallIdentity is deliberately NOT reused here: it returns null
     * for read-only tools, so every read would have collided into one key.
     */
    private fun keyOf(name: String, argsJson: String): String =
        name + "\u0000" + argsJson.filterNot { it.isWhitespace() }

    /**
     * Judges a call about to be dispatched. The streak is advanced here, so this must be called
     * exactly once per dispatch attempt.
     */
    fun judge(name: String, argsJson: String): Verdict = synchronized(lock) {
        if (AgentToolWire.isPollTool(name)) {
            // A poll is waiting, not working. It neither advances nor breaks a streak.
            return Verdict(null, null)
        }
        val key = keyOf(name, argsJson)
        if (key != lastKey) {
            lastKey = key
            streak = 1
            previousFailed = false
            return Verdict(null, null)
        }
        streak++
        // A retry after a failure is recovery, never a loop.
        if (previousFailed) {
            return Verdict(null, null)
        }
        if (streak >= BLOCK_AT) {
            return Verdict(
                null,
                "NOT RUN: this exact " + name + " call has already run " + (streak - 1) +
                    " time(s) in a row this turn and its result is above. Nothing changed since, " +
                    "so running it again cannot give a different answer. Use the result you have, " +
                    "change the arguments, or finish and say what is still missing.",
            )
        }
        if (streak == NOTE_AT) {
            return Verdict(
                "NOTE: this is the same " + name + " call you made in the previous step, with the " +
                    "same arguments. Its result is already above. If you expected something " +
                    "different, the cause is not this call - change what you are asking for, or " +
                    "act on the result you already have. If that result named a missing folder or a " +
                    "missing prerequisite, do not retry: ask the user.",
                null,
            )
        }
        return Verdict(null, null)
    }

    /**
     * Records whether the call just dispatched actually worked. A failure must never arm the hold,
     * because the next identical attempt is the model trying to recover.
     */
    fun recordOutcome(name: String, output: String, threw: Throwable? = null) = synchronized(lock) {
        previousFailed = !ToolResultCheck.check(name, output, threw).successful
    }

    /** Test and diagnostic view: what the streak currently is. */
    fun streak(): Int = synchronized(lock) { streak }
}
