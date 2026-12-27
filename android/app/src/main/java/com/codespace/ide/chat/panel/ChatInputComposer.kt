package com.codespace.ide.chat.panel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codespace.ide.chat.ui.ChatTokens

/**
 * VS Code-shaped chat composer, adapted to a phone.
 *
 * Differences from the Material field this replaces, all of them taken from the
 * owner's recordings of BOTH chat panels side by side:
 *  - ONE card, not a field with a toolbar underneath. VS Code's toolbar lives inside
 *    the input surface, so the whole control reads as a single object.
 *  - No underline and no floating label. A BasicTextField draws nothing behind the
 *    text, so the lilac Material fill and its bright underline are gone by construction
 *    rather than restyled.
 *  - The card is the MEASURED VS Code surface: #3C3C3C with a 1dp #454545 border.
 *  - The send control is a round accent button, a square glyph while streaming.
 *  - A status row sits outside the card, as in VS Code, carrying the real approval level.
 *
 * The layout decisions still come from ChatToolbarLayout / ChatInputLayout (tested at
 * 280/360/480 with and without the keyboard); this file renders them and decides nothing.
 * Extracted on first write per the JVM 64KB rule.
 */
@Composable
internal fun ChatInputComposer(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    streaming: Boolean,
    /** A stop has been asked for and the work is still unwinding. */
    stopping: Boolean = false,
    needsSetup: Boolean,
    modelLabel: String,
    effortLabel: String?,
    mode: ChatMode,
    onModeChange: (ChatMode) -> Unit,
    onAddContext: () -> Unit,
    onOpenModel: () -> Unit,
    onTools: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    /** PHASE 8b: cancel, then send the text that is in the field. Not a relabelled Stop. */
    onStopAndSend: () -> Unit,
    onQueue: () -> Unit = {},
    onSteer: () -> Unit = {},
    attachments: List<com.codespace.ide.chat.ui.AttachmentChipModel> = emptyList(),
    onRemoveAttachment: (com.codespace.ide.chat.ui.AttachmentChipModel) -> Unit = {},
    /** `/` and `@` entries that run an action rather than inserting a token. */
    onComposerCommand: (String) -> Unit = {},
) {
    val c = ChatTokens.LocalChatColors.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthDp = if (constraints.maxWidth == Int.MAX_VALUE) 2000 else constraints.maxWidth
        val density = LocalDensity.current
        val imeVisible = WindowInsets.ime.getBottom(density) > 0
        val spec = ChatToolbarLayout.forWidth(widthDp, imeVisible)
        val fieldSpec = ChatInputLayout.forWidth(widthDp, imeVisible)
        val send = ChatSendState.resolve(
            streaming = streaming,
            needsSetup = needsSetup,
            modelBlank = modelLabel.isBlank(),
            hasText = value.isNotBlank(),
            stopping = stopping,
        )
        // The panel-level ring around the card (was 8/6): the card is the visual object,
        // so this only needs to separate it from the message list, not frame it.
        Column(
            Modifier.fillMaxWidth().padding(
                horizontal = ChatTokens.COMPOSER_WRAP_PAD_H.dp,
                vertical = ChatTokens.COMPOSER_WRAP_PAD_V.dp,
            ),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(c.input, RoundedCornerShape(ChatTokens.RADIUS_PANEL.dp))
                    .border(
                        ChatComposerBorder.WIDTH_DP.dp,
                        if (ChatComposerBorder.forText(value) == ComposerBorder.ACTIVE) c.accent else c.border,
                        RoundedCornerShape(ChatTokens.RADIUS_PANEL.dp),
                    )
                    // Asymmetric on purpose: a little breathing room at the top, almost
                    // none at the bottom, so the tool row and send button sit closer to the
                    // card's lower edge (owner spec 5.4) and the whole composer is shorter.
                    .padding(
                        start = ChatTokens.PAD_HORIZONTAL.dp,
                        end = ChatTokens.PAD_HORIZONTAL.dp,
                        top = ChatTokens.COMPOSER_PAD_TOP.dp,
                        bottom = ChatTokens.COMPOSER_PAD_BOTTOM.dp,
                    ),
            ) {
                // Staged files sit at the HEAD of the field with their own x, so removing
                // one is done where it was attached rather than by hunting a transcript row.
                // `/` and `@`: a short menu of things this app can actually do. It appears only
                // for the token being typed at the end of the field, so it can never cover a
                // sentence the user is reading.
                val menu = ComposerCompletions.menuFor(value)
                if (menu.isNotEmpty()) {
                    ComposerMenu(
                        items = menu,
                        onPick = { item ->
                            val id = item.command
                            when {
                                id != null -> {
                                    onValueChange(ComposerCompletions.applyTo(value, "").trimEnd())
                                    onComposerCommand(id)
                                }
                                item.insertable -> onValueChange(ComposerCompletions.applyTo(value, item.token))
                                else -> Unit
                            }
                        },
                    )
                    Spacer(Modifier.height(ChatTokens.COMPOSER_ROW_GAP.dp))
                }
                if (attachments.isNotEmpty()) {
                    com.codespace.ide.chat.ui.AttachmentChipRow(
                        chips = attachments,
                        onRemove = onRemoveAttachment,
                    )
                    Spacer(Modifier.height(ChatTokens.COMPOSER_ROW_GAP.dp))
                }
                AddContextChip(onClick = onAddContext)
                ChatComposerField(
                    value = value,
                    onValueChange = onValueChange,
                    placeholder = placeholder,
                    maxLines = fieldSpec.fieldMaxLines,
                )
                Spacer(Modifier.height(ChatTokens.COMPOSER_ROW_GAP.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // CLIPPING FIX (owner screenshots, 2026-10-29): a Row measures its
                    // UNWEIGHTED children first, in order, so the toolbar claimed the whole
                    // width and the send cluster was measured against the nothing that was
                    // left - the gear and send button fell off the edge at phone width. The
                    // toolbar is now the WEIGHTED child (measured last, with the remainder)
                    // and the send cluster keeps its intrinsic width, so send and gear can
                    // never be pushed out; the model chip shrinks and ellipsizes instead.
                    ToolbarCluster(
                        modifier = Modifier.weight(1f),
                        spec = spec,
                        mode = mode,
                        modelLabel = modelLabel,
                        effortLabel = effortLabel,
                        onOpenModel = onOpenModel,
                        onTools = onTools,
                        onModeChange = onModeChange,
                    )
                    SendCluster(spec = send, onSend = onSend, onStop = onStop, onStopAndSend = onStopAndSend,
                        onQueue = onQueue, onSteer = onSteer)
                }
            }
        }
    }
}


/**
 * The attach control, relocated to the top-left of the card as in the VS Code reference
 * ("Add Context..." above the field). The VISIBLE chip is compact; the 48dp is the touch
 * target around it, so it reads small and still taps reliably. Aligned to the card's own
 * start edge, not an offset, so it holds at any width and when the field grows.
 */
/**
 * The `/` and `@` rows. Plain list, one line each, dismissable by typing: no focus stealing, so
 * the keyboard stays on the field while the list is open.
 */
@Composable
private fun ComposerMenu(items: List<ComposerCompletion>, onPick: (ComposerCompletion) -> Unit) {
    val c = ChatTokens.LocalChatColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ChatTokens.RADIUS_CARD.dp))
            .background(c.surfaceAlt)
            .padding(vertical = 4.dp),
    ) {
        items.forEach { item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = item.command != null || item.insertable) { onPick(item) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(item.token, color = c.text, fontSize = ChatTokens.FONT_MICRO.sp)
                Spacer(Modifier.width(8.dp))
                Text(item.hint, color = c.textSecondary, fontSize = ChatTokens.FONT_MICRO.sp)
            }
        }
    }
}

@Composable
private fun AddContextChip(onClick: () -> Unit) {
    val c = ChatTokens.LocalChatColors.current
    // ROOT CAUSE of the "tiny label in a big empty box" look: this used to be a
    // heightIn(min = 48.dp) / widthIn(min = 48.dp) Box holding a 12sp label, so a ~22dp
    // chip floated inside a 48dp container and most of what you saw was empty space. The
    // container is now the CONTENT's own size plus a small padding, and the touch area is
    // enlarged by the padding INSIDE the clickable modifier, not by a minimum size - the
    // same target, none of the dead space. No minimum width: nothing to centre badly.
    Box(
        modifier = Modifier
            .clickable { onClick() }
            .padding(vertical = ChatTokens.TOUCH_HALO_DP.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            "+ Add context",
            color = c.textSecondary,
            fontSize = ChatTokens.FONT_SMALL.sp,
            maxLines = 1,
            modifier = Modifier
                .background(c.surfaceAlt, RoundedCornerShape(ChatTokens.RADIUS_CHIP.dp))
                .padding(horizontal = ChatTokens.CHIP_PAD_HORIZONTAL.dp, vertical = ChatTokens.CHIP_PAD_VERTICAL.dp),
        )
    }
}

/** Borderless field: nothing is drawn behind the text, which is the whole point. */
@Composable
private fun ChatComposerField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    maxLines: Int,
) {
    val c = ChatTokens.LocalChatColors.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        // Responsive (owner spec 5.6): one text line when empty or short, growing to the
        // spec's maxLines and scrolling internally past it. 40dp used to reserve two lines
        // even for an empty box; the floor is now the single-line height.
        // Bounded both ways: one line when short, and a hard ceiling so a long paste can
        // never push the conversation off screen - past FIELD_MAX_DP the field scrolls
        // inside itself (owner spec: "prevent the composer from growing indefinitely").
        modifier = Modifier.fillMaxWidth().heightIn(
            min = ChatTokens.FIELD_MIN_DP.dp,
            max = ChatTokens.FIELD_MAX_DP.dp,
        ),
        textStyle = TextStyle(color = c.text, fontSize = ChatTokens.FONT_BODY.sp),
        cursorBrush = SolidColor(c.accent),
        maxLines = maxLines,
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) {
                    Text(
                        placeholder,
                        color = c.textSecondary,
                        fontSize = ChatTokens.FONT_BODY.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                inner()
            }
        },
    )
}

@Composable
private fun ToolbarCluster(
    modifier: Modifier = Modifier,
    spec: ChatToolbarSpec,
    mode: ChatMode,
    modelLabel: String,
    effortLabel: String?,
    onOpenModel: () -> Unit,
    onTools: () -> Unit,
    onModeChange: (ChatMode) -> Unit,
) {
    val c = ChatTokens.LocalChatColors.current
    var modeOpen by remember { mutableStateOf(false) }
    var overflowOpen by remember { mutableStateOf(false) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        for (item in spec.inline) {
            when (item) {
                ToolbarItem.MODE -> ModeChip(
                    label = if (spec.modeShowsLabel) mode.label else null,
                    enabled = true,
                    onClick = { modeOpen = true },
                )
                ToolbarItem.MODEL -> ModelChip(
                    model = modelLabel,
                    effort = if (spec.modelShowsEffort) effortLabel else null,
                    maxDp = spec.modelChipMaxDp,
                    onClick = onOpenModel,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ToolbarItem.TOOLS -> GlyphButton("\u2699", "Providers and keys", spec.touchTargetDp, onTools)
            }
        }
        if (spec.hasOverflow) {
            Box {
                GlyphButton("\u22EF", "More controls", spec.touchTargetDp) { overflowOpen = true }
                DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                    for (item in spec.overflow) {
                        when (item) {
                            ToolbarItem.MODE -> DropdownMenuItem(
                                text = { Text("Mode: " + mode.label) },
                                onClick = { overflowOpen = false; modeOpen = true },
                            )
                            ToolbarItem.MODEL -> DropdownMenuItem(
                                text = { Text("Model: " + modelLabel.ifBlank { "none" }) },
                                onClick = { overflowOpen = false; onOpenModel() },
                            )
                            ToolbarItem.TOOLS -> DropdownMenuItem(
                                text = { Text("Providers and keys") },
                                onClick = { overflowOpen = false; onTools() },
                            )
                        }
                    }
                }
            }
        }
        if (modeOpen) {
            DropdownMenu(expanded = true, onDismissRequest = { modeOpen = false }) {
                for (m in ChatMode.dropdownOrder) {
                    // U4-d: all three modes now set the instruction actually sent. Edit and
                    // Agent still cannot touch files or run commands (no tool wire yet), so
                    // the hint says what they DO rather than implying a capability.
                    DropdownMenuItem(
                        text = { Text(m.label) },
                        enabled = true,
                        onClick = { modeOpen = false; onModeChange(m) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelChip(
    model: String,
    effort: String?,
    maxDp: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = ChatTokens.LocalChatColors.current
    val label = when {
        model.isBlank() -> "Pick model"
        effort != null -> model + " . " + effort
        else -> model
    }
    Text(
        label,
        color = if (model.isBlank()) c.accent else c.text,
        fontSize = ChatTokens.FONT_SMALL.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = maxDp.dp)
            .background(c.surfaceAlt, RoundedCornerShape(ChatTokens.RADIUS_CHIP.dp))
            .clickable { onClick() }
            .padding(horizontal = ChatTokens.CHIP_PAD_HORIZONTAL.dp, vertical = ChatTokens.CHIP_PAD_VERTICAL.dp),
    )
}

@Composable
private fun ModeChip(label: String?, enabled: Boolean, onClick: () -> Unit) {
    val c = ChatTokens.LocalChatColors.current
    Text(
        (label ?: "\u2261"),
        color = if (enabled) c.text else c.textSecondary,
        fontSize = ChatTokens.FONT_SMALL.sp,
        maxLines = 1,
        modifier = Modifier
            .background(c.surfaceAlt, RoundedCornerShape(ChatTokens.RADIUS_CHIP.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = ChatTokens.CHIP_PAD_HORIZONTAL.dp, vertical = ChatTokens.CHIP_PAD_VERTICAL.dp),
    )
}

@Composable
private fun GlyphButton(glyph: String, description: String, touchDp: Int, onClick: () -> Unit) {
    val c = ChatTokens.LocalChatColors.current
    // ROOT CAUSE of the gear looking lost: a 14sp glyph centred in a Box(size = 48dp), so
    // ~34dp of every 48 was empty. The VISUAL box is now GLYPH_BOX_DP with a bigger glyph;
    // the 48dp touch target is restored by padding INSIDE the clickable edge, so the finger
    // still gets 48dp while the icon reads at a sensible size.
    val visualDp = ChatTokens.GLYPH_BOX_DP
    val halo = ((touchDp - visualDp) / 2).coerceAtLeast(0)
    Box(
        Modifier
            .clickable { onClick() }
            .padding(halo.dp)
            .size(visualDp.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = c.textSecondary, fontSize = ChatTokens.FONT_GLYPH.sp, maxLines = 1)
    }
}

@Composable
private fun SendCluster(
    spec: SendControlSpec,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onStopAndSend: () -> Unit,
    onQueue: () -> Unit,
    onSteer: () -> Unit,
) {
    val c = ChatTokens.LocalChatColors.current
    var menuOpen by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (spec.showsChevron) {
            Box {
                GlyphButton("\u25BE", "Send options", 32) { menuOpen = true }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    for (item in spec.menu) {
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(item.entry.label, fontSize = ChatTokens.FONT_SMALL.sp)
                                    if (!item.enabled) {
                                        Text(
                                            item.reason ?: "Not available yet",
                                            color = c.textSecondary,
                                            fontSize = ChatTokens.FONT_MICRO.sp,
                                        )
                                    }
                                }
                            },
                            enabled = item.enabled,
                            onClick = {
                                menuOpen = false
                                // PHASE 8b: the entry decides the action, not "whatever the
                                // chevron used to do".
                                when (ChatSendState.actionOf(item.entry)) {
                                    SendAction.STOP_AND_SEND -> onStopAndSend()
                                    SendAction.QUEUE -> onQueue()
                                    SendAction.STEER -> onSteer()
                                    SendAction.STOP -> onStop()
                                    SendAction.SEND -> onSend()
                                    else -> Unit
                                }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
        }
        Box(
            Modifier
                .size(32.dp)
                .background(
                    if (spec.dimmed) c.surfaceAlt else c.accent,
                    CircleShape,
                )
                .clickable {
                    // STOP is a different destination, not a relabelled send: while a
                    // reply is streaming the same control must cancel it.
                    if (spec.tapAction == SendAction.STOP) onStop() else onSend()
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (spec.showsStop) "\u25A0" else "\u2191",
                color = c.bg,
                fontSize = ChatTokens.FONT_SMALL.sp,
                maxLines = 1,
            )
        }
    }
}

/** Outside the card, like VS Code's: on-device badge + the real approval level. */
@Composable
private fun ChatStatusRow(approvalsLabel: String, streaming: Boolean) {
    val c = ChatTokens.LocalChatColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = ChatTokens.GAP_TIGHT.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Local", color = c.textSecondary, fontSize = ChatTokens.FONT_MICRO.sp, maxLines = 1)
        Spacer(Modifier.width(ChatTokens.GAP.dp))
        Text(
            "Approvals: " + approvalsLabel,
            color = c.textSecondary,
            fontSize = ChatTokens.FONT_MICRO.sp,
            maxLines = 1,
        )
        if (streaming) {
            Spacer(Modifier.width(ChatTokens.GAP.dp))
            Text("working\u2026", color = c.accent, fontSize = ChatTokens.FONT_MICRO.sp, maxLines = 1)
        }
    }
}
