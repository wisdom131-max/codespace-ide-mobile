package com.codespace.ide.chat.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.delay
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.wrapContentSize

/**
 * VS CODE'S CONVERSATION PROGRESS, ported from their own stylesheets rather than approximated.
 *
 * The mechanics came from chatThinkingContentPart.ts and chatCollapsibleContentPart.ts; the LOOK
 * comes from their CSS, and these are the exact values taken from it:
 *
 *  - Header label: `.chat-used-context-label` -> font-size body-m (13px here), colour
 *    `--vscode-descriptionForeground` (muted, never the primary text colour), user-select none,
 *    inline-flex with overflow-wrap anywhere so a long activity wraps instead of truncating.
 *  - Active title: `.chat-thinking-title-shimmer` -> a gradient swept across the TEXT
 *    (background-clip: text), 400% background size, 2s steps(60) infinite, transparent fill.
 *    With reduced motion it falls back to a plain colour.
 *  - Collapse/expand: `.chat-collapsible-content-animated` -> grid-template-rows 1fr <-> 0fr with
 *    opacity, rows 180ms cubic-bezier(0.2, 0, 0, 1), opacity 140ms, and on collapse visibility is
 *    delayed 180ms so the content is not clipped before it has finished moving.
 *  - Tool rows: `.chat-tool-call-with-icon` -> a fixed icon gutter on the left and the text inset by
 *    it, so every step lines up on one rail.
 *
 * Owner's choice for the header: name the LIVE activity while it runs. That is the shimmer line.
 */
@Composable
internal fun ThinkingTreeSection(
    seconds: Int,
    tree: List<TreeStep>,
    liveLabel: String,
    running: Boolean,
    conversationKey: String,
    modifier: Modifier = Modifier,
    /**
     * OWNER ITEM (2026-12-03): each turn's tree remembers itself. Empty keeps the old
     * one-flag-per-conversation behaviour for callers that have no turn id.
     */
    turnKey: String = "",
) {
    val c = ChatTokens.LocalChatColors.current
    val ctx = LocalContext.current
    val store = remember { ThinkingSectionState(ctx) }
    val part = turnKey.ifBlank { ROOT_TURN }
    // A finished turn opens CLOSED; the live one opens so the work is visible while it happens.
    // An explicit tap is remembered per turn and wins over this default from then on.
    // 2026-12-14: `running` is NOT a key. It flipped when the turn finished and re-initialised
    // this state, so a section the reader had opened snapped shut at completion.
    var expanded by remember(conversationKey, part) {
        mutableStateOf(store.isExpanded(conversationKey, part, default = running))
    }

    // VS Code names the latest activity while running; when it is done the header settles.
    val header = when {
        running && liveLabel.isNotBlank() -> liveLabel
        running -> "Working"
        tree.isEmpty() -> "Worked for " + seconds + "s"
        else -> tree.size.toString() + (if (tree.size == 1) " step" else " steps") +
            " · " + tree.last().label
    }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = tree.isNotEmpty() || running) {
                    expanded = !expanded
                    store.setExpanded(conversationKey, part, expanded)
                }
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The chevron only exists when the row can actually disclose something, which is
            // `.chat-collapsible-hover-chevron.hidden` in their CSS.
            if (tree.isNotEmpty() || running) {
                Text(
                    text = if (expanded) "▾" else "▸",
                    color = c.textSecondary,
                    fontSize = 10.sp,
                )
                Box(Modifier.width(6.dp))
            }
            if (running) {
                ShimmerLabel(header, c.textSecondary, c.accent)
            } else {
                Text(
                    text = header,
                    color = c.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 2,
                )
            }
        }

        // Their collapse: rows 180ms on that curve, opacity 140ms, content leaves only after the
        // movement has finished.
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                animationSpec = tween(180, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
                expandFrom = Alignment.Top,
            ) + fadeIn(animationSpec = tween(140)),
            exit = shrinkVertically(
                animationSpec = tween(180, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(animationSpec = tween(140)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 2.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Grouped by turn, because VS Code gives each turn its own section.
                val turns = remember(tree) { tree.groupBy { it.turnId } }
                for ((turnId, steps) in turns) {
                    var turnOpen by remember(conversationKey, turnId) {
                        mutableStateOf(store.isExpanded(conversationKey, turnId))
                    }
                    if (turns.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                turnOpen = !turnOpen
                                store.setExpanded(conversationKey, turnId, turnOpen)
                            }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (turnOpen) "▾" else "▸", color = c.textSecondary, fontSize = 9.sp)
                            Box(Modifier.width(5.dp))
                            Text(
                                "Turn " + (turns.keys.indexOf(turnId) + 1) + " · " +
                                    steps.size + " step" + (if (steps.size == 1) "" else "s"),
                                color = c.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    if (turnOpen || turns.size == 1) {
                        for (step in steps) StepRow(step, conversationKey, store, c)
                    }
                }
            }
        }
    }
}

/** One activity: a fixed icon gutter, then the label, then its own detail on demand. */
@Composable
private fun StepRow(
    step: TreeStep,
    conversationKey: String,
    store: ThinkingSectionState,
    c: ChatColors,
) {
    var open by remember(conversationKey, step.id) {
        mutableStateOf(store.isExpanded(conversationKey, step.id))
    }
    // 2026-12-07 (owner): a step is worth expanding when there is something to read - the command it
    // ran, what came back, or the row's own detail. Before this, a step whose output existed but
    // whose detail restated the label had nothing to disclose.
    val hasDetail = step.detail.isNotBlank() || step.command.isNotBlank() || step.output.isNotBlank()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = hasDetail) {
                    if (hasDetail) {
                        open = !open
                        store.setExpanded(conversationKey, step.id, open)
                    }
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // The icon gutter. Their CSS pins the glyph to a compact codicon size at a fixed inset.
            Box(Modifier.width(14.dp), contentAlignment = Alignment.TopStart) {
                Text(
                    text = if (step.ok) "✓" else "✕",
                    color = if (step.ok) c.success else c.error,
                    fontSize = 10.sp,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = step.label,
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    maxLines = if (open) 6 else 2,
                )
                if (open) {
                    if (step.detail.isNotBlank()) {
                        Text(
                            text = step.detail,
                            color = c.textSecondary.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                        )
                    }
                    // The command and its output, in the shape a terminal gives them: a prompt line,
                    // then the answer in a surface block. Monospace so a command is not reflowed into
                    // prose, and scrollable inside a bounded height so a long output cannot swallow
                    // the conversation.
                    if (step.command.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "$ " + step.command,
                                color = c.textSecondary.copy(alpha = 0.85f),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f),
                            )
                            // 2026-12-17 (owner): a copy glyph on the command, like the assistant's.
                            TreeCopyGlyph(step.command, c.textSecondary)
                        }
                    }
                    if (step.output.isNotBlank()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 3.dp)
                                .heightIn(max = 180.dp)
                                .background(c.surfaceAlt, RoundedCornerShape(8.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = step.output,
                                color = c.textSecondary.copy(alpha = 0.8f),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TreeCopyGlyph(step.output, c.textSecondary)
                        }
                    }
                }
            }
            if (hasDetail) {
                Text(
                    text = if (open) "▾" else "▸",
                    color = c.textSecondary.copy(alpha = 0.6f),
                    fontSize = 9.sp,
                )
            }
        }
    }
}

/**
 * 2026-12-17 (owner): "I want a copy button on the command and output it produces like mine".
 *
 * Same target as the chat's Copy control (14 by 16 dp glyph, 8 and 4 dp padding) so the tree and the
 * message row read as one product, and the same one-word confirmation: "Copied" for a moment, then
 * back, because a permanent badge would describe a moment that has passed.
 */
@Composable
private fun TreeCopyGlyph(text: String, idle: androidx.compose.ui.graphics.Color) {
    if (text.isBlank()) return
    val clipboard = LocalClipboardManager.current
    var copied by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { delay(900); copied = false }
    }
    // 2026-12-17 (owner): "I don't want the copied word I want it removed add something like the
    // way others does theirs maybe like a fade out then a floating pill says copied then fade in but
    // quick but noticeable". So the glyph never changes its own wording: it steps aside, the pill
    // speaks over it without moving the line, and the glyph comes back.
    val glyphAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (copied) 0f else 1f,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 140),
        label = "copyGlyphFade",
    )
    Box(Modifier.wrapContentSize(Alignment.Center)) {
        Text(
            text = "\u29C9",
            color = idle.copy(alpha = 0.6f),
            fontSize = 9.sp,
            modifier = Modifier
                .alpha(glyphAlpha)
                .clickable(onClickLabel = "Copy") {
                    clipboard.setText(AnnotatedString(text))
                    copied = true
                }
                .padding(horizontal = CopyTarget.PAD_HORIZONTAL_DP.dp, vertical = 2.dp),
        )
        // unbounded: the pill is wider than the glyph, so it floats over the row instead of
        // pushing the command text sideways while it is visible.
        androidx.compose.animation.AnimatedVisibility(
            visible = copied,
            modifier = Modifier
                .align(Alignment.Center)
                .wrapContentSize(Alignment.Center, unbounded = true),
            enter = androidx.compose.animation.fadeIn(
                androidx.compose.animation.core.tween(durationMillis = 110),
            ) + androidx.compose.animation.scaleIn(initialScale = 0.88f),
            exit = androidx.compose.animation.fadeOut(
                androidx.compose.animation.core.tween(durationMillis = 200),
            ),
        ) {
            Text(
                text = "Copied",
                color = idle,
                fontSize = 9.sp,
                modifier = Modifier
                    .background(idle.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/**
 * `.chat-thinking-title-shimmer`: a highlight swept across the text itself. 400% background, 2s
 * steps(60) infinite in CSS; Compose interpolates instead of stepping, which reads the same at this
 * size. The resting colour is the description colour, so the label never shouts.
 */
@Composable
private fun ShimmerLabel(text: String, base: Color, highlight: Color) {
    val t = rememberInfiniteTransition(label = "thinking-shimmer")
    val shift by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shift",
    )
    // A 400%-wide gradient translated across the text, like their background-position sweep.
    val brush = Brush.linearGradient(
        colors = listOf(base, base, highlight, base, base),
        start = Offset(x = -600f + shift * 1200f, y = 0f),
        end = Offset(x = shift * 1200f, y = 0f),
    )
    Text(
        text = text,
        style = TextStyle(brush = brush, fontSize = 13.sp),
        maxLines = 2,
    )
}

/** Root key: the whole section for a conversation. */
internal const val ROOT_TURN = "__all__"

/**
 * Where "is this open" lives. VS Code keeps `_isExpanded` on the part and the part is rebuilt per
 * session; we keep the same intent across restarts by keying on conversation + turn + step.
 */
internal class ThinkingSectionState(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("thinking_sections", Context.MODE_PRIVATE)

    private fun key(conversation: String, part: String): String =
        (if (conversation.isBlank()) "_" else conversation) + "|" + part

    fun isExpanded(conversation: String, part: String, default: Boolean = false): Boolean =
        prefs.getBoolean(key(conversation, part), default)

    fun setExpanded(conversation: String, part: String, open: Boolean) {
        prefs.edit().putBoolean(key(conversation, part), open).apply()
    }
}
