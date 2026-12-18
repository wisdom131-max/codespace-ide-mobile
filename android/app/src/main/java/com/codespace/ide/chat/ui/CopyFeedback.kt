package com.codespace.ide.chat.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 2026-12-17, then corrected by the owner 2026-12-18:
 *
 * First: "when you tap the copy gylph it shows a check mark (white outline inside a tiny square...)".
 * Now: "I don't want the blue color I want the ash check mark and no box (that was my mistake make
 * the fix for the others too)".
 *
 * So the confirmation is a plain ash check mark with no square and no accent colour, in every place
 * the copy control lives: the thinking tree, each reply, and each command and output block. The
 * glyph fades out, the tick pops in its place at the glyph's own size so nothing in the row moves,
 * and both return after about a second. The pop is a spring, because that overshoot is what reads as
 * a confirmation rather than a redraw.
 *
 * One composable for every place on purpose: these had already drifted apart once, and a shared
 * control cannot drift again.
 */
@Composable
fun CopyTapIcon(
    copied: Boolean,
    tint: Color,
    idle: Color,
    modifier: Modifier = Modifier,
    boxSize: Dp = 16.dp,
) {
    // The tick is ash by design, so it never borrows the accent the glyph uses for its selected state.
    val ash = idle.copy(alpha = 0.92f)
    val glyphAlpha by animateFloatAsState(
        targetValue = if (copied) 0f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "copyGlyphFade",
    )
    val checkAlpha by animateFloatAsState(
        targetValue = if (copied) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "copyCheckFade",
    )
    val pop by animateFloatAsState(
        targetValue = if (copied) 1f else 0.72f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh,
        ),
        label = "copyCheckPop",
    )
    Box(modifier.size(boxSize), contentAlignment = Alignment.Center) {
        Text(
            text = "\u29C9",
            color = idle,
            fontSize = 11.sp,
            modifier = Modifier.alpha(glyphAlpha),
        )
        if (checkAlpha > 0.01f) {
            Canvas(
                Modifier
                    .size(boxSize)
                    .graphicsLayer {
                        scaleX = pop
                        scaleY = pop
                        alpha = checkAlpha
                    },
            ) {
                val stroke = 1.8.dp.toPx()
                val w = size.width
                val h = size.height
                val tick = Path().apply {
                    moveTo(w * 0.20f, h * 0.54f)
                    lineTo(w * 0.42f, h * 0.74f)
                    lineTo(w * 0.80f, h * 0.26f)
                }
                drawPath(
                    path = tick,
                    color = ash,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

/**
 * 2026-12-18 (owner): "I asked for a command an output block in my thinking tree just like yours ...
 * they both have their own boxes where you can scroll ... inside the boxes (top right) you see copy
 * gylphs but mine is outside".
 *
 * So a step's command and its output each get their own labelled, bordered, scrollable box, and the
 * copy control sits INSIDE the box at the top right rather than hanging off the end of the line.
 * The label sits above the box, quiet and small, the way a terminal block names itself.
 */
@Composable
fun StepBlock(
    label: String,
    body: String,
    surface: Color,
    border: Color,
    text: Color,
    idle: Color,
) {
    if (body.isBlank()) return
    val clipboard = LocalClipboardManager.current
    var copied by remember(body) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(900)
            copied = false
        }
    }
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.fillMaxWidth().padding(top = 5.dp)) {
        Text(
            text = label,
            color = idle.copy(alpha = 0.75f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = 2.dp)
                .heightIn(max = 170.dp)
                .clip(shape)
                .background(surface)
                .border(1.dp, border.copy(alpha = 0.55f), shape),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = body,
                    color = text.copy(alpha = 0.9f),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                )
                Box(
                    Modifier
                        .padding(start = 6.dp)
                        .clickable(onClickLabel = "Copy") {
                            clipboard.setText(AnnotatedString(body))
                            copied = true
                        },
                ) {
                    CopyTapIcon(copied = copied, tint = text, idle = idle)
                }
            }
        }
    }
}
