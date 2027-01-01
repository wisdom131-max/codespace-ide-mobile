@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.codespace.ide.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A(a) component library: every chat state renders from ChatTokens only.
 * MANDATORY UI RULE honored in the token layer: 8-12dp rounded, 12dp
 * horizontal / 10dp vertical padding on cards.
 */

private val PanelShape = RoundedCornerShape(ChatTokens.RADIUS_PANEL.dp)
private val ChipShape = RoundedCornerShape(ChatTokens.RADIUS_CHIP.dp)

/** Rounded on three corners, squared toward the sender: reads as a message, not a panel. */
private val SenderShape = RoundedCornerShape(
    topStart = ChatTokens.RADIUS_CARD.dp,
    topEnd = ChatTokens.RADIUS_CARD.dp,
    bottomEnd = ChatTokens.RADIUS_CARD.dp,
    bottomStart = 2.dp,
)

/** One compact attachment chip's UI model (display name + human size text). */
data class AttachmentChipModel(val name: String, val sizeText: String, val index: Int = -1)

/** Shared state-card frame: tinted title, optional detail, optional action. */
@Composable
private fun StateCard(
    title: String,
    detail: String,
    tint: Color,
    tintBg: Color,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val c = ChatTokens.LocalChatColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(tintBg, PanelShape)
            .padding(horizontal = ChatTokens.PAD_HORIZONTAL.dp, vertical = ChatTokens.PAD_VERTICAL.dp)
    ) {
        Text(title, color = tint, fontSize = ChatTokens.FONT_SMALL.sp, fontWeight = FontWeight.SemiBold)
        if (detail.isNotEmpty()) {
            Text(
                detail,
                color = c.textSecondary,
                fontSize = ChatTokens.FONT_MICRO.sp,
                modifier = Modifier.padding(top = ChatTokens.GAP_TIGHT.dp),
            )
        }
        if (actionText != null && onAction != null) {
            Text(
                actionText,
                color = c.accent,
                fontSize = ChatTokens.FONT_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(top = ChatTokens.GAP.dp)
                    .clickable { onAction() },
            )
        }
    }
}

/** User message bubble. */
@Composable
fun UserBubble(
    text: String,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
    /** 2026-12-31: the clock rides the copy glyph's line, never a second line. */
    atMs: Long = 0L,
) {
    val editMenu = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val c = ChatTokens.LocalChatColors.current
    // 2026-12-15 (owner): "detect a secret I sent to him and make only the secret in the message
    // blurry, with 'secret detected' and an eye to unhide it". Masking is DISPLAY ONLY: the row's
    // text, the copy row and what the copilot receives are all the real message, so it can use the
    // value and give it back when asked. Masked rather than blurred because Modifier.blur needs
    // API 31 and this app runs from API 26.
    val spans = androidx.compose.runtime.remember(text) {
        com.codespace.ide.agent.facts.SecretScan.spans(text)
    }
    val revealed = androidx.compose.runtime.remember(text) {
        androidx.compose.runtime.mutableStateOf(false)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onEdit == null) Modifier else Modifier.combinedClickableLongPress {
                    editMenu.value = true
                },
            ),
    ) {
        if (onEdit != null) {
            androidx.compose.material3.DropdownMenu(
                expanded = editMenu.value,
                onDismissRequest = { editMenu.value = false },
            ) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { androidx.compose.material3.Text("Edit and resend") },
                    onClick = { editMenu.value = false; onEdit() },
                )
            }
        }
        if (spans.isEmpty()) {
            Text(
                text,
                color = c.text,
                fontSize = ChatTokens.FONT_BODY.sp,
                fontFamily = FontFamily.SansSerif,
                modifier = Modifier
                    .fillMaxWidth()
                    // 2027-01-01 (owner: "I got the app looking stupid", and the unslop pass he asked for). A
                    // 12 percent accent wash made his own message a tinted band and pushed the text onto a
                    // colour that is not in the palette's surface hierarchy. It is now a raised surface with
                    // a hairline edge, which is what a message is in both themes (dark #2A2D2E on #1E1E1E,
                    // light #ECECEC on #FFFFFF), and the accent goes back to meaning interactive state.
                    .background(c.surfaceAlt, SenderShape)
                    .border(1.dp, c.border.copy(alpha = 0.6f), SenderShape)
                    .padding(horizontal = ChatTokens.PAD_HORIZONTAL.dp, vertical = ChatTokens.PAD_VERTICAL.dp),
            )
        } else {
            Column(
                Modifier.fillMaxWidth()
                    // 2027-01-01 (owner: "I got the app looking stupid", and the unslop pass he asked for). A
                    // 12 percent accent wash made his own message a tinted band and pushed the text onto a
                    // colour that is not in the palette's surface hierarchy. It is now a raised surface with
                    // a hairline edge, which is what a message is in both themes (dark #2A2D2E on #1E1E1E,
                    // light #ECECEC on #FFFFFF), and the accent goes back to meaning interactive state.
                    .background(c.surfaceAlt, SenderShape)
                    .border(1.dp, c.border.copy(alpha = 0.6f), SenderShape)
                    .padding(horizontal = ChatTokens.PAD_HORIZONTAL.dp, vertical = ChatTokens.PAD_VERTICAL.dp),
            ) {
                Text(
                    "Secret detected  \u00b7  " + (if (revealed.value) "\u25C9 hide" else "\u25CB show"),
                    color = c.text.copy(alpha = 0.65f),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.SansSerif,
                    modifier = Modifier.clickable { revealed.value = !revealed.value },
                )
                Text(
                    if (revealed.value) text
                    else com.codespace.ide.agent.facts.SecretScan.mask(text, spans),
                    color = c.text,
                    fontSize = ChatTokens.FONT_BODY.sp,
                    fontFamily = FontFamily.SansSerif,
                )
            }
        }
        // Same glyph as a finished reply, so copying either side of the conversation is one
        // learned gesture rather than two. It copies the real text, never the mask.
        // 2026-12-21 (owner): this is the OWNER'S OWN message, so it gets Copy and no rating.
        CopyIconRow(
            text,
            rate = false,
            timeLabel = com.codespace.ide.chat.panel.ChatTimeLabel.format(atMs),
        )
    }
}

/** Streaming assistant text with an optional block cursor. */
@Composable
fun StreamingText(text: String, cursorOn: Boolean, modifier: Modifier = Modifier) {
    val c = ChatTokens.LocalChatColors.current
    Text(
        if (cursorOn) text + "▌" else text,
        color = c.text,
        fontSize = ChatTokens.FONT_BODY.sp,
        fontFamily = FontFamily.SansSerif,
        modifier = modifier,
    )
}

@Composable
fun SourcesRow(
    items: List<com.codespace.ide.agent.research.ResearchSources.Item>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val c = ChatTokens.LocalChatColors.current
    val opener = androidx.compose.ui.platform.LocalUriHandler.current
    // Sanitising here as well as in the model: this composable is the last gate before an Intent.
    val safe = remember(items) { com.codespace.ide.agent.research.ResearchSources.sanitise(items) }
    if (safe.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .background(c.surfaceAlt)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = ResearchPresentation.header(safe.size),
            style = MaterialTheme.typography.labelSmall,
            color = c.textSecondary,
        )
        val bounded = ResearchPresentation.bound(safe)
        bounded.shown.forEach { s ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .clickable {
                        if (com.codespace.ide.agent.research.ResearchSources.isOpenable(s.url)) {
                            runCatching { opener.openUri(s.url) }
                        }
                    }
                    .padding(vertical = 4.dp)
                    // PROJECT SEVEN 7.9A: at a large font scale the single-line title ellipsises, which
                    // is correct for the layout and wrong for the reader. The full title and domain are
                    // provided to TalkBack, so nothing important is lost and the row looks identical.
                    .semantics(mergeDescendants = true) {
                        contentDescription = ResearchPresentation.label(s)
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = s.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = s.domain,
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ResearchPresentation.overflowLine(bounded.hidden)?.let { line ->
            Text(line, color = c.textSecondary, fontSize = ChatTokens.FONT_MICRO.sp)
        }
    }
}

@Composable
private fun TreeChild(label: String, detail: String, c: com.codespace.ide.chat.ui.ChatColors, muted: Boolean) {
    Column(Modifier.padding(start = 14.dp, top = 6.dp)) {
        if (label.isNotBlank()) {
            Text(label, color = c.textSecondary, fontSize = ChatTokens.FONT_MICRO.sp)
        }
        if (detail.isNotBlank()) {
            Text(
                detail,
                color = if (muted) c.textSecondary else c.textSecondary,
                fontSize = ChatTokens.FONT_MICRO.sp,
            )
        }
    }
}

/** Plain-word error card from the engine's error taxonomy. */
@Composable
fun ErrorCard(
    verdict: String,
    detail: String = "",
    canRetry: Boolean = false,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val c = ChatTokens.LocalChatColors.current
    StateCard(
        verdict, detail, c.error, c.errorBg,
        if (canRetry && onRetry != null) "Retry" else null,
        if (canRetry) onRetry else null,
        modifier,
    )
}

/** 402: out of credits, plain verdict, no retry offered. */
@Composable
fun NoCreditsCard(modifier: Modifier = Modifier) {
    val c = ChatTokens.LocalChatColors.current
    StateCard(
        "Out of credits",
        "This provider account needs a top-up before the model can answer.",
        c.error, c.errorBg, modifier = modifier,
    )
}

/** Offline: network unreachable, retry offered. */
@Composable
fun OfflineCard(onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val c = ChatTokens.LocalChatColors.current
    StateCard(
        "You are offline",
        "No network connection. Check Wi-Fi or mobile data, then retry.",
        c.warning, c.warningBg,
        if (onRetry != null) "Retry" else null, onRetry, modifier,
    )
}

/** Over-budget refusal with the owner-ruled explicit "Send anyway?" bypass. */
@Composable
fun OverBudgetCard(
    estimate: String,
    onSendAnyway: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val c = ChatTokens.LocalChatColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(c.surface, PanelShape)
            .padding(horizontal = ChatTokens.PAD_HORIZONTAL.dp, vertical = ChatTokens.PAD_VERTICAL.dp)
    ) {
        Text(
            "This send is over budget",
            color = c.warning,
            fontSize = ChatTokens.FONT_SMALL.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            estimate,
            color = c.textSecondary,
            fontSize = ChatTokens.FONT_MICRO.sp,
            modifier = Modifier.padding(top = ChatTokens.GAP_TIGHT.dp),
        )
        Row(
            modifier = Modifier.padding(top = ChatTokens.GAP.dp),
            horizontalArrangement = Arrangement.spacedBy(ChatTokens.GAP.dp),
        ) {
            Text(
                "Send anyway",
                color = c.accent,
                fontSize = ChatTokens.FONT_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(enabled = onSendAnyway != null) { onSendAnyway?.invoke() },
            )
            Text(
                "Cancel",
                color = c.textSecondary,
                fontSize = ChatTokens.FONT_SMALL.sp,
                modifier = Modifier.clickable(enabled = onCancel != null) { onCancel?.invoke() },
            )
        }
    }
}

/**
 * 2026-12-31: the dated line that opens a new day, centred and quiet. No rule above or below it: the
 * space around it is what separates the days, and a line would read as a table.
 */
@Composable
fun DayDividerRow(label: String, modifier: Modifier = Modifier) {
    val c = ChatTokens.LocalChatColors.current
    // 2026-12-31 (owner): two short rules with gaps either side, so a day is findable at speed.
    androidx.compose.foundation.layout.Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        androidx.compose.material3.HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = c.textSecondary.copy(alpha = 0.22f),
        )
        Text(
            label,
            color = c.textSecondary,
            fontSize = ChatTokens.FONT_MICRO.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.padding(horizontal = 10.dp),
        )
        androidx.compose.material3.HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = c.textSecondary.copy(alpha = 0.22f),
        )
    }
}

/**
 * 2026-12-31: the time under a message, quiet and small. Nothing is drawn for an unknown time, so a
 * restored record written before times existed shows no clock rather than a false one.
 */
@Composable
fun MessageTime(
    atMs: Long,
    alignEnd: Boolean = false,
    /** False when it shares a line with the copy glyph. */
    fill: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val label = com.codespace.ide.chat.panel.ChatTimeLabel.format(atMs)
    if (label.isEmpty()) return
    val c = ChatTokens.LocalChatColors.current
    Text(
        label,
        color = c.textSecondary,
        fontSize = ChatTokens.FONT_MICRO.sp,
        // 2026-12-31 unslop pass: the time belongs to the message it sits under, so it aligns with
        // that message's own side. Filling the width put the clock at the far left under a
        // right-aligned message, which reads as a stray label rather than part of the message.
        textAlign = if (alignEnd) androidx.compose.ui.text.style.TextAlign.End
        else androidx.compose.ui.text.style.TextAlign.Start,
        // Tabular figures: 09:05 and 11:11 then occupy the same width, so the clock does not shift
        // as the minutes change.
        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
        modifier = modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier),
    )
}

/**
 * One warning line, Codex's shape: text in the conversation, no chip, no surface, no icon.
 */
@Composable
fun WarningLine(text: String, modifier: Modifier = Modifier) {
    val c = ChatTokens.LocalChatColors.current
    Text(
        text,
        color = c.textSecondary,
        fontSize = ChatTokens.FONT_SMALL.sp,
        modifier = modifier.fillMaxWidth(),
    )
}

/** WP6: honest visible system note - muted, same family as the trim row. */
@Composable
fun InfoNoteRow(text: String, modifier: Modifier = Modifier) {
    val c = ChatTokens.LocalChatColors.current
    Text(
        text,
        color = c.textSecondary,
        fontSize = ChatTokens.FONT_MICRO.sp,
        modifier = modifier
            .fillMaxWidth()
            .background(c.surfaceAlt, ChipShape)
    )
}

/**
 * 2026-12-28 (owner: "didn't give a reply at all"). An OUTCOME note drawn as a plain transcript line.
 *
 * It exists because the grey chip is gone in every mode by his order, and hiding the note with it
 * left a stopped turn with no explanation on screen. This is the same fact with no surface, no
 * border and no chip: ordinary secondary text, the way Codex states a turn's error in the transcript.
 */
@Composable
fun OutcomeLineRow(text: String, modifier: Modifier = Modifier) {
    val c = ChatTokens.LocalChatColors.current
    Text(
        text,
        color = c.textSecondary,
        fontSize = ChatTokens.FONT_MICRO.sp,
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * One compact attachment chip with an explicit remove control.
 *
 * Owner item 5: "attachment chips have no individual remove control". Correct - the whole chip used
 * to be one tap target whose only hint was a doc comment, so removal was invisible AND the chip
 * itself was a destructive button. Removal now lives on a visible X with a 40dp touch target
 * (the MANDATORY UI RULE's minimum tappable size) while the text stays inert, so tapping a file name
 * to read it can never delete it. Multiple attachments removed one at a time: the X removes the row
 * it belongs to, by index, so two files with the same name cannot vanish together.
 */
@Composable
fun AttachmentChip(chip: AttachmentChipModel, onRemove: (AttachmentChipModel) -> Unit, modifier: Modifier = Modifier) {
    val c = ChatTokens.LocalChatColors.current
    Row(
        modifier = modifier
            .background(c.surfaceAlt, ChipShape)
            .padding(start = ChatTokens.PAD_HORIZONTAL.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            chip.name + " · " + chip.sizeText,
            color = c.textSecondary,
            fontSize = ChatTokens.FONT_MICRO.sp,
            modifier = Modifier.padding(vertical = ChatTokens.GAP_TIGHT.dp),
        )
        // 40dp of touch target around a small glyph, per the mandatory touch-size rule. The
        // onClickLabel is what a screen reader announces; the glyph alone is decoration.
        Box(
            Modifier
                .size(40.dp)
                .clickable(onClickLabel = "Remove " + chip.name) { onRemove(chip) },
            contentAlignment = Alignment.Center,
        ) {
            Text("\u00D7", color = c.textSecondary, fontSize = 14.sp)
        }
    }
}

/** Compact chip row; FlowRow wraps so long names never clip off-screen. */
@Composable
fun AttachmentChipRow(chips: List<AttachmentChipModel>, onRemove: (AttachmentChipModel) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ChatTokens.GAP_TIGHT.dp),
    ) {
        chips.forEach { AttachmentChip(it, onRemove) }
    }
}

/**
 * A long press without a click action. The message itself has nothing to open, so the only gesture
 * that exists on it is the one that starts an edit.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableLongPress(onLongPress: () -> Unit): Modifier =
    this.combinedClickable(onClick = {}, onLongClick = onLongPress)
