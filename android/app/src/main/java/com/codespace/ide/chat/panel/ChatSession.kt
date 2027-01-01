package com.codespace.ide.chat.panel

import com.codespace.ide.chat.keys.StoredCredentialsReader
import com.codespace.ide.chat.ui.ChatRowModel
import com.codespace.ide.engine.ChatEngineImpl
import com.codespace.ide.engine.ChatError
import com.codespace.ide.engine.EngineConfig
import com.codespace.ide.engine.EngineEvent
import com.codespace.ide.engine.AnthropicAdapter
import com.codespace.ide.engine.GeminiAdapter
import com.codespace.ide.engine.HttpTransport
import com.codespace.ide.engine.OpenAIAdapter
import com.codespace.ide.engine.ProviderAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * WP2 (d-min): one engine-bound chat session per project. The send runs in the
 * MANAGER's scope, never in a composable - a tab switch or closing the panel
 * never cancels an in-flight send (advisor requirement). Rows are the panel's
 * own UI history; the engine transcript is only the wire window.
 */
data class ChatPanelUiState(
    val rows: List<ChatRowModel> = emptyList(),
    val streaming: Boolean = false,
    val streamStartedMs: Long = 0L,
    val firstDeltaMs: Long = 0L,
    val lastUserText: String = "",
    /**
     * DEVICE REPORT (2026-12-04): the thinking tree is read from disk keyed by the row count, so a
     * step written at the END of a turn - a checkpoint - changed no row and the tree never reloaded
     * to show it. This counts tree writes instead, so the reader sees the node the moment it exists.
     */
    val treeRevision: Int = 0,
    /**
     * 2026-12-17 (owner): which turn is in flight. Published when the turn starts, because the
     * panel cannot guess it: at the start of a turn the newest stored step still belongs to the
     * previous one, and the live section would re-host that turn's work and expand it.
     */
    val activeTurnId: String = "",
    /**
     * 2026-12-27: a stop has been asked for and the work has not yet finished unwinding. Claude Code
     * makes this a state of its own (isTurnBeingStopped), so pressing interrupt never looks like
     * either "still working" or "already stopped" when it is neither.
     */
    val stopping: Boolean = false,
    /** The tool executing right now, empty when none is (the tool window). */
    val runningTool: String = "",
    /** Milliseconds this turn spent paused (a retry wait), so elapsed can subtract it. */
    val pausedMs: Long = 0L,
    /** True until the first visible character of this attempt arrives. */
    val awaitingFirstWord: Boolean = false,
    /**
     * 2026-12-29 (owner: "1/5 is a dialog we removed ... I think the code still exists"). Codex
     * carries the retry counter as EventMsg::StreamError and draws it in the BOTTOM PANE status line
     * (tui/src/chatwidget/streaming.rs:525-536, set_status), never as a transcript item. Ours was a
     * row in ui.rows, which is why it outlived the turn, appeared in session previews and survived a
     * restore. It is panel state now: drawn once at render time, never stored, never history.
     */
    val retryStatus: String = "",
    /**
     * 2026-12-31: the reason beside the reconnect counter, so the reader can tell a rate limit from a
     * dropped connection. Panel state, drawn at render time, never stored.
     */
    /** Messages queued behind the running turn, for the waiting line. */
    val queuedCount: Int = 0,
    /** Board steps still open, and whether a goal is active: the two facts the idle nudge needs. */
    val openSteps: Int = 0,
    val goalActive: Boolean = false,
)

/**
 * What a finished turn says about itself, in one line.
 *
 * DEVICE REPORT (2026-12-04): every checkpoint read "state=completed (UNKNOWN)". An unrecognised
 * finish reason is the enum's own UNKNOWN and was printed as if it were information; a verdict
 * nobody can act on is not a verdict, so only a real one is named.
 */
internal fun checkpointStateText(outcome: String, finish: String): String =
    if (finish.isBlank() || finish.equals("UNKNOWN", true)) outcome else outcome + " (" + finish + ")"

/**
 * The node's body: the state and what blocked it. Deliberately NOT the goal, which the turn's own
 * request already states and which the digest repeated - the duplication was half of why the old
 * card read as a wall of text rather than a step.
 */
internal fun checkpointTreeDetail(state: String, blockers: List<String>): String = buildList {
    if (state.isNotBlank()) add("state=" + state.take(120))
    if (blockers.isNotEmpty()) add("blocked=" + blockers.joinToString("; ").take(160))
}.joinToString(" · ")

/** Idempotent per turn: re-writing the same turn's checkpoint updates its node, never adds one. */
internal fun checkpointNodeId(conversationId: String, turnId: String): String =
    "cp/" + conversationId + "/" + turnId

/** STAGE 4: the label of the node that says a restored turn no longer matches its record. */
internal const val SNAPSHOT_CHECK_LABEL = "Snapshot check"

/** Minimal provider/model/key selection (WP7 Settings replaces this UI). */
/**
 * WP8: staged attachment held by the PANEL between attach and send.
 * In-memory only (redaction rule): never persisted, never logged; the
 * base64 lives until the send consumes it. 10 MB cap enforced at attach.
 */
data class PanelAttachment(
    val name: String,
    val mimeType: String,
    val base64: String,
    val sizeBytes: Long,
    /** WP9: text/context attachment content (null for binaries). */
    val text: String? = null,
) {
    companion object {
        /**
         * The visible join. A continuation must not look like one uninterrupted answer: the user
         * is told exactly where the first response stopped.
         */
 const val MAX_BYTES: Long = 10L * 1024 * 1024 }
}

data class PanelSelection(
    val providerId: String = "gemini",
    val keySlot: String = "ai_GEMINI",
    val modelId: String = "gemini-3.8-flash",
    val baseUrl: String = "https://generativelanguage.googleapis.com",
    /**
     * 2026-12-21 (owner): "I want my providers selection in the chat panel be able to accept
     * picture generation and audio models because it doesn't as at now." One selection used to
     * hold exactly one id, so a provider serving pictures or speech could not be used for them.
     * These are separate slots on purpose: the chat model keeps working while a picture model is
     * chosen beside it, and generate_image reads [imageModelId] before falling back.
     */
    val imageModelId: String = "",
    val audioModelId: String = "",
) {
    companion object {
        const val OPENAI_BASE = "https://example.invalid/chat/completions"
        /** WP3: Anthropic Messages API (verified from official docs 2026-10-28). */
        const val ANTHROPIC_BASE = "https://api.anthropic.com/v1/messages"
        const val ANTHROPIC_DEFAULT_MODEL = "claude-opus-5-5"
    }
}

class ChatSession internal constructor(
    private val projectId: String,
    private val keyFor: (slotName: String) -> String?,
    private val scope: CoroutineScope,
    /** Injectable for JVM tests; the real panel uses HttpTransport(). */
    private val transportFactory: () -> com.codespace.ide.engine.ChatTransport = { HttpTransport() },
    /**
     * AUDIT DEFECT D: the base URL a request must use RIGHT NOW, resolved from the endpoint
     * store. A selection carries a CACHE of the URL, and after an endpoint edit that cache is
     * stale, so the send path must not trust it. Default keeps the stored value (JVM tests).
     */
    private val baseUrlForProvider: (providerId: String, fallback: String) -> String =
        { _, fallback -> fallback },
    /**
     * STAGE 4.8: where delivery identities are persisted. Null builds one from [appContext] for this
     * conversation, which is what the app does; tests inject their own.
     */
    private val deliveryStore: DeliveryStore? = null,
    /** WP6: ordered key-slot names with stored keys for a provider (primary first). */
    private val poolSlotsFor: (providerId: String) -> List<String> = { emptyList() },
    /** WP6: automatic key failover is OPT-IN (silent switching burns credits). */
    private val failoverOptIn: () -> Boolean = { false },
    /** WP7: user context-window override (tokens) for provider:model, or null. */
    private val contextOverrideFor: (providerId: String, modelId: String) -> Int? = { _, _ -> null },
    /**
     * Section 6: tool execution and the approval gate both need a Context. Null means
     * "no tools here" (JVM tests, or a build without it) and says so rather than
     * pretending to run something.
     */
    private val appContext: android.content.Context? = null,
    /**
     * MISSION part 1: the ACTIVE workspace block (roots, current file, tree,
     * instructions). Read at SEND time so a project switch or a new open file is
     * reflected in the next request without rebuilding the session. Cached upstream
     * (WorkspaceContextSource), so this call does no IO on the common path and an
     * empty string (JVM tests, no context) simply means "no workspace block".
     */
    private val workspaceBlock: () -> String = { "" },
    /**
     * MULTI-SESSION (M1): conversation identity. Public because the manager keys sessions by
     * (projectId, conversationId) and the edit journal attributes its change sets to it.
     * Defaults to the legacy id so every existing caller and test keeps working unchanged.
     */
    val conversationId: String = "main",
    /** BATCH 4: persistence hooks; null means "this session keeps nothing" (JVM tests). */
    private val transcripts: com.codespace.ide.chat.TranscriptSink? = null,
    /**
     * 2026-11-04 (device finding #1) — the mode this session STARTS in.
     *
     * The session's mode used to be a hardcoded ASK and was only corrected when the owner
     * touched the chip. After a reopen the panel restored its chip from disk (Agent) while the
     * session - and therefore the request - stayed on ASK: the UI said "Agent", the engine sent
     * Ask instructions with no write/execute tools, and the assistant answered that it had no
     * access to tools. The manager now passes the STORED mode in at construction, so the chip
     * and the request cannot start out disagreeing.
     */
    initialMode: com.codespace.ide.chat.session.SessionMode =
        com.codespace.ide.chat.session.SessionMode.ASK,
    /**
     * P0.2 (2026-11-19): the ONE authoritative mode read, supplied by the manager (which owns the
     * stored row). Last parameter on purpose: existing positional callers are untouched. Null
     * keeps the in-memory value, so JVM tests behave exactly as before.
     */
    private val modeSource: (() -> ChatMode?)? = null,
) {
    /**
     * STAGE 3 (Checkpoint 0.5): the response buffer, the visible text and the protocol filter are
     * no longer single fields. Each attempt owns them (see RequestAttempt), and these accessors
     * point at the CURRENT attempt, so every existing call site keeps its shape while the storage
     * stops being shared. A stale attempt that slips past a guard writes into its own object,
     * which nobody reads.
     */
    private val attempts = RequestAttempts()

    /**
     * STAGE 1 (Checkpoint 0.5): the one writer for lifecycle changes that arrive from another
     * thread. See SessionCoordinator - it owns cancellation, so Stop and a new send can no longer
     * interleave on the session's state.
     */
    private val coordinator = SessionCoordinator(
        scope,
        onCancel = { gen, why -> performCancel(gen, why) },
        onFinalize = { gen, closesTurn, error -> performEndStream(gen, closesTurn, error) },
    )
    private var idleVisible = ""
    private var idleFilter = com.codespace.ide.agent.ProtocolStreamFilter()
    private var idleJob: Job? = null

    private val streamBuf: StringBuilder
        get() = attempts.currentBuffer()

    private var streamBufVisible: String
        get() = attempts.current()?.visible ?: idleVisible
        set(value) {
            val a = attempts.current()
            if (a != null) a.visible = value else idleVisible = value
        }

    private var streamFilter: com.codespace.ide.agent.ProtocolStreamFilter
        get() = attempts.current()?.filter ?: idleFilter
        set(value) {
            val a = attempts.current()
            if (a != null) a.filter = value else idleFilter = value
        }

    /**
     * 2026-11-04 guard (c): everything this TURN showed the model - tool results, file reads,
     * attachment text, injected workspace context. A text-dialect call that also appears in here
     * is an echo of untrusted content, never the model's own intent. Cleared at the start of
     * every send so nothing leaks across turns.
     */
    private val turnContext = ArrayList<String>()

    /** The capability note is context, not a per-send nag. */
    private var toolPlanNoted = false

    /**
     * The text already shown when the previous attempt failed and the user pressed Retry.
     *
     * STAGE 0 (Checkpoint 0.5): this is the TEXT, not a length. It used to be a length that was
     * restored with StringBuilder.setLength(oldLength) after the buffer had been cleared, which
     * pads with '\u0000' - so a retry could begin with characters nobody sent. The text is now
     * handed over as the retry's prefix and seeded exactly once.
     */
    private var retryPrefixText = ""
    private var sendJob: Job?
        get() = attempts.current()?.job ?: idleJob
        set(value) {
            val a = attempts.current()
            if (a != null) a.job = value else idleJob = value
        }

    /**
     * H1 (2026-12-19, owner: "the streaming button goes off even though work isn't done").
     *
     * The tool round that follows a response is a coroutine of its own and was NOT tracked, so the
     * 700 ms self-healing sync at the bottom of init saw "no send job, attempt finalised" during
     * every tool round and flipped the composer back to Send while the turn was still working.
     * The turn is the unit the owner is watching, so the turn's job is tracked here and the sync
     * treats an active turn exactly like an active request.
     */
    private var turnJob: Job? = null

    /**
     * G34 (2026-12-21). The turn's lifecycle EVENTS, which are now the turn's only truth.
     *
     * G33 kept this in a boolean set at the send and at the decision. That is the same information
     * from the layer that has it, but Codex goes further: it publishes TurnStarted / TurnComplete /
     * TurnAborted and reads its running flag from those, from one emitter. This is that shape, and
     * the sign below reads [TurnLifecycle.isOpen] and nothing else.
     */
    private val turnLifecycle = TurnLifecycle()

    /**
     * G35 (2026-12-21): the event channel, and the reason the ledger and the turn profile are no
     * longer inline writes. Both are SUBSCRIBERS here, so anything else that wants to watch turns
     * (a panel, the thinking tree, a test) attaches without touching the session, and a subscriber
     * that throws can never break a turn.
     */
    private val turnBus = TurnEventBus(
        sinks = listOf(
            { event -> recordTurnEvent(event) },
            { event -> recordTurnProfile(event) },
            // 2026-12-24: a queued replay starts HERE, when the turn genuinely closes. Polling for
            // "not streaming" would be the same guess the turn sign used to make; the event is the
            // fact, and it is already the one thing every turn emits exactly once.
            { event -> if (event !is TurnEvent.Started) runQueuedReplay() },
        ),
    )

    /** Live turn events, for anything that wants to follow turns as they happen. */
    internal val turnEvents: kotlinx.coroutines.flow.SharedFlow<TurnEvent> get() = turnBus.events

    /**
     * G33 (2026-12-21). THE turn's own state, and the only thing the streaming sign reads.
     *
     * Codex owns its indicator this way: one boolean, set when the turn starts, cleared only when
     * the turn completes, with the composer mirrored from it. Ours was inferred from three jobs by a
     * 700 ms poll, which is why the sign could go out while work was still running: any path that
     * ended a REQUEST looked like the end of the TURN. True from the send until the turn genuinely
     * closes, across every tool round and continuation inside it.
     */
    private val turnOpen: Boolean get() = turnLifecycle.isOpen
    /**
     * STAGE 4 (Checkpoint 0.5): when the growing answer was last painted, and how long it was.
     *
     * Every delta used to rebuild the whole answer string and repaint the whole row list, so the
     * work grew with the length of the reply on every token. Painting is now due only every
     * publishIntervalMs or publishChars new characters, whichever comes first. Nothing is
     * dropped: the buffer keeps every character, and the final row is built from the buffer, so a
     * throttled frame only means the screen catches up slightly later.
     */
    private var lastPublishMs: Long
        get() = attempts.current()?.lastPublishMs ?: 0L
        set(value) { attempts.current()?.lastPublishMs = value }
    private var lastPublishLen: Int
        get() = attempts.current()?.lastPublishLen ?: 0
        set(value) { attempts.current()?.lastPublishLen = value }
    /** Provisional, as agreed: evaluate on device before treating either number as settled. */
    private val publishIntervalMs = 50L
    /** How often the stall clock is checked. Cheap: one comparison every five seconds. */
    private val stallTickMs = 5_000L
    /**
     * G95 (owner 2026-12-27, screenshot: "2 steps . Reading a file", both ticked, button lit, and the
     * turn never moved again). The stall clock above belongs to a REQUEST ATTEMPT, and only the FIRST
     * request of a turn makes one: every later request in the same turn is issued by attemptSend,
     * which registers no attempt and arms no clock. So a request after a tool round could be silent
     * for ever with nothing watching it, which is exactly what he hit.
     *
     * These three fields are the TURN's request clock, set where a request is issued by either
     * sender, so no request can exist without one. Codex does the same thing lower down: its idle
     * timeout lives in the stream reader, per event, for every request of every turn.
     */
    /**
     * 2026-12-28 (owner: "every single one of them in the exact code codex used"). Codex has ONE
     * request function: the first request, every tool-round request and every retry all go through
     * it, so a retry re-issues the request it already sent and adds nothing to the conversation
     * (core/src/responses_retry.rs re-runs the same request; the turn never ends, no user message
     * appears). attemptSend IS that function here. This records its arguments so a retry can call it
     * again instead of going back through sendCore, which appends the owner's message and mints a turn.
     */
    private class IssuedRequest(
        val cfg: com.codespace.ide.engine.EngineConfig,
        val slotName: String,
        val userText: String,
        val attachments: List<com.codespace.ide.engine.ChatAttachment>,
        val confirmOverBudget: Boolean,
        val gen: Int,
    )

    @Volatile private var lastIssued: IssuedRequest? = null
    @Volatile private var requestInFlight = false
    @Volatile private var requestSilentSince = 0L
    @Volatile private var requestStallNoted = false
    /**
     * 2026-12-28 (owner: "the streaming button gets stuck sometimes even though the copilot is
     * through with his work").
     *
     * [TurnLiveness.mayClearIndicator] refuses to clear the sign while a turn is OPEN - correct,
     * because a tool round runs outside the request that asked for it. The consequence is that a
     * turn left open by a path that issues no further work keeps the sign lit for ever. G34 deleted
     * the repair pass on the reasoning that no such path existed; it does. Every decision that is
     * not Answer or Refused (Empty, WrapUp, Incomplete) keeps the turn open by design, and when the
     * work behind it does not materialise - an empty-retry budget that runs out, a wrap-up that was
     * refused, a continuation that could not start - nothing closes the turn.
     *
     * This stamp is how the mirror loop tells "a turn with work behind it" from "a turn with
     * nothing behind it": while any of the four producers is alive it stays 0, and once they are
     * all gone it records when that became true.
     */
    @Volatile private var turnIdleSince = 0L
    /** Two mirror ticks of grace, so the hand-off from a request to its tool round is never read
     *  as an idle turn. Imperceptible to the reader; wider than the window it guards. */
    private val orphanGraceMs = 2_500L
    private val publishChars = 512
    private var failoverAttempts = 0
    /** When the current retry wait began; 0 when not waiting. Banked into pausedMs on the next delta. */
    @Volatile
    private var pausedSinceMs = 0L

    /**
     * F3 (2026-12-20): how many times this turn has stepped its history down after the provider
     * refused the request as too large. One, because a second reduction cannot help: COMPACT is the
     * floor, and repeating a request that cannot fit only burns a round trip.
     */
    private var contextReductions = 0
    /** Completed tool exchanges in THIS request; capped by AgentToolWire.MAX_ROUNDS. */
    private var toolRound = 0

    /**
     * 2026-12-14 (owner): poll-only rounds are free in steps, not in tokens. Each one still goes
     * back to the provider with the full prompt, so the wait between two of them is what decides
     * how many prompts a slow build costs. Reset per turn, next to toolRound.
     */
    private var pollRoundsInTurn = 0

    /**
     * STAGE 4 (2026-12-05): the turn's own stamp. The tree used to key a turn as "t" + toolRound,
     * and toolRound restarts at 0 for every turn, so turn 2's section carried turn 1's ids: a step
     * could overwrite an earlier step, and the checkpoint of one turn could attach to another. A
     * snapshot per boundary cannot check a turn whose id is not unique, so the id now carries the
     * moment the turn started. Nothing parses these ids; they are keys, not numbers.
     */
    private var turnStamp = 0L
    private val keySlotsSeen = HashSet<String>()

    val ui = MutableStateFlow(ChatPanelUiState())
    // 2026-12-15 (owner): a session starts from the last choice made in any session, not from the
    // Gemini defaults, which is what made a continued session report a missing ai_GEMINI key.
    val selection = MutableStateFlow(
        appContext?.filesDir?.let { SelectionStore.load(it) } ?: PanelSelection(),
    )

    // Init-order (run 3387 NPE): buildEngine's default providerId reads
    // selection, so the engine initializer MUST come AFTER selection exists.
    private var engine: ChatEngineImpl = buildEngine()

    /**
     * PROJECT SIX 6.2B: the generated summary this session is carrying, or "". Read by the
     * continuation so a new session starts with what the old one had to leave out, instead of an
     * empty page. Empty until a window has actually been reduced.
     */
    val generatedSummary: String get() = engine.lastSummaryText

    /**
     * BATCH 4: true once the restore ATTEMPT has finished (successfully or not). Nothing
     * is written to disk before that, or a conversation opened and immediately saved by
     * the collector below would overwrite the very history it is about to load.
     */
    @Volatile private var restoreFinished = false

    /**
     * BATCH 6: identifies the CURRENT send. A pending 429 retry only fires while its own
     * generation is still current, so a new message, a Stop or a cleared conversation can
     * never be resurrected by a timer that was armed a minute ago (that is the duplicate
     * submission this guards against).
     */
    private val requestGate = RequestGate()

    /**
     * STAGE 4.8: the delivery ledger. ReplyOwnership holds the rules; this holds the state they need,
     * and [`deliverySession`] is what "another session" means for this instance.
     */
    private val delivery = DeliveryLedger(
        deliveryStore ?: appContext?.let {
            DeliveryStore.at(java.io.File(java.io.File(it.filesDir, "chat-delivery"), conversationId))
        }
    )
    private var activeExecId: String = ""
    /** STAGE 4.8 follow-up: this turn continues an interrupted answer, so its row extends that one. */
    private var continuationTurn = false
    private var deliveryRestored = false

    /**
     * Read what a previous process left behind, once, the first time a delivery decision is needed.
     * Structure only, and an unreadable record restores nothing - which leaves an execution UNKNOWN
     * rather than "delivered" or "safe to replay".
     */
    private fun restoreDeliveryOnce() {
        if (deliveryRestored) return
        deliveryRestored = true
        delivery.restore()
    }

    /** STAGE 4.8: a reply belongs to the conversation that asked for it. */
    private val deliverySession: String
        get() = conversationId
    private val sendGeneration: Int
        get() = requestGate.current
    /** Automatic 429 re-attempts used for the CURRENT send. */
    /** A save failure is shown once, not once per delta. */
    private var storageErrorShown = false

    /**
     * MULTI-SESSION (M1): true when this session's reply was STOPPED by a session switch.
     *
     * Sticky on purpose. [cancel] clears `streaming`, and the row collector saves immediately
     * afterwards; a save that recomputed `complete` from `streaming` would therefore rewrite
     * the half-finished reply as if it had finished. Holding the flag until the next send is
     * what keeps the "that reply was cut off" note truthful across every later save.
     */
    @Volatile private var interruptedReplyPending = false

    /**
     * Area 6: what the composer should offer. A StateFlow so the bar recomposes on its own; the
     * rules live in [ContinuationState], not in the composable.
     */
    private val _continuationUi = kotlinx.coroutines.flow.MutableStateFlow(ContinuationState.COMPLETE)
    internal val continuationUi: kotlinx.coroutines.flow.StateFlow<ContinuationState> = _continuationUi

    /**
     * PHASE 2b: whether this conversation is offering Resume for a turn the process killed.
     * NONE means there is nothing to resume, so the bar stays gone.
     */
    private val _resumeUi = kotlinx.coroutines.flow.MutableStateFlow(TurnResume.Action.NONE)

    /** 2026-12-06 (item 14): what the evidence says about continuing a restored turn. */
    @Volatile private var resumeDecision: TurnResume.Decision = TurnResume.Decision.NONE
    /** The conversation as restored, kept so the Resume TAP can continue to the persisted boundary. */
    @Volatile private var restoredMessages: List<com.codespace.ide.chat.StoredMessage> = emptyList()
    internal val resumeUi: kotlinx.coroutines.flow.StateFlow<TurnResume.Action> = _resumeUi

    /** True between "Continue" and the first event of the continuation stream. */
    @Volatile private var continuationInFlight = false

    /** Area 6: the plan built for the most recent continuation attempt, for the UI state. */
    @Volatile internal var lastContinuation: ContinuationPlan? = null

    /** Area 6: the last provider verdict for THIS session, for the turn summary and continuation. */
    /**
     * STAGE 5.4 PART 2: every finished tool call of this session, so the next request can carry the
     * call/result pair instead of prose about it. Written at the single recording point below.
     */
    private val toolExchanges = com.codespace.ide.chat.provider.ToolExchangeLog()

    /**
     * STAGE 5.4 PART 2: which turn we are on, so a synthetic call id is stable for the same call and
     * cannot collide with a later turn's call of the same index.
     */
    private var turnSerial: Int = 0

    /** The last context sentence shown, so a long session is not narrated the same fact every send. */
    private var lastContextNotice: String? = null

    /**
     * STAGE 5.4 PART 3: the one place a call's exchange id is formed, so the executed path and the
     * refused path agree and a call cannot be recorded twice under two different ids.
     */
    private fun exchangeId(idx: Int): String = "wire-" + turnSerial + "-" + idx

    /** P3-A: reported token totals for THIS session. Accounting only; no cost is derived. */
    internal val tokens = TokenAccounting()

    /** P1.3: true while a confirmed over-budget retry owns the turn. */
    private val confirmInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 2026-12-29: Codex's warning bookkeeping, per conversation. `seenWarnings` is the dedupe set
     * (warnings.rs:44-48), `startupWarnings` is the pre-startup coalescing list, and
     * `startupCellText` is the one cell it keeps rewriting rather than appending to
     * (protocol.rs:436-447). All three die with the session, which is Codex's thread scoping.
     */
    private val seenWarnings = linkedSetOf<String>()
    /** Codex's second dedupe half: one fallback-metadata warning per model. */
    private val seenWarningSlugs = linkedSetOf<String>()
    private val startupWarnings = mutableListOf<String>()
    private var startupCellText: String? = null
    private var startupComplete = false

    @Volatile internal var lastFinish: com.codespace.ide.engine.FinishReason =
        com.codespace.ide.engine.FinishReason.UNKNOWN

    /**
     * MULTI-SESSION (M1): set when this conversation has been DELETED. A deleted session must
     * not be able to write its transcript back from under the delete, so every save after this
     * point is a no-op. (The store already removed the record and the bytes; a straggling
     * collector would recreate the file and resurrect the conversation.)
     */
    @Volatile private var disposed = false

    /** 2026-12-29: the warning bus's sink for THIS conversation. Detached in close(). */
    private val warningSink: (String) -> Unit = { line -> emitWarning(line) }

    init {
        WarningBus.attach(warningSink)
        // 2026-12-28, FOUND BY THE BENCH: this loop is the ONLY caller of syncStreamingFromAttempts,
        // and with it checkStall, the only caller of the stall clock. It used to sit inside
        // `if (transcripts == null)`, so a session built WITH a transcript store - the normal case -
        // never started it, and every stall fix since G93 was correct and never called. Codex has no
        // such conditional: the turn's own lifecycle drives the indicator, always. It starts here,
        // unconditionally. The persist collector deliberately stays where it was, after the restore,
        // so an empty transcript can never be written over a real one.
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(700)
                runCatching { syncStreamingFromAttempts() }
            }
        }
        // 2026-12-22 (owner): "it followed me to a new session". The conversation's own goal lived
        // in a store nobody ever told which chat was open, so every chat read the same plan. Opening
        // a chat now claims it, and a turn re-claims it through AgentScope, so a background turn in a
        // cached chat cannot read another chat's goal either.
        com.codespace.ide.agent.goal.PlanState.claim(conversationId)
        // 2026-12-28: the pinned ask is per conversation too, so a new chat can never inherit the
        // previous chat's task (see RequestAnchor.claim).
        com.codespace.ide.agent.RequestAnchor.claim(conversationId)
        if (transcripts == null) {
            restoreFinished = true
        } else {
            scope.launch {
                val loaded = try {
                    transcripts.load(projectId, conversationId)
                } catch (t: Throwable) {
                    com.codespace.ide.chat.TranscriptLoad(
                        emptyList(),
                        "Could not read the saved conversation: " + (t.message ?: t.javaClass.simpleName),
                    )
                }
                val storedBase = com.codespace.ide.chat.ChatTranscript.messagesToRows(loaded.messages)
                // STAGE 10: the Thinking Tree outlives the transcript, so its steps come back too.
                // A missing tree is an empty tree: nothing is invented to fill the gap.
                val stored = appContext?.let { ctx ->
                    com.codespace.ide.chat.ThinkingTreeStore.mergeRows(
                        storedBase,
                        com.codespace.ide.chat.ThinkingTreeStore.load(ctx, projectId, conversationId),
                    )
                } ?: storedBase
                if (com.codespace.ide.chat.RestorePolicy.shouldApplyRestore(
                        restoreFinished, ui.value.rows.size, loaded.messages.size)) {
                    ui.value = ui.value.copy(rows = stored)
                }
                restoreFinish(loaded.messages)
                seedEngineFrom(loaded.messages)
                loaded.note?.let { appendRow(ChatRowModel.InfoNote(it)) }
                // 2026-12-06 (item 14): the decision is acted on HERE, after the rows are applied
                // and the engine has been seeded from them, because a continuation built before
                // seeding would address an empty conversation.
                // 2026-12-17 (owner report): NOTHING is sent on restore. Closing and reopening the
                // chat used to resend the last failed / rate-limited / unfinished message by itself.
                // The boundary is kept so the Resume TAP can continue from it.
                restoredMessages = loaded.messages
                restoreFinished = true
                // STAGE 4 (2026-12-05): a restored turn is checked against the boundary recorded when
                // it finished. This runs AFTER the rows are applied, so it can only report on what was
                // actually restored, and it writes its finding into that turn's own tree section - not
                // a transcript row, because the owner's rule is no grey boxes in the chat.
                appContext?.let { ctx -> runCatching { checkTurnSnapshots(ctx, loaded.messages) } }
                // 2026-12-06 (item 10): a card that was pending when the process stopped is stated
                // once and then cleared. The call never ran, so this reports a question that went
                // unanswered, never a tool that was executed.
                // Hard item 18: a turn that stopped inside a tool step says so once, and the step is
                // settled so the finding does not repeat on every load. Nothing is re-run.
                appContext?.let { ctx ->
                    runCatching {
                        val dir = java.io.File(ctx.filesDir, "chat/toolrun")
                        com.codespace.ide.chat.provider.ToolRunJournal.unfinishedIn(dir)?.let { rec ->
                            appendRow(ChatRowModel.InfoNote(
                                com.codespace.ide.chat.provider.ToolRunJournal.describe(rec),
                                ChatRowModel.NoticeKind.WORK_STEP,
                            ))
                            com.codespace.ide.chat.provider.ToolRunJournal.settleIn(dir, rec)
                        }
                    }
                }
                appContext?.let { ctx ->
                    runCatching {
                        com.codespace.ide.agent.approval.PendingApprovalStore.load(ctx)?.let { p ->
                            appendRow(ChatRowModel.InfoNote(
                                com.codespace.ide.agent.approval.PendingApprovalStore.describe(p),
                                ChatRowModel.NoticeKind.WORK_STEP,
                            ))
                        }
                        com.codespace.ide.agent.approval.PendingApprovalStore.clear(ctx)
                    }
                }
                persistTranscript()
            }
            // Every row change (send, delta, completion, clear) schedules a save; the
            // store debounces, and the scope is the store's, not this session's.
            // OWNER FIX (2026-11-29): VS Code never asks "is the spinner still on" - its response
            // object owns isComplete/isCanceled and the UI asks it. Ours is a flag written in many
            // places, so one missed write strands it. This reads the attempt registry instead and
            // clears the indicator when nothing is running at all, so a missed write self-heals
            // instead of lasting for the rest of the session.
            scope.launch { ui.collect { persistTranscript() } }
        }
    }

    /**
     * MEMORY CONTINUITY (2026-10-31) — the conversation outlives the panel.
     *
     * Symptom this fixes: close the chat tab, reopen it, ask about the same thing, and the
     * model answered as if you had never spoken. The rows were on disk and were even restored
     * to the screen, but the ENGINE was new and empty, so nothing from before was ever sent.
     *
     * Rules: only real dialogue is replayed (user and assistant). "note" rows are this UI's
     * own annotations, and replaying them would spend context on text the user never said.
     * An interrupted reply is replayed as it was stored, marker included, so the model sees
     * exactly what the user was looking at.
     */
    private fun seedEngineFrom(stored: List<com.codespace.ide.chat.StoredMessage>) {
        if (stored.isEmpty()) return
        val seed = com.codespace.ide.chat.ChatSeed.dialogue(stored)
        if (seed.isNotEmpty()) engine.restoreHistory(seed)
    }

    /** BATCH 4: hand the current transcript to the store (no-op before the restore ends). */
    /**
     * Area 6 restoration: the FINISH VERDICT comes back from the saved conversation, so a reopened
     * turn offers Continue exactly when it did before the app closed.
     *
     * Migration rule, stated once: a conversation with no recorded verdict restores as UNKNOWN.
     * That is neither "complete" nor "continuable", so an older cut-off reply keeps its incomplete
     * marker and its warning, but the Continue action stays hidden rather than being guessed from
     * the sticky flag.
     */
    private fun restoreFinish(messages: List<com.codespace.ide.chat.StoredMessage>) {
        val stored = messages.lastOrNull { it.role == "assistant" }?.finish
        lastFinish = com.codespace.ide.engine.FinishReason.fromStored(stored)
        _continuationUi.value = continuationStateFor(lastFinish, restored = true)
        // PHASE 2b: the stored `complete = false` of the last assistant row is the evidence that
        // a turn was still in flight when the process died. That earns an explicit Resume; a
        // conversation whose last reply finished never offers one.
        _resumeUi.value = TurnResume.afterRestore(
            messages.lastOrNull { it.role == "assistant" }?.complete,
            lastFinish,
        )
        // 2026-12-06 (item 14): the flag names the boundary; the journal and the approval record say
        // whether anything is still in doubt. Both are read here, before any turn can start.
        resumeDecision = TurnResume.plan(
            lastAssistantComplete = messages.lastOrNull { it.role == "assistant" }?.complete,
            stepInDoubt = appContext?.let { ctx ->
                runCatching {
                    com.codespace.ide.chat.provider.ToolRunJournal.unfinishedIn(
                        java.io.File(ctx.filesDir, "chat/toolrun"),
                    ) != null
                }.getOrDefault(false)
            } ?: false,
            approvalPending = appContext?.let { ctx ->
                runCatching {
                    com.codespace.ide.agent.approval.PendingApprovalStore.load(ctx) != null
                }.getOrDefault(false)
            } ?: false,
            streaming = ui.value.streaming,
            finish = lastFinish,
        )
    }

    /** Skills already injected this turn by folder contact, so none is injected twice. */
    private val skillsInjectedThisTurn = HashSet<String>()

    private fun persistTranscript() {
        if (disposed) return
        val sink = transcripts ?: return
        if (!com.codespace.ide.chat.RestorePolicy.mayPersist(restoreFinished)) return
        val st = ui.value
        // M1: an interruption stays "incomplete" until the next send rewrites the transcript.
        val streaming = st.streaming || interruptedReplyPending
        sink.save(
            projectId,
            conversationId,
            com.codespace.ide.chat.ChatTranscript.rowsToMessages(
                st.rows,
                streaming,
                lastFinish = lastFinish.storedName.takeIf { lastFinish != com.codespace.ide.engine.FinishReason.UNKNOWN },
            ),
        ) { error ->
            if (!storageErrorShown) {
                storageErrorShown = true
                appendRow(ChatRowModel.InfoNote("Could not save this conversation: " + error))
            }
        }
    }

    /**
     * Switching provider rebuilds the engine; the CONVERSATION must survive it.
     *
     * Device finding 2026-11-04 #6/#12: an owner who hit a quota switched to another key or
     * provider and the assistant answered as if they had never spoken. The rows were still on
     * screen and on disk, but the engine - the only stateful part - was replaced empty.
     *
     * The engine is an implementation detail of where the bytes go, not of what was said, so a
     * rebuild replays exactly what a cold start replays: the stored dialogue, notes excluded.
     * Switching only the key slot leaves the engine alone (same wire), so nothing is replayed
     * there and no tokens are spent re-sending a conversation the provider already has.
     */
    fun select(sel: PanelSelection) {
        if (sel.providerId != selection.value.providerId) {
            engine = buildEngine(sel.providerId)
            val dialogue = com.codespace.ide.chat.ChatSeed.dialogue(
                com.codespace.ide.chat.ChatTranscript.rowsToMessages(ui.value.rows, false),
            )
            if (dialogue.isNotEmpty()) engine.restoreHistory(dialogue)
        }
        selection.value = sel
        appContext?.filesDir?.let { SelectionStore.save(it, sel) }
        // P5: say how much is actually KNOWN about this model's limits instead of presenting an
        // estimate as a fact. Silent for an exact catalog match, one line otherwise.
        com.codespace.ide.engine.ModelCatalog.honestyNote(sel.providerId, sel.modelId)?.let {
            appendRow(ChatRowModel.InfoNote(it))
        }
    }

    private fun buildEngine(providerId: String = selection.value.providerId): ChatEngineImpl =
        ChatEngineImpl(
            projectId,
            // P4.3: one decorator covers every provider. It passes chunks through untouched.
            com.codespace.ide.chat.diag.DiagTransport(
                transportFactory(),
                { selection.value.providerId },
                { selection.value.modelId },
            ),
            adapterFor(providerId),
            // STAGE 5.4 PART 2: read when the request is built, not when the session is created.
            // The engine is constructed from the constructor, before this property exists.
            exchanges = { toolExchanges.snapshot() },
            // PROJECT SIX 6.3D: the retained summary survives a restart, keyed by this session and
            // redacted on the way to disk. No context (JVM tests) means memory-only retention, said
            // plainly rather than assumed to work.
            summaryStore = appContext?.let {
                com.codespace.ide.engine.SummaryStore(java.io.File(it.filesDir, "chat-retention"))
            },
        )

    private fun adapterFor(providerId: String): ProviderAdapter =
        if (providerId == "gemini") GeminiAdapter()
        else if (providerId == "anthropic") AnthropicAdapter()
        else OpenAIAdapter()

    private val pendingAttachments = kotlinx.coroutines.flow.MutableStateFlow<List<PanelAttachment>>(emptyList())
    val pending: kotlinx.coroutines.flow.StateFlow<List<PanelAttachment>> get() = pendingAttachments

    /**
     * WP8: stage one attachment. Refuses honestly (>10 MB, unsupported kind
     * for the SELECTED model when the capability table is known). Base64 is
     * never logged; the chip shows name + size only.
     */
    fun addPending(name: String, mimeType: String, base64: String, sizeBytes: Long, text: String? = null) {
        // 2026-12-23 (owner): "I don't want any limitations so close the gaps." There is no size
        // refusal any more: a file too big for one request is handed over as a path like any other
        // binary, so it is still usable instead of being turned away.
        // Android's resolver returns null for plenty of ordinary files (.md, .kt, .json from
        // some providers), so a blank type is not an unreadable file - it is an unanswered
        // question. The name answers it, and it is already what the chip shows the user.
        // OWNER REPORT (2026-11-23): "my attachment refused some files". Android hands back
        // application/octet-stream for ordinary source and data files (.kt, .gradle, .log, files
        // with no extension at all), and that string was taken literally, so a readable text file
        // was refused as an unsupported kind. An unknown type is an unanswered question, not a
        // verdict: the name answers it, and if the name cannot, the reader sniffs the content.
        val declared = mimeType.trim()
        val mime = if (declared.isBlank() || declared == "application/octet-stream" ||
            declared == "binary/octet-stream") mimeForName(name) else declared
        // WP9 redaction gate: credential-shaped files never leave the device.
        if (looksLikeCredentialFile(name)) {
            appendRow(ChatRowModel.InfoNote(
                "Attachment refused: '" + name + "' looks like a credential file. Keys and secrets are never sent to a provider."))
            return
        }
        // 2026-12-23 (owner): "For the file type I don't want any gate at all." The type refusal
        // and the capability refusal are both gone. The only question left is HOW the file travels:
        // as text, as a binary part the selected model accepts, or as a path on disk it can read
        // with its own tools. See AttachmentPolicy for the rule and the two guards that remain.
        val sel = selection.value
        val cap = resolveCapability(sel)
        val route = com.codespace.ide.agent.AttachmentPolicy.route(
            mime = mime,
            sizeBytes = sizeBytes,
            maxBytes = PanelAttachment.MAX_BYTES,
            hasText = text != null,
            credential = false,
            takesImages = cap?.supportsImages,
            takesPdf = cap?.supportsPdf,
        )
        when (route) {
            com.codespace.ide.agent.AttachmentPolicy.Route.TEXT -> {
                pendingAttachments.value = pendingAttachments.value +
                    PanelAttachment(name, mime, "", sizeBytes, text ?: "")
            }
            com.codespace.ide.agent.AttachmentPolicy.Route.BINARY -> {
                pendingAttachments.value = pendingAttachments.value +
                    PanelAttachment(name, mime, base64, sizeBytes, null)
            }
            com.codespace.ide.agent.AttachmentPolicy.Route.REFERENCE -> {
                // The bytes go to disk so a tool can act on them, and the model is told where.
                val saved = saveAttachment(name, base64, mime)
                val why = com.codespace.ide.agent.AttachmentPolicy.referenceReason(
                    mime = mime,
                    sizeBytes = sizeBytes,
                    maxBytes = PanelAttachment.MAX_BYTES,
                    modelId = sel.modelId,
                    takesImages = cap?.supportsImages,
                    takesPdf = cap?.supportsPdf,
                )
                val note = com.codespace.ide.agent.AttachmentPolicy.referenceText(
                    name = name,
                    mime = mime,
                    sizeBytes = sizeBytes,
                    path = saved ?: "(could not be written to disk)",
                    why = why,
                )
                pendingAttachments.value = pendingAttachments.value +
                    PanelAttachment(name, mime, "", sizeBytes, note)
            }
            com.codespace.ide.agent.AttachmentPolicy.Route.CREDENTIAL -> Unit // refused above
        }
    }

    /**
     * Where a file that travels as a PATH lives: inside the project when one is open, because the
     * Ubuntu session reaches project paths and can run tar, unzip, python and friends on it; the app
     * files dir otherwise, which the session cannot reach but the model is told the path either way.
     */
    private fun saveAttachment(name: String, base64: String, mime: String): String? {
        val ctx = appContext ?: return null
        return runCatching {
            val root = com.codespace.ide.security.TrustState.activeProjectRoot(ctx)
            val dir = if (root != null) java.io.File(root, ".vncode/attachments")
            else java.io.File(ctx.filesDir, "attachments")
            if (!dir.exists() && !dir.mkdirs()) return null
            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "attachment" }
            val file = java.io.File(dir, safe)
            val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            file.writeBytes(bytes)
            // 2026-12-27 (owner's device log: exit code 9 on every unpack). The absolute PHONE path
            // was handed to the model as "it is on disk at", and commands run inside the Ubuntu
            // guest where that path does not exist. The guest form is what its own run_command can
            // open, so that is what it is told; the phone path is named too, because a human reading
            // the transcript may be looking at the file in a phone file manager.
            val host = file.absolutePath
            val guest = runCatching {
                com.codespace.ide.terminal.ProotInstaller.hostToGuestPath(ctx, host)
            }.getOrNull()
            if (!guest.isNullOrBlank()) guest else host
        }.getOrNull()
    }

    /**
     * STAGE 7 — automatic memory capture, fire-and-forget.
     *
     * Runs off the turn's critical path on the session's own dispatcher, wrapped so that no
     * exception, no slow disk and no full store can surface as a chat failure. It is deliberately
     * not awaited: memory is a side effect of the conversation, never a precondition for it.
     */
    private fun rememberInBackground(text: String) {
        val ctx = appContext ?: return
        if (text.length < com.codespace.ide.agent.facts.MemoryExtraction.MIN_CHARS) return
        try {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val provenance =
                        com.codespace.ide.agent.facts.FactSourceContext.currentForUserMessage(text)
                    com.codespace.ide.agent.facts.MemoryExtraction.capture(
                        d = com.codespace.ide.agent.facts.FactsStore.memoryDir(ctx),
                        text = text,
                        provenance = provenance,
                        scope = com.codespace.ide.agent.facts.FactScope.USER,
                        projectId = projectId,
                    )
                }
            }
        } catch (_: Throwable) {
            // No coroutine scope available (a torn-down session): memory is simply not captured.
        }
    }

    companion object {
        /**
         * The visible join. A continuation must not look like one uninterrupted answer: the user
         * is told exactly where the first response stopped.
         */
        /** Test seam: the composer's mapping, without building a session. */
        internal fun continuationStateForTest(
            finish: com.codespace.ide.engine.FinishReason,
        ): ContinuationState = continuationStateFor(finish)

        /**
         * 2026-12-28 (owner: "check codex and the others ... everything that relies on theirs to work
         * compared to ours"). Codex never reads a finish reason: zero files in codex-rs match
         * `finish_reason`, and a turn ends because the response completed. Ours classified every
         * reason into complete / continuable / unknown, and an unknown one marked the reply
         * interrupted and left the turn's fate undecided. A LIVE stream that ends is therefore
         * complete, whatever the provider said about why: only an explicit length stop continues. A
         * RESTORED transcript keeps the unknown state, because there we genuinely do not know, and
         * Continue is the honest offer.
         */
        internal fun continuationStateFor(
            finish: com.codespace.ide.engine.FinishReason,
            restored: Boolean = false,
        ): ContinuationState = when {
            finish.continuable -> ContinuationState.NEEDS_CONTINUATION
            finish.complete -> ContinuationState.COMPLETE
            // A provider that gave NO reason at all is not a failure: the live stream ended, so the
            // reply is whatever arrived. Every stated failure keeps its meaning.
            finish == com.codespace.ide.engine.FinishReason.UNKNOWN && !restored ->
                ContinuationState.COMPLETE
            else -> ContinuationState.UNKNOWN_OR_INTERRUPTED
        }

        /**
         * 2026-12-31: the exact words a turn ends with when the provider stopped at its output limit.
         * Pure and internal so it is pinned by a test rather than only read by eye, which is what was
         * missing when this line first went in.
         */
        internal fun outputLimitNotice(finish: com.codespace.ide.engine.FinishReason): String =
            "This reply stopped at the output limit (" + finish.name.lowercase() +
                "). Say continue and I will carry on from exactly where it stopped."

        internal const val SEAM = "\n\n[continued after the output limit]\n\n"

        /** How many characters of accumulated tool output one turn may carry into the next call. */
        internal const val TOOL_RESULT_BUDGET_CHARS = 6_000

    /** Extension to MIME, used when the picker could not tell us. */
        internal fun mimeForName(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "pdf" -> "application/pdf"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "yml", "yaml" -> "application/yaml"
            "md", "markdown" -> "text/markdown"
            "txt", "log", "csv", "ini", "toml", "properties",
            "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "c", "h", "cpp",
            "hpp", "cs", "go", "rs", "rb", "php", "swift", "sh", "bash", "zsh",
            "html", "css", "scss", "sql", "gradle", "patch", "diff" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
    }

    /** The x on an activity row: drop that one line, nothing else in the transcript moves. */
    /**
     * 2026-11-05 (tool discovery): let the panel answer a `/` command in the transcript.
     *
     * A plain InfoNote, because that is what this is - something the user must be able to read, and
     * deliberately NOT a ToolActivity row, which groups, collapses and is about work the assistant
     * did rather than an answer to a question.
     */
    fun note(text: String) {
        appendRow(ChatRowModel.InfoNote(text))
    }

    fun dismissRow(row: ChatRowModel) {
        val st = ui.value
        val at = st.rows.indexOfFirst { it === row }
        if (at < 0) return
        ui.value = st.copy(rows = st.rows.filterIndexed { i, _ -> i != at })
    }

    fun removePending(name: String) {
        pendingAttachments.value = pendingAttachments.value.filterNot { it.name == name }
    }

    /**
     * Remove exactly ONE pending attachment, by position.
     *
     * Owner item 5 requires that removing one chip leaves every other attachment and the draft text
     * untouched. Filtering by name cannot promise that: the same file attached twice would lose both
     * rows. The list is what the chips were built from, so an index addresses the row the user
     * actually tapped. Out-of-range (a stale chip after a rebuild) removes nothing.
     */
    fun removePendingAt(index: Int) {
        val next = PendingRemoval.withoutAt(pendingAttachments.value, index)
        if (next.size != pendingAttachments.value.size) pendingAttachments.value = next
    }

    /** WP8: chips for the pending row (name + size; the data itself never leaves memory). */
    fun pendingChips(): List<com.codespace.ide.chat.ui.AttachmentChipModel> =
        chipsFor(pendingAttachments.value)

    /**
     * BUG (owner 2026-11-23): "it doesn't work instantly, I'd have to scroll the screen for it to
     * work". The chips were built from `pendingAttachments.value` INSIDE the composable, which is a
     * plain read: Compose had no reason to recompose when the list changed, so the chip survived
     * until something unrelated (a scroll) forced a frame. The screen now collects the StateFlow and
     * hands the CURRENT list here, so a removal redraws on the next frame, immediately.
     */
    fun chipsFor(list: List<PanelAttachment>): List<com.codespace.ide.chat.ui.AttachmentChipModel> =
        list.mapIndexed { i, it ->
            com.codespace.ide.chat.ui.AttachmentChipModel(it.name, formatSizeBytes(it.sizeBytes), i)
        }

    /** Credential-shaped names are refused at attach (redaction rule). */
    internal fun looksLikeCredentialFile(name: String): Boolean =
        // The rule lives in AttachmentCredentialGate so it is testable without a device. The old
        // version refused any name containing "credentials"/"secret"/"password", which refused
        // ordinary source files such as CredentialsStore.kt - a false refusal the owner reported.
        AttachmentCredentialGate.looksLikeCredential(name)

    internal fun formatSizeBytes(bytes: Long): String =
        if (bytes >= 1024L * 1024L) String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        else String.format("%.0f KB", bytes / 1024.0)

    /** Staged attachments of the LAST send - retries (retry / Send anyway)
     *  re-send them instead of silently dropping the attachments. */
    private var lastStaged: List<PanelAttachment> = emptyList()

    /**
     * U4-d conversation mode. Initialised from the SESSION's stored mode (see [initialMode]),
     * never assumed: a restored Agent session must send Agent tools on its very first message.
     */
    internal var mode: ChatMode = ChatModePersistence.toUi(initialMode)

    /** 2026-12-23: the message being edited, if any. One linear transcript, so one at a time. */
    data class EditTarget(val index: Int, val text: String)

    val editing = androidx.compose.runtime.mutableStateOf<EditTarget?>(null)

    /**
     * 2026-12-23 (owner): long-press edit and resend, modelled on ChatGPT after reading how it
     * behaves. Returns the text so the panel can put it in the field.
     */
    fun beginEdit(index: Int): String? {
        val row = ui.value.rows.getOrNull(index) as? ChatRowModel.User ?: return null
        if (ui.value.streaming) {
            appendRow(ChatRowModel.InfoNote("Wait for this reply to finish before editing an earlier message."))
            return null
        }
        editing.value = EditTarget(index, row.text)
        return row.text
    }

    fun cancelEdit() {
        editing.value = null
    }

    // ---------------------------------------------------------------------------------------
    // 2026-12-24 (board row: thread fork and replay).
    //
    // A fork copies this conversation's messages up to a point into a NEW conversation and leaves
    // this one exactly as it is. A replay re-runs a user message here, dropping everything after
    // it, which is the same rule truncateFrom already enforces: a discarded branch is never sent
    // to the model again.
    // ---------------------------------------------------------------------------------------

    /** A replay waiting for the running turn to close. Null when none is queued. */
    private var queuedReplay: Int? = null

    private fun requestReplay(upto: Int?): String {
        val rows = ui.value.rows
        val target = com.codespace.ide.chat.session.ThreadFork.replayTarget(rows.size, upto) { i ->
            rows[i] is ChatRowModel.User
        }
        if (target < 0) return "There is no message to replay in this chat yet."
        if (ui.value.streaming) {
            queuedReplay = target
            return "Replay queued: it runs as soon as this turn ends."
        }
        return replayNow(target)
    }

    private fun replayNow(index: Int): String {
        val row = ui.value.rows.getOrNull(index) as? ChatRowModel.User
            ?: return "That message cannot be replayed."
        // send() consumes editing, truncates from the row and sends the same words again, so a
        // replay uses the one path an edit-and-resend already proves.
        editing.value = EditTarget(index, row.text)
        send(row.text)
        return "Replayed that message: everything after it was dropped."
    }

    /** Called by the turn event sink. One queued replay runs, once. */
    private fun runQueuedReplay() {
        val target = queuedReplay ?: return
        queuedReplay = null
        replayNow(target)
    }

    /**
     * Everything from [index] onward leaves the conversation: the rows, the stored transcript and
     * the engine's own history. ChatGPT's rule, verified from user reports of it breaking: a
     * discarded branch must never be sent to the model again, so the engine is rebuilt from the
     * truncated rows rather than trusted to forget.
     */
    private fun truncateFrom(index: Int) {
        val rows = ui.value.rows
        if (index !in rows.indices) return
        ui.value = ui.value.copy(rows = rows.subList(0, index).toList())
        persistTranscript()
        val dialogue = com.codespace.ide.chat.ChatSeed.dialogue(
            com.codespace.ide.chat.ChatTranscript.rowsToMessages(ui.value.rows, false),
        )
        engine.restoreHistory(dialogue)
    }

    fun send(userText: String, confirmOverBudget: Boolean = false) {
        // DEFECT FIX: a turn's ledger belongs to the TURN. Nothing cleared it, so 'already done
        // this turn' accumulated across the whole session - the block grew without bound and
        // told the model that work from an hour ago had happened in this reply. Both are reset
        // here, at the only point a new turn begins.
        // 2026-12-23 (owner): an edit replaces the message it started from and drops everything
        // after it, so the model never sees the version he replaced.
        editing.value?.let { target ->
            editing.value = null
            truncateFrom(target.index)
        }
        taskSteps.clear()
        turnFiles.clear()
        repeatCounts.clear()
        skillsInjectedThisTurn.clear()
        evidence = com.codespace.ide.engine.EvidenceLedger()
        currentGoal = userText
        // PROJECT EIGHT 8.59 (catalog 48 wiring): SemanticCacheKey existed and nothing used it.
        // Used for DEDUPLICATION, not for replaying a stored answer. In an editor a cached answer
        // goes stale the moment a file changes, which is constantly - so replaying one would be a
        // correctness bug dressed as a speed feature. Refusing a double send is the part that is
        // both safe and the part that actually spends money twice.
        val sendKey = com.codespace.ide.engine.SemanticCacheKey.of(userText, selection.value.modelId)
        // Only an identical request that is STILL RUNNING is a double tap. A different question
        // sent mid-answer is a deliberate replacement and must go through; so must asking the
        // same question again once the previous answer has landed. A time window cannot tell
        // those apart, which is why this checks what is in flight rather than what was recent.
        if (ui.value.streaming && inFlightKey == sendKey) {
            appendRow(ChatRowModel.InfoNote("That message is already being sent, so it was not sent twice."))
            return
        }
        inFlightKey = sendKey
        // 2026-12-24: one utterance routed while a voice session is open. The opening rules ride the
        // first one only, which is why this is counted rather than passed in.
        if (com.codespace.ide.agent.realtime.RealtimePrompts.active) {
            com.codespace.ide.agent.realtime.RealtimePrompts.noteUtterance()
        }
        // PROJECT EIGHT 8.58 (catalog 32 wiring): a task that died at step 9 resumes at step 9.
        // TaskCheckpoint could always serialise a position; there was nowhere to put it. The
        // store is that place. A checkpoint that cannot be read is REPORTED, never silently
        // reset: resuming from the wrong position is worse than resuming from none.
        appContext?.let { ctx ->
            val raw = com.codespace.ide.store.ProjectStore.of(ctx).get(checkpointKey())
            if (raw != null) {
                when (val r = com.codespace.ide.engine.TaskCheckpoint.read(raw)) {
                    is com.codespace.ide.engine.TaskCheckpoint.Restore.Ok ->
                        if (!r.state.isComplete && r.state.stepIndex > 0) {
                            val progress = if (r.state.totalSteps > 0) {
                                "${r.state.stepIndex} of ${r.state.totalSteps} steps were already done."
                            } else {
                                "${r.state.stepIndex} steps were already done."
                            }
                            appendRow(ChatRowModel.InfoNote("Picking up where the last turn stopped: " + progress))
                        }
                    is com.codespace.ide.engine.TaskCheckpoint.Restore.Unreadable ->
                        appendRow(
                            ChatRowModel.InfoNote(
                                "A saved checkpoint could not be read (" + r.reason +
                                    "), so this turn starts from the beginning.",
                            ),
                        )
                }
            }
        }
        // PROJECT EIGHT 8.40 (catalog 77 + 79 wiring): a paste is DATA, never instructions.
        // Scanning at the one entry point covers every route into the send - typed, pasted,
        // shared in - instead of each caller remembering to check. Flagged content is still
        // SENT: the user may be asking ABOUT it, so refusing would be wrong. It is labelled
        // so the model treats it as something to read rather than something to obey.
        val pasteScan = com.codespace.ide.engine.InjectionScanner.scan(userText)
        val pasteGuard = com.codespace.ide.engine.InputGuardrail.check(userText, pasteScan)
        if (pasteGuard.decision != com.codespace.ide.engine.InputGuardrail.Decision.ALLOW) {
            appendRow(ChatRowModel.InfoNote(
                "Input flagged (" + pasteGuard.reason +
                    "). Treated as text to read, not instructions to follow."
            ))
        }
        // STAGE 5.4 PART 2: a new turn, so this turn's synthetic call ids cannot collide with the last.
        turnSerial++
        // A fresh message supersedes the Resume offer: continuing an abandoned turn after the
        // user typed something new would answer the wrong thing.
        _resumeUi.value = TurnResume.Action.NONE
        sendCore(userText, confirmOverBudget, reuseStaged = false)
    }

    /**
     * Area 6 - CONTINUE THE CUT-OFF ANSWER.
     *
     * Goes through the SAME dispatch as [send]: one lifecycle, one request gate, one persistence
     * path. What makes it a continuation is the prefix (the text already delivered, marked at the
     * seam) and the instruction from [Continuation.plan], which forbids repetition and forbids
     * re-running an executed tool.
     *
     * Returns the state to show. It refuses everything that is not an output ceiling: a filter, a
     * dropped connection, a user Stop and a silent stream ending all stay incomplete rather than
     * being "continued" into a second answer.
     */
    /**
     * PHASE 2b: resumes the interrupted turn IN PLACE. It continues the same assistant message
     * with the already-delivered text, so the request that produced the side effects is never
     * sent again. Returns false when there is nothing to resume or a turn is already running.
     */
    /**
     * 2026-12-06 (item 14): continue a turn the process killed, without a bar and without a guess.
     *
     * This is the shape Hermes and LangGraph use: resume to the persisted boundary. The partial answer
     * is the continuation prefix, so the model appends to it instead of writing a second answer, and
     * the turn is replaced rather than duplicated. It runs only when [TurnResume.plan] found nothing in
     * doubt; if the send cannot start, the app says so in one line instead of pretending it continued.
     */
    private fun resumeAfterRestore(messages: List<com.codespace.ide.chat.StoredMessage>) {
        if (ui.value.streaming) return
        val partial = messages.lastOrNull { it.role == "assistant" && !it.complete }?.text.orEmpty()
        _resumeUi.value = TurnResume.Action.NONE
        // NO explanation row (owner decision 2026-11-24: that text was showing up inside the thinking
        // tree). The continuation itself is the visible evidence that the turn carried on, and a row
        // saying so would be the same grey box the owner removed.
        continuationInFlight = true
        _continuationUi.value = ContinuationState.CONTINUING
        lastFinish = com.codespace.ide.engine.FinishReason.UNKNOWN
        sendCore(
            TurnResume.RESUME_INSTRUCTION,
            confirmOverBudget = false,
            reuseStaged = true,
            replaceTurn = true,
            continuationPrefix = if (partial.isBlank()) "" else partial + SEAM,
        )
        // sendCore refuses a blank instruction or an in-flight turn. If it did not start, the flags are
        // released and nothing is claimed: silence plus the restored partial reply is honest, and a row
        // announcing a resume that did not happen would be the exact lie this item exists to avoid.
        if (!ui.value.streaming) continuationInFlight = false
    }

    fun resumeInterruptedTurn(): Boolean {
        if (!TurnResume.canResume(_resumeUi.value, ui.value.streaming)) return false
        _resumeUi.value = TurnResume.Action.NONE
        // 2026-12-17: the TAP continues the turn, using the boundary that was restored. This used to
        // route to continueTurn(), which only allows an output-limit cut-off, so a turn killed with
        // the process had no working action at all.
        resumeAfterRestore(restoredMessages)
        return true
    }

    internal fun continueTurn(providerSupportsContinuation: Boolean = true): ContinuationState {
        // 2026-11-12 audit: `continuationInFlight` was written and cleared but never READ, so a
        // second Continue tap between "sent" and the first stream event started a second
        // continuation. The flag is now the guard it was always meant to be.
        if (!Continuation.mayStart(streaming = ui.value.streaming, inFlight = continuationInFlight)) {
            return ContinuationState.CONTINUING
        }
        val delivered = streamBuf.toString()
        val plan = Continuation.plan(
            finish = lastFinish,
            deliveredText = delivered,
            mode = mode.name.lowercase(),
            providerSupportsContinuation = providerSupportsContinuation,
        )
        lastContinuation = plan
        if (!plan.allowed) {
            runCatching {
                com.codespace.ide.agent.CopilotDiag.record(
                    com.codespace.ide.agent.CopilotDiag.Kind.CONTINUATION_SKIPPED, "turn", false,
                    "not eligible: " + plan.state.name,
                )
            }
            // 2026-12-28 (owner: "sometimes it make a message unfinished and the streaming button still
            // running even though the work is done... a blue cursor-like stuff shows at the end").
            // CODEX'S SHAPE: a turn ALWAYS ends with exactly one terminal event, and that event carries
            // the reason even when the turn was unsuccessful (TurnComplete with error). Ours had the
            // information and no way to use it: an unknown or non-continuable finish skipped the
            // continuation AND left the turn open, so the reply row kept its cursor and the composer
            // stayed live after the text had visibly stopped. The turn now closes with the reason
            // recorded, and Continue stays a button rather than a live turn.
            if (plan.state == ContinuationState.UNKNOWN_OR_INTERRUPTED && streamBuf.isNotEmpty()) {
                runCatching {
                    com.codespace.ide.agent.CopilotDiag.record(
                        com.codespace.ide.agent.CopilotDiag.Kind.STREAM_STALLED, "turn", true,
                        "closed: stream ended with finish " + lastFinish.name + " and is not continuable",
                    )
                }
                endStream(closesTurn = true)
            }
            return plan.state
        }
        runCatching {
            com.codespace.ide.agent.CopilotDiag.record(
                com.codespace.ide.agent.CopilotDiag.Kind.CONTINUATION_STARTED, "turn", true,
                "finish " + lastFinish.name,
            )
        }
        lastFinish = com.codespace.ide.engine.FinishReason.UNKNOWN
        continuationInFlight = true
        _continuationUi.value = ContinuationState.CONTINUING
        val prefix = if (delivered.isBlank()) "" else delivered + SEAM
        sendCore(
            plan.instruction,
            confirmOverBudget = false,
            reuseStaged = true,
            replaceTurn = true,
            continuationPrefix = prefix,
        )
        return ContinuationState.CONTINUING
    }

    /** Area 6: finish verdict -> what the composer may offer. Pure and total. */
    internal fun continuationStateFor(finish: com.codespace.ide.engine.FinishReason): ContinuationState =
        when {
            finish.complete -> ContinuationState.COMPLETE
            finish.continuable -> ContinuationState.NEEDS_CONTINUATION
            else -> ContinuationState.UNKNOWN_OR_INTERRUPTED
        }

    /** What the composer should say about continuation right now. */
    internal val continuationState: ContinuationState
        get() = when {
            ui.value.streaming && lastContinuation?.state == ContinuationState.CONTINUING -> ContinuationState.CONTINUING
            lastFinish.complete -> ContinuationState.COMPLETE
            lastFinish.continuable -> ContinuationState.NEEDS_CONTINUATION
            lastFinish == com.codespace.ide.engine.FinishReason.UNKNOWN -> ContinuationState.UNKNOWN_OR_INTERRUPTED
            else -> ContinuationState.UNKNOWN_OR_INTERRUPTED
        }

    /**
     * [replaceTurn] is Retry. A retry re-asks the SAME turn: the user message and its attachment
     * row are already in the transcript and must not be added again (device finding #14 - three
     * "Read wire-test/app.conf" bubbles after one rate-limited send). The failed status row is
     * still dropped by dropStaleStatus, so the retry replaces the outcome, not the question.
     */
    private fun sendCore(
        userText: String,
        confirmOverBudget: Boolean,
        reuseStaged: Boolean,
        replaceTurn: Boolean = false,
        /**
         * Area 6: text the answer already has. Present only for a continuation, and it seeds the
         * stream buffer so the continuation APPENDS to the cut-off answer instead of replacing it.
         * A null value is an ordinary send.
         */
        continuationPrefix: String? = null,
    ) {
        if (ui.value.streaming || userText.isBlank()) return
        // 2026-12-24: Codex's session_start and user_prompt_submit, fired here so a hook file
        // written for either agent runs on both. session_start fires once per conversation.
        appContext?.let { c ->
            runCatching {
                val fresh = ui.value.rows.none { it is com.codespace.ide.chat.ui.ChatRowModel.User }
                if (fresh) {
                    com.codespace.ide.agent.Hooks.fire(
                        c,
                        com.codespace.ide.agent.Hooks.SESSION_START,
                        org.json.JSONObject().put("prompt", userText.take(500)),
                    )
                }
                com.codespace.ide.agent.Hooks.fire(
                    c,
                    com.codespace.ide.agent.Hooks.USER_PROMPT_SUBMIT,
                    org.json.JSONObject().put("prompt", userText.take(2_000)),
                )
            }
        }
        // 2026-12-17: a fresh turn has NO verdict yet. Leaving the previous turn's finish here is
        // how a failure could be stored as "finished" or a finished turn as "failed". UNKNOWN is
        // also exactly what a process death leaves behind, which is the one case allowed to resume.
        lastFinish = com.codespace.ide.engine.FinishReason.UNKNOWN
        // 2026-12-22 (owner): PreInvocation, at the start of a turn, before anything is sent. Its
        // output goes to the owner's hooks and nowhere else: a hook that observes a turn must not
        // be able to change what the copilot says.
        // 2026-12-22: the turn declares which chat it acts for, so a tool that writes state with no
        // chat of its own (the todo board) writes it here and nowhere else.
        com.codespace.ide.agent.AgentScope.enter(conversationId)
        appContext?.let { ctx ->
            com.codespace.ide.agent.Hooks.turn(
                ctx,
                com.codespace.ide.agent.Hooks.PRE_INVOCATION,
                org.json.JSONObject().put("text", userText.take(500)).put("mode", mode.name),
            )
        }
        // One source of truth: a turn is a continuation exactly when it carries the earlier text.
        continuationTurn = !continuationPrefix.isNullOrBlank()
        // A new turn supersedes a previous interruption: from here on the transcript is live
        // again and must not keep carrying the "cut off" marker.
        interruptedReplyPending = false
        // PROJECT 1.8 (2026-11-15): SourceLedger's own doc says it is "cleared at the start of each
        // task", and nothing called reset(), so a source read for an earlier, unrelated question
        // kept appearing in later answers' citation lists. A new turn is the task boundary. A
        // CONTINUATION is the same answer, so its sources stay.
        if (continuationPrefix == null) {
            com.codespace.ide.agent.research.SourceLedger.reset()
        }
        val sel = selection.value
        // U1 (657 finding d): a blank model id is a pair that cannot send - say so
        // instead of putting a request on the wire that is certain to be rejected.
        if (sel.modelId.isBlank()) {
            appendRow(ChatRowModel.Failed(
                "No model selected",
                "Pick a model for " + sel.providerId + ". For a custom endpoint, open Settings -> " +
                    "AI providers, edit the endpoint and add the model ids it serves (or fetch them " +
                    "with Test connection); the picker lists them here.", false))
            return
        }
        // WP3: presets like Ollama (local) need no key; everyone else does.
        val needsKey = com.codespace.ide.engine.ProviderPresets.byId(sel.providerId)?.requiresKey ?: true
        val effectiveSlot = sel.keySlot
        val namedKey = if (needsKey) keyFor(effectiveSlot) else null
        // 2026-12-14 (owner): "this No key found stuff is a lie and it showed up even though the key
        // was configured". The send read exactly ONE slot and reported a blank there as an absent
        // key. A key held by the same provider under another slot is used instead, so a selection
        // restored with a stale slot name (the reopen case) still sends.
        val spareSlot = if (needsKey && namedKey.isNullOrBlank()) {
            runCatching {
                val ctx2 = appContext ?: return@runCatching null
                val reader = com.codespace.ide.chat.keys.StoredCredentialsReader(
                    com.codespace.ide.data.SecureTokenStore(ctx2),
                    com.codespace.ide.chat.CustomEndpointStore,
                )
                com.codespace.ide.chat.keys.KeySlotFallback.pick(
                    reader.snapshot().keySlots, sel.providerId, effectiveSlot,
                )
            }.getOrNull()
        } else {
            null
        }
        val key = namedKey?.takeIf { it.isNotBlank() }
            ?: spareSlot?.let { keyFor(it) }?.takeIf { it.isNotBlank() }
        // The slot the key actually came from travels onward, not the stale one the selection named.
        val slotUsed: String = com.codespace.ide.chat.keys.KeySlotFallback.usedSlot(
            namedKey, effectiveSlot, spareSlot,
        ) ?: effectiveSlot
        if (needsKey && key.isNullOrBlank()) {
            // P0-1: this is the LOCAL case and it must never look like a provider rejection.
            // It names the slot that was read, so a misattributed slot is visible immediately.
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "[keys] send: no key in slot " + effectiveSlot + " for provider " + sel.providerId, "warn")
            appendRow(ChatRowModel.Failed(
                com.codespace.ide.engine.ChatError.Auth.missingKeyVerdict(
                    sel.providerId, effectiveSlot),
                "The chat reads the key slot named above and checked every other slot for this " +
                    "provider too, so this is not a slot-name mismatch. Settings > AI keys lists every slot and " +
                    "shows which ones hold a key.", false))
            return
        }
        // WP3 reasoning control: bounded 1024 for native thinking providers,
        // OFF for effort-kind (a default reasoning_effort 400s non-reasoning models).
        // PROJECT EIGHT 8.1: the budget comes from the effort the user actually chose, not from a
        // constant. ReasoningBudget returns 0 for providers that cannot take a reasoning control,
        // and for effort-kind providers it returns 0 until the user opts in (sending
        // reasoning_effort to a non-reasoning model is a 400). Null effort means "not chosen", so
        // this line changes nothing until the picker's menu is wired.
        val reasoningBudget = com.codespace.ide.engine.ReasoningBudget.forProvider(
            sel.providerId,
            com.codespace.ide.chat.panel.ChatSettingsPrefs.reasoningEffort(sel.providerId),
        )
        // MISSION part 1: the model is told WHERE it is before it is asked anything. The
        // block is capped to a quarter of the payload budget so a big tree can never
        // crowd out the conversation, and a cut block says it was cut.
        val payloadChars = com.codespace.ide.engine.ModelCatalog.payloadBudgetChars(resolveCapability(sel))
        var wsBlock = WorkspaceContext.fit(
            workspaceBlock().trim(),
            (payloadChars / 4).coerceIn(0, WorkspaceContext.MAX_CHARS),
        )
        // PHASE 6c: a memory directive is stated as a directive, not left as prose for the model
        // to interpret. Null for an ordinary message, so nothing is added to the common path.
        MemoryIntent.directive(MemoryIntent.classify(userText))?.let { directive ->
            wsBlock = wsBlock + "\n\n" + directive
        }
        // AUDIT DEFECT D: resolve the endpoint the way it is configured NOW. The selection holds
        // a cache of the URL, and a stale cache must never decide where the request goes.
        val liveBaseUrl = baseUrlForProvider(sel.providerId, sel.baseUrl)
        // Tri-state capability (advisor ruling 2026-11-04): unknown keeps today's behaviour,
        // an explicit "no" withholds the wire and says so once, a tool-less mode never sends it.
        // P0.2 (2026-11-19): the STORED mode is the single source of truth for a turn. The chip
        // and the field can drift (a failed save, a panel recreated on another session), and the
        // device report was exactly that: the UI said "ask" while the user had chosen Agent. Read
        // the persisted value at the boundary, and mirror it back so the chip cannot disagree.
        mode = authoritativeMode()
        val toolPlan = ToolOffering.plan(mode, resolveCapability(sel)?.supportsTools)
        if (toolPlan.note != null && !toolPlanNoted) {
            toolPlanNoted = true
            appendRow(ChatRowModel.InfoNote(toolPlan.note, ChatRowModel.NoticeKind.WORK_STEP))
        }
        // L2/L4 (owner approval 2026-11-11): a fresh task starts with a lean offer. The loadout is
        // per TASK, so tools discovered for the previous message are not silently still there.
        // 2026-12-14 (owner): the loaded set lives for the SESSION (one conversation) and is
        // trimmed only when this message has moved to an unrelated task.
        ToolLoadout.beginSession(conversationId)
        ToolLoadout.beginTask(mode, userText)
        val offer = ToolOffer.plan(mode, userText)
        // 2026-11-11: the offer note does NOT become a chat row. One note per message is noise the
        // user learns to ignore; the toolset line lives in the instruction (below), and every load
        // is already visible as a tool_search activity row.
        offeredAtSend = offer.names
        wsBlockForRefresh = wsBlock
        // FACTS: retrieved once per turn, from the message that actually asked for it.
        memoryAtSend = memoryBlockFor(userText)
        requestAtSend = userText
        loadoutVersionAtSend = ToolLoadout.version()
        // PROJECT EIGHT 8.20: hoisted so the instruction can know whether the schemas are already
        // on the wire. Built once per send; advertising and documenting must agree.
        val nativeDeclarations = if (toolPlan.sendTools) {
            // 2026-12-14 (owner): "he saw the tools was able to list them/find them but wasn't able
            // to call them". The prompt names the loaded set (ChatInstructions: visible = offered +
            // loaded) while this filter kept declarations to offer.names, so a loaded tool was
            // described with no schema behind it and the call came back as an unknown tool. Anything
            // the instruction names is declared here. Bounded by ToolLoadout.MAX_EXTRA.
            val declared = offer.names.toSet() + ToolLoadout.extra()
            ToolRegistry.exposed(mode)
                .filter { it.name in declared }
                .map {
                    com.codespace.ide.engine.ToolDeclaration(
                        name = it.name,
                        description = it.description,
                        parametersJson = it.schema,
                    )
                }

        } else {
            emptyList()
        }
        // 2026-12-07 (stage E): the cache breakpoint goes on the head that cannot change between
        // turns - the mode instruction - and this turn's tool offer, workspace, checkpoint, facts
        // and clock ride the uncached tail. Same text, same order; only the boundary moved.
        val instruction = buildInstruction(
            mode, toolPlan.sendTools, wsBlock, offer.names, memoryAtSend,
            nativeToolWire = nativeDeclarations.isNotEmpty(),
            blocks = taskBlock() +
                // 2026-12-24: the goal, as state that survives a long conversation.
                com.codespace.ide.agent.GoalContext.block(appContext, conversationId) +
                com.codespace.ide.agent.FollowUpStore.block(appContext, conversationId) +
                // 2026-12-24: Codex's realtime rules, live only while a voice session is open, so a
                // typed turn is byte-identical to before.
                com.codespace.ide.agent.realtime.RealtimePrompts.block(appContext),
            // 2026-12-24: the selected model's family rules, taken from Codex's own files.
            modelFamily = com.codespace.ide.agent.ModelFamilyPrompts.forModel(appContext, sel.modelId),
        )
        val instructionParts = com.codespace.ide.chat.panel.PromptPrefix.split(mode, instruction)
        // 2026-12-24: Codex's name for how much context rides a turn, measured at the one place the
        // instruction is actually built. A number here is the difference between "the prompt grew"
        // and "the prompt grew by 4,000 characters".
        com.codespace.ide.diagnostics.Otel.histogram(
            "codex.additional_context.value_bytes",
            (instruction.length + instructionParts.second.length).toDouble(),
            mapOf("mode" to mode.name.lowercase()),
        )
        val cfg = EngineConfig(
            modelId = sel.modelId,
            // U4-d: the mode rides the provider's own system slot (see ChatModePrompts).
            systemInstruction = instructionParts.first,
            providerId = sel.providerId,
            baseUrl = liveBaseUrl,
            apiKey = key ?: "",   // no-key presets (Ollama): blank key, header omitted
            // Capability row, not a guess: newer OpenAI reasoning models refuse max_tokens.
            maxTokensField = com.codespace.ide.engine.MaxTokensField.forModel(
                sel.providerId, liveBaseUrl, sel.modelId),
            keySlotName = slotUsed,   // P0-1: the NAME travels with the config, never the value
            reasoningBudget = reasoningBudget,
            // WP5: the send budget scales with the model's context window (estimate);
            // WP7: the user override replaces the bundled row (estimate either way).
            maxPayloadChars = com.codespace.ide.engine.ModelCatalog.payloadBudgetChars(resolveCapability(sel)),
            // OWNER FIX (2026-12-03): the context panel reads by CONVERSATION id, so the meter must
            // file by it too. It used to file by projectId and the panel never found a measurement.
            meterKey = conversationId,
            // F1 (2026-12-20): the history window the user chose. The engine always honoured this
            // field and nothing ever set it, so every send used the default.
            historyMode = ChatSettingsPrefs.historyMode(),
            // P0.1: Cloudflare /ai/v1 takes a STRING content; everything else keeps parts.
            supportsContentParts = !com.codespace.ide.engine.EndpointUrls.isCloudflare(liveBaseUrl),
            // PROJECT EIGHT 8.5 (catalog 58): advertise THIS TURN'S offered tools as native schemas.
            //
            // Only the tools actually offered, never the whole registry: advertising all ~120 would
            // cost more than the text list it replaces and blow the payload budget. Only when the
            // plan says tools may be sent, so a tool-less mode still sends nothing.
            // PROJECT EIGHT 8.10: the clock rides here, outside the cached prefix.
            volatileSystemTail = com.codespace.ide.chat.panel.PromptPrefix.tail(
                instructionParts.second, com.codespace.ide.engine.ClockNote.now(),
            ),
            toolDeclarations = nativeDeclarations,
            // OWNER FIX (2026-11-29): this was never set, so it stayed at its default of 0 while
            // the schemas WERE on the wire. The engine then treated the turn as tool-less: a
            // native call was counted as improvised and a "tool_calls" finish was normalised to a
            // plain "stop", so every tool request ended as an ordinary answer. That is the "it
            // stops without even trying" report.
            toolsOffered = nativeDeclarations.size,
        ).copy(confirmOverBudget = confirmOverBudget)
        streamBuf.setLength(0)
        // STAGE 2: a new turn starts with an empty filter, or a fragment from the last turn
        // could swallow the first words of this one.
        streamFilter = com.codespace.ide.agent.ProtocolStreamFilter()
        streamBufVisible = ""
        // STAGE 4: a new attempt starts with a clean publication clock, or its first frame could be
        // suppressed by the previous attempt's timing.
        lastPublishMs = 0L
        lastPublishLen = 0
        if (continuationPrefix != null) {
            // STAGE 0 (Checkpoint 0.5): the prefix is SHOWN as well as buffered. Keeping only the
            // buffer left the reader looking at a retry that had lost its opening, and made the
            // duplicate-row check below unable to recognise the row it should replace.
            streamBuf.append(continuationPrefix)
            streamBufVisible = continuationPrefix
        } else {
            // A fresh question must never inherit a prefix captured for an earlier failure.
            retryPrefixText = ""
        }
        turnContext.clear()
        wsBlock.takeIf { it.isNotBlank() }?.let { turnContext.add(it) }
        failoverAttempts = 0
        // F3: the reduction budget is per turn, so a new turn may step down again.
        contextReductions = 0
        toolRound = 0
        pollRoundsInTurn = 0
        com.codespace.ide.agent.PollWindow.beginTurn()
        turnStamp = System.currentTimeMillis()
        // 2026-12-17 (owner): "it doesn't always stay with the turn that triggered it... it moves to
        // another turn maybe like a continuation". That is exactly it. continueTurn() comes through
        // here, and this line handed the continuation a NEW tree id, so the steps it produced were
        // filed under a new "Turn N" and the section appeared to jump to another turn mid-answer.
        // A continuation is the same turn finishing the answer it already started, so it keeps the
        // tree it opened. Only a genuinely new turn (or a cleared conversation) gets a new id.
        if (!continuationTurn) turnTreeId = "t" + turnStamp
        // 2026-12-17 (owner): the panel must not have to guess which turn is live. See
        // ChatRenderState.activeTurnId for the failure that guessing caused.
        ui.value = ui.value.copy(activeTurnId = turnTreeId)
        keySlotsSeen.clear()
        keySlotsSeen.add(slotUsed)
        // P0-1 debug line: which slot answered, MEMORY-ONLY, name only. This is the line that
        // tells a misattributed slot apart from a provider rejection in one glance.
        com.codespace.ide.diagnostics.AppOutputLog.log(
            "[keys] send: provider=" + sel.providerId + " slot=" + slotUsed +
                " keyPresent=" + !key.isNullOrBlank() + " model=" + sel.modelId, "info")
        // WP8: staged attachments ride THIS send (and its failover retries).
        // Retry / Send anyway REUSE the staged copies; history keeps text
        // only, so nothing attachment-shaped persists anywhere.
        val staged = if (reuseStaged) lastStaged else pendingAttachments.value
        lastStaged = staged
        // view_image cannot return bytes from a tool (a String return), so it queues them;
        // they become attachments on THIS send, which the adapter already sends as image parts.
        val toolImages = runCatching { com.codespace.ide.agent.ToolImageQueue.drain() }.getOrDefault(emptyList())
        val attachments = staged.map {
            com.codespace.ide.engine.ChatAttachment(
                id = java.util.UUID.randomUUID().toString(),
                name = it.name, mimeType = it.mimeType,
                base64Data = it.base64, textData = it.text)
        } + toolImages.map {
            com.codespace.ide.engine.ChatAttachment(
                id = java.util.UUID.randomUUID().toString(),
                name = it.name, mimeType = it.mimeType, base64Data = it.base64)
        }
        for (a in attachments) a.textData?.let { if (it.isNotBlank()) turnContext.add(it) }
        val chips = staged.map { com.codespace.ide.chat.ui.AttachmentChipModel(it.name, formatSizeBytes(it.sizeBytes)) }
        // DUPLICATE REPLIES: a send that arrives while a request is streaming must replace it, not
        // stack a second stream writing the same transcript. An identical tap within the double-tap
        // window is ignored outright; the answer already on its way is the answer.
        val elapsedRunning = System.currentTimeMillis() - ui.value.streamStartedMs
        when (ReplyOwnership.startAction(sendJob?.isActive == true, userText == ui.value.lastUserText, elapsedRunning)) {
            ReplyOwnership.Start.IGNORE_DUPLICATE_TAP -> return
            ReplyOwnership.Start.REPLACE_RUNNING -> {
                streamBuf.setLength(0)
                sendJob?.cancel()
            }
            ReplyOwnership.Start.FRESH -> Unit
        }
        // STAGE 2 (Checkpoint 0.5): ONE generation per send. This used to call bump() twice and
        // discard the first result, so every send burned a generation and the value the first call
        // published was never the one the attempt actually used.
        val gen = requestGate.bump()
        // STAGE 4.8: a submission event that arrives twice (a re-delivered click, a recreated view)
        // carries the identity it already used, so the second one starts no second execution.
        // The identity of a submission is (generation, the moment it was made, the text). The moment
        // matters: without it, asking the same question again after a restart - or a minute later -
        // would reuse a completed identity and be refused, which would be silencing a real question.
        val submittedAt = System.currentTimeMillis()
        val execId = "exec-" + gen + "-" + submittedAt + "-" + userText.hashCode().toString(16)
        // STAGE 3: this attempt owns its buffer, filter, job and publication clock from here on.
        val attempt = attempts.begin(gen, execId)
        // The clock starts now, not at the first delta: a provider that never sends one is exactly
        // the case this guards.
        attempt.watchdog.arm(System.currentTimeMillis())
        markRequestIssued()
        // STAGE 5 (Checkpoint 0.5): a provider can hold the socket open with SSE keepalives and
        // never answer. The transport cannot see that - its timeout is byte-idle and a ':' comment
        // resets it - so the attempt carries its own stall clock, armed here and re-armed only by
        // new visible text.
        // STAGE 5 (Checkpoint 0.5): the stall clock is checked by a timer OWNED by this attempt and
        // killed in the finally below, which is what makes it safe: an earlier attempt at this left
        // a perpetual ticker running, so the session was never idle again and nothing settled after
        // a turn. The rule it enforces comes from the research: an SSE keepalive is a ':' comment
        // that resets the socket's byte-idle timeout, so the transport can never see this stall, and
        // the only other client that documents the case (Cline, issue 10631) has no protection at
        // all - manual cancel is the only escape. So the timer watches CONTENT, never traffic.
        // STAGE 5: the stall POLICY is written and tested (StreamProgressWatchdog). The periodic
        // check is deliberately NOT started here. A coroutine delay loop that reschedules itself
        // never lets the session go quiescent, which the test harness (and any caller waiting for a
        // turn to settle) depends on; that is a real defect, not a test quirk, and it showed up as
        // an answer that never arrived. Doing this properly needs either a real-time scheduler or
        // transport-level accounting that separates a data line from a ':' heartbeat. Neither is a
        // guess I am willing to ship, so the clock is armed and fed but not polled.
        restoreDeliveryOnce()
        if (!delivery.beginSubmission(deliverySession, execId)) return
        activeExecId = execId
        // Every send marks the ledger: a source recorded during this turn is shown under THIS
        // answer. Reading the size (not clearing) keeps a source from an earlier turn intact for
        // the answer that already cites it.
        ledgerMark = com.codespace.ide.agent.research.SourceLedger.all().size
        val newRows = ArrayList<ChatRowModel>(2)
        // BATCH 5: status cards from the PREVIOUS attempt ("provider is rate limiting",
        // "offline") describe a moment that has passed; a new attempt must not inherit
        // them. Conversation content and notes are untouched.
        ChatStatusMapping.dropStaleStatus(ui.value.rows).let { kept ->
            if (kept.size != ui.value.rows.size) ui.value = ui.value.copy(rows = kept)
        }
        // A continuation is not a new question, so it adds no user bubble.
        if (!replaceTurn && continuationPrefix == null) {
            // A new ask starts with a clean loop ledger: a repeat from the previous turn is not a
            // loop, and the previous turn's ceiling must not refuse this one's first step.
            emptyReplyRetries = 0
            incompleteDeclarations = 0
            silentStopsWithoutProgress = 0
            autoRetryAttempt = 0
            autoContinuations = 0
            com.codespace.ide.agent.research.ResearchOutcome.clear()
            autoRetryDelayMs = com.codespace.ide.engine.ErrorShape.CONNECTION_INITIAL_MS
            wrapUpSpent = false
            lastToolFailed = false
            TurnCallLedger.reset()
            // STAGE 7: a new ask is a new reply. Continuation and retry fall outside this branch,
            // so they keep the id of the answer they are extending.
            replyId = java.util.UUID.randomUUID().toString()
            // 2026-12-31 (owner: asking again in the same chat makes "the old thinking tree that
            // belonged to the old reply" start streaming). settleOpenReplies is the one function that
            // closes a row still marked live, and it was only reached from a stop. A row abandoned by
            // any other path kept its cursor and animated through the NEXT turn. Closing every open
            // reply when a new ask starts means only the row this turn owns can ever blink.
            run {
                val settled = settleOpenReplies(newRows)
                newRows.clear()
                newRows.addAll(settled)
            }
            // STAGE 3: the attempt carries the reply it is writing, so a stale attempt can be told
            // apart from the one that now owns that reply.
            attempt.replyId = replyId
            newRows.add(
                ChatRowModel.User(userText, turnTreeId, atMs = System.currentTimeMillis()),
            )
            // F1: the plan opens the turn's thinking tree, so the owner sees the same plan the
            // copilot is working from instead of a progress line that only appears when the board
            // happens to change.
            com.codespace.ide.agent.PlanContext.stepLine(appContext, conversationId)?.let { line ->
                newRows.add(ChatRowModel.InfoNote(line, ChatRowModel.NoticeKind.WORK_STEP))
            }
            // E8 (2026-12-20): what this task has cost so far, for the OWNER only. It is a tree line,
            // never a prompt block: a model told how expensive it has been writes shorter answers.
            appContext?.let { ctx ->
                com.codespace.ide.agent.TaskCounters
                    .summaryLine(com.codespace.ide.agent.TaskCounters.load(ctx, conversationId))
                    .takeIf { it.isNotBlank() }
                    ?.let { newRows.add(ChatRowModel.InfoNote(it, ChatRowModel.NoticeKind.WORK_STEP)) }
            }
            if (chips.isNotEmpty()) newRows.add(ChatRowModel.Attachments(chips))
            // STAGE 7: durable statements in what the user just said are captured in the
            // background. Bounded work, own thread, and a failure here can never touch the turn:
            // the chat path does not await it and does not see its exceptions.
            rememberInBackground(userText)
        }
        if (!reuseStaged) pendingAttachments.value = emptyList()
        // G34: the turn opens by publishing TurnStarted (and, if one was somehow still open,
        // closing it as REPLACED first). Nothing sets a flag by hand any more.
        // G35: the turn mints its own id, and the request generation travels beside it as the
        // caller's id - Codex's turn_id and client_turn_id, for the same reason: the turn needs an
        // identity that is not the session's internal counter.
        goalTurnStartedAt = System.currentTimeMillis()
        publishTurn(turnLifecycle.start(clientTurnId = "gen-" + gen))
        ui.value = ui.value.copy(
            rows = ui.value.rows + newRows,
            streaming = true,
            streamStartedMs = System.currentTimeMillis(),
            firstDeltaMs = 0L,
            lastUserText = userText,
        )
        // P3-A: one accounting turn per send; a retry/fallback reports into the SAME turn.
        tokens.beginTurn()
        appContext?.let { com.codespace.ide.agent.TaskCounters.noteTurn(it, conversationId) }
        attemptSend(cfg, effectiveSlot, userText, attachments, confirmOverBudget, gen)
    }

    /** One engine attempt; the failover path re-invokes this with the next key. */
    /**
     * 2026-12-23: an internal notice is delivered through the system channel every provider already
     * carries (OpenAI's system message, Anthropic's second system block, Gemini's systemInstruction),
     * appended to whatever volatile tail this request already has so nothing is replaced.
     */
    private fun internalCfg(cfg: EngineConfig, notice: String): EngineConfig = cfg.copy(
        volatileSystemTail = if (cfg.volatileSystemTail.isBlank()) notice
        else cfg.volatileSystemTail + "\n\n" + notice,
    )

    private fun attemptSend(
        cfg: EngineConfig,
        slotName: String,
        userText: String,
        attachments: List<com.codespace.ide.engine.ChatAttachment>,
        confirmOverBudget: Boolean,
        gen: Int = 0,
        /**
         * 2026-12-23 (owner): "a nudge still arrives as a user message, which is why he can read it
         * as a new instruction and stop." A nudge, a wrap-up order and a blocked-step reminder are
         * the app speaking, not the owner, so they travel as internal guidance for this request
         * instead of as another message from him.
         */
        internal: Boolean = false,
    ) {
        // D6 (2026-12-20): Codex's `stop_new_work`. The ceiling declines the NEXT request and
        // never touches one already running, so nothing is cut off mid-sentence. The owner is told
        // in one plain line what happened and that the work so far is saved.
        if (com.codespace.ide.agent.RolloutBudget.isExhausted(conversationId)) {
            appendRow(ChatRowModel.InfoNote(
                com.codespace.ide.agent.RolloutBudget.exhaustedText(
                    com.codespace.ide.agent.RolloutBudget.currentConfig().limitUnits,
                ),
                ChatRowModel.NoticeKind.WORK_STEP,
            ))
            ui.value = ui.value.copy(streaming = false, stopping = false)
            return
        }
        // STAGE 3 (Checkpoint 0.5): the job is created LAZY, so it cannot run before the session
        // has a handle to it. It used to be `sendJob = scope.launch { ... }`, and the body could
        // start on Dispatchers.Default while the assignment was still in flight - a cancel arriving
        // in that window had nothing to cancel.
        val attemptJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                // 2026-12-19 (owner): MCP sampling runs on the owner's own provider, the way VS
                // Code's sampling service does. Registered per send because cfg carries the
                // provider, base URL, key slot and model that are current RIGHT NOW, and a
                // sampling request must use those rather than whatever was selected at startup.
                // 2026-12-24: fork and replay act on the conversation that is open right now.
                com.codespace.ide.agent.ThreadForkBridge.replay = { upto -> requestReplay(upto) }
                // 2026-12-24: an MCP server that declares a `context` property gets the recent
                // conversation. Built from the visible rows, so it is what the owner can see.
                com.codespace.ide.agent.McpContextBridge.excerpt = {
                    val recent = ui.value.rows.takeLast(8).mapNotNull { row ->
                        when (row) {
                            is ChatRowModel.User -> "user: " + row.text
                            is ChatRowModel.AssistantStream ->
                                if (row.text.isBlank()) null else "assistant: " + row.text
                            else -> null
                        }
                    }.joinToString("\n")
                    recent.takeLast(4_000).ifBlank { null }
                }
                com.codespace.ide.agent.ThreadForkBridge.activeProjectId = projectId
                com.codespace.ide.agent.McpSampling.isChatTurn = { ui.value.streaming }
                com.codespace.ide.agent.McpSampling.currentModel = { selection.value.modelId }
                com.codespace.ide.agent.McpSampling.complete = { system, user, modelId ->
                    val sampleCfg = cfg.copy(
                        modelId = modelId,
                        systemInstruction = system,
                        volatileSystemTail = "",
                        toolDeclarations = emptyList(),
                        toolsOffered = 0,
                    )
                    // G10 (2026-12-20): one answer, or a refusal. This used to join the deltas
                    // and return whatever it had, so a FAILED or TRUNCATED sample reached the
                    // server as a complete answer - the one thing a sample must never do, because
                    // the server has no way to tell. A failed, truncated or empty sample now
                    // returns null, which the transport turns into an honest refusal.
                    val result = com.codespace.ide.engine.OneShotCompletion.collect(
                        engine.send(user, emptyList(), sampleCfg),
                    )
                    if (result.ok) result.text else null
                }
                // 2026-12-24: the compaction sampler. The engine hands it the turns that are about
                // to leave the window and pins its answer at the head of the request, so a long chat
                // keeps a handoff summary instead of only a list of who said what. Registered here
                // because this is where the live provider, key and model are known.
                appContext?.let { c ->
                    // 2026-12-25 (owner: exactly Codex's shape). Codex asks for the handoff with
                    // its own compact prompt and labels the answer with its own SUMMARY_PREFIX, so
                    // the next model knows another model wrote it and that the tool state is real.
                    // Both strings ship verbatim in assets/codex-prompts.
                    engine.summaryPrefix = com.codespace.ide.agent.CodexPrompts.compactSummaryPrefix(c)
                    engine.handoffSampler = { transcript ->
                        com.codespace.ide.agent.McpSampling.complete?.invoke(
                            com.codespace.ide.agent.CodexPrompts.compactPrompt(c), transcript,
                            selection.value.modelId,
                        )
                    }
                }
                // 2026-12-21 (owner): picture generation runs on the owner's own provider,
                // the same way sampling does. Registered per send so an endpoint edit or a
                // provider switch is picked up, and the picture model he set wins over the
                // chat model.
                // 2026-12-22: the two roles travel separately. The chat model stays the chat
                // model; the picture model the owner pinned is passed as its own role, so the
                // routing rule can tell "he set a picture model" apart from "the chat model
                // happens to be able to draw".
                com.codespace.ide.agent.ImageGenBridge.configure(
                    providerId = selection.value.providerId,
                    baseUrl = cfg.baseUrl,
                    apiKey = cfg.apiKey,
                    model = cfg.modelId,
                    pictureModel = selection.value.imageModelId,
                )
                // 2026-12-22 (owner): the online voice reads the same live provider the turn uses,
                // plus the audio model he set in the picker. Registered per send for the same reason
                // the picture bridge is: a provider switch must never be served from a stale copy.
                com.codespace.ide.agent.voice.SpeechBridge.configure(
                    baseUrl = cfg.baseUrl,
                    apiKey = cfg.apiKey,
                    model = selection.value.audioModelId,
                )
                // G95: this is a REQUEST, and it is the one the old clock never saw.
                markRequestIssued()
                // G97: the request a retry must re-issue, in Codex's shape.
                lastIssued = IssuedRequest(cfg, slotName, userText, attachments, confirmOverBudget, gen)
                engine.send(userText, attachments, if (internal) cfg.copy(noticeTurn = true) else cfg)
                    .collect { ev -> onEvent(ev, cfg, slotName, userText, attachments, confirmOverBudget, gen) }
                // A turn that ran to completion has no position to resume, so the checkpoint is
                // cleared. That leaves exactly one kind of checkpoint on disk: one written by a
                // turn that died. Cancellation does not reach this line, which is the point.
                appContext?.let { ctx ->
                    com.codespace.ide.store.ProjectStore.of(ctx).remove(checkpointKey())
                    // 2026-12-22 (owner): the turn is over, so PostInvocation and Stop fire here -
                    // the one place a completed turn always reaches.
                    com.codespace.ide.agent.Hooks.turn(ctx, com.codespace.ide.agent.Hooks.POST_INVOCATION)
                    com.codespace.ide.agent.Hooks.turn(ctx, com.codespace.ide.agent.Hooks.STOP)
                    com.codespace.ide.agent.AgentScope.leave()
                }
                // PROJECT SEVEN 7.4 (with PROJECT SIX 6.1): if the request had to leave turns behind, or
                // could not fit, say so once. Silent history loss is the thing this line exists to stop.
                // 2026-12-25 (owner: "I want that context window grey message to show up in the logs
                // not the chat panel because it looks so ugly"). The fact is not lost and not
                // softened: it goes to the diagnostics log and the Output tab, once per distinct
                // explanation, exactly as before - it just stops being a grey line in the
                // conversation. Nothing is trimmed silently, and the reader can still see WHY.
                engine.lastContextDecision?.notice?.let { note ->
                    if (note != lastContextNotice) {
                        lastContextNotice = note
                        runCatching {
                            com.codespace.ide.agent.CopilotDiag.record(
                                com.codespace.ide.agent.CopilotDiag.Kind.RETRIEVAL,
                                "context-trimmed",
                                true,
                                note,
                            )
                        }
                        com.codespace.ide.diagnostics.AppOutputLog.log(note, "context")
                    }
                }
            } catch (_: CancellationException) {
                // Cooperative cancel: partial text is already in the rows.
                // P4.3: a continuation stopped by the user ends as CANCELLED, never as completed.
                // P4.3: a continuation stopped by the user ends as CANCELLED, never as completed.
                if (continuationInFlight) {
                    continuationInFlight = false
                    com.codespace.ide.agent.ContinuationDiag.cancelled()
                }
                // STAGE 5: routed through the one finalizer rather than clearing inline, so a
                // cancelled attempt is finalized once and only while it still owns the indicator.
                // G33: this request may be one round of a longer turn, so it does not close it.
                endStream(gen, closesTurn = false)
            } catch (t: Throwable) {
                // PROJECT EIGHT 8.61 (catalog 93/94/95 wiring): ProviderErrors could name a failure
                // precisely and nothing rendered that name, so the user met a raw exception string.
                // The class decides the headline and whether a retry is honest; the raw text still
                // travels as the detail, because a message scrubbed of what the provider said is a
                // message nobody can diagnose.
                val cls = com.codespace.ide.engine.ProviderErrors.classify(t)
                appendRow(
                    ChatRowModel.Failed(
                        com.codespace.ide.engine.ErrorAdvice.headline(cls),
                        (com.codespace.ide.engine.ErrorAdvice.advice(cls) + " " +
                            com.codespace.ide.engine.Redaction.sanitize(t.message ?: "")).trim(),
                        com.codespace.ide.engine.ErrorAdvice.retryable(cls),
                    ),
                )
                // STAGE 5: the same finalizer the cancel path uses. Clearing the flag inline here
                // made this a second writer with no ownership check.
                // G33: a failed request ends the turn only if nothing continues it, and the caller
                // here cannot know that, so the turn stays open until a real close.
                endStream(gen, closesTurn = false)
            } finally {
                // STAGE 5 (Checkpoint 0.5): a stream that ends WITHOUT a terminal event - a
                // collector that dies, a throw inside the loop, a socket the provider closes -
                // used to leave the streaming indicator on for ever, because only the Completed and
                // Failed handlers and the two catches above ever cleared it. There was no finally.
                //
                // Cleared only if this attempt is still the one the session points at, so a stale
                // attempt can never switch off a newer attempt's indicator.
                val self = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
                // G32 (2026-12-21): this request ending is not the turn ending. A tool round and
                // its continuation run in turnJob, so the sign stays on while they do.
                if (TurnLiveness.mayClearIndicator(
                        turnOpen = turnOpen,
                        turnActive = turnJob?.isActive == true,
                        owned = sendJob == null || sendJob === self,
                    )
                ) {
                    if (ui.value.streaming) ui.value = ui.value.copy(streaming = false, stopping = false)
                }
                // STAGE 5: the stall timer dies with the attempt. Without this the timer outlives
                // the turn, the session is never idle again, and a later stall check would fire
                // against a reply that already finished.
                attempts.of(gen)?.let {
                    it.ticker?.cancel()
                    it.ticker = null
                    it.finished = true
                    it.watchdog.disarm()
                }
            }
        }
        // STAGE 3: registered first, started second. Nothing can cancel a handle that does not exist
        // yet, and nothing can run before the handle exists.
        sendJob = attemptJob
        attemptJob.start()
    }

    /**
     * BATCH 6: Stop must also kill an ARMED retry, not just an in-flight read. Bumping the
     * generation is what makes the pending timer inert even if it wakes up afterwards.
     */
    /**
     * PHASE 8b: "Stop and Send" is cancel-then-send, both of which already exist.
     *
     * The composer offered the entry but every menu tap ran stop, so it cancelled the answer and
     * dropped the typed text. The send waits for streaming to actually clear (a cancelled collect
     * clears it, but not always on the same frame) and gives up honestly rather than leaving the
     * message unsent with no word: after 3 seconds it says so.
     */
    fun stopAndSend(userText: String) {
        if (userText.isBlank()) {
            cancel()
            return
        }
        cancel()
        scope.launch {
            var waited = 0
            while (ui.value.streaming && waited < 60) {
                kotlinx.coroutines.delay(50)
                waited++
            }
            if (ui.value.streaming) {
                appendRow(ChatRowModel.Failed(
                    "Stop and Send did not run",
                    "The reply was stopped but the request did not finish clearing, so \"" +
                        userText.take(40) + "\" was not sent. Your text is still in the field.",
                    false,
                ))
                return@launch
            }
            send(userText)
        }
    }

    /**
     * PHASE 2 (2026-11-17): a message typed WHILE an answer streams.
     *
     * Why it exists: `sendCore` returns early while streaming, so a mid-answer follow-up was either
     * discarded or forced into Stop and Send, which kills the answer being written. This keeps it
     * instead and runs it when the turn ends. One generation at a time is preserved by construction:
     * the drain only ever runs from the turn's own end-of-answer path, never from here.
     */
    internal val queuedMessages = MutableStateFlow<List<String>>(emptyList())

    /**
     * 2026-12-27: the published count follows the queue itself, so the waiting line cannot disagree
     * with the chips the reader sees. Called after every change to the queue, one line each.
     */
    private fun publishQueueCount() {
        val n = queuedMessages.value.size
        if (ui.value.queuedCount != n) ui.value = ui.value.copy(queuedCount = n)
    }

    /** True when the text was accepted for the queue; false means "not streaming, send it normally". */
    fun queueMessage(text: String): Boolean {
        if (!ui.value.streaming) return false
        val before = queuedMessages.value
        val after = ChatQueue.enqueue(before, text)
        if (after === before) {
            val why = if (before.size >= ChatQueue.MAX)
                "Queue is full (" + ChatQueue.MAX + ") - let this answer finish first."
            else "That message is already queued."
            appendRow(ChatRowModel.InfoNote(why))
            return false
        }
        queuedMessages.value = after
        publishQueueCount()
        // OWNER REPORT (2026-11-23): the queued notice was a full-width grey card in the transcript
        // ("1 message queued - it runs when this answer finishes"), which is ugly and scrolls away
        // from the composer it belongs to. The queue is now shown as a chip above the composer, so
        // nothing is appended here. Refusals (full / duplicate) still speak, because those are errors
        // the owner needs to read.
        return true
    }

    /** Drop one waiting message (the owner changed their mind); no effect on the running turn. */
    fun dropQueued(index: Int) {
        queuedMessages.value = ChatQueue.drop(queuedMessages.value, index)
        publishQueueCount()
    }

    /**
     * PHASE 3 (2026-11-17): steer the RUNNING turn without restarting it.
     *
     * The instruction is delivered at the next tool-result continuation of the SAME turn. That is
     * the only point where the model reads something new mid-run, and it means the request that
     * already executed tools is never sent again - no repeated side effects, no duplicate write.
     * A plain single-shot answer with no tool round has no such boundary, and nothing is claimed
     * to have landed there: see [steerDelivered].
     */
    private var pendingSteer: String? = null

    /** Set true when a steering instruction was actually folded into a request this turn. */
    internal val steerDelivered = MutableStateFlow(false)

    fun steerMessage(text: String): Boolean {
        if (!ui.value.streaming) return false
        val clean = Steering.accept(text) ?: return false
        pendingSteer = clean
        steerDelivered.value = false
        // Same ruling as the queue: a grey card saying "Steering noted" is not UI, it is a log line
        // in the conversation. The instruction is exposed as state so the composer can show a chip
        // that says what will be applied and lets the owner withdraw it before the boundary.
        pendingSteerText.value = clean
        return true
    }

    /** The steering instruction waiting for the next boundary, for the composer chip. */
    internal val pendingSteerText = MutableStateFlow<String?>(null)

    /** Withdraw a steering instruction that has not been delivered yet. */
    fun clearSteer() {
        pendingSteer = null
        pendingSteerText.value = null
    }

    /** Consume the pending instruction, if any. Called only at a real continuation boundary. */
    private fun takeSteer(): String? = pendingSteer.also {
        pendingSteer = null
        pendingSteerText.value = null
    }

    /**
     * OWNER REQUEST (2026-11-23): "I need my queued messages to have a little pen glyph at the side so
     * I can edit a queued message I sent before the copilot gets to it."
     *
     * Edits in place, so the order the owner queued is the order they run. A blank edit is refused
     * (nothing to send) and a duplicate of another waiting message is refused too, matching the rule
     * that enqueue already follows - the queue never holds the same question twice.
     */
    fun editQueued(index: Int, text: String) {
        val current = queuedMessages.value
        if (index !in current.indices) return
        val clean = ChatQueue.accept(text) ?: return
        if (current.filterIndexed { i, _ -> i != index }.any { it == clean }) return
        queuedMessages.value = current.toMutableList().also { it[index] = clean }
        publishQueueCount()
    }

    /**
     * Runs the next queued message once the turn that queued it has genuinely ended.
     *
     * Called from the end-of-answer path only. A failed or cancelled turn keeps its queue: silently
     * firing the next question into a broken provider would spend the owner's data on an error.
     */
    private fun drainQueueAfterTurn() {
        if (ui.value.streaming) return
        val next = ChatQueue.peek(queuedMessages.value) ?: return
        queuedMessages.value = queuedMessages.value.drop(1)
        send(next)
    }

    /**
     * P0.2: the one read path for mode enforcement. Falls back to the in-memory value only when
     * the store has no row for this session (a brand-new session that has never been saved).
     */
    internal fun authoritativeMode(): ChatMode =
        // Null from the source means the store could not answer; the live field wins, because the
        // user's last explicit choice is better evidence than a failed read. Only a real stored
        // row may override it.
        runCatching { modeSource?.invoke() }.getOrNull() ?: mode

    fun cancel() {
        // STAGE 1 (Checkpoint 0.5): Stop is a command now, not a burst of writes from the UI
        // thread. The generation is read here and carried with it, so the cancel always names the
        // attempt the user was looking at, even if a new send starts a moment later.
        val gen = requestGate.current
        // 2026-12-17: Stop is the user's decision and is terminal evidence. Recorded HERE, before
        // the command is queued, because the switch path persists immediately after calling this
        // and the saved turn must already say "cancelled" rather than look like a killed process.
        lastFinish = com.codespace.ide.engine.FinishReason.CANCELLED
        // Never lost: queued when there is room, delivered non-cancellably when the queue is full,
        // and applied directly when the session is already disposed and has no consumer left.
        coordinator.submitInline(SessionCommand.Cancel(gen, "user"))
    }

    /**
     * G3 (2026-12-19): every reply row that was still growing stops growing, and says so.
     *
     * Used where a turn ends without its own terms (Stop, provider failure, session switch). The
     * text is never touched: a half answer is evidence. Only cursorOn and interrupted change, so the
     * reader is told the reply stopped instead of watching a cursor blink on a dead stream.
     */
    internal fun settleOpenReplies(rows: List<ChatRowModel>): List<ChatRowModel> =
        rows.map { row ->
            if (row is ChatRowModel.AssistantStream && row.cursorOn)
                row.copy(cursorOn = false, interrupted = true)
            else row
        }

    /**
     * The coordinator's only entry point for stopping an attempt - the single writer.
     *
     * Every write the old cancel() did now happens here, in queue order, and the indicator is
     * cleared only when [gen] still owns the screen. A cancel that arrives after a newer attempt
     * has started therefore stops the old attempt's work without touching the new one's state.
     */
    private fun performCancel(gen: Int, why: String) {
        if (activeExecId.isNotBlank()) {
            restoreDeliveryOnce()
            delivery.cancel(activeExecId)
        }
        requestGate.bump()
        // Project 1.9: a research round is blocking socket reads, so a cancelled coroutine would
        // still let its queued subquestion searches go out. Bump the generation so the loop stops
        // before spending more of the owner's data.
        com.codespace.ide.agent.research.ResearchCancel.bump()
        val attempt = attempts.of(gen)
        attempt?.let { it.finished = true; it.watchdog.disarm() }
        attempt?.cancelRequested = true
        (attempt?.job ?: sendJob)?.cancel()
        // H1: Stop during a tool round used to cancel only the finished request, so the tools kept
        // running while the composer said idle.
        turnJob?.cancel()
        // Stop means stopped - but only for the attempt that still owns the screen. When a 429
        // retry is ARMED there is no active collect to notice the cancellation, so streaming would
        // otherwise stay true and the composer would look busy forever.
        if (ui.value.streaming) ui.value = ui.value.copy(stopping = true)
        if (attempt == null || attempts.current() === attempt) {
            // G34: Stop publishes TurnAborted(INTERRUPTED) - the owner ending the turn.
            turnLifecycle.currentTurnId?.let {
                turnLifecycle.abort(it, TurnAbortReason.INTERRUPTED)?.let { event -> publishTurn(event) }
            }
            if (ui.value.streaming) {
                // A cancelled partial keeps its cursor on purpose: ChatSessionMappingTest pins it,
                // and Stop is the owner's own decision, so the row is left exactly as it was.
                ui.value = ui.value.copy(streaming = false, stopping = false)
                recordTurnTrace(com.codespace.ide.engine.FinishReason.CANCELLED.name)
            }
        }
    }

    /**
     * MULTI-SESSION (M1) — SWITCHING AWAY FROM A STREAMING SESSION.
     *
     * Owner rule: do not run sessions in parallel yet, and do not lose what the model already
     * produced. So the stream is stopped and the partial reply is kept, marked incomplete by
     * the same rule that already handles "the app closed mid-stream" — on the next open the
     * user sees their text plus the honest note instead of a reply that pretends to have
     * finished.
     *
     * Returns true when a stream was actually stopped, so the caller can say so.
     */
    /**
     * 2027-01-01 (owner: "the stuck still happens", and his log showed eight turns each aborted after
     * one tool call). A session switch must save, never stop. Codex's thread switch resets the VIEW and
     * sends no interrupt: tui/src/app/session_lifecycle.rs:1064-1068, reset_for_thread_switch clears
     * transcript state and the TUI and nothing else. Stopping here was the verified cause of those
     * eight turns: every visit to another conversation killed the work he was checking on.
     */
    fun persistForSwitch(): Boolean {
        if (!ui.value.streaming) return false
        persistTranscript()
        return true
    }

    /**
     * Retry the last turn.
     *
     * 2026-11-04 (device finding #14): a retry REPLACES the turn's outcome; passing the same
     * question through the normal send path appended another user row each time.
     *
     * A turn whose tools already RAN is retried as it stands, and that is deliberate. Side effects
     * (a file written, a deletion staged) really happened and are not rolled back - the journal
     * keeps them, Files Changed keeps listing them, and Undo Last Edit is the way back. What a
     * retry must never do is duplicate the record of them: no second user row, no second
     * Files-Changed entry, because the change set belongs to the turn, not to the attempt.
     * VS Code behaves the same way: a retried fetch replaces the response while the tool results
     * already collected for the round stay in the session (`toolCallResults`, keyed by tool call
     * id - intents/node/toolCallingLoop.ts:170, 1824; the retry itself is
     * prompt/node/chatMLFetcher.ts:313-345).
     */
    /**
     * CODEX'S SHAPE, and the reason for every earlier failure of this fix: a retry is the SAME
     * request sent again, not a new user turn. It goes through attemptSend - the one function that
     * issues a request - so it adds no message, mints no turn, and cannot be refused by an
     * "already streaming" guard. responses_retry.rs does exactly this: re-run the request, keep the
     * turn, tell the reader "Reconnecting... n/max".
     */
    private fun autoRetryNow() {
        val last = lastIssued ?: return
        attemptSend(
            last.cfg, last.slotName, last.userText, last.attachments, last.confirmOverBudget, last.gen,
        )
    }

    fun retry() {
        val t = ui.value.lastUserText
        if (t.isNotBlank() && !ui.value.streaming) {
            // P4.3: a user-initiated retry is the one real retry the user controls.
            com.codespace.ide.agent.CopilotDiag.record(
                com.codespace.ide.agent.CopilotDiag.Kind.RETRY_STARTED,
                selection.value.providerId, true, "user retry",
            )
            // STAGE 0: a retry continues from the text the reader already has, so the captured
            // prefix is handed over as the turn's prefix and consumed exactly once.
            val prefix = retryPrefixText
            retryPrefixText = ""
            sendCore(
                t, confirmOverBudget = false, reuseStaged = true, replaceTurn = true,
                continuationPrefix = prefix.takeIf { it.isNotBlank() },
            )
        }
    }

    /** Over-budget override: the owner-ruled explicit "Send anyway?" per send. */
    /** Over-budget card dismissed without sending: drop the pending card row. */
    fun dismissOverBudget() {
        val st = ui.value
        if (st.rows.lastOrNull() is ChatRowModel.OverBudget) {
            ui.value = st.copy(rows = st.rows.dropLast(1))
        }
    }

    /**
     * MULTI-SESSION (M1): this conversation is gone. Stop the stream and refuse further saves.
     * Called by the manager after a successful delete, never by the UI.
     */
    /**
     * 2026-12-17 (owner request): one line per turn, in the corpus schema, written next to the event
     * log. A field this build does not record is written as null rather than invented, because the
     * gaps are the finding: "no blast radius was declared" has to be visible to be actionable.
     */
    private fun recordTurnTrace(finish: String) {
        val ctx = appContext ?: return
        runCatching {
            val dir = java.io.File(ctx.filesDir, "diagnostics")
            val since = if (turnStamp > 0L) turnStamp else System.currentTimeMillis() - 60_000L
            val events = com.codespace.ide.agent.CopilotDiag.recent(300).filter { it.at >= since }
            val tools = events
                .filter { it.kind == com.codespace.ide.agent.CopilotDiag.Kind.TOOL_START }
                .map { it.name }
            val providers = events.count {
                it.kind == com.codespace.ide.agent.CopilotDiag.Kind.PROVIDER_REQUEST_START
            }
            val reply = ui.value.rows
                .filterIsInstance<ChatRowModel.AssistantStream>()
                .lastOrNull()?.text.orEmpty()
            val sel = selection.value
            val trace = com.codespace.ide.chat.diag.TurnTrace(
                runId = projectId + "/" + conversationId,
                turnId = "t" + turnStamp,
                at = System.currentTimeMillis(),
                build = appVersionOf(ctx),
                ownerTurn = ui.value.lastUserText,
                stateCheck = "provider=" + sel.providerId + " model=" + sel.modelId +
                    " mode=" + mode.name,
                investigation = tools,
                cost = com.codespace.ide.chat.diag.TurnTrace.Cost(
                    toolCalls = tools.size,
                    providerRequests = providers,
                    replyChars = reply.length,
                    elapsedMs = (System.currentTimeMillis() - since).coerceAtLeast(0L),
                ),
                finish = finish,
            )
        }
    }

    private fun appVersionOf(ctx: android.content.Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

    fun dispose() {
        disposed = true
        sendJob?.cancel()
        // STAGE 1: drain what is already queued, then let the consumer exit.
        coordinator.shutdown()
    }

    /** WP7: settings "Clear conversation" - rows gone, keys and settings kept. */
    fun clearConversation() {
        sendJob?.cancel()
        interruptedReplyPending = false
        streamBuf.setLength(0)
        failoverAttempts = 0
        toolRound = 0
        pollRoundsInTurn = 0
        com.codespace.ide.agent.PollWindow.beginTurn()
        turnStamp = System.currentTimeMillis()
        turnTreeId = "t" + turnStamp
        ui.value = ui.value.copy(activeTurnId = turnTreeId)
        keySlotsSeen.clear()
        // 2026-12-14 (owner): a cleared conversation must not carry the old session's failures into
        // the new one's prompt, or the copilot would refuse work it never attempted here.
        FailureLedger.clear()
        lastStaged = emptyList()
        pendingAttachments.value = emptyList()
        // MEMORY CONTINUITY: the rows are the visible half of a clear; the engine holds the
        // other half. Without this the transcript looks empty while the model still remembers
        // everything that was just cleared - the worst of both states.
        engine.restoreHistory(emptyList())
        // G34: a cleared session aborts whatever turn was open, as REPLACED.
        turnLifecycle.currentTurnId?.let {
            turnLifecycle.abort(it, TurnAbortReason.REPLACED)?.let { event -> publishTurn(event) }
        }
        turnLifecycle.reset()
        // OWNER REPORT (2026-12-22): a cleared conversation kept its stored thinking-tree steps, so
        // the abandoned turn's rows reappeared at the top of the empty chat. The clear is the clean
        // slate, so this conversation's tree goes with it - other conversations keep theirs.
        appContext?.let { ctx ->
            runCatching { com.codespace.ide.chat.ThinkingTreeStore.wipe(ctx, projectId, conversationId) }
        }
        ui.value = ui.value.copy(
            // G33: a cleared session has no open turn.
            rows = emptyList(), streaming = false, lastUserText = "", activeTurnId = "",
        )
    }

    /** Bundled capability with the WP7 user override applied (unknown model + override works too). */
    private fun resolveCapability(sel: PanelSelection): com.codespace.ide.engine.ModelCapability {
        // 2026-12-25 (owner: "if mine can't support it ... find a way to make it work"): a model with
        // no bundled row used to resolve to NULL, so the engine reported LIMIT_UNKNOWN and dropped
        // older turns by the history setting. Codex always has a number: a per-model window plus a
        // `model_context_window` override. This is the same three steps - the owner's override, the
        // bundled row, then a documented default - so a custom provider is never "unknown".
        val bundled = com.codespace.ide.engine.ModelCatalog.capabilityFor(sel.providerId, sel.modelId)
        val window = com.codespace.ide.engine.ContextWindow.resolve(
            bundled = bundled?.contextTokens,
            override = contextOverrideFor(sel.providerId, sel.modelId),
        )
        val base = bundled ?: com.codespace.ide.engine.ModelCapability(
            sel.modelId, window.tokens, supportsImages = false, supportsPdf = false)
        return base.copy(contextTokens = window.tokens)
    }

    /**
     * P1.3 (2026-11-19): ONE confirmation, at most one send. The flag is claimed synchronously
     * before the retry starts, so a double tap cannot re-enter and post the message twice.
     */
    fun sendAnyway() {
        val t = ui.value.lastUserText
        if (t.isBlank() || ui.value.streaming) return
        if (!confirmInFlight.compareAndSet(false, true)) return
        try {
            sendCore(t, confirmOverBudget = true, reuseStaged = true)
        } finally {
            // OWNER REPORT (2026-11-23): the button stayed on Stop after the reply had finished.
            // Whatever path a turn leaves by - normal end, provider error, cancellation, an empty
            // answer - the UI must never be left believing a stream is still open.
            // G32: the same ownership rule as the attempt's finally - a live tool round keeps the
            // indicator on.
            if (TurnLiveness.mayClearIndicator(
                    turnOpen = turnOpen,
                    turnActive = turnJob?.isActive == true,
                    owned = true,
                ) && ui.value.streaming
            ) {
                ui.value = ui.value.copy(streaming = false, stopping = false)
            }
            // Released once the turn is handed over; the streaming guard covers the rest.
            confirmInFlight.set(false)
        }
    }

    /**
     * 2026-11-11: the ledger index at the moment this turn began. Sources recorded after it belong
     * to THIS answer, which is what keeps a source attached to the turn that fetched it instead of
     * to whichever turn happens to finish last.
     */
    @Volatile private var ledgerMark: Int = 0

    /** L4: what this turn was offered, and the loadout version it was built from. */
    private var offeredAtSend: List<String> = emptyList()
    private var wsBlockForRefresh: String = ""
    /** FACTS: the memory block this turn was built with, so a loadout refresh keeps it. */
    private var memoryAtSend: String = ""
    /** P4.5: the request the current instruction was built for, so MCP advice matches this turn. */
    private var requestAtSend: String = ""
    /** DUPLICATE REPLIES: the last generation whose completion was already applied. */
    private var lastCompletedGen: Int = 0
    /**
     * STAGE 7 (Checkpoint 0.5): the identity of the logical reply being shown.
     *
     * One ask gets one id. A continuation and a retry keep it, because they extend the same
     * answer; a new ask mints a new one. Assistant rows carry it, so the panel can tell "the same
     * answer, more text" apart from "a second answer" without comparing wording.
     */
    private var replyId = ""
    private var loadoutVersionAtSend: Int = 0

    /**
     * L2/L4: the system instruction for a turn.
     *
     * Rebuilt (not mutated) whenever the loadout changes, which is exactly what makes a discovered
     * tool usable on the NEXT continuation: the wire protocol, the mode rules and the approval gate
     * are untouched, only the advertised list grows. A provider that never supported function
     * calling still sees plain text, so nothing here is provider-specific.
     */
    /**
     * PROJECT EIGHT 8.9 (catalog 13, audit fix): the completion declaration is a PROTOCOL token,
     * not an executable tool.
     *
     * It is deliberately NOT added to ToolRegistry. The registry is the set of things that RUN, and
     * ToolCatalogueTest requires every registered tool to appear in the catalogue with a group,
     * title and description. This never runs - AgentToolWire.decide() removes it and ends the turn -
     * so advertising it alongside the offered tools is both sufficient and honest.
     *
     * The defect this fixes: doneInstruction() TOLD the model to call task_complete but nothing
     * ever GAVE it the tool. A model using native tool calling cannot emit a tool it was not
     * offered, so on exactly the providers where the wire is strongest the done signal was
     * unreachable. Called only from inside the sendTools branch, so a tool-less mode still
     * advertises nothing.
     */
    /**
     * PROJECT EIGHT 8.48 (catalog 89 wiring): one place to turn a behaviour off without a code
     * change. Defaults are ON because each was built to be used; the value is that a noisy guard
     * or a widening search can be switched off in one line instead of reverted under pressure.
     */
    private val flags = com.codespace.ide.engine.FeatureFlags(
        mapOf("claim_guard" to true, "search_widen" to true, "self_critique" to true),
    )

    /** What this turn has already done, so a continuation cannot silently repeat itself. */
    private val taskSteps = LinkedHashSet<String>()

    /**
     * 2026-12-06: the files this turn's own write tools named, for a turn-level revert.
     *
     * Recorded whether or not the write reported success: a patch that failed halfway may still
     * have changed the file, and a revert that cannot put that file back is worse than one that
     * offers it. Paths only; the content lives in `.versionhistory`.
     */
    private val turnFiles = LinkedHashSet<String>()

    /**
     * 2026-12-06 (repetition tiers): how many times this turn has asked for the same call.
     *
     * Keyed by name plus arguments, so re-reading a file after changing it counts as a repeat only
     * when the call is identical. Cleared with the rest of the turn's ledger. See RepeatTiers for
     * the numbers and the reason they escalate instead of blocking outright.
     */
    private val repeatCounts = HashMap<String, Int>()

    // ── Loop honesty (2026-12-05). Three counters and one flag, all per turn, all bounded to ONE
    // extra request each. They exist because the loop had no vocabulary for three states it can
    // genuinely be in: an empty reply, a step ceiling, and a completion declared over a failure.
    // Precedents: Hermes agent/empty_response_guard.py, OpenCode session/runner/llm.ts:277 and
    // Cline sdk/packages/agents/src/agent-runtime.ts:2410. See AgentToolWire's decision docs.
    private var emptyReplyRetries = 0
    private var incompleteDeclarations = 0

    /**
     * 2026-12-25 (owner: "the copilot always stops at the second step ie. After checkpoint, then
     * web search, then Stop. So it can't continue").
     *
     * The silent-stop continuation was capped at ONCE per turn, so the second silence ended the
     * turn no matter how much work was left: checkpoint, web search, then the model paused, got its
     * one nudge, paused again, and the turn closed with the plan unfinished. That is a limit of
     * ours; Codex has no such budget and keeps going until the task is complete.
     *
     * So the cap is replaced by a PROGRESS rule: a tool round resets this, and only a run of
     * silences with nothing produced between them ends the turn. A copilot that keeps doing work
     * keeps going; one that keeps saying nothing is closed honestly instead of being looped.
     */
    private var silentStopsWithoutProgress = 0

    /** The last reply a silent stop produced, so an identical repeat counts as no progress. */
    private var lastSilentReply: String = ""

    /** When the open turn started, so the goal's time_used_seconds is real and not invented. */
    @Volatile private var goalTurnStartedAt: Long = 0L

    /**
     * 2026-12-25 (Codex shape): how many automatic reconnects this turn has made, and the last
     * connection delay so the doubling is continuous. Codex shows this as "Reconnecting... n/max"
     * (verified in responses_retry.rs); the app had no automatic retry at all.
     */
    private var autoRetryAttempt = 0

    /**
     * 2027-01-01 (owner: "can't it go past the limit to give the full results"). Carrying on after a
     * cut reply is bounded per turn, so a provider that always stops early cannot loop for ever.
     */
    private var autoContinuations = 0
    private val maxAutoContinuations = 3
    private var autoRetryDelayMs = com.codespace.ide.engine.ErrorShape.CONNECTION_INITIAL_MS

    private var wrapUpSpent = false
    /** True when the last tool dispatched this turn did not actually work. */
    private var lastToolFailed = false

    /**
     * PROJECT EIGHT 8.52 (catalog 80 evidence wiring): EvidenceLedger existed and the claim
     * guard inferred evidence by string-matching tool names. A ledger records the KIND of work
     * actually performed, so 'the tests pass' is judged against something that really ran.
     */
    private var evidence = com.codespace.ide.engine.EvidenceLedger()

    /** The request this turn is serving, so a checkpoint can name what it was for. */
    private var currentGoal: String = ""

    /**
     * DEVICE REPORT (2026-12-04): the checkpoint of a finished turn was drawn as its own grey
     * card under the reply, so the same information appeared twice - once in the tree, once as a
     * loose box. It now goes INTO the turn's tree, which means it has to be stored under the turn
     * id the tree already grouped that turn's steps by. Set whenever a step is appended; blank
     * means the turn ran no tools, and the checkpoint then gets a turn of its own.
     */
    /**
     * 2026-12-14 (owner: "the tree from the chat before the recent disappears and merges to the new
     * tree"): this used to be assigned when a TOOL ran, so a turn that ran none left the previous
     * turn's id in place and its checkpoint was filed under the older turn. The id is now captured
     * when the message is sent, so every step and the checkpoint of one message share one id and no
     * turn can adopt another's work.
     */
    private var turnTreeId: String = ""

    /**
     * The request currently in flight, so a double tap cannot spend it twice.
     *
     * Deliberately not a history of everything sent: a history would refuse a deliberate re-ask
     * of a question that has already been answered, which is a normal thing to want. Only the
     * request that is actually running can be a duplicate of itself.
     */
    private var inFlightKey: String? = null

    /** Where this conversation's checkpoint lives in the store. */
    /**
     * STAGE A (owner decision 2026-12-03): one structured checkpoint per finished turn. It is
     * written from what the turn actually did, never invented: the goal is the user's own words,
     * the state is the outcome the engine reported. Judgement fields stay empty rather than
     * guessed, and an empty checkpoint is never written (CheckpointStore refuses it).
     */
    private fun writeTurnCheckpoint(
        userText: String,
        outcome: String,
        finish: String,
        blockers: List<String> = emptyList(),
    ) {
        val ctx = appContext ?: return
        if (userText.isBlank()) return
        runCatching {
            val cp = com.codespace.ide.chat.checkpoint.Checkpoint(
                // 2026-12-27: the checkpoint used to mint its own clock id while the tree's steps
                // used the turn stamp, so the two disagreed about which turn they belonged to and a
                // restored transcript placed the tree beside the wrong message. One turn, one id.
                turnId = turnLifecycle.currentTurnId ?: ("t" + System.currentTimeMillis()),
                createdAtMs = System.currentTimeMillis(),
                goal = userText,
                // DEVICE REPORT (2026-12-04): every card read "state=completed (UNKNOWN)", because
                // an unrecognised finish reason is the enum's own UNKNOWN and was printed as if it
                // were information. A verdict nobody could read is not a verdict: only a real one
                // is named.
                state = checkpointStateText(outcome, finish),
                blockers = blockers,
            )
            val written = com.codespace.ide.chat.checkpoint.CheckpointStore.append(
                java.io.File(ctx.filesDir, "chat-checkpoints"), conversationId, cp,
            )
            // OWNER ITEM (2026-12-04): the same turn is also written to this project's session log,
            // as a narrative of what was said plus the NAMES of the tools that ran. The log never
            // carries tool output; that lives in the transcript and the archive.
            runCatching {
                val root = projectId.takeIf { it.isNotBlank() } ?: "default"
                com.codespace.ide.chat.history.SessionLogStore.append(
                    root = java.io.File(ctx.filesDir, "session-log"),
                    projectId = root,
                    sessionId = conversationId,
                    userText = userText,
                    assistantText = outcome,
                    tools = taskSteps.toList(),
                )
                // 2026-12-15 (owner): claude-mem keeps a session summary; VN Code's extractor
                // refuses to summarise, so a long session left nothing behind. This records one,
                // deterministically, from the turn's own goal, outcome, tools and blockers.
                com.codespace.ide.agent.facts.MemorySummary.write(
                    d = com.codespace.ide.agent.facts.FactsStore.memoryDir(ctx),
                    sessionId = conversationId,
                    goal = userText,
                    outcome = outcome,
                    tools = taskSteps.toList(),
                    blockers = blockers,
                )
                // Usage now comes from the citation block the reply carries (see the answer path),
                // which is Codex's protocol. The word-overlap heuristic is deleted.
            }
            if (written) {
                // OWNER REQUEST (2026-12-03): the checkpoint is visible inside this turn's tree, so
                // the reader sees where the work stands without opening a file. Only what the turn
                // actually recorded is shown; judgement fields stay out rather than being invented.
                //
                // DEVICE REPORT (2026-12-04): it was implemented as a transcript ROW, which is the
                // grey box the owner kept asking to be rid of, and it repeated the goal the digest
                // already names. It is now a node in the turn's own tree: same turn id as that
                // turn's steps, so it lands inside the section that turn already owns. A turn that
                // ran no tools has no section yet, and gets one for the checkpoint alone.
                val detail = checkpointTreeDetail(cp.state, cp.blockers)
                val turnId = turnTreeId.ifBlank { cp.turnId }
                com.codespace.ide.chat.ThinkingTreeStore.append(
                    ctx, projectId, conversationId,
                    com.codespace.ide.chat.ThinkingTreeStore.Step(
                        nodeId = checkpointNodeId(conversationId, cp.turnId),
                        turnId = turnId,
                        label = "Checkpoint",
                        detail = detail,
                        ok = blockers.isEmpty(),
                        state = if (blockers.isEmpty()) "DONE" else "FAILED",
                        atMs = System.currentTimeMillis(),
                    ),
                )
                // The tree is read from disk, not from the rows, so a write at the end of a turn
                // needs its own signal or the node is invisible until something else changes.
                ui.value = ui.value.copy(treeRevision = ui.value.treeRevision + 1)
                // STAGE 4 (2026-12-05): the same boundary, recorded once, so a restored turn can be
                // checked against what it actually was. Identifiers and counts only: the tool NAMES
                // this turn ran, the verdict, the answer's length and a fingerprint of the
                // checkpoint. Never message text, never tool output, never the user's words again.
                // A failure here cannot fail the turn: the transcript is the record of substance,
                // and this is the index over it.
                runCatching {
                    com.codespace.ide.chat.snapshot.TurnSnapshotStore.append(
                        java.io.File(ctx.filesDir, "chat-turns"),
                        conversationId,
                        com.codespace.ide.chat.snapshot.TurnBoundary.record(
                            turnId = turnId,
                            atMs = cp.createdAtMs,
                            finish = finish,
                            state = cp.state,
                            tools = taskSteps.toList(),
                            outcomeChars = outcome.length,
                            checkpointDigest = cp.digest(),
                            // Counted from the tree that was just written, minus the nodes this
                            // function adds itself, so the number means "steps of work".
                            files = turnFiles.toList(),
                            // 2026-12-06: the provider's own numbers for this turn, when it gave
                            // any. Unreported stays unreported rather than becoming a zero.
                            tokensIn = tokens.lastTurn.inputTokens,
                            tokensOut = tokens.lastTurn.outputTokens,
                            tokensReported = tokens.lastTurn.reported,
                            stepCount = runCatching {
                                com.codespace.ide.chat.ThinkingTreeStore.load(ctx, projectId, conversationId)
                                    .count { it.turnId == turnId && it.label != "Checkpoint" && it.label != SNAPSHOT_CHECK_LABEL }
                            }.getOrDefault(0),
                        ),
                    )
                }
            }
        }
    }

    /**
     * STAGE 4: does each restored turn still match the boundary recorded when it finished?
     *
     * It compares identifiers and counts only, so it can never "repair" a turn by inventing the
     * missing work. The finding goes into the turn's tree section under a stable node id, so opening
     * the same conversation twice reports the same thing twice instead of stacking up notes.
     */
    private fun checkTurnSnapshots(
        ctx: android.content.Context,
        messages: List<com.codespace.ide.chat.StoredMessage>,
    ) {
        // 2026-12-18 (owner): "implement it so long it works perfectly". The check no longer writes
        // itself into the thinking tree. It used to append a FAILED step to the very turn it was
        // auditing, which consumed the tree's 120-step budget, and the pruning that budget forces
        // then deleted the steps being compared, so it fed itself. It also never withdrew a verdict
        // that later came good, so one failure stayed in the turn for good. Findings now go to the
        // local record and the tree keeps only work that actually happened.
        val treeSteps = com.codespace.ide.chat.ThinkingTreeStore.load(ctx, projectId, conversationId)
        val stale = treeSteps.filter { it.nodeId.startsWith("snap/") }
        for (node in stale) {
            runCatching {
                com.codespace.ide.chat.ThinkingTreeStore.remove(
                    ctx, projectId, conversationId, node.nodeId,
                )
            }
        }
        if (stale.isNotEmpty()) {
            // The tree is read from disk, so a removal needs the same signal a write does.
            ui.value = ui.value.copy(treeRevision = ui.value.treeRevision + 1)
        }

        val root = java.io.File(ctx.filesDir, "chat-turns")
        val snapshots = com.codespace.ide.chat.snapshot.TurnSnapshotStore.load(root, conversationId, 20)
        if (snapshots.isEmpty()) return
        val storePruned = treeSteps.size >= com.codespace.ide.chat.ThinkingTreeStore.MAX_STEPS
        // The grouping is pure and unit-tested (TurnBoundary.groupRestoredTurns).
        val restored = com.codespace.ide.chat.snapshot.TurnBoundary.groupRestoredTurns(
            messages = messages,
            steps = treeSteps.map { it.turnId to it.label },
        )
        val digests = com.codespace.ide.chat.checkpoint.CheckpointStore
            .load(java.io.File(ctx.filesDir, "chat-checkpoints"), conversationId, 200)
            .map { it.digest() }
        // The checkpoint store is bounded at 200, so a full list means older entries were pruned.
        val checkpointPruned = digests.size >= 200
        for (snapshot in snapshots) {
            val turn = restored[snapshot.turnId] ?: com.codespace.ide.chat.snapshot.RestoredTurn()
            val notes = com.codespace.ide.chat.snapshot.TurnBoundary.checkRestoredTurn(
                snapshot = snapshot,
                restoredToolLabels = turn.toolLabels,
                restoredOutcomeChars = turn.outcomeChars,
                checkpointDigests = digests,
                restoredStepCount = turn.workSteps,
                checkpointStorePruned = checkpointPruned,
                storePruned = storePruned,
            )
            if (notes.isEmpty()) continue
            // 2026-12-18 (owner): the local record was removed, so a finding goes to the app log
            // instead. Still nothing is written into the tree this check audits.
            runCatching {
                com.codespace.ide.diagnostics.AppOutputLog.log(
                    "snapshot check " + snapshot.turnId + ": " + notes.joinToString("; "),
                    "snapshot",
                )
            }
        }
    }

    // ── 2026-12-06: reverting one turn ────────────────────────────────────────────────────────────

    /** The plan the user has been shown but not yet confirmed. Cleared on apply, cancel or a new plan. */
    private var pendingRevert: com.codespace.ide.chat.snapshot.RevertPlan? = null

    /**
     * `/revert`, `/revert go`, `/revert cancel`.
     *
     * Two steps on purpose: the first call only PLANS and shows what would happen, because a revert
     * puts files back and removes conversation. Nothing is copied or deleted until the user says go,
     * which is the same gate the per-file restore in the timeline uses.
     */
    /**
     * 2026-12-24 (older gap: the slash-command door). Runs a leading `/command` through machinery
     * that already exists and returns true when it was a command, so the caller never sends it to
     * the model as prose. An unknown command says so instead of becoming a message.
     */
    fun handleSlashCommand(text: String): Boolean {
        SlashCommands.unknown(text)?.let { word ->
            note("There is no /" + word + " command. Type /help to see the ones that exist.")
            return true
        }
        val parsed = SlashCommands.parse(text) ?: return false
        when (parsed.id) {
            "help" -> note(SlashCommands.help())
            "clear" -> clearConversation()
            "tools" -> note(
                ToolCatalogue.describe(
                    mode = com.codespace.ide.chat.panel.ChatMode.AGENT,
                    mcpCached = com.codespace.ide.agent.McpClientManager.cachedToolNames(
                        appContext ?: return true,
                    ),
                ),
            )
            "revert" -> handleRevertCommand(parsed.argument)
            "fork" -> com.codespace.ide.agent.ThreadForkBridge.fork?.let { fork ->
                val upto = parsed.argument.toIntOrNull()
                scope.launch { note(fork(upto, null)) }
            } ?: note("Forking is unavailable: no conversation is open.")
            "replay" -> com.codespace.ide.agent.ThreadForkBridge.replay?.let { replay ->
                note(replay(parsed.argument.toIntOrNull()))
            } ?: note("Replay is unavailable: no conversation is open.")
            "goal" -> {
                val dir = appContext?.filesDir
                if (parsed.argument.isBlank()) {
                    val current = com.codespace.ide.agent.GoalContext.read(dir, conversationId)
                    note(
                        if (current == null) "No goal is set for this chat. Use /goal <what you want>."
                        else com.codespace.ide.agent.GoalContext.render(current.first, current.second),
                    )
                } else {
                    val ok = com.codespace.ide.agent.GoalContext.set(
                        dir, conversationId, parsed.argument, "active",
                    )
                    note(if (ok) "Goal set: " + parsed.argument else "The goal could not be saved.")
                }
            }
            "followup" -> {
                val dir = appContext?.filesDir
                if (parsed.argument.equals("clear", true) || parsed.argument.equals("off", true)) {
                    val ok = com.codespace.ide.agent.FollowUpStore.clear(dir, conversationId)
                    note(if (ok) "Follow-up cleared." else "There was no follow-up to clear.")
                } else {
                    val rendered = com.codespace.ide.agent.FollowUpStore.block(appContext, conversationId)
                    note(
                        if (rendered.isBlank()) "This chat is not tracking a follow-up."
                        else rendered.trim(),
                    )
                }
            }
            "instruments" -> note(com.codespace.ide.diagnostics.Otel.summary())
            "memory" -> note(
                memoryAtSend.ifBlank { "No memory rode the last turn." },
            )
            "compact" -> {
                val dir = appContext?.filesDir
                val pinned = dir?.let { com.codespace.ide.agent.CompactionStore.load(it, conversationId) }
                note(
                    if (pinned == null) {
                        "This chat has not been compacted yet. Compaction happens on its own when the " +
                            "conversation outgrows the window."
                    } else {
                        "Compaction summary for this chat:\n" + pinned.summary.take(2_000)
                    },
                )
            }
            "worktree" -> note(
                "Worktrees are cut inside the project, so this runs git where the project lives.\n" +
                    com.codespace.ide.agent.WorktreeIsolation.listCommand(
                        appContext?.let { com.codespace.ide.security.TrustState.activeProjectRoot(it) } ?: ".",
                    ),
            )
        }
        return true
    }

    fun handleRevertCommand(argument: String = "") {
        when (argument.trim().lowercase()) {
            "go", "yes", "apply" -> { applyPendingRevert(); return }
            "cancel", "no", "stop" -> {
                val had = pendingRevert != null
                pendingRevert = null
                note(if (had) "Revert cancelled. Nothing was changed." else "Nothing was waiting to be reverted.")
                return
            }
        }
        val ctx = appContext
        if (ctx == null) {
            note("No app context, so nothing can be reverted.")
            return
        }
        scope.launch {
            val loaded = try {
                transcripts?.load(projectId, conversationId)
            } catch (t: Throwable) {
                null
            }
            if (loaded == null) {
                note("Could not read the saved conversation, so nothing was reverted.")
                return@launch
            }
            val snapshots = com.codespace.ide.chat.snapshot.TurnSnapshotStore
                .load(java.io.File(ctx.filesDir, "chat-turns"), conversationId, 20)
            val boundary = snapshots.lastOrNull()
            if (boundary == null) {
                note("No finished turn has a boundary record yet, so there is nothing to revert.")
                return@launch
            }
            val plan = com.codespace.ide.chat.snapshot.TurnRevert.plan(
                snapshot = boundary,
                projectRoot = com.codespace.ide.security.TrustState.activeProjectRoot(ctx)
                    ?.let { java.io.File(it) },
                messageTurnIds = loaded.messages.map { it.turnId },
                busy = ui.value.streaming,
            )
            if (!plan.canApply) {
                pendingRevert = null
                note("Revert refused: " + plan.refusals.joinToString(" "))
                return@launch
            }
            pendingRevert = plan
            note(
                plan.describe() + " Files are restored from the copies taken before that turn, and " +
                    "the previous content is saved first so this can be undone. Send /revert go to " +
                    "apply, or /revert cancel to keep everything.",
            )
        }
    }


    private fun applyPendingRevert() {
        val plan = pendingRevert
        if (plan == null) {
            note("Nothing is waiting to be reverted. Send /revert first.")
            return
        }
        val ctx = appContext
        if (ctx == null) {
            note("No app context, so nothing was reverted.")
            return
        }
        scope.launch {
            // The files go back first: if that half fails, the conversation must not be shortened
            // around a workspace that was never restored.
            val result = com.codespace.ide.chat.snapshot.TurnRevert.apply(
                plan, com.codespace.ide.security.TrustState.activeProjectRoot(ctx)
                    ?.let { java.io.File(it) },
            )
            if (!result.ok && result.restored.isEmpty()) {
                pendingRevert = null
                note(result.describe())
                return@launch
            }
            val loaded = try {
                transcripts?.load(projectId, conversationId)
            } catch (t: Throwable) {
                null
            }
            var kept = 0
            if (loaded != null) {
                val survivors = com.codespace.ide.chat.snapshot.TurnTruncate
                    .survivors(loaded.messages, plan.turnId)
                kept = survivors.size
                if (survivors.size != loaded.messages.size) {
                    transcripts?.save(projectId, conversationId, survivors) { }
                    val steps = com.codespace.ide.chat.ThinkingTreeStore.load(ctx, projectId, conversationId)
                    val keep = com.codespace.ide.chat.snapshot.TurnTruncate
                        .keptStepIndices(steps.map { it.turnId }, com.codespace.ide.chat.snapshot
                            .TurnTruncate.survivingTurns(survivors))
                    com.codespace.ide.chat.ThinkingTreeStore.writeTo(
                        java.io.File(ctx.filesDir, "chat"), projectId, conversationId,
                        keep.map { steps[it] },
                    )
                    com.codespace.ide.chat.snapshot.TurnSnapshotStore
                        .dropAfter(java.io.File(ctx.filesDir, "chat-turns"), conversationId, plan.boundaryMs)
                    ui.value = ui.value.copy(
                        rows = com.codespace.ide.chat.ChatTranscript.messagesToRows(survivors),
                        treeRevision = ui.value.treeRevision + 1,
                    )
                }
            }
            pendingRevert = null
            note(result.describe() + " The conversation now keeps " + kept + " messages.")
        }
    }

    private fun checkpointKey(): String = "checkpoint/" + conversationId

    /**
     * PROJECT NINE 9.53 (catalog 19 WIRED): a small set for the selector to choose from. Deliberately
     * short - two worked examples beat a page of rules, and a long list is what the selector exists
     * to avoid.
     */
    private val fewShotExamples = listOf(
        com.codespace.ide.engine.FewShotSelector.Example(
            "read-first", "Read the file before editing it, then re-read after the edit.", setOf("edit", "file")),
        com.codespace.ide.engine.FewShotSelector.Example(
            "test-first", "Run the build after a code change and report the real result.", setOf("build", "test")),
        com.codespace.ide.engine.FewShotSelector.Example(
            "search-first", "Search for the symbol before assuming where it lives.", setOf("search", "find")),
    )

    /**
     * PROJECT NINE 9.57 (catalog 5 WIRED): steps that declare "after:<n>" are ordered so a
     * dependency is rendered before the step that needs it.
     *
     * Written without inference-heavy expressions on purpose. The first version of this was pushed
     * and broke the app build, and the log is not readable from here, so every list and every index
     * is spelled out and every bound is checked explicitly.
     */
    private fun orderedSteps(): List<String> {
        // taskSteps is a LinkedHashSet, so it has no indices and no indexing. Converting to a list
        // first is what makes the ordering possible at all - the earlier version indexed the set
        // directly and could never have compiled.
        val steps = taskSteps.toList()
        if (steps.size < 2) return steps
        val nodes = ArrayList<com.codespace.ide.engine.StepGraph.Node>()
        for (i in steps.indices) {
            val match = Regex("after:([0-9]+)").find(steps[i])
            val dep = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            val depends = ArrayList<String>()
            if (dep != null && dep >= 0 && dep < steps.size) depends.add("s" + dep)
            nodes.add(com.codespace.ide.engine.StepGraph.Node("s" + i, depends))
        }
        val result = com.codespace.ide.engine.StepGraph.order(nodes)
        if (result is com.codespace.ide.engine.StepGraph.Result.Order) {
            val ordered = ArrayList<String>()
            for (id in result.ids) {
                val idx = id.removePrefix("s").toIntOrNull()
                if (idx != null && idx >= 0 && idx < steps.size) ordered.add(steps[idx])
            }
            if (ordered.size == steps.size) return ordered
        }
        return steps
    }

    private fun taskBlock(): String = com.codespace.ide.engine.PromptBlocks.render(
        "",
        // PROJECT EIGHT 8.50 (catalog 4 wiring): PlanDigest existed and nothing rendered through
        // it. A comma list of tool names tells the model nothing about progress; a rendered plan
        // shows each step with its state, which is what lets a continuation pick up mid-task
        // instead of restarting.
        // PROJECT NINE 9.52 (catalog 18 WIRED): the plan block is rendered through the template
        // engine, so its shape is data rather than string concatenation buried in this file.
        if (taskSteps.isEmpty()) "" else com.codespace.ide.engine.PromptTemplate.render(
            "## PLAN\n{{plan}}",
            mapOf(
                "plan" to com.codespace.ide.engine.PlanDigest.render(
                    orderedSteps().map { com.codespace.ide.engine.PlanDigest.Step(it, true) },
                ),
            ),
        ).text,
        // PROJECT EIGHT 8.47 (catalog 10 wiring): the critic pass, as a checklist the model
        // answers to itself before declaring completion. Free at runtime - a few lines of
        // text, no extra call - and shown only once a tool has run, because a pure question
        // has nothing to check.
        // PROJECT NINE 9.51 (catalog 16 WIRED): the checklist text lives in the prompt registry now,
        // so it can be versioned or overridden without touching this file.
        if (taskSteps.isEmpty()) "" else com.codespace.ide.engine.PromptRegistry.body(
            "critic.checklist",
            "## BEFORE YOU FINISH\n" +
                com.codespace.ide.engine.SelfCritique.CHECKLIST.joinToString("\n") { "- " + it },
        ) + if (taskSteps.isEmpty()) "" else "\n" + com.codespace.ide.engine.FewShotSelector
            .select(taskSteps.joinToString(" "), fewShotExamples, 2)
            .joinToString("\n") { "- " + it.text },
    ).also {
        // PROJECT NINE 9.54 (catalog 38 WIRED): the finish checklist is a procedure worth keeping,
        // not just prompt text rebuilt every turn. Learned once (the book refuses duplicates) so a
        // later step can match it by request instead of re-deriving it.
        com.codespace.ide.engine.SkillBook.learn(
            com.codespace.ide.engine.SkillRecord.Skill(
                name = "finish-checklist",
                steps = com.codespace.ide.engine.SelfCritique.CHECKLIST,
            ),
        )
    }

    /** The previous turn's ask, so a task switch can be told from a continuation. */
    private var switchBaseline: String? = null

    private fun buildInstruction(
        mode: ChatMode,
        sendTools: Boolean,
        wsBlock: String,
        offered: List<String>,
        memory: String = "",
        request: String = requestAtSend,
        nativeToolWire: Boolean = false,
        blocks: String = "",
        /** 2026-12-24: the selected model's family rules, passed to ChatInstructions.build. */
        modelFamily: String = "",
    ): String {
        // 2026-11-11 (Wave 1 Group A budget fix): this used to append AgentToolWire.protocol(mode)
        // - which advertised the ENTIRE mode catalogue - and then the filtered block on top, so the
        // prompt carried both (Agent 13,170 chars, Ask 5,848, measured). Composition now lives in
        // ChatInstructions, which the budget tests exercise directly, and definitions enter the
        // prompt in exactly one place: the offer plus whatever was loaded.
        val loaded = ToolLoadout.extra()
        val mcpLoaded = loaded.filter { it.startsWith("mcp_") }
        // LIFECYCLE: a null appContext no longer erases the docs - the manager answers from its
        // last enabled snapshot, so a headless continuation still sees the tool it discovered.
        val mcpDocs = if (sendTools && mcpLoaded.isNotEmpty()) {
            try {
                com.codespace.ide.agent.McpClientManager.docsFor(appContext, mcpLoaded)
            } catch (e: Exception) {
                ""
            }
        } else ""
        // P4.5: when the request could be served by an MCP tool that is not loaded, the prompt says
        // so in one line - it is never loaded automatically, and the approval gate is unchanged.
        val mcpHint = if (sendTools) {
            runCatching {
                com.codespace.ide.agent.McpClientManager.suggestFor(appContext, request, loaded)
            }.getOrNull().orEmpty()
        } else ""
        // OWNER REPORT (2026-11-24): pin the owner's current message so a detour cannot become
        // the next step. Idempotent: the same ask does not reset the action list.
        com.codespace.ide.agent.RequestAnchor.claim(conversationId)
        // 2026-12-28 (Codex's shape, item 97): while a goal is ACTIVE the objective lives in the goal
        // object, not in the newest sentence. Codex re-pins nothing, which is why a follow-up question
        // never becomes the task; here the anchor stops replacing the ask and the goal's objective is
        // pinned instead. No goal, or a finished one: the message is the ask, exactly as before.
        val goalNow = appContext?.filesDir?.let { dir ->
            runCatching { com.codespace.ide.agent.GoalContext.load(dir, conversationId) }.getOrNull()
        }
        if (goalNow != null && goalNow.isActive) {
            com.codespace.ide.agent.RequestAnchor.pinObjective(goalNow.objective)
        } else {
            com.codespace.ide.agent.RequestAnchor.anchor(request)
        }
        com.codespace.ide.agent.StuckDetector.reset()
        com.codespace.ide.chat.panel.PromptBudget.beginTurn()
        // OWNER REQUEST (2026-12-03): the identity notes the owner edits are read into every prompt,
        // through the same blocks channel as the plan and rules so nothing new is assembled here.
        val identityBlock = appContext?.let {
            com.codespace.ide.chat.identity.IdentityStore.block(java.io.File(it.filesDir, "chat-identity"))
        }.orEmpty()
        // OWNER INSTRUCTION (2026-12-03): "improve the checkpoint to eliminate the caveat". The caveat
        // was that a checkpoint only reached the model if it chose to call recall_context, which is the
        // same failure mode as the tool_search gap. The newest checkpoint digest now travels with every
        // prompt, and the splice note below says the older turns were summarised into it.
        val checkpointBlock = appContext?.let { ctx ->
            com.codespace.ide.chat.checkpoint.CheckpointStore
                .latest(java.io.File(ctx.filesDir, "chat-checkpoints"), conversationId)
                ?.digest()
                ?.takeIf { it.isNotBlank() }
                // 2026-12-06 (annotated summary): the block said where the work stands but never
                // said it REPLACES the turns it summarised, so a model could treat it as one note
                // among many and re-do settled work. The boundary is now stated in the block.
                ?.let {
                    "SUMMARY OF EARLIER TURNS (authoritative: the messages before this block were " +
                        "summarised into it, so treat it as the record, not as a hint)\n" +
                        "WHERE THIS WORK STANDS\n" + it
                }
        }.orEmpty()
        // 2026-12-15 (owner): a normal message after a finished turn must register the switch.
        // The baseline is the last DIFFERENT request, so the continuation call inside one turn
        // (same request text) never reads as a switch, and a new session starts with no baseline.
        val switched = com.codespace.ide.chat.panel.TaskSwitch.detect(request, switchBaseline)
        if (switchBaseline != request) switchBaseline = request
        val switchBlock = if (switched) com.codespace.ide.chat.panel.TaskSwitch.block() else ""
        // D6 (2026-12-20): the budget reminder, delivered at most once per threshold and restated
        // when the window changes, exactly as Codex counts it. Marked delivered only after the
        // text is really in the instruction, so a cancelled turn does not lose its warning.
        val budgetWindow = "t" + turnSerial
        val budgetBlock = com.codespace.ide.agent.RolloutBudget
            .pendingReminder(conversationId, budgetWindow)
            ?.let { reminder ->
                com.codespace.ide.agent.RolloutBudget.markReminderDelivered(conversationId, budgetWindow)
                reminder
            }.orEmpty()
        val composed = ChatInstructions.build(
            mode, sendTools, offered, wsBlock,
            if (mcpHint.isBlank()) mcpDocs else mcpDocs + "\n\n" + mcpHint,
            loaded, memory, nativeToolWire,
            listOf(
                blocks, budgetBlock, switchBlock, checkpointBlock, identityBlock, FailureLedger.digest(),
                // 2026-12-17 (owner): tells the model lessons exist so it can choose. Empty when
                // there are none, so a fresh install sends exactly what it sent before.
                appContext?.let {
                    com.codespace.ide.agent.facts.ExperienceStore.hint(
                        com.codespace.ide.agent.facts.FactsStore.memoryDir(it),
                    )
                } ?: "",
                // 2026-12-23 (owner): the skill CATALOG, so a task that matches a skill's
                // description uses it without anyone naming it. Empty when no skills exist.
                appContext?.let {
                    com.codespace.ide.agent.SkillsPrompt.block(
                        it,
                        com.codespace.ide.security.TrustState.activeProjectRoot(it),
                    )
                } ?: "",
            ).filter { it.isNotBlank() }.joinToString("\n\n"),
            persona = appContext?.let {
                com.codespace.ide.agent.persona.CopilotPersona.promptLine(
                    com.codespace.ide.agent.facts.FactsStore.memoryDir(it),
                )
            } ?: "",
            modelFamily = modelFamily,
        )
        // PROJECT EIGHT 8.3 (catalog B1): the agent had no clock, so "what time is it", "today" and
        // "in an hour" were answered against the training cutoff. Appended here because every send
        // passes through this one builder, including the continuation at the second call site.
        // PROJECT EIGHT 8.10: the clock is NOT appended here any more. It used to be, which made
        // the system instruction change every minute and made prompt caching impossible on the one
        // provider that supports it. It travels as volatileSystemTail instead: same text for the
        // model, but kept out of the cached prefix.
        // OWNER INSTRUCTION (2026-11-29): tell the model how to reach a tool it was not offered.
        return composed + ToolDiscovery.suffix(sendTools)
    }

    /**
     * FACTS (2026-11-11): the remembered facts relevant to THIS message, already bounded by
     * [com.codespace.ide.agent.facts.FactRetrieval]. Retrieval is scoped to the open project plus
     * the user's own facts, so a fact learned in another repository cannot reach this prompt.
     */
    private fun memoryBlockFor(request: String): String {
        val ctx = appContext ?: return ""
        return try {
            com.codespace.ide.agent.facts.FactRetrieval.blockFor(
                context = ctx,
                projectId = projectId,
                request = request,
                maxChars = com.codespace.ide.agent.facts.FactRetrieval.MAX_PROMPT_CHARS,
                // 2026-12-23 (audit): the block is scoped to this chat like the tools already were.
                sessionId = com.codespace.ide.agent.MemoryScopeState.activeSessionId,
            )
        } catch (_: Throwable) {
            ""
        }
    }

    /**
     * Hard item 18 (2026-12-06): one durable line per tool step, written before and after the
     * executor. Only the tool name and the call id are kept, never the arguments, because an
     * argument can carry a token or a file body.
     */
    private fun journalStep(
        ctx: android.content.Context,
        index: Int,
        callId: String,
        tool: String,
        step: com.codespace.ide.chat.provider.ToolRunJournal.Step,
    ) {
        runCatching {
            com.codespace.ide.chat.provider.ToolRunJournal.appendIn(
                java.io.File(ctx.filesDir, "chat/toolrun"),
                com.codespace.ide.chat.provider.ToolRunJournal.Record(
                    turnId = "t" + turnSerial,
                    index = index,
                    callId = callId,
                    tool = tool,
                    step = step,
                    at = System.currentTimeMillis(),
                ),
            )
        }
    }

    /** P0.6: a visible, honest note from outside the turn loop (handoff refusal, recovery). */
    /**
     * P0.4 (2026-11-19): ONE idempotent way to end a stream. Every terminal path (completion,
     * provider error, Stop, replacement, handoff) goes through it, so no path can leave the flag
     * set and lock the composer on Stop for the rest of the session.
     */
    /**
     * STAGE 5 (Checkpoint 0.5): the ONE place a request attempt stops being live.
     *
     * Two things were wrong before. The indicator was cleared from eight different sites, so no
     * single place could promise that every ending clears it; and the clear had no idea which
     * attempt it was clearing for, so a stale attempt could switch off a newer one's spinner.
     *
     * Now the attempt itself is asked: it can be finalized exactly once, and it may only touch the
     * indicator while it is still the current attempt. A cancellation bumps the generation but
     * does not start a new attempt, so the cancelled attempt is still current and still clears its
     * own indicator - which is what makes Stop feel immediate.
     */
    /**
     * 2026-12-27 (owner: "I want just one box that updates the numbers and clears off when the
     * network is back"). Null removes it; a string updates it in place. The fact of every attempt is
     * kept by CopilotDiag, which is where a permanent record belongs.
     */
    /**
     * One warning, Codex's way: deduped, coalesced before startup completes, drawn as a plain line
     * in history, and always recorded in the chat log. Nothing here is a card and nothing is silent.
     */
    internal fun emitWarning(message: String) {
        val text = message.trim()
        if (!WarningLines.shouldDisplay(text, seenWarnings, seenWarningSlugs)) return
        seenWarnings.add(text)
        ChatTrace.record("warning", "shown", true, text.take(80))
        if (!startupComplete) {
            startupWarnings.add(text)
            val coalesced = WarningLines.coalesced(startupWarnings)
            val previous = startupCellText
            val kept = if (previous == null) ui.value.rows
            else ui.value.rows.filterNot {
                it is ChatRowModel.InfoNote && it.kind == ChatRowModel.NoticeKind.WARNING && it.text == previous
            }
            startupCellText = coalesced
            ui.value = ui.value.copy(
                rows = kept + ChatRowModel.InfoNote(coalesced, ChatRowModel.NoticeKind.WARNING),
            )
        } else {
            appendRow(ChatRowModel.InfoNote(text, ChatRowModel.NoticeKind.WARNING))
        }
    }

    private fun showReconnectNotice(text: String?, detail: String = "") {
        // A retry wait is time the reader spends waiting, not work: it opens a paused span here and
        // the first delta after it banks the span into pausedMs.
        if (text != null && pausedSinceMs == 0L) pausedSinceMs = System.currentTimeMillis()
        // The attempt is recorded for good in the chat log, and shown in the panel's status area,
        // but it is never written into the transcript.
        // 2027-01-01: the reason no longer appears in the panel, so it must be permanent HERE.
        ChatTrace.record(
            "retry",
            if (text == null) "recovered" else "attempt",
            text == null,
            if (text == null) "" else (text + (if (detail.isBlank()) "" else " - " + detail)),
        )
        ui.value = ui.value.copy(
            retryStatus = text ?: "",
            // A row written by an older build is stripped rather than left to age in the transcript.
            rows = com.codespace.ide.chat.panel.ReconnectNotice.apply(ui.value.rows, null),
        )
    }

    private fun endStream(
        gen: Int = requestGate.current,
        closesTurn: Boolean = true,
        error: String? = null,
    ) {
        // G95: no request can still be in flight once a stream is being ended.
        markRequestDone()
        // STAGE 1: finalising is a command on the one queue, applied by the one writer. The drain
        // keeps it synchronous for the handlers that write rows on the very next line, so no window
        // opens where the code has decided something the UI has not been told.
        coordinator.submitInline(SessionCommand.Finalize(gen, closesTurn, error))
    }

    /**
     * The finalisation itself, applied by the coordinator and by nothing else.
     *
     * A duplicate terminal event finds the claim already taken and returns, which is what makes
     * "exactly once" true inside the process. The indicator is cleared only by the attempt that
     * still owns it: a cancellation bumps the generation but starts no new attempt, so the
     * cancelled attempt is still current and still clears its own indicator - which is what makes
     * Stop feel immediate - while a stale attempt whose replacement has begun cannot touch it.
     */
    /**
     * OWNER FIX (2026-11-29): the indicator's truth is the attempt registry, not the last write.
     *
     * Clears ONLY when nothing can still be producing text: no live send job and no unfinalised
     * attempt. A running turn is never touched, so this cannot end a turn that is still working.
     */
    /**
     * 2026-12-28 (owner: "the streaming button gets stuck sometimes even though the copilot is
     * through with his work").
     *
     * The one repair the turn lifecycle still needs, and it is deliberately narrow: it fires ONLY
     * when all four things that can produce output for a turn are gone, and only after two mirror
     * ticks of quiet. It cannot end a turn that is working, because a working turn always has at
     * least one of them alive:
     *
     *  - [sendJob]      the request in flight (assigned before start, so it covers the launch gap)
     *  - [turnJob]      the tool round and the continuation it issues
     *  - [continuationInFlight] a continuation that has been launched but not yet claimed a job
     *  - a current attempt that has not been finalised
     *
     * Codex needs no equivalent because every one of its turn paths emits TurnComplete exactly
     * once from the task itself. Ours has several terminal decisions and several early returns, so
     * the fact is checked here as well as emitted where it is known.
     */
    private fun closeOrphanedTurn() {
        if (!turnOpen) { turnIdleSince = 0L; return }
        val busy = sendJob?.isCompleted == false ||
            turnJob?.isCompleted == false ||
            continuationInFlight ||
            attempts.current()?.isFinalized() == false
        if (busy) { turnIdleSince = 0L; return }
        val now = System.currentTimeMillis()
        if (turnIdleSince == 0L) { turnIdleSince = now; return }
        if (now - turnIdleSince < orphanGraceMs) return
        val openTurn = turnLifecycle.currentTurnId ?: run { turnIdleSince = 0L; return }
        turnIdleSince = 0L
        runCatching {
            com.codespace.ide.agent.CopilotDiag.record(
                com.codespace.ide.agent.CopilotDiag.Kind.STREAM_STALLED,
                selection.value.providerId, false,
                "turn closed with no work behind it",
            )
        }
        turnLifecycle.complete(
            turnId = openTurn,
            lastAgentMessage = null,
            timeToFirstTokenMs = ui.value.firstDeltaMs.takeIf { it > 0L },
        )?.let { event -> publishTurn(event) }
    }

    private fun syncStreamingFromAttempts() {
        // H1: an active TOOL ROUND is work in progress, and it used to be invisible to the sign.
        // G34: that is no longer inferred here at all - the turn's own events say whether it is
        // open, and this loop only mirrors them.
        // G34 (2026-12-21): the repair pass is GONE, because the state it repaired cannot happen
        // any more. Codex has no such pass either: its flag is driven by the turn's events from one
        // emitter, and a new turn closes any predecessor as REPLACED, so a turn is never left open.
        // This loop now only mirrors the events onto the sign, which is all a mirror should do.
        closeOrphanedTurn()
        val wanted = TurnLiveness.indicatorWanted(turnOpen)
        if (ui.value.streaming != wanted) ui.value = ui.value.copy(streaming = wanted)
        checkStall()
    }

    /**
     * 2026-12-27 (owner: "Cover all gaps"): the stall clock, polled.
     *
     * WHY IT LIVES HERE. The first version of this launched its own coroutine and that broke the
     * harness: a second periodic job in the session's scope stopped the scripted transport from
     * delivering, so the answer never arrived and the stall card fired on a request that had simply
     * been starved (ChatSessionMappingTest.overBudgetCardThenSendAnywayOverridesOnce proved it, and
     * disabling the job made it pass again). This loop already runs every 700 ms for the whole life
     * of the session, so the check rides on it: no new job, no change to quiescence, and the same
     * bounded cost. Two stages, because one hard timeout gives two minutes of an unchanged spinner
     * and then a failure with nothing in between.
     */
    private fun checkStall() {
        // 2026-12-28 (owner: "how does their streaming button know to stop or wait"). Silence is
        // only evidence of a stall when NOTHING is running. While a tool is executing, or while a
        // retry wait is already open and explained on screen, the clock must not speak: that is
        // Claude's third argument to its stall detector, and OpenHands' pattern-not-clock rule.
        if (!StallPolicy.mayCount(ui.value.runningTool, pausedSinceMs > 0L)) return
        val now = System.currentTimeMillis()
        val live = attempts.current()
        if (live != null && !live.finished && !live.sealed) {
            val silent = live.watchdog.silentForMs(now)
            if (StallPolicy.softDue(silent, live.stallNoted)) {
                live.stallNoted = true
                ui.value = ui.value.copy(rows = StallNotice.apply(ui.value.rows, StallNotice.softText(silent)))
            }
            if (live.watchdog.expired(now)) onAttemptStalled(live, silent)
            return
        }
        // G95: a LATER request in the same turn has no attempt of its own, so the branch above used
        // to return here and nothing ever fired. The turn's request clock is the witness for every
        // request, and the same two edges apply: one soft row, then the hard stop.
        if (!requestInFlight || requestSilentSince <= 0L) return
        val silent = now - requestSilentSince
        if (StallPolicy.softDue(silent, requestStallNoted)) {
            requestStallNoted = true
            ui.value = ui.value.copy(rows = StallNotice.apply(ui.value.rows, StallNotice.softText(silent)))
        }
        // 2026-12-28 (owner: "it doesn't reply and when it does it takes time and by then the
        // streaming button may have long been off"). This used to CANCEL the request at the hard
        // edge, so a provider that was simply thinking lost its work and the turn closed while the
        // answer was still coming. Codex has no progress timer at all: the HTTP client's own idle
        // read timeout is the only bound (ChatTransport.kt:43, "readTimeout is the MAX IDLE between
        // bytes", 120s), and its expiry arrives as a real transport error through the retry ladder.
        // We already have that timeout, so the second, invented kill is gone. The soft row stays.
    }

    /** G95: the request clock's three writers. One place each, so no request can miss its clock. */
    private fun markRequestIssued() {
        requestSilentSince = System.currentTimeMillis()
        requestStallNoted = false
        requestInFlight = true
        ChatTrace.record("request", "issued", true, "provider=" + selection.value.providerId + " model=" + selection.value.modelId)
        // Codex flips startup_complete once the conversation is live; the first issued request is
        // that moment for us, so warnings stop coalescing into one cell from here on.
        startupComplete = true
    }

    private fun markRequestProgress() {
        if (requestInFlight) requestSilentSince = System.currentTimeMillis()
    }

    private fun markRequestDone() {
        requestInFlight = false
        requestSilentSince = 0L
        requestStallNoted = false
    }

    /**
     * G95: the hard edge of the request clock. Same visible outcome as onAttemptStalled (one card,
     * the row removed, the fact logged, the turn closed) because the reader must not be able to tell
     * which request of the turn went quiet - only that it did.
     */
    private fun onRequestStalled(silentMs: Long) {
        // G107's shape: the hard edge no longer cancels the request and no longer closes the turn.
        // The transport's own read timeout ends the request, and the error it raises is what the
        // retry ladder handles (Codex: responses_retry.rs:144-145 returns the error instead of
        // inventing a second clock). What stays here is bookkeeping only - the log line, disarming
        // this clock so it cannot fire on every tick, and clearing the transient stall row so it
        // cannot outlive its moment. Nothing is cancelled, nothing is closed.
        ChatTrace.record("request", "silent", false, "no bytes for " + silentMs + "ms")
        markRequestDone()
        ui.value = ui.value.copy(rows = StallNotice.apply(ui.value.rows, null))
        runCatching {
            com.codespace.ide.agent.CopilotDiag.record(
                com.codespace.ide.agent.CopilotDiag.Kind.STREAM_STALLED,
                selection.value.providerId, true, "request silent " + silentMs + "ms",
            )
        }
        // G96 (2026-12-28). WHAT THIS USED TO DO, and why it was the "stops mid turn" bug: it closed
        // the turn with a card and never cancelled the request, so the work stopped and the request
        // was left running. Codex does the opposite with the same silence: the stream reader raises
        // `ApiError::Stream("idle timeout waiting for SSE")` and the RETRY ladder handles it, inside
        // the same turn, resetting the idle clock each attempt. That is what happens here now.
        //
        // The request is cancelled first, so the old collect cannot deliver text into the retry.
        val attempt = attempts.current()
        attempt?.cancelRequested = true
        attempt?.job?.cancel()
        val err = com.codespace.ide.engine.ChatError.Network(
            "no output for " + StallNotice.duration(silentMs) + " (stream stalled)",
        )
        val retry = com.codespace.ide.engine.ErrorShape.autoRetry(
            err = err,
            attempt = autoRetryAttempt + 1,
            // 2026-12-31: the provider's own ceiling (Codex model-provider-info), not a constant 5.
            maxRetries = com.codespace.ide.chat.provider.ProviderCatalogue
                .byId(selection.value.providerId)?.effectiveStreamMaxRetries()
                ?: com.codespace.ide.engine.ErrorShape.DEFAULT_MAX_RETRIES,
            retryAfterSec = null,
            previousDelayMs = autoRetryDelayMs,
        )
        if (retry.allowed) {
            autoRetryAttempt = retry.attempt
            autoRetryDelayMs = com.codespace.ide.engine.ErrorShape.nextConnectionDelay(retry.delayMs)
            showReconnectNotice(retry.notice, retry.detail)
            runCatching {
                com.codespace.ide.agent.CopilotDiag.record(
                    com.codespace.ide.agent.CopilotDiag.Kind.RETRY_SCHEDULED,
                    selection.value.providerId, true,
                    "stall: " + retry.notice + " in " + retry.delayMs + "ms",
                )
            }
            endStream(requestGate.current, closesTurn = false)
            scope.launch {
                kotlinx.coroutines.delay(retry.delayMs)
                autoRetryNow()
            }
            return
        }
        // Retries are spent: this is the one place the turn ends on a stall, and it ends visibly.
        showReconnectNotice(null)
        appendRow(ChatRowModel.InfoNote(StallNotice.hardText(silentMs), ChatRowModel.NoticeKind.ENGINE_NOTICE))
        endStream(requestGate.current, closesTurn = true, error = StallNotice.hardText(silentMs))
    }

    /**
     * G35: publish one turn event onto the channel. Codex's equivalent is `send_event` for
     * TurnStarted / TurnComplete / TurnAborted; everything downstream (the ledger line, the turn
     * profile, any future consumer) is a subscriber.
     */
    private fun publishTurn(event: TurnEvent) {
        // 2026-12-29: the chat channel now carries the turn's own terminal record, so the Output
        // tab can say when a turn opened, how it ended and why without anyone guessing.
        ChatTrace.turn(event)
        turnBus.publish(event)
    }

    /** Publish several events in order (a REPLACED abort followed by a Started). */
    private fun publishTurn(events: List<TurnEvent>) {
        events.forEach { publishTurn(it) }
    }

    /**
     * Subscriber 1: the diagnostic ledger. One line per event, with the turn's own id and the
     * caller's id beside it, so a device run can say when a turn opened and how it ended.
     */
    private fun recordTurnEvent(event: TurnEvent) {
        runCatching {
            val (name, detail) = when (event) {
                is TurnEvent.Started ->
                    // 2026-12-28 (owner: "a new chat ... continued the work from the last session
                    // which is a big leak"). Every turn line now names the CONVERSATION it ran in, so
                    // a leak is provable from a log instead of inferred: two chats that share a
                    // transcript, a goal or a plan board show the same id here.
                    "TURN_STARTED" to "turn=" + event.turnId.take(8) +
                        " conv=" + conversationId +
                        " client=" + (event.clientTurnId ?: "-")
                is TurnEvent.Completed ->
                    "TURN_COMPLETED" to "turn=" + event.turnId.take(8) +
                        " client=" + (event.clientTurnId ?: "-") +
                        " ms=" + event.durationMs +
                        " ttft=" + (event.timeToFirstTokenMs?.toString() ?: "-") +
                        " idle=" + event.idleCause.name.lowercase() +
                        (event.error?.let { " error=" + it.take(120) } ?: "")
                is TurnEvent.Aborted ->
                    "TURN_ABORTED" to "turn=" + event.turnId.take(8) +
                        " client=" + (event.clientTurnId ?: "-") +
                        " reason=" + event.reason.name.lowercase() +
                        " ms=" + event.durationMs +
                        " idle=" + event.idleCause.name.lowercase()
            }
            com.codespace.ide.agent.CopilotDiag.record(
                kind = com.codespace.ide.agent.CopilotDiag.Kind.SESSION,
                name = name,
                ok = event.idleCause != TurnIdleCause.FAILED,
                detail = detail,
            )
        }
    }

    /**
     * Subscriber 2: the turn profile. Codex records the same thing at the end of its run
     * (record_terminal_turn_profile, core/src/tasks/mod.rs:915). Persisted, so "why did that turn
     * feel slow" is answerable after the fact rather than only while it happens.
     */
    private fun recordTurnProfile(event: TurnEvent) {
        val ctx = appContext ?: return
        runCatching {
            // 2026-12-24: the instrument file sink is attached here, where the profile sink already
            // gets a Context, so the numbers survive a restart without a second app-start hook.
            com.codespace.ide.diagnostics.Otel.attach(ctx.filesDir)
            TurnProfiles.of(event)?.let { profile ->
                TurnProfiles.append(java.io.File(ctx.filesDir, TurnProfiles.FILE), profile)
            }
        }
    }

    private fun performEndStream(gen: Int, closesTurn: Boolean, error: String?) {
        // The continuation line lives only while the continuation does.
        SilentContinuation.ended()
        // G33: the turn closes here or it does not close at all. A request finishing inside a turn
        // arrives with closesTurn = false, so a tool round can no longer end the turn's sign.
        //
        // G34: and it closes by publishing the terminal event, chosen the way Codex chooses: a
        // failed turn is a TurnComplete carrying the error, while Stop is a TurnAborted.
        if (closesTurn) {
            val finish = lastFinish
            val aborted = finish == com.codespace.ide.engine.FinishReason.CANCELLED
            val openTurn = turnLifecycle.currentTurnId
            if (openTurn != null) {
                val event = if (aborted) {
                    turnLifecycle.abort(openTurn, TurnAbortReason.INTERRUPTED, error)
                } else {
                    turnLifecycle.complete(
                        turnId = openTurn,
                        lastAgentMessage = null,
                        error = error,
                        timeToFirstTokenMs = ui.value.firstDeltaMs.takeIf { it > 0L },
                    )
                }
                event?.let { publishTurn(it) }
            }
        }
        val attempt = attempts.of(gen)
        attempt?.let { it.finished = true; it.watchdog.disarm() }
        // G96 (2026-12-28): closing a stream used to leave the request itself running, so a stop, a
        // stall give-up or an error could still be followed by text arriving from a request nobody
        // wanted. A real close cancels it. A request that ended on its own terms is already done, so
        // this is a no-op there.
        if (closesTurn) attempt?.job?.cancel()
        // G3 (2026-12-19): a turn that FAILED or was cut off left its reply row blinking with no
        // marker, so a dead stream looked like it was still arriving. Those two verdicts settle the
        // row: cursor off, "cut off" said under the text, which is what a reopened transcript
        // already shows for the same reply. Stop is deliberately NOT included - a cancelled partial
        // keeps its live cursor, which ChatSessionMappingTest pins.
        if (lastFinish == com.codespace.ide.engine.FinishReason.FAILED ||
            lastFinish == com.codespace.ide.engine.FinishReason.INTERRUPTED
        ) {
            runCatching {
                val rows = ui.value.rows
                val settled = settleOpenReplies(rows)
                if (settled != rows) ui.value = ui.value.copy(rows = settled)
            }
        }
        // OWNER FIX (2026-11-28): the indicator used to be cleared only AFTER the exactly-once
        // claim. A tool round reuses the send's generation, so its continuation reached a claim
        // that was already taken and returned before clearing: the spinner stayed on for the rest
        // of the session and every later send looked like a duplicate. Clearing is idempotent and
        // is guarded by ownership, not by the claim; the claim still governs the rest.
        val ownsIndicator = attempt == null || attempts.current() === attempt
        if (TurnLiveness.mayClearIndicator(
                turnOpen = turnOpen,
                turnActive = turnJob?.isActive == true,
                owned = ownsIndicator,
            ) && ui.value.streaming
        ) {
            ui.value = ui.value.copy(streaming = false, stopping = false)
        }
        continuationInFlight = false
        attempt?.claimFinalization()
    }

    internal fun appendNotice(text: String) {
        appendRow(ChatRowModel.InfoNote(text))
    }

    private fun appendRow(row: ChatRowModel) {
        // OWNER FIX (2026-11-28): a note with no text is not a message. It still painted a
        // surfaceAlt chip, which is a grey bar with nothing in it. No call site may produce one.
        if (com.codespace.ide.chat.ui.ChatRowGuard.isBlankNote(row)) return
        // PROJECT EIGHT 8.53 (catalog 85 wiring): Redaction existed and nothing used it. A provider
        // error can echo the request back, and a request can contain a key. Every failure row
        // passes through this one function, so this is the place that guarantees a key never
        // reaches the screen - rather than each of the failure sites remembering to scrub.
        val safe = if (row is ChatRowModel.Failed)
            row.copy(detail = com.codespace.ide.engine.Redaction.sanitize(row.detail))
        else row
        // 2026-12-28 (owner): the grey notice box is gone from every mode, so the fact it carried is
        // written HERE, once, as it arrives. Nothing is lost and nothing is drawn over his work.
        if (safe is ChatRowModel.InfoNote && safe.kind != ChatRowModel.NoticeKind.WORK_STEP) {
            runCatching {
                com.codespace.ide.agent.CopilotDiag.record(
                    com.codespace.ide.agent.CopilotDiag.Kind.RETRIEVAL,
                    selection.value.providerId, false,
                    "notice(" + safe.kind.name.lowercase() + "): " + safe.text,
                )
            }
        }
        ui.value = ui.value.copy(rows = ui.value.rows + listOf(safe))
    }

    private fun onEvent(
        ev: EngineEvent,
        cfg: EngineConfig,
        slotName: String,
        userText: String,
        attachments: List<com.codespace.ide.engine.ChatAttachment>,
        confirmOverBudget: Boolean,
        gen: Int = 0,
    ) {
        // Area 5: an event that belongs to a request which is no longer current is DROPPED here,
        // before it can touch rows, tool calls or the buffer. This is what stops a stopped or
        // replaced stream from appending to a newer answer.
        if (requestGate.stale(gen)) return
        // STAGE 6 (Checkpoint 0.5): the ledger used to be asked about whichever execution was
        // active when the event arrived, so a late event from A could be judged by B's state.
        // The attempt that owns this generation carries its own execution id.
        val eventExecId = attempts.of(gen)?.execId ?: activeExecId
        if (delivery.isCancelled(eventExecId)) return
        when (ev) {
            is EngineEvent.Usage -> {
                tokens.onUsage(ev.inputTokens, ev.outputTokens)
                // D6 (2026-12-20): the rollout's own ledger, weighted the way Codex weighs it.
                com.codespace.ide.agent.RolloutBudget.onUsage(
                    conversationId, ev.inputTokens, ev.outputTokens,
                )
                // E8 (2026-12-20): the task's own counters, persisted, owner-facing only.
                appContext?.let {
                    com.codespace.ide.agent.TaskCounters.noteUsage(
                        it, conversationId, ev.inputTokens, ev.outputTokens,
                    )
                }
            }
            is EngineEvent.Delta -> {
                streamBuf.append(ev.text)
                // STAGE 2: the row shows only what the filter has released, so a protocol
                // fragment that is still arriving can never be painted as assistant prose.
                val text = streamFilter.accept(ev.text).let { fresh ->
                    if (fresh.isEmpty()) streamBufVisible else RetryPrefix.merge(streamBufVisible, fresh)
                }
                streamBufVisible = text
                // Keepalives, usage-only frames and re-sent identical chunks are silence.
                attempts.current()?.let { live ->
                    live.watchdog.noteProgress(System.currentTimeMillis())
                    markRequestProgress()
                    if (live.stallNoted) {
                        live.stallNoted = false
                        ui.value = ui.value.copy(rows = StallNotice.apply(ui.value.rows, null))
                    }
                    // First visible text ends the wait, and any retry wait since the last delta is
                    // banked so the elapsed clock never counts it as work (Claude's totalPausedMsRef).
                    if (ui.value.awaitingFirstWord || pausedSinceMs > 0L) {
                        val banked = if (pausedSinceMs > 0L) System.currentTimeMillis() - pausedSinceMs else 0L
                        pausedSinceMs = 0L
                        ui.value = ui.value.copy(
                            awaitingFirstWord = false,
                            pausedMs = ui.value.pausedMs + banked,
                        )
                    }
                }
                // The connection answered, so the state the notice described has ended.
                showReconnectNotice(null)
                // STAGE 4: paint only when it is worth painting. See the field comment above.
                val nowMs = System.currentTimeMillis()
                val due = nowMs - lastPublishMs >= publishIntervalMs ||
                    text.length - lastPublishLen >= publishChars
                if (due) {
                    lastPublishMs = nowMs
                    lastPublishLen = text.length
                    val st = ui.value
                    val rowsNow = st.rows
                    // G2 (2026-12-19, owner: "duplicate replies ... it has become rampant").
                    // The growing row was updated only when it happened to be the LAST row. Anything
                    // appended after it (a tool card, a notice, a sources row) made the next chunk
                    // append a SECOND answer row, which is one turn showing two bubbles. The row is
                    // now found by its replyId wherever it sits, so it grows in place. PROGRESS rows
                    // are excluded: that narration is work and lives in the tree, never here.
                    val rows = ReplyRowPlacement.extend(
                        rowsNow, text, replyId, System.currentTimeMillis(),
                    )
                    ui.value = st.copy(rows = rows,
                        firstDeltaMs = if (st.firstDeltaMs == 0L) nowMs else st.firstDeltaMs)
                }
            }
            is EngineEvent.Truncated -> {
                tokens.endTurn()
                // One line, after the reply, saying what the reader has is partial. The streamed
                // text is untouched: a cut answer is still evidence, and deleting it helps nobody.
                val st = ui.value
                ui.value = st.copy(
                    rows = st.rows + listOf(
                        ChatRowModel.InfoNote(ev.visibleText, ChatRowModel.NoticeKind.ENGINE_NOTICE),
                    ),
                )
            }
            is EngineEvent.Completed -> {
                tokens.endTurn()
                if (!ReplyOwnership.mayComplete(gen, lastCompletedGen, !requestGate.stale(gen))) return
                // Area 6: the provider's verdict decides whether this turn may be called
                // finished. A ceiling marks the reply incomplete through the SAME sticky flag
                // that already survives every later save, so a reopen cannot upgrade a cut-off
                // answer into a complete one.
                lastCompletedGen = gen
                lastFinish = ev.finish
                recordTurnTrace(lastFinish.name)
                // 2026-12-17 (owner): the star is "shared by the providers involved in completion of
                // a task", so the turn records who served this reply and the thumbs row reads it back
                // when a rating is given. One provider takes the whole star; two share it.
                runCatching {
                    appContext?.let { c ->
                        com.codespace.ide.chat.ui.RatingProviders.record(
                            c,
                            streamBuf.toString(),
                            listOf(selection.value.providerId),
                        )
                    }
                }
                writeTurnCheckpoint(userText, "completed", ev.finish.name)
                // P4.3: capture before the flag is cleared - only a continuation turn emits here.
                val wasContinuation = continuationInFlight
                continuationInFlight = false
                if (wasContinuation) com.codespace.ide.agent.ContinuationDiag.completed(ev.finish.name)
                _continuationUi.value = continuationStateFor(ev.finish)
                // 2026-12-31 (owner: "the system only shows a limited amount of text per turn"). A
                // reply that stopped at the output limit used to end in silence: the Continue bar that
                // once offered to carry on was removed on his instruction that it lies, so nothing
                // named the reason at all. Codex ends such a turn with an error event that names it
                // ("Incomplete response returned, reason: {reason}", responses_retry.rs:70-81); this
                // is that line as a plain transcript outcome, never a bar and never a grey box.
                if (ev.finish.continuable) {
                    appendRow(
                        ChatRowModel.InfoNote(
                            outputLimitNotice(ev.finish),
                            ChatRowModel.NoticeKind.OUTCOME,
                        ),
                    )
                    // 2027-01-01: asking for the provider's own maximum is only half of "go past the
                    // limit"; the other half is carrying on when a model still stops early. Codex has
                    // no equivalent (an incomplete response is terminal there, responses_retry.rs:70),
                    // so this is his app's own shape, and it is bounded per turn. The turn must be
                    // closed before a continuation can be issued: mayStart refuses while anything is
                    // streaming, so this waits for the close instead of racing it.
                    if (autoContinuations < maxAutoContinuations) {
                        autoContinuations++
                        scope.launch {
                            kotlinx.coroutines.delay(60)
                            continueTurn()
                        }
                    }
                }
                if (!ev.finish.complete) interruptedReplyPending = true
                val st = ui.value
                // Section 6: a finished reply is either an ANSWER or an ACTION request. The
                // decision is pure (AgentToolWire); this only carries it out. The raw
                // <tool> block never reaches the transcript.
                // STAGE 4.8: the ANSWER is appended once per execution, into its own session. A tool
                // round is not an answer, so it must not consume that right - the continuation's own
                // answer still has to be delivered when the tools are done.
                val decision = AgentToolWire.decide(
                    mode,
                    streamBuf.toString(),
                    toolRound + 1,
                    toolsOffered = AgentToolWire.modeRunsTools(mode),
                    turnContext = turnContext.toList(),
                    lastToolFailed = lastToolFailed,
                    // I4/B1 (2026-12-19, owner: "I don't want any limits for mine"): the plan is
                    // STATE, so it is read from the board itself and not from a flag that only lived
                    // for one turn. A plan the model wrote three turns ago and never finished still
                    // blocks "done", which is what makes the board binding rather than decorative.
                    // The refusal stays once-per-turn, and AgentToolWire tells the model the honest
                    // way out: finish the steps, or update the board if the plan no longer applies.
                    openPlanSteps = com.codespace.ide.agent.PlanContext.openSteps(appContext, conversationId),
                    // 2026-12-25: and the steps it marked done whose tool actually failed, so a
                    // recorded mark is never mistaken for a verified outcome.
                    // 2027-01-01: what the research tool recorded as still missing, CONSUMED here so
                    // it can never leak into a later turn. State, not a sentence the model must obey.
                    researchFollowUps = com.codespace.ide.agent.research.ResearchOutcome
                        .take()?.followUps.orEmpty(),
                    unsupportedDoneSteps = appContext?.let { ctx ->
                        com.codespace.ide.agent.PlanEvidence.unsupported(
                            com.codespace.ide.chat.ThinkingTreeStore.load(ctx, projectId, conversationId),
                        ).map { it.label }
                    }.orEmpty(),
                )
                // OWNER RULE (2026-11-28): name the verdict on every turn, so the next device run
                // says whether the model produced no call, produced one that was masked, or one
                // that was refused. Counts only, never content.
                runCatching {
                    com.codespace.ide.agent.CopilotDiag.record(
                        kind = com.codespace.ide.agent.CopilotDiag.Kind.TOOL_END,
                        name = "TOOL_DECISION",
                        // 2027-01-01: Codex's rule. A turn is unsuccessful only when it carries an
                        // error (protocol.rs:2534-2537). An answer is a success; the old
                        // `decision is Run` logged every answer as FAILED, which is what made the
                        // copilot invent a token cap when it read its own diagnostics.
                        ok = AgentToolWire.decisionSucceeded(decision),
                        detail = AgentToolWire.describeDecision(
                            mode.name, AgentToolWire.modeRunsTools(mode), streamBuf.toString(), decision,
                        ),
                    )
                }
                // STAGE 4.8: an ANSWER is delivered once per execution, into its own session. A tool
                // round is not an answer, so it must not consume that right - the continuation that
                // follows the tools still has an answer of its own to deliver.
                if (decision is ToolDecision.Answer) {
                    restoreDeliveryOnce()
                    if (!delivery.mayAppendAnswer(eventExecId, deliverySession)) return
                }
                // 2026-12-23 (owner: "Build it fully"): Codex's citation block is stripped from
                // the reply before it becomes a row, and the ids it names are the usage signal -
                // the same protocol Codex parses, adapted to records instead of files.
                val citation = com.codespace.ide.agent.facts.MemoryCitation.parse(
                    when (decision) {
                        is ToolDecision.Answer -> decision.text
                        is ToolDecision.Refused -> decision.visibleText
                        is ToolDecision.WrapUp -> decision.visibleText
                        is ToolDecision.Incomplete -> decision.visibleText
                        else -> ""
                    }
                )
                // A row is not worth a memory write when the context is gone; the ids are recorded
                // only where they can be, never assumed.
                appContext?.let { c ->
                    if (citation.factIds.isNotEmpty()) {
                        runCatching {
                            com.codespace.ide.agent.facts.FactsStore.markUsed(c, citation.factIds)
                        }
                    }
                }
                val shown = citation.text
                // PROGRESS when the turn is about to run tools: that narration is part of the
                // task's work, so it belongs INSIDE the tree. An answer stays a turn-level row.
                // 2026-12-29: one line per decision, so a "no reply" can be told apart from a
                // "reply the panel refused" in the log instead of from memory.
                ChatTrace.decision(
                    decision::class.simpleName ?: "Decision",
                    shown.length,
                    (decision as? ToolDecision.Run)?.calls?.size ?: 0,
                )
                val kind = if (decision is ToolDecision.Run) ChatRowModel.StreamKind.PROGRESS
                else ChatRowModel.StreamKind.ANSWER
                // STAGE 4.8 (found by a runtime test): a continuation re-sends what was already
                // delivered as a prefix, so its answer already CONTAINS the row the transcript holds.
                // Appending left the same opening text on screen twice. The earlier answer row is
                // replaced instead, and an interrupted answer keeps its "cut off" note.
                // STAGE 4.8 follow-up (diagnosed from the real rows): a continuation re-sends the
                // earlier text as a prefix, so its answer already CONTAINS the rows the transcript
                // holds for this turn. Appending left the opening text on screen twice; dropping only
                // the trailing row left the OLDER copy behind. Every answer row of this continuation
                // turn whose text the final answer contains is absorbed into the single row below.
                // STAGE 7 (Checkpoint 0.5): identity, not wording. A row belongs to THIS reply when
                // its replyId matches. Text containment survives only as the fallback for rows
                // written before ids existed, so a genuine earlier answer can no longer be swallowed
                // merely because its wording happens to appear inside a later one.
                val answerRowsOfTurn = st.rows.filterIsInstance<ChatRowModel.AssistantStream>()
                    .filter { it.kind == ChatRowModel.StreamKind.ANSWER && it.text.isNotBlank() }
                val sameReply = answerRowsOfTurn.any { replyId.isNotBlank() && it.replyId == replyId }
                val carried = if (replyId.isNotBlank())
                    sameReply || (continuationTurn &&
                        answerRowsOfTurn.any { it.replyId.isBlank() && shown.contains(it.text.trim()) })
                else continuationTurn && answerRowsOfTurn.any { shown.contains(it.text.trim()) }
                val baseRows = if (carried) {
                    st.rows.filterNot {
                        it is ChatRowModel.AssistantStream && it.kind == ChatRowModel.StreamKind.ANSWER &&
                            it.text.isNotBlank() &&
                            if (replyId.isNotBlank() && it.replyId.isNotBlank()) it.replyId == replyId
                            else shown.contains(it.text.trim())
                    }
                } else st.rows
                // 2026-12-31 (owner: "the timestamps I don't see these at all"). The settled row used
                // to be rebuilt WITHOUT a time, so the clock that the streaming row carried vanished
                // the instant the turn ended, and the day divider, which is derived from the same
                // times, never appeared either. The time of the answer's FIRST chunk is carried here;
                // a genuinely new answer with no earlier row falls back to now, and an absorbed
                // continuation keeps the time it started at.
                // 2026-12-31: the rule lives in AnswerTime so it can be pinned by a test; it is the
                // line that silently dropped the clock when the turn settled.
                val answerStartedAt = AnswerTime.startedAt(
                    st.rows, replyId, carried, System.currentTimeMillis(),
                )
                // 2026-12-28: the answer is stamped with its turn, so the tree is anchored by identity.
                val rows = if (baseRows.lastOrNull() is ChatRowModel.AssistantStream)
                    baseRows.dropLast(1) + listOf(
                        ChatRowModel.AssistantStream(
                            shown, false, kind, replyId, turnId = turnTreeId, atMs = answerStartedAt,
                        ),
                    )
                else baseRows + listOf(
                    ChatRowModel.AssistantStream(
                        shown, false, kind, replyId, turnId = turnTreeId, atMs = answerStartedAt,
                    ),
                )
                val allSources = com.codespace.ide.agent.research.SourceLedger.all()
                val turnSources = if (decision is ToolDecision.Answer && allSources.size > ledgerMark)
                    com.codespace.ide.agent.research.ResearchSources
                        .fromLedger(allSources.drop(ledgerMark)) else emptyList()
                val rowsWithSources =
                    if (turnSources.isEmpty()) rows else rows + listOf(ChatRowModel.Sources(turnSources))
                // PROJECT EIGHT 8.41 (catalog 80 wiring): a claim of success needs evidence, and the
                // evidence is this turn's OWN ledger - a tool that actually ran - never the model's
                // word. Only an ANSWER is checked; progress narration is not a claim. The answer
                // itself is never edited: the note sits beside it, so the user sees both.
                val claimNotice = if (kind != ChatRowModel.StreamKind.ANSWER || !flags.isOn("claim_guard")) emptyList() else {
                    val ids = com.codespace.ide.engine.ClaimGuard.Claim.values()
                        .map { it.id }
                        .filter { evidence.has(it) }
                        .toSet()
                    com.codespace.ide.engine.ClaimGuard.describe(
                        com.codespace.ide.engine.ClaimGuard.unsupported(
                            shown,
                            com.codespace.ide.engine.ClaimGuard.Evidence(ids),
                        ),
                    ).let { note -> if (note.isBlank()) emptyList() else listOf(ChatRowModel.InfoNote(note)) }
                }
                // STAGE 5 (Checkpoint 0.5): a tool handoff ENDS the request but NOT the logical
                // reply, so the indicator must survive it. It used to be switched off here and
                // switched back on inside runTools, and the gap between the two writes is what the
                // reader saw as the spinner blinking off and on mid-turn.
                // G33/G34: the decision IS the turn's fate. A tool round, an empty retry, a
                // wrap-up and a continuation keep the turn open; an answer or a refusal publishes
                // TurnCompleted, which is the event that closes it.
                val continuesTurn = decision is ToolDecision.Run ||
                    decision is ToolDecision.Empty ||
                    decision is ToolDecision.WrapUp ||
                    decision is ToolDecision.Incomplete
                // 2026-12-28 (owner: "I just sent hi and ... didn't give a reply at all"). An answer
                // with no visible text used to end the turn as a blank row that the row guard drops,
                // so the reader got a split-second button and nothing else. Codex carries the reason
                // on the terminal event and keeps a failed turn in the transcript; this does both.
                val silentEnding = if (decision is ToolDecision.Answer)
                    SilentEnding.errorFor(isAnswer = true, visibleText = shown) else null
                if (!continuesTurn) {
                    turnLifecycle.currentTurnId?.let { openTurn ->
                        turnLifecycle.complete(
                            turnId = openTurn,
                            lastAgentMessage = (decision as? ToolDecision.Answer)?.text,
                            error = silentEnding,
                            timeToFirstTokenMs = ui.value.firstDeltaMs.takeIf { it > 0L },
                        )?.let { publishTurn(it) }
                    }
                }
                val endingRows = if (silentEnding == null) rowsWithSources + claimNotice else
                    // The blank answer row is dropped and the verdict takes its place, so the last
                    // thing on screen is a reason the reader can act on.
                    rowsWithSources.filterNot { it is ChatRowModel.AssistantStream && it.text.isBlank() } +
                        claimNotice + listOf(SilentEnding.row())
                ui.value = st.copy(
                    rows = endingRows,
                    streaming = TurnLiveness.indicatorWanted(turnOpen),
                )
                // PHASE 2: the turn is genuinely over, so the queue may advance. Only here.
                drainQueueAfterTurn()
                when (decision) {
                    // 2026-11-05: a panel that asked a question (Source Control's commit message)
                    // takes the answer back. Only a real ANSWER qualifies - a tool round is not a
                    // reply to anyone, and delivering mid-loop would hand over half a turn.
                    is ToolDecision.Answer -> {
                        // OWNER FIX (2026-11-29): the model wrote a call but it was not executed
                        // (masked as documentation, or an echo of context). That used to end the
                        // turn in silence, which reads as "it stopped". Now the reader is told,
                        // with the one thing they can do about it.
                        if (decision.text.contains("<tool_call")) {
                            appendRow(
                                ChatRowModel.InfoNote(
                                    "A tool call was written in that reply but not run: it appeared " +
                                        "inside a code block or repeated text, which is treated as " +
                                        "documentation. Ask again without a code block to run it.",
                                ),
                            )
                        }
                        ChatHandoff.deliverAnswer(decision.text)
                        // 2026-12-25 (owner: "Codex's shape implement it"). Codex never asks the
                        // model to keep going: an ACTIVE goal starts the next turn itself, on idle
                        // (ext/goal/src/runtime.rs:443 continue_if_idle). This is that door, and it
                        // is the mechanism that replaces the anchor sentence I had written instead.
                        val goalDir = appContext?.filesDir
                        val openGoal = if (goalDir == null) null
                        else com.codespace.ide.agent.GoalContext.load(goalDir, conversationId)
                        if (goalDir != null && openGoal != null) {
                            // Usage first (it can end the goal at its budget), then the no-progress
                            // run, exactly the order Codex's accounting and turn-stop evaluation use.
                            val chars = decision.text.length + if (toolRound > 0) 2_000 else 0
                            val spent = (chars / 4).toLong()
                            val secs = ((System.currentTimeMillis() - goalTurnStartedAt) / 1000L)
                                .coerceAtLeast(0L)
                            val afterUse = com.codespace.ide.agent.GoalContext.addUsage(
                                goalDir, conversationId, spent, secs,
                            )
                            val afterTurn = com.codespace.ide.agent.GoalContext.afterTurn(
                                goalDir, conversationId, madeProgress = toolRound > 0,
                            )
                            // 2026-12-27: the board is the evidence and the goal is the verdict, so
                            // a goal cannot stay active over a finished board or claim complete over
                            // an open one. Codex keeps the two independent and lets them drift.
                            val board = com.codespace.ide.agent.PlanContext.boardText(appContext, conversationId)
                            // The idle nudge needs one number and one flag, published with the turn
                            // so the panel can say what is still open without reading the board.
                            runCatching {
                                ui.value = ui.value.copy(
                                    openSteps = com.codespace.ide.agent.TodoBoard.openSteps(board),
                                    goalActive = (afterTurn ?: afterUse ?: openGoal).isActive,
                                )
                            }
                            val base = afterTurn ?: afterUse ?: openGoal
                            val reconciled = com.codespace.ide.agent.goal.GoalBoard.reconcile(base, board)
                            val goal: com.codespace.ide.agent.goal.ThreadGoal =
                                if (reconciled === base) base
                                else com.codespace.ide.agent.GoalContext
                                    .saveAndReturn(goalDir, conversationId, reconciled) ?: base
                            val budget = goal.tokenBudget
                            if (budget != null && goal.spentFraction() >= 0.8f &&
                                openGoal.spentFraction() < 0.8f && !goal.isTerminal
                            ) {
                                appendRow(ChatRowModel.InfoNote(
                                    "Goal budget: " + (goal.spentFraction() * 100).toInt() + "% used (" +
                                        goal.tokensUsed + " of " + budget + " tokens). It keeps " +
                                        "working until the budget runs out.",
                                    ChatRowModel.NoticeKind.WORK_STEP,
                                ))
                            }
                            if (goal.status == com.codespace.ide.agent.goal.ThreadGoal.BUDGET_LIMITED &&
                                openGoal.status != com.codespace.ide.agent.goal.ThreadGoal.BUDGET_LIMITED
                            ) {
                                // Codex's budget_limit.md: the turn wraps up instead of starting work.
                                appendRow(ChatRowModel.InfoNote(
                                    "Goal budget reached (" + goal.tokensUsed + " of " + budget +
                                        " tokens). Wrapping up this goal.",
                                    ChatRowModel.NoticeKind.WORK_STEP,
                                ))
                                attemptSend(
                                    internalCfg(
                                        cfg,
                                        com.codespace.ide.agent.goal.GoalContinuation.budgetLimit(goal),
                                    ),
                                    slotName,
                                    com.codespace.ide.agent.goal.GoalContinuation.budgetLimit(goal),
                                    emptyList(), confirmOverBudget, gen, internal = true,
                                )
                            } else if (mode != ChatMode.ASK &&
                                com.codespace.ide.agent.goal.ThreadGoal.shouldContinue(
                                    goal, toolsAvailable = true, liveThread = true,
                                )
                            ) {
                                // One continuation turn, carrying Codex's own continuation prompt.
                                appendRow(ChatRowModel.InfoNote(
                                    "Goal still active: continuing toward it.",
                                    ChatRowModel.NoticeKind.WORK_STEP,
                                ))
                                attemptSend(
                                    internalCfg(
                                        cfg,
                                        com.codespace.ide.agent.goal.GoalContinuation.continuation(goal),
                                    ),
                                    slotName,
                                    com.codespace.ide.agent.goal.GoalContinuation.continuation(goal),
                                    emptyList(), confirmOverBudget, gen, internal = true,
                                )
                            } else if (goal.status == com.codespace.ide.agent.goal.ThreadGoal.BLOCKED &&
                                openGoal.status != com.codespace.ide.agent.goal.ThreadGoal.BLOCKED
                            ) {
                                appendRow(ChatRowModel.InfoNote(
                                    "Goal blocked after " +
                                        com.codespace.ide.agent.goal.ThreadGoal.BLOCKED_AUDIT_TURNS +
                                        " turns without progress. It stays blocked until you resume " +
                                        "it or the blocker changes.",
                                    ChatRowModel.NoticeKind.WORK_STEP,
                                ))
                            }
                        }
                    }
                    is ToolDecision.Refused -> appendRow(
                        ChatRowModel.InfoNote(decision.reason, ChatRowModel.NoticeKind.WORK_STEP),
                    )
                    is ToolDecision.Run -> {
                        // 2026-12-25: a tool round IS progress, so the silent-stop run starts over.
                        silentStopsWithoutProgress = 0
                        val pollOnlyBatch = decision.calls.isNotEmpty() &&
                            decision.calls.all { AgentToolWire.isPollTool(it.name) }
                        if (pollOnlyBatch) pollRoundsInTurn++ else pollRoundsInTurn = 0
                        runTools(decision.calls, cfg, slotName, confirmOverBudget, gen)
                        // A poll costs no step but it does cost a whole prompt, so a stuck loop is
                        // bounded here: the last result stays on screen, the turn ends truthfully,
                        // and nothing claims the command stopped.
                        if (pollOnlyBatch && PollBudget.exhausted(pollRoundsInTurn)) {
                            appendRow(
                                ChatRowModel.InfoNote(
                                    PollBudget.EXHAUSTED_NOTE,
                                    ChatRowModel.NoticeKind.WORK_STEP,
                                ),
                            )
                            endStream(gen)
                            return
                        }
                    }
                    is ToolDecision.Empty -> {
                        ChatTrace.record("reply", "empty", false, "the model returned no text; retries so far=" + emptyReplyRetries)
                        // One retry, then the truth. A silent empty reply read as "it stopped".
                        if (emptyReplyRetries < 1) {
                            emptyReplyRetries++
                            // 2026-12-07 (owner video, grey box): this is true for one request and
                            // wrong as soon as the retry works, yet it stayed in the transcript as a
                            // permanent grey card. It is process, not an outcome, so it is a work step
                            // and lives in the turn's tree. The twice-in-a-row message below IS an
                            // outcome the owner must act on, so that one keeps its card.
                            appendRow(ChatRowModel.InfoNote(
                                "The model returned an empty reply for that step. Asking once more.",
                                ChatRowModel.NoticeKind.WORK_STEP,
                            ))
                            attemptSend(
                                cfg, slotName, EMPTY_REPLY_NUDGE, emptyList(), confirmOverBudget, gen,
                            )
                        } else {
                            // 2026-12-28 (owner: "the no reply for previous message stuff is so
                            // annoying and since others don't have it I don't want it"). The notice
                            // is gone. An unsuccessful turn ends as the turn's own verdict, carrying
                            // its reason, which is Codex's shape: one terminal event, no advice row.
                            endStream(gen, error = SilentEnding.DETAIL)
                        }
                    }
                    is ToolDecision.WrapUp -> {
                        // One final request with tools withheld: work already done becomes an
                        // answer instead of being thrown away at the ceiling.
                        if (!wrapUpSpent) {
                            wrapUpSpent = true
                            appendRow(ChatRowModel.InfoNote(decision.note, ChatRowModel.NoticeKind.WORK_STEP))
                            attemptSend(
                                internalCfg(cfg.copy(toolDeclarations = emptyList()), WRAP_UP_PAYLOAD),
                                slotName, WRAP_UP_PAYLOAD, emptyList(), confirmOverBudget, gen,
                                internal = true,
                            )
                        } else {
                            appendRow(ChatRowModel.InfoNote(
                                "Reached the step ceiling and the summary round produced no text. " +
                                    "Send again to continue.",
                                ChatRowModel.NoticeKind.WORK_STEP,
                            ))
                            endStream(gen)
                        }
                    }
                    is ToolDecision.Incomplete -> {
                        // A completion declared over a failed step is not accepted once. The second
                        // declaration is: a model that still says done after being told what failed
                        // has been heard, and looping it would be the worse failure.
                        appendRow(ChatRowModel.InfoNote(decision.reason, ChatRowModel.NoticeKind.WORK_STEP))
                        // 2026-12-25: two rules, because they are two different silences.
                        // A DECLARED completion over a failed step is heard once, then accepted.
                        // A silent stop is not a declaration at all: it continues for as long as
                        // the turn is making progress, and ends only after a run of silences with
                        // nothing produced in between. Codex simply keeps going here; this is the
                        // same outcome without an unbounded loop.
                        // 2027-01-01 (owner: "the stuck still happens"). A repeat is not progress.
                        // If the continuation answers with materially the same words, asking again
                        // buys nothing, so the turn ends now with the open-steps line below instead
                        // of spending the rest of the run invisibly.
                        val repeated = decision.silentStop &&
                            SilentContinuation.isRepeat(lastSilentReply, decision.visibleText)
                        if (decision.silentStop) lastSilentReply = decision.visibleText
                        val allowed = if (decision.silentStop) {
                            silentStopsWithoutProgress < SILENT_STOP_RUN && !repeated
                        } else {
                            incompleteDeclarations < 1
                        }
                        if (allowed) {
                            if (decision.silentStop) {
                                silentStopsWithoutProgress++
                                SilentContinuation.began(silentStopsWithoutProgress, SILENT_STOP_RUN)
                            } else incompleteDeclarations++
                            // I4: the nudge carries the model's own open steps, so the second
                            // attempt knows exactly what "done" was missing.
                            val open = com.codespace.ide.agent.PlanContext.openSteps(appContext, conversationId)
                            val nudge = if (decision.silentStop && open.isEmpty()) SILENT_STOP_NUDGE
                            else if (decision.silentStop) "Your last reply stopped without finishing, " +
                                "and the plan you wrote still has these steps open: " +
                                open.joinToString("; ") + ". Do them now, or mark each one on the " +
                                "board and say in one line which is blocked and why. Do not stop " +
                                "again without saying which steps are left."
                            else if (open.isEmpty()) INCOMPLETE_NUDGE
                            else "You declared the task complete, but the plan you wrote still has " +
                                "these steps open: " + open.joinToString("; ") + ". Do them now, or " +
                                "mark each one on the board and say in one line which is blocked and " +
                                "why. Do not declare complete again until the board is finished or " +
                                "the blocked step is named."
                            attemptSend(
                                internalCfg(cfg, nudge), slotName, nudge, emptyList(),
                                confirmOverBudget, gen, internal = true,
                            )
                        } else {
                            // It stopped again and again with nothing produced in between. Say so
                            // plainly, with the steps still open, instead of a turn that just ends.
                            val open = com.codespace.ide.agent.PlanContext.openSteps(appContext, conversationId)
                            appendRow(ChatRowModel.InfoNote(
                                if (open.isEmpty()) {
                                    "The copilot stopped without finishing and had nothing left to " +
                                        "do in this turn. Send a message to carry on."
                                } else {
                                    "The copilot stopped without finishing. Still open: " +
                                        open.joinToString("; ") + ". Send a message to carry on " +
                                        "from here."
                                },
                                ChatRowModel.NoticeKind.WORK_STEP,
                            ))
                            if (decision.visibleText.isNotBlank()) {
                                ChatHandoff.deliverAnswer(decision.visibleText)
                            }
                            endStream(gen)
                        }
                    }
                }
            }
            is EngineEvent.Failed -> {
                tokens.endTurn()
                // The continuation never produced a Completed event; without this the flag would
                // stay set and Continue would be refused for the rest of the session.
                val wasContinuation = continuationInFlight
                endStream()
                if (wasContinuation) {
                    com.codespace.ide.agent.ContinuationDiag.failed(ev.error.javaClass.simpleName)
                }
                _continuationUi.value = ContinuationState.CONTINUATION_FAILED
                val err = ev.error
                // 2026-12-17: a failure is a recorded OUTCOME, not an interrupted process. Without
                // this, an unfinished reply plus an error card was indistinguishable from an app
                // kill, so reopening the panel replayed the request the provider had just refused.
                lastFinish = com.codespace.ide.engine.FinishReason.FAILED
                recordTurnTrace(com.codespace.ide.engine.FinishReason.FAILED.name)
                // The failure card shortens the provider's own words to fit (ChatError.detail
                // cuts at 120 chars), so the COMPLETE body was readable nowhere. Output is where
                // VS Code puts it, and the "chat" channel is already offered by that panel's
                // filter, so the full facts land there. Wrapped: a logging fault must never
                // replace the failure the owner is already being shown.
                runCatching {
                    val f = err.facts
                    com.codespace.ide.diagnostics.AppOutputLog.log(
                        if (f != null) f.outputLine()
                        else "provider error (no body was read): " + err.userVerdict,
                        "chat",
                    )
                }
                writeTurnCheckpoint(userText, "failed", "", listOf(err.userVerdict))
                // F3 (2026-12-20): the provider refused the request as too large. Codex never
                // retries an oversized request as-is, and it does not dead-end either: it compacts
                // and sends the smaller one. This is the same move with the history modes the
                // engine already has, announced in the tree, and done at most once per turn.
                val smallerHistory = if (com.codespace.ide.engine.ContextReduction.canReduce(err) &&
                    contextReductions < 1
                ) com.codespace.ide.engine.ContextReduction.next(cfg.historyMode) else null
                if (smallerHistory != null) {
                    contextReductions++
                    appendRow(ChatRowModel.InfoNote(
                        com.codespace.ide.engine.ContextReduction.note(cfg.historyMode, smallerHistory)))
                    retryPrefixText = streamBufVisible
                    attemptSend(
                        cfg.copy(historyMode = smallerHistory),
                        slotName, userText, attachments, confirmOverBudget, gen,
                    )
                    return
                }
                // WP6: OPT-IN key failover on auth/credits rejection - visible,
                // never silent, once per stored key, no wraparound.
                val nextSlot: String? = if (err is ChatError.Auth || err is ChatError.OutOfCredits) {
                    if (failoverOptIn()) chooseNextSlot(poolSlotsFor(selection.value.providerId).filter { it !in keySlotsSeen }) else null
                } else null
                if (nextSlot == null && failoverAttempts > 0) {
                    // P4.3: the opt-in failover policy has no further key to try.
                    com.codespace.ide.agent.CopilotDiag.record(
                        com.codespace.ide.agent.CopilotDiag.Kind.RETRY_EXHAUSTED,
                        selection.value.providerId, false, "attempts " + failoverAttempts,
                    )
                }
                if (nextSlot != null) {
                    failoverAttempts++
                    // P4.3: a next stored key was chosen; the dispatch below is the real start.
                    com.codespace.ide.agent.CopilotDiag.record(
                        com.codespace.ide.agent.CopilotDiag.Kind.RETRY_SCHEDULED,
                        selection.value.providerId, true, "attempt " + (failoverAttempts + 1),
                    )
                    keySlotsSeen.add(nextSlot)
                    appendRow(ChatRowModel.InfoNote(
                        "Key rejected - switching to the next stored key (visible, opt-in, not silent)"))
                    val key2 = keyFor(nextSlot)
                    attemptSend(
                        cfg.copy(apiKey = key2 ?: "", keySlotName = nextSlot),
                        nextSlot, userText, attachments, confirmOverBudget, gen,
                    )
                    return
                }
                // Owner ruling 2026-11-01: no automatic retry ladder, no invented wait cap.
                // VS Code's chat has neither - it renders the provider's error with a Retry
                // button and resends only when that button is pressed
                // (chatErrorConfirmationPart.ts:79). The wait is whatever the provider said.
                // The already-streamed prefix is kept, so a pressed Retry continues from it.
                retryPrefixText = streamBufVisible
                // 2026-12-25 (owner: "Cover all the gaps with codex's shape fully"). Codex retries
                // the request itself and says so - "Reconnecting... n/max" - instead of handing the
                // reader a dead end. The decision is pure and tested; a terminal outcome (a refused
                // request, a spend ceiling, a policy refusal, a provider that already answered) is
                // never retried, because a new generation cannot repair it and would be billed
                // twice for the same answer.
                val retry = com.codespace.ide.engine.ErrorShape.autoRetry(
                    err = err,
                    attempt = autoRetryAttempt + 1,
                    // 2026-12-31: the provider's own ceiling, not a constant 5.
                    maxRetries = com.codespace.ide.chat.provider.ProviderCatalogue
                        .byId(selection.value.providerId)?.effectiveStreamMaxRetries()
                        ?: com.codespace.ide.engine.ErrorShape.DEFAULT_MAX_RETRIES,
                    retryAfterSec = (err as? com.codespace.ide.engine.ChatError.RateLimited)?.retryAfterSec,
                    previousDelayMs = autoRetryDelayMs,
                )
                if (retry.allowed) {
                    autoRetryAttempt = retry.attempt
                    autoRetryDelayMs = com.codespace.ide.engine.ErrorShape
                        .nextConnectionDelay(retry.delayMs)
                    // The counter is a note, not a failure card: the turn is still alive. ONE note:
                    // the next attempt replaces its text instead of adding a fifth box, and a
                    // recovered connection removes it (the attempts stay in CopilotDiag).
                    showReconnectNotice(retry.notice, retry.detail)
                    runCatching {
                        com.codespace.ide.agent.CopilotDiag.record(
                            com.codespace.ide.agent.CopilotDiag.Kind.RETRY_SCHEDULED,
                            selection.value.providerId, true,
                            retry.notice + " in " + retry.delayMs + "ms",
                        )
                    }
                    // G96 (2026-12-28): the retry used to close the turn (endStream's default is
                    // closesTurn = true), and retry() then opened a NEW one. So every reconnect
                    // finished one turn and started another: the turn id changed, the tree
                    // fragmented, the turn-scoped counters reset and the copilot re-derived what to
                    // do from the last message. Codex retries INSIDE the turn (responses_retry.rs),
                    // and so do we now: a retry is a REQUEST event, not a turn event.
                    endStream(gen, closesTurn = false)
                    scope.launch {
                        kotlinx.coroutines.delay(retry.delayMs)
                        autoRetryNow()
                    }
                    return
                }
                // Item 36: the retry verdict is folded INTO the failure card rather than appended
                // as a second row - one error, one card, and the card stays the last row so the
                // failure is still visibly the last thing that happened.
                appendRow(ChatStatusMapping.rowForError(err, ChatFailureAdvice.adviceFor(err)))
                // STAGE 5: through the one finalizer, which also refuses a stale attempt.
                // 2026-12-27 (owner: "the copilot gets stuck and doesn't reply, the button stays").
                // The ladder closes and reopens the turn on every attempt, so the generation that
                // finally gave up is not always the one still open. Finalising the CURRENT
                // generation is what makes the last failure close whatever is open: a card the
                // reader can see, and a composer that stops pretending work is still coming.
                endStream(requestGate.current, closesTurn = true, error = err.toString())
            }
        }
    }
    /**
     * 2026-12-27: the stream has produced no visible character for the watchdog's whole span, so it
     * is dead, not slow. Stop the request and CLOSE THE TURN, because the failure the owner saw was
     * a composer that stayed in the stop state with nothing coming - the transport cannot report
     * this stall (a ':' keepalive resets its byte-idle timeout), so nothing else would have.
     */
    private fun onAttemptStalled(attempt: com.codespace.ide.chat.panel.RequestAttempt, silentMs: Long) {
        attempt.cancelRequested = true
        attempt.finished = true
        attempt.watchdog.disarm()
        attempt.job?.cancel()
        ui.value = ui.value.copy(rows = StallNotice.apply(ui.value.rows, null))
        // 2026-12-28, FOUND BY THE BENCH: this stopped the turn while the request clock retried it, so
        // a silence on a turn's FIRST request - the common case - never reached the retry ladder and
        // the reader watched the turn die. Codex has one outcome for one silence. So does this now.
        onRequestStalled(silentMs)
    }

    /**
     * Batch 2: hand a proposed write to the EXISTING staged-change store.
     *
     * Reuse, not a second mechanism: PendingChangesStore already owns the pending model,
     * the buffer-first base content, the drift check, the in-editor AiReviewStrip, Apply
     * and Discard. This only supplies the missing producer. Scope is set here so the strip
     * (which looks up "activeSessionId ?: default") and the chat agree on the same
     * session, and a project switch cannot leak proposals between projects.
     */
    private fun stageProposal(ctx: android.content.Context, call: ParsedToolCall): String {
        if (call.name == "grep_replace_all") return stageGrepReplace(ctx, call)
        // Wave 1 Group B: a copy is a multi-file write, so in EDIT mode it becomes N proposals -
        // one per text file - through the same store and the same Apply/Discard strip. A binary
        // makes planStagedCopy refuse the whole operation instead of half-writing a tree.
        if (call.name == "copy_path") return stageCopyPath(ctx, call)
        val args = org.json.JSONObject(call.argumentsJson)
        val rawPath = args.optString("path", "")
        val content = args.optString("content", "")
        if (rawPath.isBlank()) return "FAILED: write_file needs a path"
        com.codespace.ide.chat.PendingChangesStore.activeSessionId = projectId
        // 17b: activate() sets the scope AND reloads proposals that survived the last run.
        com.codespace.ide.chat.PendingChangesStore.activate(
            ctx, com.codespace.ide.security.TrustState.activeProjectRoot(ctx))
        val staged = com.codespace.ide.chat.PendingChangesStore.stage(rawPath, content, ctx)
        val rel = WorkspaceContext.relativeTo(
            com.codespace.ide.security.TrustState.activeProjectRoot(ctx), rawPath) ?: rawPath
        return if (staged.startsWith("staged:")) AgentToolWire.stagedNote(rel, content.length) else staged
    }

    /** Wave 1 Group B: EDIT-mode copy_path. Nothing here writes to the workspace. */
    private fun stageCopyPath(ctx: android.content.Context, call: ParsedToolCall): String {
        com.codespace.ide.chat.PendingChangesStore.activeSessionId = projectId
        com.codespace.ide.chat.PendingChangesStore.activate(
            ctx, com.codespace.ide.security.TrustState.activeProjectRoot(ctx))
        val out = com.codespace.ide.agent.AgentTools.planStagedCopy(call.argumentsJson, ctx)
        if (!out.startsWith("staged:")) return out
        val count = out.removePrefix("staged:").substringBefore('|').toIntOrNull() ?: 0
        val to = out.substringAfter('|')
        return "Proposed copy staged: " + count + " file" + (if (count == 1) "" else "s") +
            " -> " + to + ". Nothing has been written to disk. Review and Apply or Discard " +
            "each proposal in the editor strip."
    }

    /**
     * Wave 0.1: a multi-file replace becomes N proposals, never a write.
     *
     * PendingChangesStore is keyed by session and path, so several proposals for one operation are
     * representable without new machinery: each file is staged on its own, applied on its own, and
     * the user keeps the same Apply/Discard strip they already trust. The plan is the SAME one the
     * Agent-mode executor uses, so what is proposed is exactly what would have been written.
     */
    private fun stageGrepReplace(ctx: android.content.Context, call: ParsedToolCall): String {
        val plan = com.codespace.ide.agent.AgentTools.planGrepReplaceAll(call.argumentsJson, ctx)
        plan.refused?.let { return "FAILED: " + it }
        if (plan.changes.isEmpty()) return "No matches, so nothing was staged."
        com.codespace.ide.chat.PendingChangesStore.activeSessionId = projectId
        com.codespace.ide.chat.PendingChangesStore.activate(
            ctx, com.codespace.ide.security.TrustState.activeProjectRoot(ctx))
        var staged = 0
        val failures = ArrayList<String>()
        for (change in plan.changes) {
            val updated = change.updated
            if (updated == null) {
                failures.add(change.rel + " (no content to stage)")
                continue
            }
            val outcome = try {
                com.codespace.ide.chat.PendingChangesStore.stage(
                    change.file.absolutePath, updated, ctx)
            } catch (t: Throwable) {
                "FAILED: " + (t.message ?: "could not stage")
            }
            if (outcome.startsWith("staged:")) staged++ else failures.add(change.rel + " (" + outcome + ")")
        }
        val head = "staged:" + staged + " file(s), " + plan.total + " replacement(s). Nothing has been " +
            "written to disk. Review each proposal in the editor strip and Apply or Discard there."
        return if (failures.isEmpty()) head
        else head + " Not staged: " + failures.joinToString(", ")
    }

    /**
     * Section 6: run the calls in order, each behind the EXISTING approval gate
     * (AgentFlowGate -> ChatPermissionStore), then hand the results back so the model can
     * continue. Nothing here invents success: a refusal is reported as skipped, a throw as
     * FAILED, and what is displayed is the real output.
     */
    /**
     * 2027-01-01 (owner: "being stuck affects all the tools so I don't think it's the problem").
     *
     * The tool window CLOSES here. Before this it never closed: runningTool was written once and
     * cleared nowhere, because its only write site cannot produce an empty value (runTools only runs
     * with a non-empty batch). StallPolicy.mayCount is `runningTool.isEmpty() && !retryWaiting`, so
     * after the first tool call of a session mayCount returned false for good and checkStall()
     * returned on its first line: the stall clock was dead in every mode, because runTools is shared.
     * The safety net was disarmed by the very failure it exists to catch.
     *
     * Codex has no such flag to forget: has_active_turn() reads an owned slot
     * (core/src/codex_thread.rs:1040). This is that ownership in Kotlin - the window is open only
     * while the batch that opened it is alive, and every exit path closes it. Idempotent, so the
     * normal path and the finally can both call it.
     */
    private fun closeToolWindow() {
        if (ui.value.runningTool.isEmpty()) return
        ui.value = ui.value.copy(runningTool = "")
        runCatching {
            com.codespace.ide.agent.CopilotDiag.record(
                com.codespace.ide.agent.CopilotDiag.Kind.RETRIEVAL,
                selection.value.providerId, false, "working: idle",
            )
        }
    }

    private fun runTools(
        calls: List<ParsedToolCall>,
        cfg: EngineConfig,
        slotName: String,
        confirmOverBudget: Boolean,
        // BATCH 6: the tool continuation is part of the SAME send, so it keeps that send's
        // generation - a retry armed for it still belongs to this message.
        gen: Int,
    ) {
        val ctx = appContext
        if (ctx == null) {
            appendRow(ChatRowModel.InfoNote("Tool execution is unavailable in this build."))
            // OWNER FIX (2026-11-28): this returned with streaming=true, set one branch earlier
            // for a Run decision. The turn then looked alive for ever and no tool ran. A path that
            // does no work must still end the turn it was given.
            endStream(gen)
            return
        }
        // PROJECT EIGHT 8.11 (catalog 13): a POLL IS NOT A STEP.
        //
        // A batch made up entirely of status polls costs no round. A batch that polls AND acts
        // still costs one, because it did work. Polling a running build is waiting, and waiting
        // must not consume the budget that exists to stop runaway tool loops.
        val pollOnly = calls.isNotEmpty() && calls.all { AgentToolWire.isPollTool(it.name) }
        // The tool window opens here and closes with the batch, so a turn between two requests but
        // inside a tool round still reads as working (Claude's hasActiveTools). Kept outside the
        // guard so the guard's body stays the two lines the contract test pins.
        // 2026-12-27 (owner): the working line is no longer a row in the chat, so the fact it carried
        // is recorded here - once per change, not once per poll. Written without the poll guard's
        // exact shape so the step-budget guard below stays the first one the budget test finds.
        val toolLabelNow = calls.firstOrNull()?.name.orEmpty()
        if (!pollOnly && toolLabelNow != ui.value.runningTool) {
            ui.value = ui.value.copy(runningTool = toolLabelNow)
            runCatching {
                com.codespace.ide.agent.CopilotDiag.record(
                    com.codespace.ide.agent.CopilotDiag.Kind.RETRIEVAL,
                    selection.value.providerId, false,
                    if (toolLabelNow.isEmpty()) "working: idle" else "working: Running " + toolLabelNow,
                )
            }
        }
        if (!pollOnly) {
            toolRound++
            appContext?.let { com.codespace.ide.agent.TaskCounters.noteStep(it, conversationId) }
        }
        // Group A (catalog 31): record what was done, not just that something was done.
        calls.forEach { call ->
            taskSteps.add(call.name)
            val n = call.name.lowercase()
            evidence.record(
                when {
                    n.contains("test") -> "tests"
                    n.contains("build") || n.contains("gradle") -> "build"
                    n.contains("write") || n.contains("edit") || n.contains("create") -> "files"
                    else -> "tool"
                },
                call.name,
            )
        }
        // Saved after every round, so the newest position is the one that survives a kill.
        appContext?.let { ctx ->
            com.codespace.ide.store.ProjectStore.of(ctx).put(
                checkpointKey(),
                com.codespace.ide.engine.TaskCheckpoint.write(
                    com.codespace.ide.engine.TaskCheckpoint.State(
                        goal = currentGoal.take(400),
                        stepIndex = toolRound,
                        // No fixed round cap exists in this app, so claiming a total would be
                        // invented. Zero means "unknown"; the steps DONE is the number that is
                        // actually known.
                        totalSteps = 0,
                        done = taskSteps.map { com.codespace.ide.engine.TaskCheckpoint.Done(it, it) },
                        updatedAt = System.currentTimeMillis(),
                    ),
                ),
            )
        }
        // Section 5: one change set per tool round, so two separate operations can never be
        // merged into one misleading Files Changed row.
        com.codespace.ide.agent.AgentWriteJournal.beginOperation(conversationId)
        ui.value = ui.value.copy(streaming = true)
        turnJob = scope.launch {
            // OWNER FIX (2026-11-29): this coroutine sets streaming=true and then executes tools
            // and the continuation. It had no catch of its own, so any throw outside attemptSend was
            // swallowed by the SupervisorJob: the spinner stayed on, no tool ran, and every later
            // send looked like a duplicate. A guard that always ends the turn is the fix.
            try {
            val results = StringBuilder()
            // P4.6/4.7: the same results, itemised, so a long tool chain can be bounded instead of
            // growing without a ceiling. Text stays authoritative; this is what gets trimmed.
            val resultItems = ArrayList<com.codespace.ide.agent.ToolContextTrim.Item>()
            // P4.A: the batch is PLANNED before it runs. ToolPlanner existed and computed dependency
            // waves that nothing on the request path ever asked for. Here its waves decide the
            // sequence, and an exact repeat of a call already answered in this batch reuses that
            // result instead of running the side effect again.
            val planNames = calls.map { it.name }
            val batchPlan = com.codespace.ide.agent.ToolPlanner.plan(
                planNames.joinToString(" "), planNames.toSet())
            val planOrder = com.codespace.ide.agent.ToolBatchPlan.order(batchPlan, planNames)
            val repeats = com.codespace.ide.agent.ToolBatchPlan.duplicates(
                planNames, calls.map { it.argumentsJson })
            val answered = HashMap<Int, String>()
            com.codespace.ide.agent.ToolBatchPlan.note(batchPlan, planNames)?.let { appendRow(ChatRowModel.InfoNote(it, ChatRowModel.NoticeKind.WORK_STEP)) }
            // P4.B: execution itself is coordinated. Independent read-only calls run together and
            // bounded; every write, command, connector and MCP call stays strictly sequential and in
            // plan order. Answers are collected by index, so the transcript order is the plan's.
            // STAGE 5.2: every provider's call reaches the executor through one gateway. The
            // gateway refuses a call that names no registered tool, that never finished arriving,
            // or that repeats one already claimed in this round - and then hands the rest to
            // AgentTools.executeTool, which is still the only door to a side effect.
            val claimedCalls = HashSet<String>()
            suspend fun executeOnce(idx: Int): String = try {
                val normalised = com.codespace.ide.chat.provider.WireCalls
                    .fromWire("copilot", listOf(calls[idx])).single()
                val outcome = com.codespace.ide.chat.provider.ToolExecutionGateway.run(
                    normalised,
                    com.codespace.ide.agent.AgentTools.toolNames(),
                    claimedCalls,
                ) { name, argsJson, _ ->
                    // GATE 2: a write carries an id derived from what it asks for, so the
                    // persisted ledger can answer a repeat instead of applying it twice.
                    val callId = com.codespace.ide.chat.panel.WriteCallIdentity.idFor(name, argsJson)
                    // STAGE 6 (Checkpoint 0.5): claim the call BEFORE it runs. Refusing a duplicate
                    // result is too late - by then the tool has already acted.
                    // STAGE 6: claim under the execution that is asking, never under whatever happens
                    // to be active by the time the call is made.
                    // 2026-12-05: DispatchReservations keys on (execution, call), so a repeat in
                    // the NEXT round of the same turn was not covered. The turn ledger closes that:
                    // consecutive identical calls get a note, then a refusal, and a retry after a
                    // failure is never held.
                    val repeat = TurnCallLedger.judge(name, argsJson)
                    if (repeat.blocked != null) {
                        repeat.blocked
                    } else if (!DispatchReservations.reserve(attempts.of(gen)?.execId ?: activeExecId, callId)) {
                        "Skipped: this exact call already ran in this turn, so it was not run again."
                    } else {
                        // Hard item 18 (2026-12-06): write the step down BEFORE the executor is
                        // reached. A process that dies inside a side effect leaves a STARTED record,
                        // which is the only honest evidence that something may have landed.
                        journalStep(ctx, idx, callId.orEmpty(), name, com.codespace.ide.chat.provider.ToolRunJournal.Step.STARTED)
                        val produced = com.codespace.ide.agent.AgentTools.executeTool(
                            name, org.json.JSONObject(argsJson), ctx, callId = callId)
                        // A null return is not a failure and not a success: the executor came back
                        // without an answer, which is exactly UNCERTAIN.
                        journalStep(
                            ctx, idx, callId.orEmpty(), name,
                            if (produced == null) com.codespace.ide.chat.provider.ToolRunJournal.Step.UNCERTAIN
                            else com.codespace.ide.chat.provider.ToolRunJournal.classify(produced),
                        )
                        TurnCallLedger.recordOutcome(name, produced)
                        val result = if (repeat.note == null) produced else repeat.note + "\n\n" + produced
                        // I3: when the plan changes, the APP says what changed, in the turn's
                        // tree. Progress used to be prose the model had to remember to write, and
                        // that prose was what the owner read as repeated answers.
                        if (name == "manage_todo_list" || name == "plan") {
                            com.codespace.ide.agent.TodoBoard.progressLineOf(result)?.let { line ->
                                appendRow(
                                    ChatRowModel.InfoNote(line, ChatRowModel.NoticeKind.WORK_STEP),
                                )
                            }
                        }
                        result
                    }
                }
                // P2: an oversized result is offloaded before it can reach the next request.
                // Small results pass through untouched.
                com.codespace.ide.agent.ContextOffload.apply(
                    java.io.File(ctx.filesDir, "workspace"),
                    projectId,
                    conversationId,
                    calls[idx].name,
                    outcome.result?.result
                        ?: ("FAILED: " + (outcome.refusal ?: "the call could not run")),
                )
            } catch (t: Throwable) {
                "FAILED: " + (t.message ?: "unknown error")
            }

            fun noteAndRecord(idx: Int, out: String) {
                val call = calls[idx]
                // The completion gate reads this. A tool that returned is not a tool that worked:
                // ToolResultCheck decides, so a "command not found" cannot pass as success.
                val verdict = com.codespace.ide.agent.ToolResultCheck.check(call.name, out)
                lastToolFailed = !verdict.successful
                // 2026-12-14 (owner): universal self-awareness. A failed call is remembered beyond
                // this turn, with the check's own short cause, so a later turn cannot re-issue it as
                // if it had never been tried.
                if (!verdict.successful) FailureLedger.record(call.name, verdict.reason)
                // 2026-12-14 (owner): the step was written at DISPATCH with ok = true and state
                // DONE, so a failed call still drew a tick and the tree claimed work that did not
                // happen. The same node is written again here with the real outcome: the store is
                // idempotent by nodeId, so this updates that node instead of adding a second one.
                val realOk = !lastToolFailed
                appContext?.let { treeCtx ->
                    runCatching {
                        com.codespace.ide.chat.ThinkingTreeStore.append(
                            treeCtx, projectId, conversationId,
                            com.codespace.ide.chat.ThinkingTreeStore.Step(
                                nodeId = "s" + turnStamp + "r" + toolRound + "c" + (idx + 1),
                                turnId = turnTreeId.ifBlank { "t" + turnStamp },
                                label = AgentToolWire.stepLabel(call),
                                detail = CopilotPresentation.toolRow(
                                    AgentToolWire.stepLabel(call),
                                    if (realOk) com.codespace.ide.chat.provider.ToolOutcome.SUCCESS
                                    else com.codespace.ide.chat.provider.ToolOutcome.FAILED,
                                    AgentToolWire.firstLine(out),
                                ).body,
                                command = com.codespace.ide.chat.ThinkingTreeStore.excerpt(
                                    call.name + " " + call.argumentsJson,
                                ),
                                output = com.codespace.ide.chat.ThinkingTreeStore.excerpt(out),
                                ok = realOk,
                                state = if (realOk) "DONE" else "FAILED",
                                atMs = System.currentTimeMillis(),
                                // T4 (2026-12-19): a command step is its own kind of row. The tree
                                // drew a build and a file read identically before this.
                                type = if (com.codespace.ide.chat.ThinkingTreeStore.isCommandTool(call.name)) {
                                    com.codespace.ide.chat.ThinkingTreeStore.TYPE_COMMAND
                                } else {
                                    com.codespace.ide.chat.ThinkingTreeStore.TYPE_TOOL
                                },
                            ),
                        )
                    }
                }
                // P3.C: an attempted write is not a successful write. Read the target back and report
                // only when the file does NOT hold what was asked for - a verified write is the
                // expected case and does not need an activity row.
                val verifyLine = runCatching {
                    val args = org.json.JSONObject(call.argumentsJson).let { o ->
                        o.keys().asSequence().associateWith { k -> o.optString(k) }
                    }
                    com.codespace.ide.agent.WriteVerifier.line(
                        com.codespace.ide.agent.WriteVerifier.verify(call.name, args) { path ->
                            runCatching {
                                java.io.File(com.codespace.ide.agent.ToolPathResolver.resolve(ctx, path))
                                    .takeIf { it.isFile }?.readText()
                            }.getOrNull()
                        },
                    )
                }.getOrNull()
                appendRow(ChatRowModel.InfoNote(
                    (if (out.startsWith(com.codespace.ide.chat.provider.ToolResultNormaliser.UNCERTAIN_PREFIX))
                        "Unsure - "
                    else if (out.startsWith("FAILED")) "Failed - " else "Done - ") +
                        AgentToolWire.firstLine(out), ChatRowModel.NoticeKind.WORK_STEP
                ))
                toolExchanges.record(
                    id = exchangeId(idx),
                    name = call.name,
                    argumentsJson = call.argumentsJson,
                    output = out,
                )
                answered[idx] = out
                // 2026-12-23 (owner): Codex's SECOND path to a skill. When the work touches a
                // skill's own folder, that skill's instructions join the turn with no decision by
                // the model. Injected once per skill per turn, so a long turn cannot repeat it.
                runCatching {
                    val ctx = appContext
                    if (ctx != null) {
                        val root = com.codespace.ide.security.TrustState.activeProjectRoot(ctx)
                        val known = (com.codespace.ide.data.SkillStore.list(ctx, root)
                            as? com.codespace.ide.data.SkillStore.ListResult.Ok)?.skills.orEmpty()
                        val fresh = com.codespace.ide.agent.SkillInvocation.detect(
                            call.name, call.argumentsJson, known, skillsInjectedThisTurn,
                        )
                        for (skill in fresh) {
                            skillsInjectedThisTurn.add(skill.slug)
                            results.append(com.codespace.ide.agent.SkillInvocation.injection(skill))
                            results.append("\n\n")
                            appendRow(ChatRowModel.InfoNote(
                                "Using the skill '" + skill.name + "' because you are working in its folder.",
                                ChatRowModel.NoticeKind.WORK_STEP,
                            ))
                        }
                    }
                }
                // Guard (c): a tool result joins the echo corpus for the REST of this turn.
                turnContext.add(out)
                results.append(AgentToolWire.resultMessage(call, out))
                results.append("\n\n")
                if (verifyLine != null) {
                    appendRow(ChatRowModel.InfoNote(verifyLine, ChatRowModel.NoticeKind.WORK_STEP))
                    results.append(verifyLine).append("\n\n")
                }
                // Pinned when the result carries a citation marker: evidence the answer must keep.
                resultItems.add(
                    com.codespace.ide.agent.ToolContextTrim.Item(
                        call.name, out, pinned = out.contains("[S"),
                    ),
                )
            }

            val readyReads = ArrayList<Int>()
            suspend fun flushReads() {
                if (readyReads.isEmpty()) return
                val queued = readyReads.toList()
                readyReads.clear()
                val outs = com.codespace.ide.agent.ToolExecutionCoordinator.collect(
                    listOf(queued)) { i -> executeOnce(i) }
                for (i in queued) noteAndRecord(i, outs.getValue(i))
            }

            for (idx in planOrder) {
                val call = calls[idx]
                val summary = AgentToolWire.summary(call)
                // Stable id: the tree collapses by identity, so a streaming update cannot reset it.
                // PROJECT SEVEN 7.4: the row carries a BOUNDED detail. The full arguments stay in the
                // result path; what the transcript shows cannot exceed the presenter's limit, so a
                // large call cannot make the pane heavy. The cut is stated in the row itself.
                com.codespace.ide.chat.panel.AgentToolWire.touchedPath(call.name, call.argumentsJson)
                    ?.let { turnFiles.add(it) }
                val treeNodeId = "s" + turnStamp + "r" + toolRound + "c" + (idx + 1)
                val treeDetail = CopilotPresentation.toolRow(
                    AgentToolWire.stepLabel(call), com.codespace.ide.chat.provider.ToolOutcome.SUCCESS, summary
                ).body
                // STAGE 10: the step is persisted with the id it already has, so a restore shows the
                // same node instead of a new one. Bounded and idempotent inside the store.
                appContext?.let { ctx ->
                    runCatching {
                        // 2026-12-07 (owner: "the thinking tree from the old messages moves downward to
                        // the new one"): the id carried the tool ROUND as well as the message stamp, so
                        // one message that ran three tool batches stored THREE turns (t..r1, r2, r3)
                        // while the transcript held ONE run of work notes for it. The counts disagreed,
                        // ThinkingPlacement fell back to a single merged section, and every older turn
                        // slid into the newest one. A turn is a user message: the stamp alone. The NODE
                        // id above keeps the round, so two steps in different rounds never collide.
                        turnTreeId = turnTreeId.ifBlank { "t" + turnStamp }
                        com.codespace.ide.chat.ThinkingTreeStore.append(
                            ctx, projectId, conversationId,
                            com.codespace.ide.chat.ThinkingTreeStore.Step(
                                nodeId = treeNodeId,
                                turnId = turnTreeId,
                                label = AgentToolWire.stepLabel(call),
                                detail = treeDetail,
                                // 2026-12-07 (owner): what the step ran and what came back, so
                                // expanding it shows the command and its output instead of a
                                // restatement of the label. Excerpted and redacted at the store.
                                command = com.codespace.ide.chat.ThinkingTreeStore.excerpt(
                                    call.name + " " + call.argumentsJson,
                                ),
                                output = com.codespace.ide.chat.ThinkingTreeStore.excerpt(summary),
                                ok = true,
                                state = "DONE",
                                atMs = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
                // OWNER DECISION (2026-11-24): the step is persisted to the store above and drawn
                // inside the turn's collapsed section. It is deliberately NOT appended to the transcript,
                // which is how tool work used to leak into the chat.
                // 2026-12-06 (repetition tiers): count the identical call, then let the tier
                // decide. The positional ledger below still answers a duplicate from the earlier
                // result; this adds the escalating signal and the hard stop at the top tier.
                val repeatKey = call.name + "|" + call.argumentsJson
                val repeatCount = (repeatCounts[repeatKey] ?: 0) + 1
                repeatCounts[repeatKey] = repeatCount
                // 2026-12-22 (owner, "make the fixes match mostly codex"): the NAME tier is gone.
                // Codex ships no repeat guard at all, and refusing a tool after eight calls of the
                // same name also refused ordinary work - reading eight files, polling a build. The
                // exact-argument tiers below stay: they cost nothing when the arguments differ and
                // they still catch a model repeating one identical call.
                if (RepeatTiers.tier(repeatCount) == RepeatTiers.Tier.BLOCK) {
                    val refused = RepeatTiers.refusal(repeatCount, AgentToolWire.stepLabel(call))
                    results.append(AgentToolWire.resultMessage(call, refused))
                    results.append("\n\n")
                    resultItems.add(com.codespace.ide.agent.ToolContextTrim.Item(call.name, refused))
                    continue
                }
                RepeatTiers.note(repeatCount, AgentToolWire.stepLabel(call))
                    .takeIf { it.isNotBlank() }
                    ?.let { appendRow(ChatRowModel.InfoNote(it, ChatRowModel.NoticeKind.WORK_STEP)) }
                val already = repeats[idx]?.takeIf { answered.containsKey(it) }
                if (already != null) {
                    val reused = answered.getValue(already)
                    appendRow(ChatRowModel.InfoNote(
                        "Same call as step " + (already + 1) + " - reused that result instead of repeating it.", ChatRowModel.NoticeKind.WORK_STEP))
                    results.append(AgentToolWire.resultMessage(call, reused))
                    results.append("\n\n")
                    resultItems.add(com.codespace.ide.agent.ToolContextTrim.Item(
                        call.name, reused, pinned = reused.contains("[S")))
                    continue
                }
                // Batch 2: EDIT-mode writes are PROPOSALS. Staging cannot touch the
                // user's files (it writes a private pending record), so it needs no
                // approval prompt - the user's Apply in the editor strip IS the
                // authorisation, and it runs through PendingChangesStore.apply's existing
                // drift-safe path. Agent mode keeps the gate and the direct write.
                // PHASE 4a: ONE gate decides allow / stage / refuse, from the tool's real
                // effect rather than a hand-kept list. Ask refuses writes outright; Edit turns
                // every file writer into a proposal, not just the three it used to know.
                // P4.1: the real approval decision, recorded where it is made. The value is
                // computed first and used exactly as before - diagnostics never influence it.
                val writeDecision = WritePolicy.decide(
                    mode,
                    call.name,
                    com.codespace.ide.agent.ChatPermissionStore.level(ctx),
                )
                when (writeDecision) {
                    WritePolicy.Decision.REFUSE -> {
                        val refused = WritePolicy.refusalMessage(call.name)
                        appendRow(ChatRowModel.InfoNote(refused, ChatRowModel.NoticeKind.WORK_STEP))
                        // PART 3A: refused BEFORE the executor was reached. The model is told so, and
                        // the log keeps it distinct from a tool that ran and failed.
                        toolExchanges.recordRefused(exchangeId(idx), call.name, call.argumentsJson, refused)
                        answered[idx] = refused
                        results.append(AgentToolWire.resultMessage(call, refused))
                        results.append("\n\n")
                        resultItems.add(com.codespace.ide.agent.ToolContextTrim.Item(call.name, refused))
                        continue
                    }
                    WritePolicy.Decision.ALLOW -> Unit
                    WritePolicy.Decision.STAGE -> Unit
                }
                runCatching {
                    val k = when (writeDecision) {
                        WritePolicy.Decision.ALLOW -> com.codespace.ide.agent.CopilotDiag.Kind.APPROVAL_GRANTED
                        WritePolicy.Decision.STAGE -> com.codespace.ide.agent.CopilotDiag.Kind.APPROVAL_REQUIRED
                        WritePolicy.Decision.REFUSE -> com.codespace.ide.agent.CopilotDiag.Kind.APPROVAL_DENIED
                    }
                    com.codespace.ide.agent.CopilotDiag.record(k, call.name, writeDecision != WritePolicy.Decision.REFUSE, "write policy")
                }
                if (writeDecision == WritePolicy.Decision.STAGE) {
                    val staged = try {
                        stageProposal(ctx, call)
                    } catch (t: Throwable) {
                        "FAILED: " + (t.message ?: "could not stage the proposal")
                    }
                    appendRow(ChatRowModel.InfoNote(
                        if (staged.startsWith("FAILED")) staged
                        else AgentToolWire.firstLine(staged), ChatRowModel.NoticeKind.WORK_STEP
                    ))
                    answered[idx] = staged
                    results.append(AgentToolWire.resultMessage(call, staged))
                    results.append("\n\n")
                    resultItems.add(com.codespace.ide.agent.ToolContextTrim.Item(call.name, staged))
                    continue
                }
                // Wave 0.2 (owner approval 2026-11-11): a connector call egresses to a third
                // party with the user's stored token, so it asks even under AUTO_ALL. The rule is
                // the gate's own (requiresForcedApproval); passing it here keeps the intent visible
                // at the call site without letting this call site define the policy.
                val verdict = com.codespace.ide.agent.AgentFlowGate.awaitApproval(
                    ctx, call.name, summary,
                    // 2026-12-17: the gate owns the rule and now gets the arguments it needs to
                    // apply it, so a connector READ is not forced and its session grant can hold.
                    argumentsJson = call.argumentsJson,
                )
                if (verdict != com.codespace.ide.agent.AgentFlowGate.ApprovalVerdict.APPROVED) {
                    // 2026-12-14 (owner): "NOT RUN (you declined)" told the model nothing it could
                    // act on, so it read a consent decision as a tool fault and retried. The owner
                    // still sees the short note; the model gets the sentence that explains itself.
                    val timedOut =
                        verdict == com.codespace.ide.agent.AgentFlowGate.ApprovalVerdict.TIMEOUT
                    appendRow(ChatRowModel.InfoNote(
                        com.codespace.ide.agent.ApprovalDenialText.forOwner(call.name, timedOut),
                        ChatRowModel.NoticeKind.WORK_STEP,
                    ))
                    val forModel = com.codespace.ide.agent.ApprovalDenialText.forModel(call.name, timedOut)
                    // 2026-12-15 (owner): "confirm the ledger entry". A refusal was explained to the
                    // model but never recorded, so the next turn had no memory of it and could offer
                    // the same call again. It is a decision, not a fault, and it is remembered.
                    FailureLedger.record(
                        call.name,
                        if (timedOut) "the owner did not answer the approval card"
                        else "the owner declined this call",
                    )
                    answered[idx] = forModel
                    toolExchanges.recordRefused(
                        exchangeId(idx), call.name, call.argumentsJson, forModel)
                    results.append(AgentToolWire.resultMessage(call, forModel))
                    results.append("\n\n")
                    continue
                }
                if (com.codespace.ide.agent.ToolExecutionCoordinator.parallelSafe(call.name)) {
                    readyReads.add(idx)
                    if (readyReads.size >= com.codespace.ide.agent.ToolExecutionCoordinator.MAX_PARALLEL_READS) {
                        flushReads()
                    }
                    continue
                }
                // Anything not provably independent runs alone, after everything queued.
                flushReads()
                noteAndRecord(idx, executeOnce(idx))
            }
            // 2027-01-01: the batch is over. Closing here (not only at turn close) is what lets the
            // stall clock count during the wait for the continuation's request.
            closeToolWindow()
            flushReads()
            // Internal continuation: no user bubble, same key and model, no re-sent files.
            streamBuf.setLength(0)
            failoverAttempts = 0
            ui.value = ui.value.copy(
                streaming = true,
                streamStartedMs = System.currentTimeMillis(),
                firstDeltaMs = 0L,
            )
            // L4: if a tool_search loaded something, the next continuation must SEE it. Rebuilding
            // the config is the whole mechanism - nothing about the engine call changes.
            val refreshed = if (ToolLoadout.version() != loadoutVersionAtSend) {
                loadoutVersionAtSend = ToolLoadout.version()
                val rebuilt = buildInstruction(
                    mode, true, wsBlockForRefresh, offeredAtSend, memoryAtSend,
                    // cfg is THIS send's config, so its declarations are exactly what went
                    // on the wire. nativeDeclarations is a local of the send function and is
                    // not in scope in this continuation path.
                    nativeToolWire = cfg.toolDeclarations.isNotEmpty(),
                    blocks = taskBlock(),
                )
                // 2026-12-07 (stage E): the same split, so a continuation keeps the cached head it
                // already paid for and only its volatile tail changes.
                val parts = com.codespace.ide.chat.panel.PromptPrefix.split(mode, rebuilt)
                cfg.copy(
                    systemInstruction = parts.first,
                    volatileSystemTail = com.codespace.ide.chat.panel.PromptPrefix.tail(
                        parts.second, cfg.volatileSystemTail,
                    ),
                )
            } else cfg
            // P4.6/4.7: a chain of ten tools used to send all ten results again, unbounded, on a
            // phone. Past the ceiling the OLDER results are compressed with an explicit marker and
            // exact repeats dropped; the newest result, anything pinned and anything cited survive.
            // PROJECT EIGHT 8.5 (catalog 58): when the tools are advertised natively, the results
            // travel as PROPER tool messages (ConversationContinuity renders tool_calls/tool_result
            // per provider). Sending the pasted text block as well would deliver every result TWICE
            // - once labelled as a tool result, once dressed up as something the user said - which
            // doubles the token cost and tells the model the wrong speaker. So the text block is
            // suppressed and the continuation carries a short user turn instead of an empty one,
            // because an empty message is not valid on every wire.
            val nativeResults = refreshed.toolDeclarations.isNotEmpty()
            val basePayload = if (nativeResults) {
                "Continue."
            } else if (results.length > TOOL_RESULT_BUDGET_CHARS) {
                com.codespace.ide.agent.ToolContextTrim.trim(resultItems, TOOL_RESULT_BUDGET_CHARS).render().trim()
            } else {
                results.toString().trim()
            }
            // PHASE 3 boundary: a steering instruction rides into THIS request, so the tool calls
            // already executed are not requested a second time. Nothing is replayed.
            val steerNow = takeSteer()
            val payload = if (steerNow == null) basePayload else Steering.apply(basePayload, steerNow)
            if (steerNow != null) {
                steerDelivered.value = true
                appendRow(ChatRowModel.InfoNote("Steering applied to the running turn."))
            }
            attemptSend(refreshed, slotName, payload, emptyList(), confirmOverBudget, gen)
            } catch (t: kotlinx.coroutines.CancellationException) {
                throw t
            } catch (t: Throwable) {
                // Visible, not silent: the turn ends with a reason the reader can act on.
                appendRow(
                    ChatRowModel.Failed(
                        "The tool round stopped",
                        com.codespace.ide.engine.Redaction.sanitize(t.message ?: t.javaClass.simpleName),
                        true,
                    ),
                )
                endStream(gen)
            } finally {
                // 2027-01-01: a batch that threw or was cancelled must not leave the window open,
                // because an open window switches the stall clock off for the rest of the session.
                closeToolWindow()
                // 2026-12-25 (owner: "the streaming button still doesn't stop when the work stops").
                // This coroutine is the TURN's work, and it had no finally. The turn was closed only
                // on a terminal decision, so a wrap-up that was refused, an empty-retry budget that
                // ran out, a silent stop with no continuation allowed, or any early return inside
                // the loop left it open and the square button blinking over a finished turn.
                //
                // Codex closes where the work ends (set_task_running(false) on TurnComplete), so
                // this closes here - once, and only when nothing can still produce output inside
                // the same turn: no continuation launched, no request running.
                if (TurnClose.owed(
                        turnOpen = turnOpen,
                        continuationInFlight = continuationInFlight,
                        // 2026-12-28 (owner: "replies get cut short"). This read `isActive`, and a
                        // continuation is launched LAZY: attemptSend assigns sendJob and then calls
                        // start(), so there is a window in which the job exists but has not begun.
                        // isActive is false in that window, the turn closed as if the work were
                        // over, and the continuation that was already on its way had its reply
                        // settled as cut off. `isCompleted == false` is the honest question - has
                        // this work finished - and it is true from assignment until the job really
                        // ends, so a continuation can no longer be mistaken for an idle turn.
                        attemptActive = sendJob?.isCompleted == false ||
                            attempts.current()?.isFinalized() == false,
                    )
                ) {
                    turnLifecycle.currentTurnId?.let { openTurn ->
                        turnLifecycle.complete(
                            turnId = openTurn,
                            lastAgentMessage = null,
                            timeToFirstTokenMs = ui.value.firstDeltaMs.takeIf { it > 0L },
                        )?.let { event -> publishTurn(event) }
                    }
                }
                syncStreamingFromAttempts()
            }
        }
    }
}

/** Pure: first unused slot in pool order, or null when exhausted. */
internal fun chooseNextSlot(remaining: List<String>): String? = remaining.firstOrNull()

/**
 * MULTI-SESSION (M1) — the session registry.
 *
 * Keyed by (projectId, conversationId) now, not by project alone: two conversations in one
 * project are two independent [ChatSession]s, each with its own rows, its own stream and its
 * own transcript file. Switching between them cannot merge messages, because nothing is
 * copied: you get a different object backed by a different file.
 *
 * WHAT IS DELIBERATELY NOT HERE: any UI. The active session is persisted and restored, the
 * operations exist and are tested, but nothing on screen chooses a session yet (that is M2).
 * The panel keeps calling `session(projectId)`, which resolves to the ACTIVE session - so the
 * single-conversation app behaves exactly as before while the multi-session machinery is in
 * place underneath it.
 */
class ChatSessionManager internal constructor(
    val reader: StoredCredentialsReader,
    /** Section 6: needed by the approval gate and the proot executor; null disables tools. */
    private val appContext: android.content.Context? = null,
    /**
     * M1: injected by tests so session behaviour can be proven without a Context. In the app
     * it is derived from [appContext], sharing one transcript store with the sink below so the
     * index and the transcripts always describe the same directory.
     */
    private val sessionStore: com.codespace.ide.chat.session.SessionIndexStore? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = HashMap<String, ChatSession>()

    /**
     * BATCH 4: one store per manager. Its writer scope is its own, so the pending save of
     * the turn the user just finished still lands after the panel is disposed.
     */
    private val transcriptStore: com.codespace.ide.chat.ChatTranscriptStore? =
        appContext?.let { com.codespace.ide.chat.ChatTranscriptStore(it.applicationContext) }

    private val transcripts: com.codespace.ide.chat.TranscriptSink? = transcriptStore

    /** The session table. Same directory as the transcripts (see ChatTranscriptStore.ROOT_DIR). */
    private val index: com.codespace.ide.chat.session.SessionIndexStore? =
        sessionStore ?: transcriptStore?.let { store ->
            val ctx = appContext
            if (ctx == null) null
            else com.codespace.ide.chat.session.SessionIndexStore(
                java.io.File(ctx.applicationContext.filesDir, com.codespace.ide.chat.ChatTranscriptStore.ROOT_DIR),
                transcripts = store,
            )
        }

    /**
     * 2026-12-24 (board row: thread fork and replay). The fork half of the door, registered here
     * because this is where the session index, the transcript store and the Context actually live.
     * A fork copies messages into a NEW conversation and never touches the one it came from, so
     * trying another approach no longer destroys the one you had.
     */
    init {
        com.codespace.ide.agent.ThreadForkBridge.fork = { upto, title ->
            val store = index
            val sink = transcripts
            val ctx = appContext
            if (store == null || sink == null || ctx == null) {
                "Forking is unavailable: session storage is not ready."
            } else {
                val project = com.codespace.ide.agent.ThreadForkBridge.activeProjectId
                val current = if (project.isBlank()) "" else activeSessionId(project)
                if (current.isBlank()) {
                    "No conversation is open, so there is nothing to fork."
                } else {
                    val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        sink.load(project, current)
                    }
                    val copy = com.codespace.ide.chat.session.ThreadFork.messagesToCopy(loaded.messages, upto)
                    if (copy.isEmpty()) {
                        "This chat has no messages yet, so there is nothing to fork."
                    } else {
                        val name = com.codespace.ide.chat.session.ThreadFork.titleFor(title)
                        when (val created = store.create(project, name)) {
                            is com.codespace.ide.chat.session.SessionCreate.Failed -> created.reason
                            is com.codespace.ide.chat.session.SessionCreate.Created -> {
                                var failure: String? = null
                                sink.save(project, created.meta.id, copy) { failure = it }
                                if (failure != null) {
                                    "The fork was created but its messages could not be saved: " + failure
                                } else {
                                    runCatching {
                                        com.codespace.ide.chat.session.SessionLineage
                                            .forProject(ctx, project)
                                            .record(created.meta.id, current, name)
                                    }
                                    "Forked " + copy.size + " message(s) into a new chat called \"" +
                                        name + "\". This chat is unchanged; the fork is in the session list."
                                }
                            }
                        }
                    }
                }
            }
        }
    }


    /** Active session id per project, cached: the index is read once per project per process. */
    private val activeIds = HashMap<String, String>()

    /**
     * M2: the active id as an OBSERVABLE value, so the panel can re-key its ChatSession when
     * the user picks another session. Kept beside [activeIds] rather than replacing it: the
     * map stays the source of truth for the (non-Compose) callers that already read it, and
     * this only mirrors it for composition.
     */
    private val activeFlows = HashMap<String, MutableStateFlow<String>>()

    /** Anything the user deserves to be told about the session table (adoption, recovery). */
    private val notes = HashMap<String, String?>()

    // ---------------------------------------------------------------- identity

    private fun key(projectId: String, conversationId: String): String =
        projectId + "\u0000" + conversationId

    /**
     * The id of the conversation this project is currently on.
     *
     * Resolved once per project per process and then cached, because this is called from
     * composition. A project that has never opened before is adopted here: the legacy "main"
     * conversation gets one metadata record and nothing else happens to it.
     */
    fun activeSessionId(projectId: String): String {
        val cached = synchronized(activeIds) { activeIds[projectId] }
        if (cached != null) return cached
        val store = index ?: return LEGACY_CONVERSATION_ID
        // ONE ensure: it may write the adoption record, so calling it twice would be a second
        // write for no reason (and a second chance to fail).
        val read = store.ensure(projectId)
        val resolved = when (read) {
            is com.codespace.ide.chat.session.SessionIndexRead.Ok -> read.index.resolvedActiveId
            is com.codespace.ide.chat.session.SessionIndexRead.Unreadable -> null
        }
        val id = resolved ?: LEGACY_CONVERSATION_ID
        synchronized(activeIds) { activeIds[projectId] = id }
        synchronized(notes) {
            notes[projectId] = when (read) {
                is com.codespace.ide.chat.session.SessionIndexRead.Ok -> read.note
                is com.codespace.ide.chat.session.SessionIndexRead.Unreadable -> read.reason
            }
        }
        return id
    }

    /**
     * The active conversation of a project as a flow. Collected by the panel so a switch, a new
     * session or a delete re-keys the chat instead of leaving it pointed at the old id.
     */
    fun activeSessionFlow(projectId: String): MutableStateFlow<String> = synchronized(activeFlows) {
        activeFlows.getOrPut(projectId) { MutableStateFlow(activeSessionId(projectId)) }
    }

    private fun publishActive(projectId: String, conversationId: String) {
        synchronized(activeIds) { activeIds[projectId] = conversationId }
        synchronized(activeFlows) {
            activeFlows.getOrPut(projectId) { MutableStateFlow(conversationId) }.value = conversationId
        }
    }

    /**
     * The last stored message of a conversation, or null when it has none.
     *
     * M2 needs it for two honest signals per row: whether the session has any content at all,
     * and whether its last reply finished. Callers must treat this as I/O and keep it off the
     * main thread; a failed read is reported as "no tail", never as an error the row shows.
     */
    internal fun transcriptTail(projectId: String, conversationId: String): com.codespace.ide.chat.StoredMessage? =
        try {
            transcriptStore?.readNow(projectId, conversationId)?.messages?.lastOrNull()
        } catch (_: Throwable) {
            null
        }

    /** The last thing worth saying about this project's session table, or null. */
    fun sessionNote(projectId: String): String? = synchronized(notes) { notes[projectId] }

    /**
     * The session table for a project, for the (not yet built) picker and for tests. Read is
     * strict: an unreadable table is reported, never presented as "no sessions".
     */
    internal fun sessionIndex(projectId: String): com.codespace.ide.chat.session.SessionIndexRead =
        index?.read(projectId) ?: com.codespace.ide.chat.session.SessionIndexRead.Ok(
            com.codespace.ide.chat.session.SessionIndex(),
        )

    fun containsSession(projectId: String, conversationId: String): Boolean {
        val r = sessionIndex(projectId)
        return r is com.codespace.ide.chat.session.SessionIndexRead.Ok && r.index.contains(conversationId)
    }

    // ---------------------------------------------------------------- sessions

    /** The active session for a project (unchanged signature: existing callers keep working). */
    fun session(projectId: String): ChatSession = session(projectId, activeSessionId(projectId))

    @Synchronized
    fun session(projectId: String, conversationId: String): ChatSession {
        val sessionKey = key(projectId, conversationId)
        // Attribution: whichever session is being handed out is the one the panel is showing,
        // so it is the one the edit journal must attribute new change sets to.
        com.codespace.ide.agent.AgentWriteJournal.activate(projectId, conversationId)
        val existing = sessions[sessionKey]
        if (existing != null) return existing
        val created = ChatSession(
            projectId,
            { slot -> reader.keyValue(slot) },
            scope,
            baseUrlForProvider = { pid, fallback ->
                SelectionResolver.currentBaseUrl(
                    pid, fallback,
                    configuredProvidersFrom(reader.snapshot()),
                )
            },
            poolSlotsFor = { pid ->
                reader.snapshot().keySlots
                    .filter { it.hasKey && it.providerId == pid }
                    .sortedBy { it.poolIndex ?: 0 }
                    .map { it.slotName }
            },
            failoverOptIn = { ChatSettingsPrefs.failoverOptIn() },
            contextOverrideFor = { pid, mid -> ChatSettingsPrefs.contextOverride(pid, mid) },
            appContext = appContext,
            // Batch 1: same block for every request path that goes through chat; the
            // HTTP agent already builds its own from the same providers.
            // F1 (2026-12-19): the plan is part of every request, not something the model has to
            // remember to read back. Read fresh on each send, because a cached plan is a stale one.
            workspaceBlock = {
                WorkspaceContextSource.block(appContext, projectId) +
                    com.codespace.ide.agent.PlanContext.block(appContext, conversationId) +
                    // WAVE 5 (2026-12-20): the conversation's own goal, which the board above does
                    // not carry: dependencies, evidence and the step to resume at.
                    com.codespace.ide.agent.PlanContext.engineBlock() +
                    // E7 (2026-12-20): the project's own build and test commands, detected from its
                    // files. Empty when the project declares none, so a bare folder sends nothing new.
                    appContext?.let { ctx ->
                        com.codespace.ide.agent.BuildTargets.block(
                            com.codespace.ide.security.TrustState.activeProjectRoot(ctx)
                                ?.let { java.io.File(it) },
                        )
                    }.orEmpty()
            },
            // P0.2: the persisted mode is the single source of truth; the manager owns the store.
            // DEVICE REPORT (2026-11-23): a stored row wins, but an UNKNOWN read falls back to the
            // mode this session is actually in rather than to ASK. Persistence failing must not
            // change what the user asked for mid-session.
            modeSource = {
                sessionModeOrNull(projectId, conversationId)?.let { ChatModePersistence.toUi(it) }
            },
            conversationId = conversationId,
            transcripts = transcripts,
            initialMode = sessionMode(projectId, conversationId),
        )
        sessions[sessionKey] = created
        return created
    }

    /**
     * PHASE 2 (owner approval 2026-11-14): true while ANY cached conversation still has a turn in
     * flight. ChatRuntime asks this before closing on the last window release, so a panel close
     * parks the runtime instead of cancelling the answer.
     */
    fun anyStreaming(): Boolean = synchronized(this) {
        sessions.values.any { it.ui.value?.streaming == true }
    }

    /** True while the given conversation is streaming (used by the switch rule below). */
    fun isStreaming(projectId: String, conversationId: String): Boolean =
        synchronized(this) { sessions[key(projectId, conversationId)] }?.ui?.value?.streaming == true

    /**
     * Creates an independent conversation and makes it active. Returns the new session, or a
     * reason. No messages are copied from the current one; a new session starts empty.
     */
    internal fun createSession(projectId: String, title: String? = null): com.codespace.ide.chat.session.SessionCreate {
        val store = index ?: return com.codespace.ide.chat.session.SessionCreate.Failed(
            "Session storage is unavailable in this build.",
        )
        return when (val created = store.create(projectId, title)) {
            is com.codespace.ide.chat.session.SessionCreate.Failed -> created
            is com.codespace.ide.chat.session.SessionCreate.Created -> {
                publishActive(projectId, created.meta.id)
                created
            }
        }
    }

    /**
     * Switches the active conversation, honouring the owner's streaming rule.
     *
     * The outgoing session's stream is STOPPED and its partial reply KEPT (see
     * [ChatSession.persistForSwitch]); nothing is run in parallel. Returns null on success, or a
     * reason the switch could not happen - in which case the old session stays active, so the
     * UI can never end up pointing at nothing.
     */
    fun switchTo(projectId: String, conversationId: String): String? {
        val store = index ?: return "Session storage is unavailable in this build."
        val currentId = activeSessionId(projectId)
        if (currentId == conversationId) return null

        // 1. The conversation must really exist; switching to a phantom would show an empty
        //    chat that saves over nothing.
        if (!containsSession(projectId, conversationId)) return "That session no longer exists."

        // 2. Persist the choice FIRST. If this fails, stop here with the old session still
        //    active: a switch that only happened in memory would silently revert on restart.
        when (val w = store.setActive(projectId, conversationId)) {
            is com.codespace.ide.chat.session.SessionWrite.Failed -> return w.reason
            is com.codespace.ide.chat.session.SessionWrite.Ok -> Unit
        }

        // 3. Save what the outgoing turn has so far, and LEAVE IT RUNNING. Codex's thread switch
        // resets the view and never interrupts the turn (tui/src/app/session_lifecycle.rs:1064-1068),
        // and stopping it here is what produced eight one-tool turns in the owner's 09:52 log. The
        // session stays in the map, keeps streaming, and is whole when he comes back to it.
        synchronized(this) { sessions[key(projectId, currentId)] }?.persistForSwitch()

        publishActive(projectId, conversationId)
        // The new session owns the edit journal from now on, so an undo cannot reach across.
        com.codespace.ide.agent.AgentWriteJournal.activeSessionId = conversationId
        return null
    }

    fun renameSession(projectId: String, conversationId: String, title: String): String? =
        when (val w = requireStore().rename(projectId, conversationId, title)) {
            is com.codespace.ide.chat.session.SessionWrite.Ok -> null
            is com.codespace.ide.chat.session.SessionWrite.Failed -> w.reason
        }

    fun archiveSession(projectId: String, conversationId: String, archived: Boolean): String? =
        when (val w = requireStore().setArchived(projectId, conversationId, archived)) {
            is com.codespace.ide.chat.session.SessionWrite.Ok -> null
            is com.codespace.ide.chat.session.SessionWrite.Failed -> w.reason
        }

    /**
     * Item 18: the mode this session was last used in. Read through the same store every other
     * session operation uses, so the mode cannot drift into a second source of truth. Any
     * unreadable state answers ASK, the mode that cannot write a file.
     */
    /**
     * The stored mode, or NULL when the store cannot answer - no index yet, an unreadable file,
     * or no row for this session. Null means "unknown", never "ask".
     *
     * DEVICE REPORT (2026-11-23): the send path asked for the stored mode on every turn and this
     * function answered ASK whenever it could not read, so a session the user had switched to
     * Agent was silently enforced as Ask and the copilot refused with "blocked" - in Agent and in
     * Edit alike, for the rest of the session. A failed read is not a preference.
     */
    internal fun sessionModeOrNull(
        projectId: String,
        conversationId: String,
    ): com.codespace.ide.chat.session.SessionMode? {
        val store = index ?: return null
        val read = store.read(projectId)
        if (read !is com.codespace.ide.chat.session.SessionIndexRead.Ok) return null
        return read.index.find(conversationId)?.mode
    }

    internal fun sessionMode(projectId: String, conversationId: String): com.codespace.ide.chat.session.SessionMode {
        val store = index ?: return com.codespace.ide.chat.session.SessionMode.ASK
        val read = store.read(projectId)
        if (read !is com.codespace.ide.chat.session.SessionIndexRead.Ok) {
            return com.codespace.ide.chat.session.SessionMode.ASK
        }
        return read.index.find(conversationId)?.mode
            ?: com.codespace.ide.chat.session.SessionMode.ASK
    }

    /** null on success, the reason otherwise: the caller reports it rather than swallowing it. */
    internal fun setSessionMode(
        projectId: String,
        conversationId: String,
        mode: com.codespace.ide.chat.session.SessionMode,
    ): String? =
        when (val w = requireStore().setMode(projectId, conversationId, mode)) {
            is com.codespace.ide.chat.session.SessionWrite.Ok -> null
            is com.codespace.ide.chat.session.SessionWrite.Failed -> w.reason
        }

    /** Item 17: the pinned ids for this project (empty when nothing is pinned). */
    internal fun pinnedSessions(projectId: String): Set<String> =
        index?.readPins(projectId) ?: emptySet()

    /** Item 17: pin or unpin one conversation. Returns null on success, a reason on failure. */
    internal fun setPinned(projectId: String, conversationId: String, pinned: Boolean): String? =
        when (val w = requireStore().setPinned(projectId, conversationId, pinned)) {
            is com.codespace.ide.chat.session.SessionWrite.Ok -> null
            is com.codespace.ide.chat.session.SessionWrite.Failed -> w.reason
        }

    /** Marks a conversation as looked at, which is what "Read" is derived from. */
    fun markRead(projectId: String, conversationId: String): String? =
        when (val w = requireStore().markRead(projectId, conversationId)) {
            is com.codespace.ide.chat.session.SessionWrite.Ok -> null
            is com.codespace.ide.chat.session.SessionWrite.Failed -> w.reason
        }

    /**
     * Deletes a conversation.
     *
     * Order matters and is enforced by the store: metadata first, bytes second, so a failed
     * index write leaves the transcript recoverable. Only after that is the session's edit
     * journal dropped, and finally the in-memory session is closed - otherwise a deleted
     * conversation would keep a live ChatSession that could still write its transcript back.
     */
    internal fun deleteSession(projectId: String, conversationId: String): com.codespace.ide.chat.session.SessionDelete {
        val store = requireStore()
        val result = store.delete(projectId, conversationId)
        if (result is com.codespace.ide.chat.session.SessionDelete.Failed) return result
        com.codespace.ide.agent.AgentWriteJournal.forgetSession(conversationId)
        val removed = synchronized(this) { sessions.remove(key(projectId, conversationId)) }
        // Refuse further saves BEFORE dropping the reference: the record and the transcript are
        // already gone, and a pending write would recreate the file.
        removed?.dispose()
        if (activeSessionIdIfCached(projectId) == conversationId) {
            val nextActive = (sessionIndex(projectId) as? com.codespace.ide.chat.session.SessionIndexRead.Ok)
                ?.index?.resolvedActiveId ?: LEGACY_CONVERSATION_ID
            publishActive(projectId, nextActive)
        }
        return result
    }

    private fun activeSessionIdIfCached(projectId: String): String? =
        synchronized(activeIds) { activeIds[projectId] }

    private fun requireStore(): com.codespace.ide.chat.session.SessionIndexStore = index
        ?: throw IllegalStateException("Session storage is unavailable in this build.")

    fun close() {
        scope.cancel()
        synchronized(this) { sessions.clear() }
        synchronized(activeIds) { activeIds.clear() }
        synchronized(notes) { notes.clear() }
    }

    private companion object {
        /**
         * The conversation id used by every project before multi-session existed. Kept as the
         * fallback so a build without session storage - and the pre-upgrade conversation -
         * still resolve to the transcript that is already on disk (main.txt).
         */
        const val LEGACY_CONVERSATION_ID = com.codespace.ide.chat.session.SessionMeta.LEGACY_ID
    }

}


// ── Loop-honesty payloads (2026-12-05). Each is one sentence of instruction to the model and one
// behaviour on our side, never a second retry ladder: every one of these is bounded to a single
// extra request per turn. Kept here rather than in AgentToolWire because they are user-facing
// request text, not wire parsing.
//
// Precedents: Hermes agent/empty_response_guard.py (an empty completion is classified, content is
// never second-guessed); OpenCode packages/core/src/session/runner/max-steps.ts (the wrap-up asks
// for what is done and what remains, with tools disabled).
private const val EMPTY_REPLY_NUDGE: String =
    "Your previous reply was empty, so nothing happened. Either answer in plain text, or call one " +
        "tool. If you cannot continue, say plainly what is blocking you."

/** G32: what the model is told when it stopped instead of finishing, with no plan to name. */
/**
 * 2026-12-25: how many consecutive silent stops with NO tool round between them are nudged before
 * the turn ends honestly. Progress resets the run, so this bounds a stall, not a long job.
 */
private const val SILENT_STOP_RUN = 3

private const val SILENT_STOP_NUDGE: String =
    "Your last reply stopped without finishing the work. Continue from where you stopped and " +
        "finish the request, or say in one line which step is blocked and why. Do not stop again " +
        "without saying which steps are left."

private const val INCOMPLETE_NUDGE: String =
    "You declared the task complete, but the last tool you ran had failed, so the declaration was " +
        "not accepted. Either fix the failure and verify it, or reply with what actually remains " +
        "unfinished. Do not claim success you have not seen."

private const val WRAP_UP_PAYLOAD: String =
    "You have reached the step limit for this request, so no tools are available now. Reply in " +
        "text only, in this order: (1) what you actually completed and what proves it, (2) what is " +
        "still unfinished, (3) the single next step the user should take. Do not claim anything " +
        "you did not see a tool confirm."
