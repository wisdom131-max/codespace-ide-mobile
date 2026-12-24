package com.codespace.ide.chat.panel

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.channels.BufferOverflow

/**
 * G35 (2026-12-21, owner): "Fix-up the place we different fully".
 *
 * The three divergences G34 admitted, closed here:
 *  1. turn ids were our request generation numbers, not ids of their own;
 *  2. events were written straight into the diagnostic ledger instead of being published;
 *  3. there was no per-turn timing profile and no idle cause.
 *
 * Codex's shapes, re-read so this matches rather than resembles (codex-rs @8aedba0):
 *  - protocol/src/protocol.rs:1596/1605/1737: EventMsg::TurnStarted / TurnComplete / TurnAborted.
 *  - TurnStartedEvent carries `turn_id: String` and an optional `client_turn_id: String` - the
 *    opaque id the caller supplied (protocol.rs:2552). So the turn has its OWN identity and the
 *    caller's number travels beside it, which is exactly what was missing here.
 *  - TurnCompleteEvent carries `last_agent_message`, `error`, `started_at`, `completed_at`,
 *    `duration_ms`, `time_to_first_token_ms` (:2518).
 *  - TurnAbortedEvent carries `reason: TurnAbortReason` (:4832), and TurnAbortReason is
 *    Interrupted | Replaced | ReviewEnded | BudgetLimited (:4864).
 *  - core/src/tasks/mod.rs:900-960: ONE emitter at the end of the run, which records a turn
 *    profile (`record_terminal_turn_profile`, TurnProfileFact) and derives a `ThreadIdleCause` of
 *    Completed / Interrupted / Failed from the same terminal event.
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

/**
 * How the thread came to rest after a turn. Codex: `ThreadIdleCause`
 * (core/src/tasks/mod.rs:919-930), derived from the terminal event and nothing else.
 */
internal enum class TurnIdleCause {
    COMPLETED,
    INTERRUPTED,
    FAILED,
}

internal sealed interface TurnEvent {
    /** The turn's own identity, minted when it starts. Codex: `turn_id`. */
    val turnId: String

    /** The caller's opaque id for this turn. Codex: `client_turn_id`. */
    val clientTurnId: String?

    val startedAtMs: Long

    /** The turn began. Codex: TurnStartedEvent. */
    data class Started(
        override val turnId: String,
        override val clientTurnId: String?,
        override val startedAtMs: Long,
    ) : TurnEvent

    /**
     * The turn ended normally. Codex: TurnCompleteEvent, which carries the terminal error when the
     * turn completed unsuccessfully - a failed turn is still a completion, not an abort.
     */
    data class Completed(
        override val turnId: String,
        override val clientTurnId: String?,
        override val startedAtMs: Long,
        val completedAtMs: Long,
        val durationMs: Long,
        val timeToFirstTokenMs: Long?,
        val lastAgentMessage: String?,
        val error: String?,
    ) : TurnEvent

    /** The turn was stopped rather than finished. Codex: TurnAbortedEvent. */
    data class Aborted(
        override val turnId: String,
        override val clientTurnId: String?,
        override val startedAtMs: Long,
        val completedAtMs: Long,
        val durationMs: Long,
        val reason: TurnAbortReason,
        val error: String?,
    ) : TurnEvent

    /** How the thread came to rest. One place, so the profile and the UI cannot disagree. */
    val idleCause: TurnIdleCause
        get() = when (this) {
            is Started -> TurnIdleCause.COMPLETED
            // Codex folds every stop into ThreadIdleCause::Interrupted (tasks/mod.rs:919-930);
            // the reason itself stays on the event for the reader who wants the detail.
            is Aborted -> TurnIdleCause.INTERRUPTED
            is Completed -> if (error != null) TurnIdleCause.FAILED else TurnIdleCause.COMPLETED
        }

    /** True for the event that ends a turn. */
    val terminal: Boolean get() = this !is Started
}

/**
 * The turn's lifecycle, and the only thing that knows whether a turn is open.
 *
 * Exactly once, like Codex's single emitter: a second completion for the same turn returns null
 * instead of emitting again, and a completion for a turn that is not open is ignored. A new turn
 * started while another is open closes the old one as REPLACED first, so a turn can never be left
 * open by a path that forgot to end it.
 */
internal class TurnLifecycle(
    private val now: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    private var open: TurnEvent.Started? = null

    /** True between a Started event and its terminal event. The UI's sign reads exactly this. */
    val isOpen: Boolean get() = open != null

    /** The open turn's own id, or null when nothing is running. */
    val currentTurnId: String? get() = open?.turnId

    /** The caller's id for the open turn, when one was supplied. */
    val currentClientTurnId: String? get() = open?.clientTurnId

    /**
     * Begin a turn. Returns the events to publish: the REPLACED abort of any turn still open, then
     * the new Started. The turn gets its own id, and the caller's id travels beside it.
     */
    fun start(clientTurnId: String? = null): List<TurnEvent> {
        val events = ArrayList<TurnEvent>(2)
        open?.let { previous ->
            events.add(
                TurnEvent.Aborted(
                    turnId = previous.turnId,
                    clientTurnId = previous.clientTurnId,
                    startedAtMs = previous.startedAtMs,
                    completedAtMs = now(),
                    durationMs = (now() - previous.startedAtMs).coerceAtLeast(0L),
                    reason = TurnAbortReason.REPLACED,
                    error = null,
                ),
            )
        }
        val started = TurnEvent.Started(
            turnId = newId(),
            clientTurnId = clientTurnId,
            startedAtMs = now(),
        )
        open = started
        events.add(started)
        return events
    }

    /** End the open turn normally. Null when it was already ended or is not the open one. */
    fun complete(
        turnId: String,
        lastAgentMessage: String? = null,
        error: String? = null,
        timeToFirstTokenMs: Long? = null,
    ): TurnEvent.Completed? {
        val current = open ?: return null
        if (current.turnId != turnId) return null
        val completedAt = now()
        open = null
        // 2026-12-24: Codex's own instrument name, so both sides can be read side by side. Recorded
        // only when a turn actually ends, so the count is turns, not sends.
        com.codespace.ide.diagnostics.Otel.counter(
            "codex.conversation.turn.count",
            mapOf("outcome" to if (error == null) "completed" else "failed"),
        )
        com.codespace.ide.diagnostics.Otel.histogram(
            "vn.turn.duration_ms", (completedAt - current.startedAtMs).coerceAtLeast(0L).toDouble(),
        )
        return TurnEvent.Completed(
            turnId = turnId,
            clientTurnId = current.clientTurnId,
            startedAtMs = current.startedAtMs,
            completedAtMs = completedAt,
            durationMs = (completedAt - current.startedAtMs).coerceAtLeast(0L),
            timeToFirstTokenMs = timeToFirstTokenMs,
            lastAgentMessage = lastAgentMessage,
            error = error,
        )
    }

    /** Stop the open turn. Null when it was already ended or is not the open one. */
    fun abort(turnId: String, reason: TurnAbortReason, error: String? = null): TurnEvent.Aborted? {
        val current = open ?: return null
        if (current.turnId != turnId) return null
        val completedAt = now()
        open = null
        com.codespace.ide.diagnostics.Otel.counter(
            "codex.conversation.turn.count",
            mapOf("outcome" to "aborted", "reason" to reason.name.lowercase()),
        )
        return TurnEvent.Aborted(
            turnId = turnId,
            clientTurnId = current.clientTurnId,
            startedAtMs = current.startedAtMs,
            completedAtMs = completedAt,
            durationMs = (completedAt - current.startedAtMs).coerceAtLeast(0L),
            reason = reason,
            error = error,
        )
    }

    /** Drop any open turn without publishing anything: only a cleared session may do this. */
    fun reset() {
        open = null
    }
}

/**
 * The event bus. Codex's `EventMsg` channel is how its TUI, its app-server protocol and its
 * telemetry all learn about a turn; this is that channel for this app.
 *
 * Publishing is the only way an event reaches anything: the ledger line and the turn profile are
 * SUBSCRIBERS here rather than inline writes, so a new consumer (the thinking tree, a panel, a
 * test) attaches without touching the session. A subscriber that throws can never break the turn:
 * every sink call is contained.
 */
internal class TurnEventBus(
    private val sinks: List<(TurnEvent) -> Unit> = emptyList(),
    private val historySize: Int = 64,
) {
    private val flow = MutableSharedFlow<TurnEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val history = ArrayDeque<TurnEvent>()

    /** Live stream for anything that wants to watch turns as they happen. */
    val events: SharedFlow<TurnEvent> = flow.asSharedFlow()

    /** Publish one event: to the live stream, to the ring buffer, and to every sink in order. */
    fun publish(event: TurnEvent) {
        flow.tryEmit(event)
        history.addLast(event)
        while (history.size > historySize) history.removeFirst()
        sinks.forEach { sink -> runCatching { sink(event) } }
    }

    /** The most recent events, newest last. Used by the panel and by device diagnostics. */
    fun recent(count: Int = historySize): List<TurnEvent> = history.toList().takeLast(count)

    fun clear() {
        history.clear()
    }
}
