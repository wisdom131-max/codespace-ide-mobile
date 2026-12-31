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

    fun save(context: android.content.Context, text: String, up: Boolean): Boolean =
        save(context, text, up as Boolean?)

    /** [up] null clears the mark. The line is append-only like every other, so nothing is rewritten. */
    fun save(context: android.content.Context, text: String, up: Boolean?): Boolean = runCatching {
        val f = file(context)
        f.parentFile?.mkdirs()
        val mark = when (up) {
            true -> "up"
            false -> "down"
            null -> "none"
        }
        f.appendText(key(text) + "\u001f" + mark + "\u001f" + System.currentTimeMillis() + "\n")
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
                ?.let { when (it) { "up" -> true; "down" -> false; else -> null } }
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
    // 2026-12-17 (owner): the same tap moves the star, shared by whoever served the reply.
    val providers = remember(text) { RatingProviders.forReply(context, text) }
    Row(
        modifier = modifier.padding(start = 2.dp),
        horizontalArrangement = if (alignEnd) androidx.compose.foundation.layout.Arrangement.End
        else androidx.compose.foundation.layout.Arrangement.Start,
    ) {
        // 2026-12-18 (owner): "tapping on a thumbs up and tapping on it again doesn't un mark it".
        // A tap on the thumb that is already on now clears it, and the cleared state is written as
        // "none" so a reopen cannot resurrect the old mark.
        Thumb(up = true, on = rating == true, tint = c.accent, idle = c.textSecondary) {
            val next: Boolean? = if (rating == true) null else true
            rating = next
            ReplyFeedback.save(context, text, next)
            // 2026-12-18 (owner): clearing the mark clears the star it awarded, as one withdrawal.
            RatingStore.save(context, text, next, providers)
        }
        Thumb(up = false, on = rating == false, tint = c.accent, idle = c.textSecondary) {
            val next: Boolean? = if (rating == false) null else false
            rating = next
            ReplyFeedback.save(context, text, next)
            RatingStore.save(context, text, next, providers)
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
        // 2026-12-31 unslop pass: state carried by more than colour. A marked glyph says so in words
        // for a screen reader and sits a touch larger, so the mark is legible without relying on hue
        // alone (the accent is also used by Copy beside it, which made the two states hard to tell
        // apart). Nothing else about the glyph changed: same icon, same metrics, same tap target.
        contentDescription = when {
            up && on -> "Good reply, rated"
            up -> "Good reply"
            on -> "Bad reply, rated"
            else -> "Bad reply"
        },
        tint = if (on) tint else idle,
        // 2026-12-17 (owner): "the glyphs were not visible... I could see the black boxes when I
        // tap on the empty spaces". They were tappable and blank because size(16.dp) came BEFORE
        // padding(8,4): padding applies INSIDE the box the size set, so the drawing area collapsed
        // to 16 - 16 = 0 dp wide and 8 dp tall, and the touch target stayed. Padding now wraps the
        // glyph exactly the way the Copy target does (14+8*2 by 16+4*2), so the two sit on the same
        // metrics instead of looking deformed beside each other.
        modifier = Modifier
            .padding(horizontal = CopyTarget.PAD_HORIZONTAL_DP.dp, vertical = CopyTarget.PAD_VERTICAL_DP.dp)
            .size(CopyTarget.GLYPH_WIDTH_DP.dp, CopyTarget.GLYPH_HEIGHT_DP.dp)
            // 2026-12-18 (owner): "one of the gylphs was not a thumbs down and both were thumbs
            // ups". A horizontal mirror only turns a thumbs-up around to face the other way, so
            // both still read as up. A thumbs-down is the same glyph turned over, so the flip is on
            // both axes.
            .scale(scaleX = if (up) 1f else -1f, scaleY = if (up) 1f else -1f)
            .semantics { role = Role.Button }
            .clickable(onClickLabel = if (up) "Rate good" else "Rate bad") { onClick() },
    )
}
