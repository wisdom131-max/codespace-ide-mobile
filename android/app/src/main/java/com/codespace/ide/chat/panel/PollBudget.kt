package com.codespace.ide.chat.panel

/**
 * 2026-12-14 (owner): "how mine polls stuff whether it uses tokens or not and how we can fix that".
 *
 * A poll is free in STEPS and not free in TOKENS.
 *
 * Free in steps: `AgentToolWire.isPollTool` keeps a poll-only batch out of the round budget
 * (`ChatSession.runTools`) and `TurnCallLedger` does not count it as a repeat, so waiting never
 * exhausts the step ceiling. That was a deliberate fix and it stays.
 *
 * Not free in tokens: every round goes back to the provider with the whole prompt again, because a
 * provider is stateless. A copilot that checks a build every second pays a full prompt for each
 * look and learns nothing between two of them. The step budget never stopped that, because polls
 * are exempt from it.
 *
 * A wait between rounds would be the natural fix, but the tool loop in `ChatSession.onEvent` is not
 * a suspend function, so there is nowhere to suspend without blocking the thread the turn runs on.
 * Blocking would also make Cancel unresponsive. So the token cost is bounded instead: after
 * [MAX_CONSECUTIVE_ROUNDS] poll-only rounds in one turn the turn ends with the truth - the run is
 * still going, it was not stopped - and the next message picks it up.
 */
internal object PollBudget {

    /**
     * Poll-only rounds allowed in one turn. Generous for a real build (each round is a model round
     * with the full prompt) and small enough that a stuck loop cannot run up a bill.
     */
    const val MAX_CONSECUTIVE_ROUNDS = 12

    /** Said when the budget runs out. Names the state, never claims the command stopped. */
    val EXHAUSTED_NOTE: String = "Still running after " + MAX_CONSECUTIVE_ROUNDS +
        " checks. The command was NOT stopped. Ask me to check again and I will pick it up."

    /** Pure: has this turn spent its poll allowance? */
    fun exhausted(consecutivePollRounds: Int): Boolean = consecutivePollRounds > MAX_CONSECUTIVE_ROUNDS
}
