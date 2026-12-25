package com.codespace.ide.chat.panel

/**
 * 2026-12-25 (owner, with screenshots: "the streaming button still doesn't stop when the work
 * stops"). Codex clears its one running flag where the TURN's work ends, not where the model
 * answers: `set_task_running(true)` at turn start and `set_task_running(false)` only on
 * TurnComplete, emitted once by the task itself (chatwidget.rs:1435, session_flow.rs:508). The
 * composer's send-versus-stop control derives from that same flag, so it cannot disagree with the
 * work.
 *
 * Ours closed the turn only on a terminal decision (Answer or Refused). Every other way a turn can
 * end - a wrap-up that was refused, an empty-retry budget that ran out, a silent stop whose
 * continuation was not allowed, an early return inside the loop - left the turn OPEN, and the sign
 * reads the turn. So the work stopped and the square button kept blinking. This is the rule that
 * closes it, kept pure so the cases are provable without a Compose session.
 */
internal object TurnClose {

    /**
     * Should the turn be closed as its work ends?
     *
     * [turnOpen] is the lifecycle's own answer. [continuationInFlight] and [attemptActive] are the
     * two things that can still produce output inside the same turn: a continuation that has been
     * launched, or a request still running. Neither being true means the work is over, whatever the
     * model last said.
     */
    fun owed(turnOpen: Boolean, continuationInFlight: Boolean, attemptActive: Boolean): Boolean =
        turnOpen && !continuationInFlight && !attemptActive
}
