package com.codespace.ide.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * 2026-12-15 (owner): the owner supplied a minimalist line-art thumbs-up glyph and asked for it under
 * a reply, mirrored for thumbs-down. One vector, drawn once, and the mirror is a scale, so the two
 * glyphs cannot drift apart.
 */
object ThumbGlyph {

    val ThumbsUp: ImageVector by lazy { build() }

    private fun build(): ImageVector {
        val builder = ImageVector.Builder("ThumbsUpLine", 24.dp, 24.dp, 24f, 24f)
        builder.path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            fill = null,
        ) {
            // cuff
            moveTo(3f, 11f)
            lineTo(6f, 11f)
            lineTo(6f, 20f)
            lineTo(3f, 20f)
            close()
            // palm
            moveTo(6f, 11f)
            lineTo(11f, 11f)
            moveTo(11f, 11f)
            lineTo(11f, 20f)
            moveTo(11f, 20f)
            lineTo(19f, 20f)
            lineTo(19f, 11f)
            lineTo(11f, 11f)
            // thumb
            moveTo(11f, 11f)
            lineTo(11.6f, 4.6f)
            curveTo(11.8f, 3.0f, 14.6f, 3.0f, 14.9f, 4.6f)
            lineTo(15.6f, 11f)
        }
        return builder.build()
    }
}

/**
 * Ratings are kept, not just drawn: a tap is appended to disk keyed by the reply text, so the choice
 * survives the row leaving the viewport and can be read back later. Display-only otherwise; nothing
 * here changes the reply.
 */
object ReplyFeedback {

    fun file(context: android.content.Context): File =
        File(File(context.filesDir, "reply-feedback"), "ratings.jsonl")

    fun key(text: String): String = Integer.toHexString(text.hashCode()) + "-" + text.length

    fun save(context: android.content.Context, text: String, up: Boolean): Boolean = runCatching {
        val f = file(context)
        f.parentFile?.mkdirs()
        f.appendText(key(text) + "\u001f" + (if (up) "up" else "down") + "\u001f" + System.currentTimeMillis() + "\n")
        true
    }.getOrDefault(false)

    /** The last rating for this reply, or null when it was never rated. */
    fun rating(context: android.content.Context, text: String): Boolean? {
        val f = file(context)
        if (!f.isFile) return null
        val k = key(text)
        return runCatching {
            f.readLines().lastOrNull { it.startsWith(k + "\u001f") }
                ?.split("\u001f")?.getOrNull(1)
                ?.let { it == "up" }
        }.getOrNull()
    }
}

@Composable
fun ThumbsRow(
    text: String,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = true,
) {
    if (text.isBlank()) return
    val c = ChatTokens.LocalChatColors.current
    val context = LocalContext.current
    var rating by remember(text) { mutableStateOf(ReplyFeedback.rating(context, text)) }
    Row(
        modifier = modifier.padding(start = 2.dp),
        horizontalArrangement = if (alignEnd) androidx.compose.foundation.layout.Arrangement.End
        else androidx.compose.foundation.layout.Arrangement.Start,
    ) {
        Thumb(up = true, on = rating == true, tint = c.accent, idle = c.textSecondary) {
            rating = true
            ReplyFeedback.save(context, text, true)
        }
        Thumb(up = false, on = rating == false, tint = c.accent, idle = c.textSecondary) {
            rating = false
            ReplyFeedback.save(context, text, false)
        }
    }
}

@Composable
private fun Thumb(
    up: Boolean,
    on: Boolean,
    tint: Color,
    idle: Color,
    onClick: () -> Unit,
) {
    Icon(
        imageVector = ThumbGlyph.ThumbsUp,
        contentDescription = if (up) "Good reply" else "Bad reply",
        tint = if (on) tint else idle,
        modifier = Modifier
            .size(16.dp)
            // the owner's "use it flipped": thumbs-down is the same glyph mirrored
            .scale(scaleX = if (up) 1f else -1f, scaleY = 1f)
            .semantics { role = Role.Button }
            .clickable(onClickLabel = if (up) "Rate good" else "Rate bad") { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
