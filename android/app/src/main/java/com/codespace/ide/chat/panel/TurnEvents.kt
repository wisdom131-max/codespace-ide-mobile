package com.codespace.ide.chat.panel

/**
 * G34 (2026-12-21, owner): "implement the event types to the app to its fullest and then match codex
 * completely".
 *
 * Codex does not infer whether a turn is running. It emits events and reads them:
 * `EventMsg::TurnStarted(TurnStartedEvent)`, `TurnComplete(TurnCompleteEvent)` and
 * `TurnAborted(TurnAbortedEvent { reason: TurnAbortReason })`, from ONE emitter at the end of the
 * task run (codex-rs/core/src/tasks/mod.rs:935 and :953), and the UI's running flag is set from
 * those events (tui/src/chatwidget.rs:1435 on TurnStarted, session_flow.rs:508 on the terminal
 * event). `TurnAbortReason` is Interrupted | Replaced | ReviewEnded | BudgetLimited
 * (codex-rs/protocol/src/protocol.rs:4864).
 *
 * This is the same three events for this app, with Codex's field names where they mean the same
 * thing. They are a pure state machine so the rule can be tested without an Android session, and so
 * there is exactly one place that can say "this turn is over".
 */
internal enum class TurnAbortReason {
    /** The owner pressed Stop. */
    INTERRUPTED,

    /** Another turn took over, or the session was cleared while this one ran. */
    REPLACED,

    /** A review or review-like pass ended the turn without an answer. */
    REVIEW_ENDED,

    /** The spend budget stopped the turn. */
    BUDGET_LIMITED,
}

internal sealed interface TurnEvent {
    val turnId: Long
    val startedAtMs: Long

    /** The turn began. Codex: TurnStartedEvent. */
    data class Started(
        override val turnId: Long,
        override val startedAtMs: Long,
    ) : TurnEvent

    /**
     * The turn ended normally. Codex: TurnCompleteEvent, which carries the terminal error when the
     * turn completed unsuccessfully - a failed turn is still a completion, not an abort.
     */
    data class Completed(
        override val turnId: Long,
        override val startedAtMs: Long,
        val completedAtMs: Long,
        val durationMs: Long,
        val lastAgentMessage: String?,
        val error: String?,
    ) : TurnEvent

    /** The turn was stopped rather than finished. Codex: TurnAbortedEvent. */
    data class Aborted(
        override val turnId: Long,
        override val startedAtMs: Long,
        val completedAtMs: Long,
        val durationMs: Long,
        val reason: TurnAbortReason,
        val error: String?,
    ) : TurnEvent
}

/**
 * The turn's lifecycle, and the only thing that knows whether a turn is open.
 *
 * Exactly once, like Codex's single emitter: a second completion for the same turn returns null
 * instead of emitting again, and a completion for a turn that is not open is ignored. A new turn
 * started while another is open closes the old one as REPLACED first, so a turn can never be left
 * open by a path that forgot to end it - which is what the poll-and-repair it replaces was for.
 */
internal class TurnLifecycle(
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private var openTurnId: Long? = null
    private var openStartedAtMs: Long = 0L

    /** True between a Started event and its terminal event. The UI's sign reads exactly this. */
    val isOpen: Boolean get() = openTurnId != null

    /** The open turn's id, or null when nothing is running. */
    val currentTurnId: Long? get() = openTurnId

    /**
     * Begin a turn. Returns the events to publish: the REPLACED abort of any turn still open, then
     * the new Started. Codex closes the previous turn for the same reason
     * (TurnAbortReason::Replaced).
     */
    fun start(turnId: Long): List<TurnEvent> {
        val events = ArrayList<TurnEvent>(2)
        openTurnId?.let { previous ->
            if (previous != turnId) {
                events.add(
                    TurnEvent.Aborted(
                        turnId = previous,
                        startedAtMs = openStartedAtMs,
                        completedAtMs = now(),
                        durationMs = (now() - openStartedAtMs).coerceAtLeast(0L),
                        reason = TurnAbortReason.REPLACED,
                        error = null,
                    ),
                )
            }
        }
        openTurnId = turnId
        openStartedAtMs = now()
        events.add(TurnEvent.Started(turnId, openStartedAtMs))
        return events
    }

    /** End the open turn normally. Null when it was already ended or is not the open one. */
    fun complete(turnId: Long, lastAgentMessage: String? = null, error: String? = null): TurnEvent.Completed? {
        if (openTurnId != turnId) return null
        val completedAt = now()
        val startedAt = openStartedAtMs
        openTurnId = null
        return TurnEvent.Completed(
            turnId = turnId,
            startedAtMs = startedAt,
            completedAtMs = completedAt,
            durationMs = (completedAt - startedAt).coerceAtLeast(0L),
            lastAgentMessage = lastAgentMessage,
            error = error,
        )
    }

    /** Stop the open turn. Null when it was already ended or is not the open one. */
    fun abort(turnId: Long, reason: TurnAbortReason, error: String? = null): TurnEvent.Aborted? {
        if (openTurnId != turnId) return null
        val completedAt = now()
        val startedAt = openStartedAtMs
        openTurnId = null
        return TurnEvent.Aborted(
            turnId = turnId,
            startedAtMs = startedAt,
            completedAtMs = completedAt,
            durationMs = (completedAt - startedAt).coerceAtLeast(0L),
            reason = reason,
            error = error,
        )
    }

    /** Drop any open turn without publishing anything: only a cleared session may do this. */
    fun reset() {
        openTurnId = null
    }
}
