package com.codespace.ide.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Interaction callbacks handed to the renderer together with the rows. */
data class ChatRenderState(
    val rows: List<ChatRowModel>,
    /**
     * Which conversation these rows belong to. The thinking tree remembers open/closed state per
     * conversation, so the section needs the key it should remember under.
     */
    val conversationKey: String = "",
    /**
     * 2026-12-17 (owner): which turn is in flight right now.
     *
     * The live section used to infer it as "the turn of the newest stored step". At the start of a
     * turn that has recorded no step yet, the newest stored step belongs to the PREVIOUS turn, so
     * the live section re-hosted that turn's work and - being running - expanded it. That is the
     * "I opened an old thinking tree and it expands instead of staying collapsed" report. The turn
     * id is known when the turn starts, so it is published instead of guessed.
     */
    val activeTurnId: String = "",
    /**
     * 2026-12-25 (owner: "Do codex's shape"). Codex's own instruction tells the model to write file
     * paths so the user can click them; this is the click. Null when there is no editor to open.
     */
    val onOpenPath: ((String) -> Unit)? = null,
    val onRetry: () -> Unit = {},
    val onSendAnyway: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onRemoveChip: (AttachmentChipModel) -> Unit = {},
    /** The x on an activity row. */
    val onDismissRow: (ChatRowModel) -> Unit = {},
    /**
     * BATCH 7: insert a code block into the ACTIVE editor at the caret. Returns false when
     * no editor is open, which the card reports honestly rather than failing silently.
     */
    val onInsertCode: ((String) -> Boolean)? = null,
    /**
     * 2026-12-23 (owner): long-press one of his own messages to edit and resend it.
     *
     * Researched before building, as he asked. In ChatGPT, a long press (mobile) or hover (web) on
     * your own message offers Edit; the message becomes editable, and sending replaces that message
     * and continues from there, with the abandoned turns kept only as a version you can flip back
     * to. The rule that matters for correctness, and which users have complained is broken on the
     * web after a refresh: a discarded branch must never be sent to the model again. Ours truncates
     * the conversation and the engine's history, so the abandoned turns cannot come back.
     * Deliberate divergence: no version arrows. The old text is replaced rather than kept as
     * branch 1 of 2, because this app stores one linear transcript per chat.
     */
    val onEditMessage: ((Int) -> Unit)? = null,
)

/**
 * A(a) renderer contract: the message list renders THROUGH THIS INTERFACE so a
 * WebView-based renderer can replace the native one later without touching the
 * panel or the engine. Same rows in, same interactions out, tokens always from
 * ChatTokens (the CSS custom properties file mirrors the same single source).
 */
interface ChatListRenderer {
    @Composable
    fun MessageList(state: ChatRenderState, modifier: Modifier)
}

/** Native Compose renderer over the shared component library. */
object NativeChatListRenderer : ChatListRenderer {

    @Composable
    override fun MessageList(state: ChatRenderState, modifier: Modifier) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(ChatTokens.GAP.dp),
        ) {
            // OWNER DECISION (2026-11-26): the OLD thinking-tree UI is gone from the app, not just
            // bypassed. The grouping model, its collapsible group row and the standalone thinking
            // card were deleted; this is now a plain walk over the rows. A legacy ToolActivity row
            // still sitting in an old transcript is skipped rather than drawn as chat content, so
            // tool work only ever appears inside the turn's own section.
            val rows = state.rows
            // 2026-12-31 (cluster C): every row is keyed by what it IS, never by where it sits, so a
            // row inserted above cannot hand its composition slot to the row after it. See RowKeys.
            val keys = RowKeys.keysFor(rows)
            var consumed = 0
            for (row in rows) {
                if (row is ChatRowModel.ToolActivity) { consumed++; continue }
                if (row is ChatRowModel.Sources) {
                    if (row.items.isNotEmpty()) key(keys[consumed]) { SourcesRow(row.items) }
                } else {
                    // 2026-12-23 (owner): the index travels with the row so a long press can name
                    // exactly which message is being edited.
                    key(keys[consumed]) { RenderRow(row, state, stepsAfter(rows, consumed), consumed) }
                }
                consumed++
            }
        }
    }

    /**
     * The steps that belong to a Thinking row: the tool lines the engine already emits as
     * InfoNote ("read_file: 42 lines"), which are user-facing summaries, not reasoning.
     */
    internal fun stepsAfter(rows: List<ChatRowModel>, index: Int): List<String> {
        if (rows.getOrNull(index) !is ChatRowModel.Thinking) return emptyList()
        val out = mutableListOf<String>()
        var i = index + 1
        while (i < rows.size) {
            val r = rows[i]
            if (r is ChatRowModel.InfoNote) out.add(r.text) else break
            i++
        }
        return out
    }

    @Composable
    private fun RenderRow(
        row: ChatRowModel,
        state: ChatRenderState,
        steps: List<String> = emptyList(),
        index: Int = -1,
    ) {
        when (row) {
            is ChatRowModel.DayDivider -> DayDividerRow(row.label)
            is ChatRowModel.User -> Column {
                UserBubble(
                    text = row.text,
                    onEdit = state.onEditMessage?.let { edit -> { edit(index) } },
                    atMs = row.atMs,
                )
            }
            // BATCH 7: assistant replies are Markdown. The streaming cursor still rides the
            // same row, so a growing reply keeps one identity and never re-lays out twice.
            is ChatRowModel.AssistantStream -> {
                // G1 (2026-12-19, owner: "duplicate replies ... it has become rampant"). The
                // narration that introduces a tool round is WORK. It is stored, it is shown in the
                // turn's tree, and it is never a reply: drawing it here is what made one turn look
                // like five answers, one per tool round.
                if (row.kind == ChatRowModel.StreamKind.PROGRESS) return
                Column {
                    MarkdownView(row.text, row.cursorOn, state.onInsertCode, state.onOpenPath)
                    // STAGE 8 (Checkpoint 0.5): a reply that did not end on its own terms says so
                    // under its own text. It is part of the reply, never a separate notice, so it
                    // cannot reach the Thinking Tree or be read as tool work.
                    if (row.interrupted) {
                        androidx.compose.material3.Text(
                            text = "This reply was cut off.",
                            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        )
                    }
                    // Only once the reply has settled: a glyph under a growing message would
                    // move on every chunk and copy a half-finished answer.
                    // 2026-12-31 (owner: "it's supposed to be in the same line with the copy
                    // button"): one line holding the glyphs and the clock, as his screenshot shows.
                    androidx.compose.foundation.layout.Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        if (!row.cursorOn) CopyIconRow(row.text)
                        MessageTime(row.atMs, fill = false)
                    }
                }
            }
            is ChatRowModel.Thinking ->
                // VS CODE'S CONVERSATION PROGRESS: one collapsed section, lazy body, live header,
                // persisted open state, nested turns and steps. Never a row of loose tool lines.
                ThinkingTreeSection(
                    seconds = row.seconds,
                    tree = row.tree,
                    liveLabel = row.liveLabel,
                    running = row.running,
                    conversationKey = state.conversationKey,
                    turnKey = row.turnKey,
                )
            is ChatRowModel.Failed -> ErrorCard(row.verdict, row.detail, row.canRetry, state.onRetry)
            ChatRowModel.NoCredits -> NoCreditsCard()
            ChatRowModel.Offline -> OfflineCard(state.onRetry)
            is ChatRowModel.OverBudget -> OverBudgetCard(row.estimate, state.onSendAnyway, state.onCancel)
            // A work note is already in this turn's tree section; drawing it here as well is the
            // grey box the owner kept reporting. See ChatRowGuard.isDrawnAsCard.
            is ChatRowModel.InfoNote -> if (ChatRowGuard.isDrawnAsCard(row)) {
                // Neither carries a chip or a surface: both are lines of text in the conversation,
                // which is what the owner asked for (no grey box in any mode).
                if (row.kind == ChatRowModel.NoticeKind.WARNING) WarningLine(row.text)
                if (row.kind == ChatRowModel.NoticeKind.OUTCOME) OutcomeLineRow(row.text)
                else InfoNoteRow(row.text)
            }
            // OWNER REQUEST (2026-12-03): the structured checkpoint is visible in the turn's tree.
            is ChatRowModel.Checkpoint -> InfoNoteRow(
                "Checkpoint \u00b7 " + row.digest +
                    if (row.detail.isEmpty()) "" else "\n" + row.detail.joinToString("\n"),
            )
            is ChatRowModel.Attachments -> AttachmentChipRow(row.chips, state.onRemoveChip)
            // Drawn by the Single branch before it reaches here; this arm keeps the when total.
            is ChatRowModel.Sources -> SourcesRow(row.items)
            // Never reached: the list skips legacy ToolActivity rows before this point. The arm
            // exists only so the `when` stays exhaustive, without inventing a rendering for a row
            // the app no longer draws.
            is ChatRowModel.ToolActivity -> Unit
        }
    }
}
