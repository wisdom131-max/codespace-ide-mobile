package com.codespace.ide.chat.panel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codespace.ide.chat.keys.StoredEndpoint
import com.codespace.ide.chat.keys.StoredKeySlot
import com.codespace.ide.chat.ui.ChatRenderState
import com.codespace.ide.chat.ui.ChatRowModel
import com.codespace.ide.chat.ui.ChatTokens
import com.codespace.ide.chat.ui.NativeChatListRenderer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * WP2 (d-min): the chat panel on the rebuilt engine. Native renderer behind
 * the ChatListRenderer interface (WebView can replace it later), input row
 * with send/cancel, retry, provider/model/key selection from the WP1
 * read-only migration, "Thinking Ns" until the first delta, send budget with
 * "Send anyway?". Attachment chips are a WP8 placeholder (rendered by the
 * same component library when attachments return).
 */
/**
 * Project 1.10: the live research line, appended only while a round is running.
 *
 * Extracted rather than written inline in the composable, per the project's bytecode rule: the
 * list append is a plain function call and the composable body stays small.
 */
private fun withResearchLine(
    rows: List<ChatRowModel>,
    line: String,
): List<ChatRowModel> = if (line.isBlank()) rows else rows + ChatRowModel.InfoNote(line)

/**
 * 2026-12-29: the retry counter, injected at render time the same way the research line is, so it
 * lives exactly as long as the state says so and never becomes history. Codex draws this in the
 * bottom pane; this is our status area.
 */
private fun withRetryLine(
    rows: List<ChatRowModel>,
    line: String,
): List<ChatRowModel> = if (line.isBlank()) rows else rows + ChatRowModel.InfoNote(line)

@Composable
fun ChatPanelScreen(
    projectId: String,
    tokenStore: com.codespace.ide.data.SecureTokenStore,
    /** Batch 2: opens a staged file in the editor so the review strip is reachable. */
    onOpenFile: (String) -> Unit = {},
    /** M2: the header's close control. Null when the host cannot close the panel. */
    onClosePanel: (() -> Unit)? = null,
    /** M3: "Move Chat into Editor Area". Null when this host has no editor area. */
    onMoveToEditor: (() -> Unit)? = null,
    /**
     * Editor handoff (2026-10-31): a prompt built by the editor's AI menus, waiting to be sent.
     * Before this existed the shell stored the prompt and nothing read it, so every AI action in
     * the editor produced no answer at all.
     */
    pendingPrompt: String? = null,
    /** Called once the prompt has actually been handed to the session, so the shell can clear it. */
    onPromptConsumed: () -> Unit = {},
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // M3: ONE runtime per process, reference counted. A second window must share the same
    // manager (and therefore the same ChatSession per conversation = a single writer), and
    // closing one window must not cancel a stream running in the other.
    val manager = remember { ChatRuntime.acquire(ctx, tokenStore) }
    DisposableEffect(Unit) { onDispose { ChatRuntime.release() } }
    var showSessions by remember(projectId) { mutableStateOf(false) }
    val activeId by manager.activeSessionFlow(projectId).collectAsState()
    if (showSessions) {
        com.codespace.ide.chat.panel.sessions.SessionsPanel(
            projectId = projectId,
            manager = manager,
            activeId = activeId,
            onSwitched = { showSessions = false },
            onBackToChat = { showSessions = false },
        )
    } else {
        ChatBody(
            projectId = projectId,
            tokenStore = tokenStore,
            onOpenFile = onOpenFile,
            manager = manager,
            activeId = activeId,
            onOpenSessions = { showSessions = true },
            // A new session that could not be created opens the Sessions surface, which is the
            // one place that reports a session-table problem. Failures are never swallowed.
            onNewSession = {
                // PHASE 7: a new chat carries the current one forward instead of starting blank.
                // Blank sessions still exist - they are created from the Sessions surface.
                val carried = startHandoffSession(
                    manager, ctx, projectId, activeId,
                )
                if (carried == null) showSessions = true
            },
            onClosePanel = onClosePanel,
            onMoveToEditor = onMoveToEditor,
            pendingPrompt = pendingPrompt,
            onPromptConsumed = onPromptConsumed,
        )
        // 2026-12-19 (owner, "fill up all the gaps"): an MCP server that stops to ask the owner
        // something. It is emitted at the screen root so it is visible whatever the transcript is
        // doing, and answering it is what the server receives.
        McpElicitationDialog()
        // 2026-12-19 (owner): the four-answer sampling prompt, VS Code's own question and options.
        McpSamplingDialog()
    }
}

/** The conversation surface: transcript, staged rows, composer. Unchanged apart from the header. */
@Composable
private fun ChatBody(
    projectId: String,
    tokenStore: com.codespace.ide.data.SecureTokenStore,
    onOpenFile: (String) -> Unit,
    manager: ChatSessionManager,
    activeId: String,
    onOpenSessions: () -> Unit,
    onNewSession: () -> Unit,
    onClosePanel: (() -> Unit)?,
    onMoveToEditor: (() -> Unit)?,
    pendingPrompt: String?,
    onPromptConsumed: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // OWNER REPORT (2026-11-23): a new session showed "Gemini key not found" and looked like it had
    // forgotten every setting. The settings store is opened lazily; any read before that silently
    // answered with DEFAULTS, and the default provider is Gemini. Open it first, every time.
    ChatSettingsPrefs.ensure(ctx)
    val session = remember(projectId, activeId) { manager.session(projectId, activeId) }
    // M3: voice transcripts live beside the transcripts, keyed by the SAME conversation, so a
    // dictation can never be shown under another session's name.
    val voiceStore = remember(projectId) {
        com.codespace.ide.chat.voice.VoiceTranscriptStore(java.io.File(ctx.applicationContext.filesDir, "chat/voice"))
    }
    var notice by remember(projectId) { mutableStateOf<String?>(null) }
    var showOverflow by remember(projectId) { mutableStateOf(false) }
    // Item 9: the approvals level lives one tap from the header now, not buried in prefs.
    var showApprovals by remember(projectId) { mutableStateOf(false) }
    var flowLevel by remember(projectId) {
        mutableStateOf(com.codespace.ide.agent.ChatPermissionStore.level(ctx))
    }
    var showContextWindow by remember(projectId) { mutableStateOf(false) }
    var embeddingRowHidden by remember(projectId) { mutableStateOf(ChatSettingsPrefs.embeddingStatusHidden()) }
    var showTranscripts by remember(projectId) { mutableStateOf(false) }
    var transcriptRead by remember(projectId) { mutableStateOf(com.codespace.ide.chat.voice.VoiceTranscriptRead(emptyList())) }
    var viewByDefault by remember { mutableStateOf(ChatSettingsPrefs.showChatByDefault()) }
    // Project 2.26: voice mode is opened by the user, never on its own. Declared here because the
    // read-aloud effect below must stand down while voice mode owns the audio.
    // P7.D: read a finished reply aloud - opt-in, remembered, and inert when the device cannot speak.
    var readAloud by remember { mutableStateOf(ChatSettingsPrefs.readAloud()) }
    var speechState by remember { mutableStateOf<SpeechState>(SpeechState.Loading) }
    val speech = rememberSpeaker { speechState = it }
    // Attribution: the journal is process-wide, so the session that owns this screen claims it.
    val localCtx = androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(projectId, activeId) {
        com.codespace.ide.agent.AgentWriteJournal.activeSessionId = activeId
        // M5: memory reads/writes are attributed to this conversation, so "current session only"
        // has a session to be scoped to.
        com.codespace.ide.agent.MemoryScopeState.activeSessionId = activeId
        // STAGE 4: a fact Copilot saves is dated from THIS conversation's transcript header, never
        // from the fact's own save time.
        com.codespace.ide.agent.facts.FactSourceContext.claim(
            conversationId = activeId,
            projectId = projectId,
            transcriptRoot = java.io.File(localCtx.filesDir, "chat"),
        )
        // Project 3.2: a task plan belongs to the conversation that made it, so two sessions cannot
        // overwrite each other's plan and both look finished.
        com.codespace.ide.agent.goal.PlanState.claim(activeId)
        com.codespace.ide.agent.reflect.ReflectionState.claim(activeId)
        // Stage 4.3: prerequisite evidence outlives the process, so a resumed conversation does not
        // have to prove the same things again - and does not re-run a write that already landed.
        com.codespace.ide.agent.runtime.PrereqLedger.attach(
            com.codespace.ide.agent.runtime.PrereqStore.get(localCtx.applicationContext),
            activeId,
            com.codespace.ide.agent.goal.PlanState.plan(activeId)?.revision ?: 0,
        )
        onDispose { }
    }
    // U1 (build 657 findings a/d): the OPENING selection is RESOLVED from what the
    // owner actually has a key for - never an unconfigured preset, never a pair whose
    // provider and model disagree (the 657 "ollama · gemini-3.8-flash" bug).
    // B1: a failed settings read is retryable. The nonce re-runs resolution in place; the
    // session keeps its current selection, so a storage hiccup never blanks the chat.
    var settingsRetry by remember(projectId) { mutableStateOf(0) }
    var resolved by remember(projectId, settingsRetry) {
        mutableStateOf(initialResolvedSelection(manager.reader))
    }
    LaunchedEffect(resolved) {
        (resolved as? ResolvedSelection.Ready)?.let { session.select(it.selection) }
    }
    val state by session.ui.collectAsState()
    val selection by session.selection.collectAsState()
    // The model the waiting line names, so a slow model is identifiable rather than "the model".
    val modelLabelNow = selection.modelId
    // The one place an editor-built prompt becomes a message. Keyed on streaming as well, so a
    // prompt that arrives mid-turn is sent when the turn ends instead of being dropped.
    LaunchedEffect(pendingPrompt, state.streaming) {
        val prompt = pendingPrompt
        if (prompt.isNullOrBlank() || state.streaming) return@LaunchedEffect
        session.send(prompt)
        onPromptConsumed()
    }
    // Batch 1: warm the workspace block off the UI thread and refresh it on every
    // streaming->idle transition (turn finished, cancelled or failed). The send path
    // reads only the cache, so a slow filesystem can never delay a message, while the
    // block still reflects the file the user has open right now.
    LaunchedEffect(projectId, state.streaming) {
        if (!state.streaming) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                WorkspaceContextSource.warm(ctx.applicationContext, projectId)
            }
        }
    }
    // Batch 2: the staged store is scoped to THIS chat session, so proposals from two
    // projects can never be mixed, and the in-editor strip (which reads the same id)
    // always describes the same proposals the panel lists.
    DisposableEffect(projectId) {
        com.codespace.ide.chat.PendingChangesStore.activeSessionId = projectId
        onDispose { if (com.codespace.ide.chat.PendingChangesStore.activeSessionId == projectId)
            com.codespace.ide.chat.PendingChangesStore.activeSessionId = null }
    }
    val stagedRevision = com.codespace.ide.chat.PendingChangesStore.revision.value
    val staged = remember(projectId, stagedRevision) {
        com.codespace.ide.chat.PendingChangesStore.pendingFor(projectId)
    }
    var stagedNote by remember(projectId) { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    // ONE voice loop (owner request 2026-11-23): dictation, read-aloud and interruption are the
    // same turn, so they share one state instead of three independent ones.
    val voice = rememberVoiceLoop(
        speaker = speech,
        onProblem = { reason -> notice = reason },
        onTranscript = { text ->
            val failure = voiceStore.append(projectId, activeId, text, System.currentTimeMillis())
            if (failure != null) {
                notice = failure
            } else {
                input = if (input.isBlank()) text else input.trimEnd() + " " + text
                notice = "Dictated into the composer. Review it, then send."
            }
        },
    )
    // Read-aloud runs through the loop, so a spoken reply can be talked over. Declared after the
    // loop because it uses it.
    val lastSpokenReply = session.ui.value.rows.lastOrNull { it is ChatRowModel.AssistantStream && !it.cursorOn }
    // OUR CAPS SCALE WITH THE MODEL (owner request 2026-11-25): the window is reported here on every
    // selection change, so PromptBudget can size the instruction whether or not the context panel is
    // open. Without this the scaling would never switch on and the caps would stay fixed.
    androidx.compose.runtime.LaunchedEffect(
        session.selection.value.providerId, session.selection.value.modelId,
    ) {
        com.codespace.ide.chat.panel.PromptBudget.observeWindow(
            com.codespace.ide.engine.ModelCatalog
                .capabilityFor(session.selection.value.providerId, session.selection.value.modelId)
                ?.contextTokens ?: 0,
        )
    }

    androidx.compose.runtime.LaunchedEffect(lastSpokenReply, readAloud) {
        val row = lastSpokenReply as? ChatRowModel.AssistantStream ?: return@LaunchedEffect
        if (readAloud) voice.speak(row.text)
    }
    // WP8: system picker; bytes are STAGED at attach time (read fully once),
    // then only name + mime + base64 live in memory until the send.
    val attachLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) readAttachment(ctx, uri, session) }
    val pending by session.pending.collectAsState()
    // Pick: the in-app file manager (owner reference 2026-10-31) replaces the bare system sheet
    // as the primary path; the sheet stays as "Add from Phone" inside it.
    var showPicker by remember(projectId) { mutableStateOf(false) }
    var showHub by remember(projectId) { mutableStateOf(false) }
    var connectCard by remember(projectId) { mutableStateOf<String?>(null) }
    // PHASE 4c: the service whose setup is open inline in the chat.
    var setupService by remember(projectId) { mutableStateOf<String?>(null) }
    // U3: composer mode. Item 18: it is now restored from THIS session's metadata, keyed on
    // (project, session), so Agent/Edit survive an app restart and switching sessions restores
    // each session's own mode. Ask stays the default only for a session that never chose one.
    var chatMode by remember(projectId, activeId) {
        mutableStateOf(ChatModePersistence.load(manager, projectId, activeId))
    }
    // The recovery planner needs the live mode: a dispatch before any claim is treated as Ask.
    androidx.compose.runtime.LaunchedEffect(chatMode) {
        com.codespace.ide.agent.runtime.RuntimeSession.claimMode(chatMode.name)
    }

    var showSelect by remember { mutableStateOf(false) }
    var showKeys by remember { mutableStateOf(false) }
    var showChatLog by remember { mutableStateOf(false) }
    val c = ChatTokens.LocalChatColors.current
    val scroll = rememberScrollState()
    // Item 3: shared follow flag + a scope for the one-tap jump back to the newest message.
    val follow = remember { FollowFlag() }
    val jumpScope = androidx.compose.runtime.rememberCoroutineScope()

    // "Thinking Ns" ticker: recompute while streaming with no visible delta yet.
    var thinkTickMs by remember { mutableStateOf(0L) }
    // Project 1.10: research progress. The search thread publishes what it is doing; this reads it
    // on a ticker so a multi-ask round is visible while it runs, and clears when it ends.
    var researchLine by remember { mutableStateOf("") }
    // 2027-01-01: and what a silent-stop continuation is doing, through the same render-time line,
    // so a working re-ask can never look like a hang again.
    var workLine by remember { mutableStateOf("") }
    // 2027-01-01: a tick so the waiting line recomputes while a turn is open.
    var waitTick by remember { mutableStateOf(0L) }
    LaunchedEffect(state.streaming) {
        while (state.streaming) {
            researchLine = com.codespace.ide.agent.research.ResearchProgress.snapshot()
                ?.line(System.currentTimeMillis()) ?: ""
            workLine = com.codespace.ide.chat.panel.SilentContinuation.snapshot()
            waitTick = System.currentTimeMillis()
            delay(500)
        }
        researchLine = ""
        workLine = ""
    }
    // 2027-01-01 (a dead wire, closed): WorkingState.waitingLine had NO caller anywhere in the app,
    // so a slow provider's first word and a queued message were never explained on screen. It is
    // drawn here in the same status area as the retry counter, and only after three seconds, so a
    // normal fast turn is not narrated at. Claude keeps waitingLines for exactly this.
    var awaitingSince by remember { mutableStateOf(0L) }
    LaunchedEffect(state.awaitingFirstWord) {
        awaitingSince = if (state.awaitingFirstWord) System.currentTimeMillis() else 0L
    }
    val waitedMs = if (awaitingSince > 0L) waitTick - awaitingSince else 0L
    val waitLine: String =
        if (com.codespace.ide.chat.panel.WorkingState.waitingLineVisible(
                state.queuedCount, state.awaitingFirstWord, waitedMs,
            )
        ) {
            com.codespace.ide.chat.panel.WorkingState.waitingLine(
                state.queuedCount, state.awaitingFirstWord, modelLabelNow,
            ) ?: ""
        } else {
            ""
        }
    // PROJECT SEVEN 7.1D: the list is a scrolling Column with no follow logic, so a new message or a
    // growing reply could arrive entirely off-screen. Following unconditionally is worse: it yanks the
    // reader back down while they are reading earlier content. So follow only when they are already at
    // the bottom (within one line of it), and never otherwise. This is the smallest correction - no
    // new state, no redesign of the list.
    LaunchedEffect(state.rows.size, state.streaming) {
        val atBottom = com.codespace.ide.chat.ui.ChatScrollFollow.shouldFollow(scroll.value, scroll.maxValue)
        if (atBottom && scroll.maxValue > 0) {
            try {
                scroll.animateScrollTo(scroll.maxValue)
            } catch (_: Throwable) {
                // A cancelled scroll (the reader took over) is not an error worth surfacing.
            }
        }
    }

    LaunchedEffect(state.streaming, state.firstDeltaMs) {
        while (state.streaming && state.firstDeltaMs == 0L) {
            thinkTickMs = System.currentTimeMillis()
            delay(500)
        }
    }


    // OWNER REPORT (2026-11-23): "my keyboard pops up and covers the whole input box so I can't see
    // what I'm typing". The panel never asked for the keyboard inset, so the composer sat underneath
    // it. imePadding lifts the panel by exactly the keyboard height; where the window already
    // resizes (adjustResize) the inset arrives consumed and this adds nothing, so it cannot
    // double-count. The composer therefore stays visible whether or not the host resizes.
    Column(Modifier.fillMaxSize().background(c.bg).imePadding()) {
        // U3: the model picker lives in the composer toolbar where the reference puts it.
        // M2: the header carries the surface title and the session controls.
        ChatPanelHeaderRow(
            title = "Chat",
            colors = c,
            onSessions = onOpenSessions,
            // OWNER REQUEST (2026-11-23): our own listening surface, not Google's activity. The
            // header chip now carries the animation, so the state and level are passed to it.
            onMic = voice.toggle,
            micState = voice.state,
            micLevel = voice.level,
            onNewSession = onNewSession,
            onOverflow = { showOverflow = true },
            onClose = onClosePanel,
        )
        // A result the user must see (undo outcome, dictation problem, transcript state).
        // Cleared when they open another surface; never a silent failure.
        notice?.let { ChatNoticeLine(it, c) { notice = null } }
        // M4: an empty conversation shows the welcome composition instead of an empty list.
        // Only when NOTHING is happening: a stream, a staged attachment or a setup problem all
        // deserve their own surface, never a welcome screen on top of live state.
        if (resolved is ResolvedSelection.Ready && state.rows.isEmpty() && !state.streaming && pending.isEmpty()) {
            androidx.compose.foundation.layout.Box(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) { ChatEmptyWelcome(c) }
        } else
        androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = ChatTokens.PAD_HORIZONTAL.dp)
        ) {
            if (resolved is ResolvedSelection.NeedsSetup) {
                SetupNeededState(onOpenProviders = { showSelect = true })
            } else if (resolved is ResolvedSelection.Unavailable) {
                // B1: the pair is intact and still selected; only the read failed.
                SettingsUnreadableState(
                    detail = (resolved as ResolvedSelection.Unavailable).reason,
                    onRetry = { settingsRetry++ },
                )
            } else {
                // VS CODE'S CONVERSATION PROGRESS (owner decision 2026-11-24): the section is fed by
                // the steps the engine persisted for THIS conversation, grouped into turns, plus the
                // activity happening right now, which the collapsed header names while running.
                // DEVICE REPORT (2026-12-04): the key includes the tree revision, so a node written
                // at the end of a turn (a checkpoint) appears without waiting for a row to change.
                val storedSteps = remember(state.rows.size, state.treeRevision, activeId) {
                    runCatching {
                        com.codespace.ide.chat.ThinkingTreeStore.load(localCtx, projectId, activeId)
                            .map {
                                com.codespace.ide.chat.ui.TreeStep(
                                    id = it.nodeId,
                                    turnId = it.turnId ?: "",
                                    label = it.label,
                                    detail = it.detail,
                                    ok = it.ok,
                                    command = it.command,
                                    output = it.output,
                                )
                            }
                    }.getOrDefault(emptyList())
                }
                val liveSteps = liveThinkingSteps(state.rows)
                val liveLabel = liveSteps.lastOrNull()?.takeIf { it.isNotBlank() } ?: ""
                // VS CODE'S VISIBILITY RULES, from chatListRenderer.ts and chatThinkingContentPart.ts:
                // isEmptyThinkingPart() makes a thinking part with no value a TERMINATOR that renders
                // nothing, and shouldCreateGroupedThinkingPart() decides whether a part exists at all.
                // Ours was created for EVERY streaming turn, empty or not - which is why it showed
                // whenever it liked. No steps, no section.
                // The active part is also marked inactive rather than removed when the response
                // finishes, so the work stays readable. Ours vanished the moment streaming stopped,
                // the opposite of the persistence the owner asked for.
                // OWNER FIX (2026-11-29): VS Code's thinking part EXISTS for the whole turn and
                // shows its working title; ours only existed once a step had been recorded, so a
                // turn that recorded no step showed nothing at all - "the new tree never appears".
                // The section now exists while the turn is in flight, and still renders nothing
                // once the turn is over and no step was recorded.
                // OWNER REPORT (2026-12-01): the tree was ONE section pinned near the newest reply,
                // so older turns' work could not be read back, and the same work also drew as loose
                // grey rows underneath it. Each FINISHED turn now keeps its own section, in place,
                // and its work notes are no longer drawn as standalone rows.
                // 2026-12-27: paused spans (a retry wait) are not work and are subtracted, so a
                // slow provider cannot inflate the number the reader is watching.
                val thinkingSeconds = com.codespace.ide.chat.panel.WorkingState
                    .elapsedSeconds(state.streamStartedMs, state.pausedMs, thinkTickMs).toInt()
                var rows = com.codespace.ide.chat.ui.ThinkingPlacement.apply(
                    rows = state.rows,
                    stored = storedSteps,
                    running = state.streaming,
                    seconds = thinkingSeconds,
                )
                // The turn in flight is drawn live, above the reply it is still writing. When the
                // store has not caught up yet (a step recorded a moment ago), the live list stands in
                // for it rather than showing nothing.
                val liveSectionNeeded = state.streaming || (storedSteps.isEmpty() && liveSteps.isNotEmpty())
                if (liveSectionNeeded) {
                    val thinkingRow = ChatRowModel.Thinking(
                        thinkingSeconds,
                        steps = liveSteps,
                        // The live turn renders from stored steps too, so a step looks the same
                        // while it runs and after the turn closes.
                        tree = if (state.streaming) {
                            com.codespace.ide.chat.ui.ThinkingPlacement.liveTurn(
                                storedSteps, state.activeTurnId,
                            )
                        } else storedSteps,
                        liveLabel = liveLabel,
                        running = state.streaming,
                        // Its own key, so the live section's open state cannot collide with the
                        // ROOT_TURN bucket that a blank key falls into.
                        turnKey = state.activeTurnId,
                    )
                    // 2027-01-01 (owner: "it doesn't stay with the message that triggered it"). This
                    // inserted the live tree before the LAST reply in the transcript, which during a
                    // turn is the PREVIOUS turn's reply, so a running tree jumped into older history.
                    // The anchor is the message that started this turn, after its own work notes.
                    val liveAt = com.codespace.ide.chat.ui.ThinkingPlacement.liveAnchor(rows)
                    rows = rows.take(liveAt) + thinkingRow + rows.drop(liveAt)
                }
                // 2026-12-27: the three states the reader needs while work is slow or just stopped.
                // While a turn is open: the tool window, else why nothing has appeared. After it
                // closes: one line saying what is still open, which is the nudge.
                // 2026-12-27 (owner, screenshot: "Running list_available_plugins_to_install" drawn
                // as a grey row inside the conversation; "I want the grey box one line gone from my
                // app"). The working line is a STATE of the turn, not a message in it. Drawing it as
                // a transcript row put engine narration into the chat. The fact is not lost: it is
                // recorded in the diagnostics log where the tool name changes (ChatSession).
                // modelLabelNow / openSteps still feed the state, so nothing else moves.

                // 2026-12-31: the day dividers are derived here, from the messages' own times, so
                // they exist only while drawing and can never be stored or restored.
                rows = ChatDayDivider.withDividers(
                    withResearchLine(withRetryLine(rows, workLine), researchLine),
                )
                // Batch 3: follow the newest content while the user is at the bottom, and
                // never fight them once they scroll up. Emits nothing.
                TranscriptAutoScroll(scroll, transcriptGrowthKey(rows), follow)
                NativeChatListRenderer.MessageList(
                    ChatRenderState(
                        // 2026-12-23 (owner): long press on his own message starts an edit; the
                        // text goes into the field and the send replaces it from there.
                        onEditMessage = { idx ->
                            session.beginEdit(idx)?.let { input = it }
                        },
                        rows = rows,
                        conversationKey = activeId,
                        activeTurnId = state.activeTurnId,
                        // 2026-12-25: a file path in a reply opens the file, the same way the
                        // thinking tree's own path does.
                        onOpenPath = { path -> onOpenFile(path) },
                        onRetry = { session.retry() },
                        onSendAnyway = { session.sendAnyway() },
                        onCancel = { session.dismissOverBudget() },
                        // Owner item 5: per-row removal, so a duplicate filename cannot take a
                        // sibling attachment with it.
                        onRemoveChip = { chip -> session.removePendingAt(chip.index) },
                        onDismissRow = { row -> session.dismissRow(row) },
                        // BATCH 7: Insert goes to whatever editor is on screen right now;
                        // false (no editor) is reported by the card, not swallowed here.
                        onInsertCode = { code -> com.codespace.ide.editor.EditorInsertBus.insert(code) },
                    ),
                    Modifier.fillMaxWidth(),
                )
            }
        }
            // Item 3: the way back, overlaid so it never consumes a row of the conversation.
            // Owner item 4: hidden while at the bottom (VS Code parity) and, after arriving at the
            // bottom, lingering 3s then hiding - instead of the old "visible for as long as the
            // follow flag is false" which read as a permanently visible arrow.
            if (rememberJumpButtonVisible(scroll)) {
                androidx.compose.foundation.layout.Box(
                    // 2026-12-31 (owner): centred over the transcript instead of pinned to the
                    // right edge, which is where his app shows it.
                    Modifier
                        .align(androidx.compose.ui.Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                ) {
                    JumpToLatestButton(c, streaming = state.streaming) {
                        jumpScope.launch { follow.jumpToLatest(scroll) }
                    }
                }
            }
        }
        // Section 7 — ORDER MATTERS and is deliberate: the approval card (work awaiting
        // authorization) sits ABOVE the Files Changed row (work already done). They are never
        // the same operation shown twice, so the eye reads "pending" then "completed".
        // A tool asked to show a Connect card: this is the surface it promised.
        // OWNER REQUEST (2026-11-24): set when the card was asked for to change permissions.
        var connectorManageMode by remember { mutableStateOf(false) }
        LaunchedEffect(state.streaming) {
            if (!state.streaming) {
                // Read the purpose BEFORE the card id: the manager hands both back once.
                val cardPurpose = com.codespace.ide.agent.AgentConnectorManager.consumePendingConnectPurpose()
                com.codespace.ide.agent.AgentConnectorManager.consumePendingConnectCard()?.let { svc ->
                    // OWNER INSTRUCTION (2026-12-14): "instead of one popping up 2 did... I want the
                    // one with connect and reject". The 2026-11-23 behaviour opened the setup panel
                    // at the same time as the card, which drew two surfaces for one request. The card
                    // is the request; Connect on it opens setup (`onConnect` below), and Reject ends
                    // it. Only the card is raised here.
                    // 2026-12-14 (owner): "remove the second surface that still mounts". Setting the
                    // card now clears the setup panel in the same breath, so the two can never be on
                    // screen together no matter which path raised them.
                    setupService = null
                    connectCard = svc
                    connectorManageMode =
                        cardPurpose == com.codespace.ide.agent.AgentConnectorManager.PURPOSE_PERMISSIONS
                }
            }
        }
        val connectCtx = androidx.compose.ui.platform.LocalContext.current
        connectCard?.let { svc ->
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(horizontal = ChatTokens.PAD_HORIZONTAL.dp, vertical = ChatTokens.GAP_TIGHT.dp)) {
                ConnectorConnectCard(
                    displayName = com.codespace.ide.agent.AgentConnectorManager.displayNameFor(svc),
                    colors = c,
                    // PHASE 4c: setup happens HERE. The card used to set showHub = true and hand
                    // the user to the Connectors Hub to find the service again; the hub is
                    // unchanged for the Settings path, this surface does the same work in place.
                    onConnect = {
                        connectCard = null
                        // 2026-12-15 (owner): "it's supposed to be just 1 step I tap connect on the
                        // fancy one it takes me to the signing page". The plain inline panel was a
                        // second card asking for the same decision, so an OAuth service now goes
                        // straight to its sign-in page; only a personal-token service still needs a
                        // form to type into, because it has no page to open.
                        if (com.codespace.ide.agent.AgentConnectorManager
                                .isPersonalTokenService(svc)
                        ) {
                            setupService = svc
                        } else {
                            notice = com.codespace.ide.agent.AgentConnectorManager
                                .connectService(svc, null, connectCtx)
                        }
                    },
                    onReject = {
                        connectCard = null
                        notice = "Connector request dismissed. The assistant is told on your next message."
                    },
                )
            }
        }
        setupService?.let { svc ->
            ConnectorSetupInline(
                service = svc,
                startReauthorising = connectorManageMode,
                displayName = com.codespace.ide.agent.AgentConnectorManager.displayNameFor(svc),
                colors = c,
                onDone = { message ->
                    setupService = null
                    notice = message
                    // 2026-12-14 (owner): a finished sign-in is an invitation for the copilot to
                    // continue, not a notice to read. Only success starts a turn.
                    if (com.codespace.ide.chat.panel.ConnectorCompletion.isConnected(message)) {
                        session.send(
                            com.codespace.ide.chat.panel.ConnectorCompletion.turnFor(
                                com.codespace.ide.agent.AgentConnectorManager.displayNameFor(svc),
                            ),
                        )
                    }
                },
                onCancel = { setupService = null },
            )
        }
        ChatApprovalCard()
        ChatQuestionCard()
        // Section 5: the Files Changed row exists only in Agent mode, and the row itself
        // renders nothing when the journal holds no real change.
        if (chatMode == ChatMode.AGENT) {
            ChatFilesChangedRow()
        }
        ChatStagedChangesRow(
        files = staged,
        onOpen = { path -> onOpenFile(path) },
        onApplyAll = {
            val out = com.codespace.ide.chat.PendingChangesStore.applyAll(projectId)
            stagedNote = stagedApplyNote(out)
        },
        onDiscardAll = {
            com.codespace.ide.chat.PendingChangesStore.discardAll(projectId)
            stagedNote = "Discarded " + staged.size + " proposal(s). Nothing was written."
        },
        note = stagedNote,
    )
    // Area 6: the Continue action sits directly above the composer, so it reads as a property of
    // the answer the composer is about to extend.
    ChatContinueBar(
        state = session.continuationUi.collectAsState().value,
        onContinue = { session.continueTurn() },
    )
    ChatResumeBar(
        action = session.resumeUi.collectAsState().value,
        onResume = { session.resumeInterruptedTurn() },
    )
    // OWNER REQUEST (2026-11-23): "I need VS Code's UI for steered and queued messages ... and I need
    // my queued messages to have a little pen glyph at the side so I can edit a queued message I sent
    // before the copilot gets to it."
    //
    // VS Code's own pattern: waiting messages are NOT transcript rows. They live as compact chips in
    // the input area, where the composer is, because that is where the owner's attention already is.
    // Ours were full-width grey cards inside the conversation, which scrolled away from the box they
    // described and read like system log lines. Now: one chip per waiting message, numbered in queue
    // order, one line of text, a pen to edit it and an X to cancel it. Steering gets the same
    // treatment with its own label, and can be withdrawn before the next step reads it.
    val queuedNow by session.queuedMessages.collectAsState()
    val steerNow by session.pendingSteerText.collectAsState()
    var editingQueued by remember { mutableStateOf<Int?>(null) }
    var editingQueuedText by remember { mutableStateOf("") }
    ChatQueueStrip(
        queued = queuedNow,
        steer = steerNow,
        // Read straight from the local rather than relying on an outer `c`: the strip is called from
        // a long composable and this keeps it correct even if the scope around it changes.
        colors = ChatTokens.LocalChatColors.current,
        onEdit = { i ->
            editingQueued = i
            editingQueuedText = queuedNow.getOrElse(i) { "" }
        },
        onDrop = { i -> session.dropQueued(i) },
        onWithdrawSteer = { session.clearSteer() },
    )
    editingQueued?.let { idx ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editingQueued = null },
            title = { Text("Edit queued message", fontSize = 15.sp) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = editingQueuedText,
                    onValueChange = { editingQueuedText = it },
                    label = { Text("Message") },
                    minLines = 2,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    session.editQueued(idx, editingQueuedText)
                    editingQueued = null
                }) { Text("Save") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { editingQueued = null }) { Text("Cancel") }
            },
        )
    }
    // 2026-12-31 (owner: the retry counter should not live in the conversation). Codex carries this
    // as EventMsg::StreamError and draws it in the bottom pane, so here it sits directly above the
    // composer, transient and outside the transcript.
    // 2027-01-01 (owner: "I want it changed back to only reconnecting 1/5 ... now the network under
    // it got to go because it looks like slop"). ONE line, the counter, exactly as before. The reason
    // is not lost: showReconnectNotice writes it to the chat log, which is where a fact like that
    // belongs, and Codex draws a single "Reconnecting... n/max" line too.
    if (state.retryStatus.isNotBlank()) {
        androidx.compose.material3.Text(
            state.retryStatus,
            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = ChatTokens.FONT_MICRO.sp,
            modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
        )
    } else if (waitLine.isNotBlank()) {
        androidx.compose.material3.Text(
            waitLine,
            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = ChatTokens.FONT_MICRO.sp,
            modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
        )
    }
    ChatInputComposer(
            value = input,
            onValueChange = { input = it; if (it.isBlank()) session.cancelEdit() },
            placeholder = if (resolved is ResolvedSelection.NeedsSetup)
                "Set up a provider to start"
            else if (session.editing.value != null)
                "Editing your message. Sending replaces it and removes what came after."
            else "Message " + selection.providerId,
            streaming = state.streaming,
            stopping = state.stopping,
            needsSetup = resolved is ResolvedSelection.NeedsSetup,
            modelLabel = selection.modelId,
            effortLabel = null,
            mode = chatMode,
            onModeChange = {
                chatMode = it
                // The chip and the request must never disagree.
                session.mode = it
                // Item 18: remembered per session. A failed write is reported, never swallowed:
                // the user chose a mode and must not be told nothing.
                if (!ChatModePersistence.save(manager, projectId, activeId, it)) {
                    // DEVICE REPORT (2026-11-23): this used to revert the chip to the stored value,
                    // which on a failed read was ASK - so the user picked Agent, the app quietly put
                    // it back, and every turn after that was enforced as Ask. The session keeps the
                    // mode the user chose and SAYS that it will not survive a restart, instead of
                    // pretending the choice never happened.
                    chatMode = it
                    session.mode = it
                    notice = it.label + " mode is on for this session, but it could not be saved for next time."
                }
            },
            attachments = session.chipsFor(pending),
            // BUG (owner 2026-11-23): "tapping the x for one attached file removes the rest".
            // removePending(name) filtered the list BY NAME, so two attachments that happened to
            // share a name (or any picker that repeats one) all vanished together. The chip already
            // carries its position, so removal is by position: exactly one row, every time.
            onRemoveAttachment = { chip -> session.removePendingAt(chip.index) },
            onAddContext = { showPicker = true },
            onComposerCommand = { id ->
                when (id) {
                    "clear" -> session.clearConversation()
                    "attach" -> showPicker = true
                    // 2026-11-05 (tool discovery): answer from the execution registry, in the
                    // transcript, so the list cannot drift from what the agent can really call.
                    // 2026-11-12 (/tools picker): grouped catalogue instead of one flat list, so
                    // "which tools do I have for X" is answerable without reading 110 names.
                    // 2026-12-06: /revert plans first and applies only on "/revert go".
                    "revert" -> session.handleRevertCommand()
                    "tools" -> session.note(
                        ToolCatalogue.describe(
                            mode = chatMode,
                            mcpCached = com.codespace.ide.agent.McpClientManager
                                .cachedToolNames(ctx),
                        )
                    )
                    // 2026-12-24: every other menu row is a command the door already runs, so the
                    // menu cannot offer something the app cannot carry out.
                    else -> session.handleSlashCommand("/" + id)
                }
            },
            onOpenModel = { showSelect = true },
            onTools = { showKeys = true },
            onSend = {
                // 2026-12-24: a leading /command runs here, through machinery that already exists,
                // instead of becoming a message to the model.
                if (input.isNotBlank() && session.handleSlashCommand(input)) {
                    input = ""
                } else if (input.isNotBlank()) {
                    // Sending is an explicit request to see the answer, so this re-pins the
                    // view even when the user had scrolled up to read history.
                    follow.recordUserFollow(true)
                    session.send(input)
                    input = ""
                    jumpScope.launch { follow.jumpToLatest(scroll) }
                }
            },
            onStop = { session.cancel() },
            // PHASE 8b: the chevron's first entry is a real stop-then-send, not a Stop that
            // throws the typed message away.
            onStopAndSend = {
                if (input.isNotBlank()) {
                    val text = input
                    input = ""
                    session.stopAndSend(text)
                } else {
                    session.cancel()
                }
            },
            // PHASE 2: keep the message without killing the answer being written. The field is
            // cleared only when the session actually accepted it, so a refusal cannot eat text.
            onQueue = {
                if (input.isNotBlank() && session.queueMessage(input)) input = ""
            },
            // PHASE 3: steer the running turn. Same rule - the text is only consumed on acceptance.
            onSteer = {
                if (input.isNotBlank() && session.steerMessage(input)) input = ""
            },
            // The visible "Local Approvals: Auto-all" row is GONE at the owner's request
            // (spec section 4). Only the LABEL went: ChatPermissionStore is untouched and
            // AgentFlowGate still consults it before every tool call, and ChatApprovalCard
            // still asks when the level requires it.
        )
    }
    if (showOverflow) {
        ChatOverflowMenu(
            items = ChatOverflowSpec.items(
                canUndo = com.codespace.ide.chat.panel.edits.LastEditActions.canUndo(activeId),
                canRedo = com.codespace.ide.chat.panel.edits.LastEditActions.canRedo(activeId),
                viewByDefault = viewByDefault,
                readAloud = readAloud,
                canMoveToEditor = onMoveToEditor != null,
                approvalsLabel = ApprovalLevelSpec.menuLabel(flowLevel),
            ),
            colors = c,
            onPick = { action ->
                showOverflow = false
                when (action) {
                    ChatOverflowAction.UNDO_LAST_EDIT -> {
                        notice = com.codespace.ide.chat.panel.edits.LastEditActions.undo(activeId)
                    }
                    ChatOverflowAction.REDO_LAST_EDIT -> {
                        notice = com.codespace.ide.chat.panel.edits.LastEditActions.redo(activeId)
                    }
                    ChatOverflowAction.MOVE_TO_EDITOR_AREA -> onMoveToEditor?.invoke()
                    ChatOverflowAction.MOVE_TO_NEW_WINDOW -> {
                        val launched = runCatching {
                            ctx.startActivity(
                                com.codespace.ide.chat.window.ChatWindowActivity.intentFor(ctx, projectId),
                            )
                        }
                        notice = launched.exceptionOrNull()?.let {
                            "Could not open a chat window (" + (it.message ?: "unknown") + ")."
                        }
                    }
                    ChatOverflowAction.SHOW_VOICE_TRANSCRIPTS -> {
                        transcriptRead = voiceStore.read(projectId, activeId)
                        showTranscripts = true
                    }
                    ChatOverflowAction.CONTINUE_IN_NEW_SESSION -> {
                        // PHASE 7: one implementation, shared with the plus chip.
                        val summary = startHandoffSession(manager, ctx, projectId, activeId)
                        notice = summary
                            ?: "Could not create the new session; this conversation is unchanged."
                    }
                    ChatOverflowAction.READ_REPLIES_ALOUD -> {
                        // P7.D: off by default, remembered, and honest when the device cannot speak.
                        readAloud = !readAloud
                        com.codespace.ide.chat.panel.ChatSettingsPrefs.setReadAloud(readAloud)
                        // Turning it off silences the reply being read RIGHT NOW, not just the next
                        // one. Turning it on changes nothing about the reply already on screen.
                        if (!readAloud) voice.stop()
                        notice = when {
                            !readAloud -> "Replies will stay silent."
                            speech.state is SpeechState.Unavailable ->
                                (speech.state as SpeechState.Unavailable).reason
                            else -> "New replies will be read aloud."
                        }
                    }
                    ChatOverflowAction.MANAGE_APPROVALS -> showApprovals = true
                    ChatOverflowAction.SHOW_CONTEXT_WINDOW -> showContextWindow = true
                    ChatOverflowAction.SHOW_VIEW_BY_DEFAULT -> {
                        viewByDefault = !viewByDefault
                        ChatSettingsPrefs.setShowChatByDefault(viewByDefault)
                        notice = if (viewByDefault) {
                            "Chat will open by default when a project opens."
                        } else {
                            "Chat will stay closed until you open it."
                        }
                    }
                }
            },
            onDismiss = { showOverflow = false },
        )
    }
    if (showApprovals) {
        ApprovalLevelSheet(
            current = flowLevel,
            colors = c,
            onPick = { picked ->
                com.codespace.ide.agent.ChatPermissionStore.setLevel(ctx, picked)
                flowLevel = picked
                showApprovals = false
                notice = "Approvals: " + ApprovalLevelSpec.row(picked).label +
                    ". " + ApprovalLevelSpec.row(picked).detail
            },
            onDismiss = { showApprovals = false },
        )
    }
    // Live percentage: while the panel is open, re-read the embedding model every 700ms so a
    // download counts up instead of freezing at whatever it said when the panel was opened.
    // The words go in a strip under the header; the animation stays in the chip, which is where the
    // owner's screenshot puts it.
    // OWNER REQUEST (2026-11-24): the dictation placeholder is gone. Words go straight into the
    // composer and nothing is written above it first.
    if (showContextWindow) {
        ContextWindowPanel(
            colors = c,
            report = com.codespace.ide.engine.ContextMeter.latestFor(activeId),
            // OWNER REPORT (2026-11-23): the token numbers were not quite right. Two things were
            // missing, both of which VS Code has: what the provider actually billed, and a window
            // that belongs to the model currently selected rather than the one that last replied.
            usage = com.codespace.ide.engine.ContextMeter.usageFor(activeId),
            modelWindowTokens = com.codespace.ide.engine.ModelCatalog
                .capabilityFor(session.selection.value.providerId, session.selection.value.modelId)
                ?.contextTokens,
            onCompact = {
                showContextWindow = false
                notice = "Older turns are summarised automatically once the window fills."
            },
            onDismiss = { showContextWindow = false },
        )
    }
    if (showTranscripts) {
        VoiceTranscriptsDialog(
            transcripts = transcriptRead.items,
            skipped = transcriptRead.skipped,
            problem = transcriptRead.reason,
            colors = c,
            onClear = {
                notice = voiceStore.clear(projectId, activeId) ?: "Voice transcripts cleared."
                transcriptRead = voiceStore.read(projectId, activeId)
            },
            onDismiss = { showTranscripts = false },
        )
    }
    if (showPicker) {
        val root = com.codespace.ide.security.TrustState.activeProjectRoot(ctx)
        if (root.isNullOrBlank()) {
            showPicker = false
            notice = "Open a project before attaching files from it."
        } else {
            com.codespace.ide.chat.panel.attachments.AttachmentPickerDialog(
                root = root,
                colors = c,
                onDismiss = { showPicker = false },
                onStage = { file -> stageLocalFile(session, file) },
                onAddFromPhone = {
                    showPicker = false
                    attachLauncher.launch("*/*")
                },
            )
        }
    }
    if (showHub) {
        com.codespace.ide.ui.screens.ConnectorsHubSheet(
            onDismiss = { showHub = false; connectCard = null },
            focusServiceId = connectCard,
        )
    }
    if (showSelect) {
        ProviderModelDialog(
            manager = manager,
            tokenStore = tokenStore,
            current = selection,
            onApply = { sel ->
                session.select(sel)
                // A pair that cannot actually send (no key / foreign model / wrong base
                // URL) is applied for this view but NEVER persisted (657 regression).
                persistSelectionIfCoherent(manager.reader, sel)
                resolved = ResolvedSelection.Ready(sel)
                showSelect = false
            },
            onClearConversation = { session.clearConversation(); showSelect = false },
            onManageKeys = { showKeys = true; showSelect = false },
            onOpenChatLog = { showChatLog = true; showSelect = false },
            onDismiss = { showSelect = false },
        )
    }
    if (showKeys) {
        KeysManagerDialog(tokenStore = tokenStore, onDismiss = { showKeys = false })
    }
    // Chat Log: the door the owner asked for. Reachable from the picker sheet, because that is
    // where someone lands after a failure, and it costs no new screen.
    if (showChatLog) {
        ChatLogDialog(onDismiss = { showChatLog = false })
    }
}

/** U1: the real stored slot name for a provider (ai_<UPPERCASE>, claude for Anthropic). */
private fun slotKeyFor(providerId: String): String =
    com.codespace.ide.chat.keys.SlotNaming.primarySlot(providerId)

/** Minimal provider/model/key picker over the WP1 snapshot (WP7 replaces it). */
@Composable
private fun ProviderModelDialog(
    manager: ChatSessionManager,
    tokenStore: com.codespace.ide.data.SecureTokenStore,
    current: PanelSelection,
    onApply: (PanelSelection) -> Unit,
    onClearConversation: () -> Unit,
    onManageKeys: () -> Unit,
    onOpenChatLog: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    var refresh by remember { mutableStateOf(0) }
    val snapshot = remember(refresh) { manager.reader.snapshot() }
    var showEndpoints by remember { mutableStateOf(false) }
    if (showEndpoints) {
        CustomEndpointEditor(
            tokenStore = tokenStore,
            onClose = { showEndpoints = false; refresh++ },
            onSaved = { providerId, baseUrl ->
                // U1 (657 finding c): a saved endpoint is SELECTED, not left behind while
                // the old default stays on screen. Model = its first known id, else blank
                // ("Pick model" prompts for one) - never another provider's model.
                val epId = com.codespace.ide.chat.CustomEndpointStore.endpointIdForProvider(providerId) ?: ""
                // B2: strict reads. An UNREADABLE list yields no model (blank = "pick one")
                // instead of pretending the endpoint has none.
                val manualRead = com.codespace.ide.chat.CustomEndpointStore.readManualModels(epId)
                val liveRead = com.codespace.ide.chat.CustomEndpointStore.readLiveModels(epId)
                val model = (manualRead as? com.codespace.ide.chat.CustomEndpointStore.ModelRead.Loaded)
                    ?.ids?.firstOrNull()
                    ?: (liveRead as? com.codespace.ide.chat.CustomEndpointStore.ModelRead.Loaded)
                        ?.ids?.firstOrNull()
                    ?: ""
                // 2026-12-22: the same four-field rebuild the resolver had; the roles ride along.
                onApply(
                    current.copy(
                        providerId = providerId,
                        keySlot = slotKeyFor(providerId),
                        modelId = model,
                        baseUrl = baseUrl,
                    ),
                )
            },
        )
        return
    }
    var model by remember { mutableStateOf(current.modelId) }
    // 2026-12-21 (owner): "I want my providers selection in the chat panel be able to accept
    // picture generation and audio models because it doesn't as at now". Two slots beside the
    // chat model, so a provider that serves pictures or speech is usable WITHOUT giving up the
    // chat model, and a typed id is accepted whatever the endpoint's model list says - which is
    // the other half of his report, where a base URL whose /models answers nothing left nothing
    // to pick and the send was refused.
    var pictureModel by remember(current) { mutableStateOf(current.imageModelId) }
    var audioModel by remember(current) { mutableStateOf(current.audioModelId) }
    val pictureIdeas = remember {
        com.codespace.ide.engine.ModelCatalog.BUNDLED.map { it.idMatch }
            .filter { com.codespace.ide.engine.ModelKinds.kindOf(it) == com.codespace.ide.engine.ModelKind.IMAGE }
            .take(3)
    }
    val audioIdeas = remember {
        com.codespace.ide.engine.ModelCatalog.BUNDLED.map { it.idMatch }
            .filter { com.codespace.ide.engine.ModelKinds.kindOf(it) == com.codespace.ide.engine.ModelKind.AUDIO }
            .take(3)
    }
    // B2: bump to re-read the endpoint's model lists after a failed read.
    var pickerRetry by remember { mutableStateOf(0) }
    // 2026-12-17 (owner): the custom-endpoint order mode. [marks] holds endpoint ids in the order he
    // tapped them, so the number in each box IS its rank; nothing moves until he taps the glyph.
    var arranging by remember { mutableStateOf(false) }
    var marks by remember { mutableStateOf(emptyList<String>()) }
    var orderBump by remember { mutableStateOf(0) }
    // WP7: context-window override state (dialog-body scope; confirmButton reads it).
    var overrideText by remember(current) {
        mutableStateOf(
            ChatSettingsPrefs.contextOverride(current.providerId, model)?.toString() ?: "")
    }
    val c = ChatTokens.LocalChatColors.current
    // Providers with stored keys (WP1 read-only migration), custom endpoints last.
    val keyProviders: List<StoredKeySlot> = snapshot.keySlots.filter { it.hasKey }
    // 2026-12-17 (owner): custom endpoints in the order he last committed. Anything he has not
    // numbered keeps the store's own order below the numbered ones, and a stale stored id is
    // ignored rather than rendered.
    val customEndpoints: List<StoredEndpoint> = remember(snapshot, orderBump) {
        val byId = snapshot.endpoints.associateBy { it.id }
        EndpointOrder.arrange(snapshot.endpoints.map { it.id }, ChatSettingsPrefs.endpointOrder())
            .mapNotNull { byId[it] }
    }
    // U1: the coherence rules the dialog obeys (never invent a mixed pair).
    val cfg = remember(snapshot) { configuredProvidersFrom(snapshot) }
    // WP3: native adapters (Gemini/Anthropic) come from stored keys;
    // OpenAI-compatible presets carry their own base URLs; Ollama needs no key.
    val nativeRows: List<StoredKeySlot> = keyProviders.filter {
        it.providerId == "gemini" || it.providerId == "anthropic"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Provider and model") },
        text = {
            val dialogScroll = rememberScrollState()
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(dialogScroll)
            ) {
                nativeRows.forEach { slot ->
                    Text(
                        slot.providerId + (if (slot.poolIndex != null) " (key " + slot.poolIndex + ")" else ""),
                        color = if (slot.slotName == current.keySlot) c.accent else c.text,
                        fontSize = ChatTokens.FONT_SMALL.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                // U1: the previous provider's model is NEVER carried across
                                // (657 bug); a typed model only counts if it fits this family.
                                val typed = model.takeIf {
                                    it.isNotBlank() &&
                                        !com.codespace.ide.chat.panel.SelectionResolver
                                            .modelBelongsToAnotherFamily(slot.providerId, it)
                                }
                                val next = com.codespace.ide.chat.panel.SelectionResolver.applyProvider(
                                    slot.providerId, current, typed, cfg,
                                ) { pid -> slotKeyFor(pid) }
                                if (next != null) {
                                    model = next.modelId
                                    onApply(next.copy(keySlot = slot.slotName))
                                }
                            }
                            .padding(vertical = ChatTokens.GAP.dp),
                    )
                }
                com.codespace.ide.engine.ProviderPresets.ALL.forEach { p ->
                    // U1: real slot shape is ai_<UPPERCASE>; presence is per PROVIDER
                    // (pool slots included), so a saved key is never shown as missing.
                    val hasKey = keyProviders.any { it.providerId == p.providerId }
                    Text(
                        p.label + (if (!p.requiresKey) " (no key needed)"
                                   else if (hasKey) " (key stored)" else " (no key stored)"),
                        color = if (p.providerId == current.providerId) c.accent else c.text,
                        fontSize = ChatTokens.FONT_SMALL.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val typed = model.takeIf {
                                    it.isNotBlank() &&
                                        !com.codespace.ide.chat.panel.SelectionResolver
                                            .modelBelongsToAnotherFamily(p.providerId, it)
                                }
                                val next = com.codespace.ide.chat.panel.SelectionResolver.applyProvider(
                                    p.providerId, current, typed, cfg,
                                ) { pid -> slotKeyFor(pid) }
                                if (next != null) {
                                    model = next.modelId
                                    onApply(next)
                                }
                            }
                            .padding(vertical = ChatTokens.GAP.dp),
                    )
                }
                // WP6: automatic key failover is OPT-IN (silent switching burns credits).
                Text(
                    "Automatic key switch on key rejection: " +
                        (if (com.codespace.ide.chat.panel.ChatSettingsPrefs.failoverOptIn()) "ON" else "OFF"),
                    color = c.textSecondary,
                    fontSize = ChatTokens.FONT_SMALL.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            com.codespace.ide.chat.panel.ChatSettingsPrefs.setFailoverOptIn(
                                !com.codespace.ide.chat.panel.ChatSettingsPrefs.failoverOptIn())
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
                // F1 (2026-12-20): the history window. The engine honoured this and nothing set it,
                // so a long conversation could only ever send the default. Tapping cycles it and the
                // change takes effect on the next send, not on the message already sent.
                Text(
                    "History sent with each message: " +
                        com.codespace.ide.engine.HistoryMode.describe(
                            com.codespace.ide.chat.panel.ChatSettingsPrefs.historyMode()),
                    color = c.textSecondary,
                    fontSize = ChatTokens.FONT_SMALL.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            com.codespace.ide.chat.panel.ChatSettingsPrefs.setHistoryMode(
                                com.codespace.ide.engine.HistoryMode.cycle(
                                    com.codespace.ide.chat.panel.ChatSettingsPrefs.historyMode()))
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
                // WP7: key management returns home (keys never displayed).
                Text(
                    "Manage keys",
                    color = c.accent,
                    fontSize = ChatTokens.FONT_SMALL.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onManageKeys() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
                Text(
                    "Chat log",
                    color = c.accent,
                    fontSize = ChatTokens.FONT_SMALL.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenChatLog() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
                Text(
                    "Clear conversation",
                    color = c.text,
                    fontSize = ChatTokens.FONT_SMALL.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onClearConversation() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
                // WP7: two-tap confirm - clearing ALL chat settings is destructive.
                var resetArmed by remember { mutableStateOf(false) }
                Text(
                    if (resetArmed) "Tap again to reset chat settings" else "Reset chat settings (selection, failover, overrides)",
                    color = if (resetArmed) c.warning else c.text,
                    fontSize = ChatTokens.FONT_SMALL.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (resetArmed) { ChatSettingsPrefs.resetAll(); resetArmed = false; onClearConversation() }
                            else resetArmed = true
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
                // 2026-12-17 (owner): the custom-endpoint header. The switch sits on the row's
                // trailing edge where a settings switch belongs, and the apply glyph appears
                // immediately beside it, only while the order mode is on, so the row never jumps
                // width when it appears. The header exists only when there is something to order.
                if (customEndpoints.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Custom endpoints",
                            color = c.textSecondary,
                            fontSize = ChatTokens.FONT_SMALL.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        if (arranging) {
                            OrderApplyGlyph(tint = c.accent) {
                                // Committing: the numbered ids become the stored order, the marks
                                // clear, and the mode stays on so a second pass is one tap away.
                                ChatSettingsPrefs.setEndpointOrder(marks)
                                marks = emptyList()
                                orderBump++
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Switch(
                            checked = arranging,
                            onCheckedChange = { on ->
                                arranging = on
                                // Leaving the mode drops an unapplied numbering; nothing moved.
                                if (!on) marks = emptyList()
                            },
                        )
                    }
                }
                customEndpoints.forEach { ep: StoredEndpoint ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (arranging) {
                                    marks = if (ep.id in marks) marks - ep.id else marks + ep.id
                                    return@clickable
                                }
                                val typed = model.takeIf { it.isNotBlank() }
                                val next = com.codespace.ide.chat.panel.SelectionResolver.applyProvider(
                                    ep.providerId,
                                    current,
                                    typed,
                                    configuredProvidersFrom(snapshot),
                                ) { pid -> slotKeyFor(pid) }
                                if (next != null) {
                                    model = next.modelId
                                    onApply(next.copy(baseUrl = ep.baseUrl))
                                }
                            }
                            .padding(vertical = ChatTokens.GAP.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (arranging) {
                            OrderMarkBox(
                                number = marks.indexOf(ep.id) + 1,
                                accent = c.accent,
                                idle = c.textSecondary,
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            ep.label,
                            color = if (ep.providerId == current.providerId) c.accent else c.text,
                            fontSize = ChatTokens.FONT_SMALL.sp,
                        )
                    }
                }
                // The editor entry stays the block's last row: adding is what you do after reading
                // the list, and it keeps the numbering rows above it untouched.
                Text(
                    "Add / manage custom endpoints",
                    color = c.accent,
                    fontSize = ChatTokens.FONT_SMALL.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showEndpoints = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
                // BATCH 8: the searchable model picker (ModelPickerSpec) finally has a
                // caller. It sits ABOVE the free-text id so the common path is a tap, and the
                // free-text box stays for ids this build has never heard of.
                val endpointId = com.codespace.ide.chat.CustomEndpointStore
                    .endpointIdForProvider(current.providerId) ?: ""
                // B2: strict reads. A failed read is shown as a retryable notice and the
                // bundled catalog still renders, so the picker is never a silent empty list.
                val manualRead = remember(current.providerId, cfg, pickerRetry) {
                    if (endpointId.isEmpty()) com.codespace.ide.chat.CustomEndpointStore.ModelRead.Loaded(emptyList())
                    else com.codespace.ide.chat.CustomEndpointStore.readManualModels(endpointId)
                }
                val liveRead = remember(current.providerId, cfg, pickerRetry) {
                    if (endpointId.isEmpty()) com.codespace.ide.chat.CustomEndpointStore.ModelRead.Loaded(emptyList())
                    else com.codespace.ide.chat.CustomEndpointStore.readLiveModels(endpointId)
                }
                val modelListsUnreadable =
                    manualRead is com.codespace.ide.chat.CustomEndpointStore.ModelRead.Unreadable ||
                        liveRead is com.codespace.ide.chat.CustomEndpointStore.ModelRead.Unreadable
                if (modelListsUnreadable) {
                    ModelListUnreadableNotice(onRetry = { pickerRetry++ })
                }
                val pickerModels = remember(current.providerId, cfg, manualRead, liveRead) {
                    ModelPickerData.modelsFor(
                        providerId = current.providerId,
                        providerDefault = com.codespace.ide.engine.ProviderPresets
                            .byId(current.providerId)?.defaultModel,
                        manual = (manualRead as? com.codespace.ide.chat.CustomEndpointStore.ModelRead.Loaded)
                            ?.ids ?: emptyList(),
                        live = (liveRead as? com.codespace.ide.chat.CustomEndpointStore.ModelRead.Loaded)
                            ?.ids ?: emptyList(),
                    )
                }
                // PROJECT EIGHT 8.1: the chosen effort, held in composition so the chips repaint on
                // tap and persisted per provider. Null means "not chosen", which keeps the provider
                // default and therefore changes no behaviour until the user actually picks one.
                val effortState = androidx.compose.runtime.remember(current.providerId) {
                    androidx.compose.runtime.mutableStateOf(
                        ChatSettingsPrefs.reasoningEffort(current.providerId)
                    )
                }
                ModelPickerSection(
                    providerId = current.providerId,
                    current = current,
                    models = pickerModels,
                    // 7.6 A/B: derived from the reads that actually happened. No spinner is invented,
                    // because this picker does not fetch over the network at all.
                    listNote = ModelPickerPresentation.listNote(
                        liveIdsKnown = (liveRead as? com.codespace.ide.chat.CustomEndpointStore.ModelRead.Loaded)
                            ?.ids?.isNotEmpty() == true,
                        unreadable = modelListsUnreadable,
                        shown = pickerModels.size,
                    ),
                    effort = Effort.fromName(effortState.value)
                        ?: ModelPickerData.effortFor(current.providerId),
                    onEffort = { picked ->
                        val word = picked.name.lowercase()
                        effortState.value = word
                        ChatSettingsPrefs.setReasoningEffort(current.providerId, word)
                    },
                    onPick = { picked ->
                        // The SAME onApply the dialog already used, so the picked model is the
                        // model the next request uses - no second selection path.
                        model = picked.modelId
                        onApply(
                            ModelPickerData.selectionFor(picked, current, ::slotKeyFor) { pid, mid ->
                                // The dialog's own coherence rules resolve a provider change;
                                // the picker never invents a provider/model pair itself.
                                com.codespace.ide.chat.panel.SelectionResolver
                                    .applyProvider(pid, current, mid, cfg) { slotKeyFor(it) }
                            },
                        )
                    },
                )

                TextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model id") },
                    singleLine = true,
                )
                // 2026-12-21 (owner): the picture and audio slots. Blank means "use the chat
                // model", so nothing changes for anyone who does not set them.
                TextField(
                    value = pictureModel,
                    onValueChange = { pictureModel = it },
                    label = { Text("Picture model (generate_image)", fontSize = ChatTokens.FONT_MICRO.sp) },
                    singleLine = true,
                )
                if (pictureIdeas.isNotEmpty()) {
                    Text(
                        "e.g. " + pictureIdeas.joinToString(", "),
                        fontSize = ChatTokens.FONT_MICRO.sp,
                        color = c.textSecondary,
                    )
                }
                TextField(
                    value = audioModel,
                    onValueChange = { audioModel = it },
                    label = { Text("Audio model (speech)", fontSize = ChatTokens.FONT_MICRO.sp) },
                    singleLine = true,
                )
                if (audioIdeas.isNotEmpty()) {
                    Text(
                        "e.g. " + audioIdeas.joinToString(", "),
                        fontSize = ChatTokens.FONT_MICRO.sp,
                        color = c.textSecondary,
                    )
                }
                // WP7: user context-window override (WP5 estimate honors it).
                TextField(
                    value = overrideText,
                    onValueChange = { overrideText = it },
                    label = { Text("Context tokens override (blank = bundled)", fontSize = ChatTokens.FONT_MICRO.sp) },
                    singleLine = true,
                )
                // WP5: capability line — verified bundled table, always an ESTIMATE.
                // 2026-12-25 (owner): a custom provider has no bundled row, and the line simply
                // vanished - so the window in use was invisible and unsettable. It is always shown
                // now, saying where the number came from, because "no published window" is a fact
                // about the model, not a reason to say nothing.
                run {
                    val cap = com.codespace.ide.engine.ModelCatalog.capabilityFor(current.providerId, model)
                    val window = com.codespace.ide.engine.ContextWindow.resolve(
                        bundled = cap?.contextTokens,
                        override = com.codespace.ide.chat.panel.ChatSettingsPrefs
                            .contextOverride(current.providerId, model),
                    )
                    Text(
                        com.codespace.ide.engine.ContextWindow.describe(window) +
                            (if (cap?.supportsImages == true) " — images in" else "") +
                            (if (cap?.supportsPdf == true) ", PDF in" else ""),
                        fontSize = ChatTokens.FONT_SMALL.sp,
                        color = c.textSecondary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // WP7: persist the user override keyed to the applied provider:model
                // (blank = clear override, bundled row stands).
                ChatSettingsPrefs.setContextOverride(
                    current.providerId, model, overrideText.trim().toIntOrNull())
                // U1: a model id from another native family is refused here instead of
                // being saved as a pair that can only fail on the wire.
                val applyModel =
                    if (com.codespace.ide.chat.panel.SelectionResolver
                            .modelBelongsToAnotherFamily(current.providerId, model)
                    ) com.codespace.ide.chat.panel.SelectionResolver.defaultModelFor(current.providerId)
                    else model
                // 2026-12-21: the picture and audio slots ride the same Apply, so one tap saves
                // all three and a Cancel still changes nothing.
                onApply(
                    current.copy(
                        modelId = applyModel,
                        imageModelId = pictureModel.trim(),
                        audioModelId = audioModel.trim(),
                    )
                )
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


/**
 * WP8: read one picked file into a staged attachment. The 10 MB cap and kind
 * gate live in ChatSession.addPending (honest refusal notes there); this
 * reader only resolves bytes/mime/name and never logs file contents.
 */
private fun readAttachment(
    ctx: android.content.Context,
    uri: android.net.Uri,
    session: ChatSession,
) {
    try {
        val resolver = ctx.contentResolver
        val stream = resolver.openInputStream(uri) ?: return
        // Capped read: never buffer more than the cap + 1 byte, so a huge
        // pick cannot OOM before the honest size refusal.
        val cap = com.codespace.ide.chat.panel.PanelAttachment.MAX_BYTES.toInt() + 1
        val buf = java.io.ByteArrayOutputStream()
        stream.use { ins ->
            val chunk = ByteArray(64 * 1024)
            var n = ins.read(chunk)
            while (n > 0 && buf.size() <= cap) {
                buf.write(chunk, 0, n)
                n = ins.read(chunk)
            }
        }
        val bytes = buf.toByteArray()
        val name = uri.lastPathSegment ?: "file"
        val declared = resolver.getType(uri)?.trim().orEmpty()
        val fromName = guessMimeFromName(name)
        val binaryDeclared = declared.startsWith("image/") || declared == "application/pdf"
        // OWNER REPORT (2026-11-23): files were refused that are plainly readable. The type the
        // provider declares is often useless (octet-stream, or nothing at all), so the CONTENT is
        // the last word: if it decodes as text, it is text. Images and PDFs keep their declared
        // kind and never take this path, so nothing that needs base64 is ever read as characters.
        val sniffed = if (binaryDeclared) null else decodeTextOrNull(bytes)
        val isTextKind = sniffed != null
        val mime = when {
            binaryDeclared -> declared
            isTextKind && (declared.isBlank() || declared == "application/octet-stream") -> "text/plain"
            declared.isNotBlank() -> declared
            isTextKind -> "text/plain"
            else -> fromName.ifBlank { "application/octet-stream" }
        }
        session.addPending(
            name = name,
            mimeType = mime,
            base64 = if (isTextKind) "" else android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
            sizeBytes = bytes.size.toLong(),
            text = sniffed,
        )
    } catch (t: Throwable) {
        session.addPending("unreadable", "", "", 0L) // kind gate prints the honest unreadable note
    }
}

/**
 * Returns the bytes as text when they really are text, or null when they are not.
 *
 * A NUL byte in the first 8 KB means binary, which is the same rule `file` uses. Anything that
 * decodes without a shower of replacement characters is text the owner can meaningfully attach.
 * Deliberately content-based: extension lists always lag behind, and the owner reported files being
 * refused that were perfectly readable.
 */
private fun decodeTextOrNull(bytes: ByteArray): String? = AttachmentTextSniff.decodeOrNull(bytes)

private fun guessMimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "gif" -> "image/gif"
    "webp" -> "image/webp"; "pdf" -> "application/pdf"; else -> ""
}

/**
 * Pick C1: stage a file chosen from the in-app picker.
 *
 * Same gates as the system picker - 10 MB cap, credential-name refusal, honest refusal notes -
 * but read from a real path inside the project instead of a content:// uri. Refusals come back as
 * a message so the picker shows the reason on the tile sheet rather than silently doing nothing.
 */
private fun stageLocalFile(session: ChatSession, file: java.io.File): String? {
    if (!file.isFile) return "That entry is not a file any more."
    if (!file.canRead()) return "Cannot read '" + file.name + "' (permission denied)."
    if (session.looksLikeCredentialFile(file.name)) {
        return "'" + file.name + "' looks like a credential file, so it is not attached."
    }
    val size = try { file.length() } catch (t: Throwable) { -1L }
    if (size < 0L) return "Cannot size '" + file.name + "'."
    if (size > PanelAttachment.MAX_BYTES) {
        return "'" + file.name + "' is " + (size / (1024L * 1024L)) + " MB, over the 10 MB attachment cap."
    }
    val bytes = try { file.readBytes() } catch (t: Throwable) {
        return "Cannot read '" + file.name + "' (" + (t.message ?: "error") + ")."
    }
    val name = file.name
    val declared = guessMimeFromName(name)
    val binaryDeclared = declared.startsWith("image/") || declared == "application/pdf"
    // OWNER REPORT (2026-11-23): this path kept its OWN hand-written list of text extensions, so a
    // .svg, a .dart file, a .ps1, a .vue file or an extensionless README was base64'd and then
    // refused by the kind gate as an unknown type - the same refusal the system picker had just been
    // cured of. Both paths now decide by CONTENT, through the same tested sniffer.
    val sniffed = if (binaryDeclared) null else AttachmentTextSniff.decodeOrNull(bytes)
    val textKind = sniffed != null
    val mime = when {
        binaryDeclared -> declared
        textKind -> "text/plain"
        else -> declared
    }
    session.addPending(
        name = name,
        mimeType = mime,
        base64 = if (textKind) "" else android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
        sizeBytes = bytes.size.toLong(),
        text = sniffed,
    )
    return null
}

/**
 * OWNER REPORT (2026-11-23): "did you add the VS Code UI for the thinking tree" - the header named
 * the step, but the body was empty because the Thinking row is appended at the END of the
 * transcript and the renderer only looked for notes after it. The steps of the current turn are the
 * notes written since the last user message, which is exactly what the tree should show.
 */
private fun liveThinkingSteps(rows: List<ChatRowModel>): List<String> {
    val since = rows.indexOfLast { it is ChatRowModel.User }
    // OWNER REPORT (2026-11-24): a fresh chat, and the moment a provider is switched, showed a
    // thinking tree before anything had been asked. With no user turn, `since` is -1 and drop(0)
    // turned every notice on screen into a "step". No question, no tree.
    if (since < 0) return emptyList()
    // G1: the narration that introduces a tool round is part of the work, so it joins the tree.
    // It used to be drawn as a chat bubble AND left out of the tree, which is the worst of both:
    // visible as a reply, invisible as work.
    val narration = rows.drop(since + 1)
        .filterIsInstance<ChatRowModel.AssistantStream>()
        .filter { it.kind == ChatRowModel.StreamKind.PROGRESS }
        .map { it.text }
    return (narration + rows.drop(since + 1)
        .filterIsInstance<ChatRowModel.InfoNote>()
        // STAGE 9 (Checkpoint 0.5): the tree shows WORK, and only work. It used to take every note
        // and then subtract two literal sentences, so a notice about the app could sit inside the
        // tree as though the copilot had done it. The note now declares its own kind.
        .filter { it.kind == ChatRowModel.NoticeKind.WORK_STEP }
        .map { it.text })
        .filter { it.isNotBlank() }
}


/**
 * The waiting strip above the composer: steering first (it applies to the running step), then the
 * queue in the order it will run.
 *
 * Kept to one line per message on purpose. A phone cannot afford a card per waiting message, and a
 * single line with the pen and X at the end is exactly how VS Code keeps this readable. The glyphs
 * are text, not icon fonts, so they cannot fail to resolve and stay the same size as the label.
 */
@Composable
private fun ChatQueueStrip(
    queued: List<String>,
    steer: String?,
    colors: com.codespace.ide.chat.ui.ChatColors,
    onEdit: (Int) -> Unit,
    onDrop: (Int) -> Unit,
    onWithdrawSteer: () -> Unit,
) {
    if (queued.isEmpty() && steer == null) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (steer != null) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surfaceAlt)
                    .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("STEERING", fontSize = 9.sp, color = colors.textSecondary, letterSpacing = 0.5.sp)
                Spacer(Modifier.width(8.dp))
                Text(
                    steer, fontSize = 12.sp, color = colors.text, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(
                    "\u2715", fontSize = 12.sp, color = colors.textSecondary,
                    modifier = Modifier.clickable { onWithdrawSteer() }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        queued.forEachIndexed { index, text ->
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surface)
                    .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    (index + 1).toString() + ".", fontSize = 9.sp,
                    color = colors.textSecondary, modifier = Modifier.width(14.dp),
                )
                Text(
                    text, fontSize = 12.sp, color = colors.text, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                // The pen: edit this queued message before the copilot reaches it.
                Text(
                    "\u270E", fontSize = 13.sp, color = colors.textSecondary,
                    modifier = Modifier.clickable { onEdit(index) }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Text(
                    "\u2715", fontSize = 12.sp, color = colors.textSecondary,
                    modifier = Modifier.clickable { onDrop(index) }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/**
 * The order-mode apply control: a check inside a small outlined square.
 *
 * 2026-12-17 (owner): "near the toggle will be a check mark glyph that only shows when the toggle is
 * switched on". Same shape language as the copy confirmation he asked for, so the panel reads as one
 * design instead of two, and a 28dp box keeps a real touch target without inflating the header row.
 */
@Composable
private fun OrderApplyGlyph(tint: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(shape)
            .border(1.5.dp, tint, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = "Apply this order",
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * One endpoint's rank box: empty when unmarked, filled with its number when marked.
 *
 * Always the same 20dp square whether or not the order mode is on, so every label in the block
 * starts on the same line and switching the mode cannot make the list look ragged.
 */
@Composable
private fun OrderMarkBox(number: Int, accent: Color, idle: Color) {
    val marked = number > 0
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(shape)
            .background(if (marked) accent.copy(alpha = 0.18f) else Color.Transparent)
            .border(
                width = if (marked) 1.5.dp else 1.dp,
                color = if (marked) accent else idle.copy(alpha = 0.5f),
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (marked) {
            Text(
                text = number.toString(),
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
