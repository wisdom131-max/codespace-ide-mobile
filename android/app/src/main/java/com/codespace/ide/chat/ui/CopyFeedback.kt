package com.codespace.ide.chat.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 2026-12-17 (owner), for BOTH the thinking tree and every reply:
 *
 * "when you tap the copy gylph it shows a check mark (white outline inside a tiny square thesame
 * size at the copy gylph maybe a little bit bigger but not too big just tiny big so the animation
 * slaps)".
 *
 * So the confirmation is no longer a word. The copy glyph fades out and a check inside a small
 * outlined square pops in its place, at the glyph's own size so nothing in the row moves. The pop
 * is a spring rather than a linear scale, because that overshoot is the part that reads as a
 * confirmation instead of a redraw.
 *
 * One composable for both places on purpose: the tree and the message row had already drifted once
 * (one said "Copied", the other still swapped its glyph), and a shared control cannot drift again.
 */
@Composable
fun CopyTapIcon(
    copied: Boolean,
    tint: Color,
    idle: Color,
    modifier: Modifier = Modifier,
    boxSize: Dp = 16.dp,
) {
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
                val stroke = 1.4.dp.toPx()
                drawRoundRect(
                    color = tint,
                    style = Stroke(width = stroke),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                )
                val w = size.width
                val h = size.height
                val tick = Path().apply {
                    moveTo(w * 0.26f, h * 0.52f)
                    lineTo(w * 0.44f, h * 0.70f)
                    lineTo(w * 0.76f, h * 0.32f)
                }
                drawPath(
                    path = tick,
                    color = tint,
                    style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}
