package com.codespace.ide.chat.panel

/**
 * PHASE 2b (owner decision 3, 2026-11-14): a turn that died with the process gets an explicit
 * Resume, and nothing is resent on the user's behalf.
 *
 * The distinction that matters: an OUTPUT-LIMIT cut-off offers Continue ([ContinuationState]),
 * because the provider stopped talking and can be asked to keep going. A turn killed by process
 * death is different - the app owes an acknowledgement and an action, never a silent replay of
 * the request that would run its side effects a second time.
 *
 * Pure, so the rule is tested without a session, a store or Compose.
 */
internal object TurnResume {

    enum class Action { NONE, OFFER_RESUME }

    /**
     * @param lastAssistantComplete the stored `complete` flag of the last assistant message;
     *   null when the conversation has no assistant message at all.
     */
    fun afterRestore(lastAssistantComplete: Boolean?): Action =
        if (lastAssistantComplete == false) Action.OFFER_RESUME else Action.NONE

    /** A Resume must not start while a turn is already running, or it becomes a second turn. */
    fun canResume(action: Action, streaming: Boolean): Boolean =
        action == Action.OFFER_RESUME && !streaming

    /**
     * 2026-12-06 (item 14) - the DECISION, made from evidence instead of a single flag.
     *
     * The removed bar keyed on `complete = false` alone, which is why it could lie: a natural stop, a
     * content filter and a provider ending all left that flag false, so the app asserted the reply had
     * been cut short when nothing had been. The researched projects do not guess here. Hermes exports
     * `{turn_id, current_turn_user_idx}` with the exact message list its turn addresses and resumes to
     * that boundary on restart (`session_rescue` / `auto_resume`); LangGraph commits a checkpoint at the
     * superstep boundary and records a node's writes BEFORE the checkpoint, so a crash mid-node cannot
     * lose completed work. Both resume from a persisted boundary, which is why neither can claim an
     * interruption it cannot prove.
     *
     * VN Code now has the same two records: the stored `complete` flag names the turn boundary, and
     * ToolRunJournal names every step and whether it is in doubt. So the rule is:
     *  - an approval was pending: nothing ran, so continuing is safe in principle, but the DECISION is
     *    the user's, and the approval note already says so. Reported, never resumed.
     *  - a step is in doubt (STARTED or UNCERTAIN): the effect is unknown, and the rule that governs a
     *    lost provider response governs a lost process. Reported, never resumed.
     *  - otherwise: continue on its own, because every completed step is on record.
     */
    enum class Decision {
        /** Nothing was interrupted, or a turn is already running. */
        NONE,
        /** Interrupted, with no step in doubt: the app continues the turn by itself. */
        AUTO_CONTINUE,
        /** Interrupted, but something is unresolved: the app states it and does not continue. */
        REPORT_ONLY,
    }

    fun plan(
        lastAssistantComplete: Boolean?,
        stepInDoubt: Boolean,
        approvalPending: Boolean,
        streaming: Boolean,
    ): Decision = when {
        streaming -> Decision.NONE
        lastAssistantComplete != false -> Decision.NONE
        approvalPending -> Decision.REPORT_ONLY
        stepInDoubt -> Decision.REPORT_ONLY
        else -> Decision.AUTO_CONTINUE
    }

    /** What the app asks the model for when it continues by itself. It names no completed step. */
    const val RESUME_INSTRUCTION: String =
        "The app closed while you were answering. Continue that reply from where it stopped. " +
            "Do not repeat any step that already completed, and do not restate the whole answer."

    const val TITLE: String =
        "This reply was cut short when the app closed. Nothing has been resent."

    const val BUTTON: String = "Resume"
}
