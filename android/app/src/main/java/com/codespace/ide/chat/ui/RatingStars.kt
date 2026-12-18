package com.codespace.ide.chat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 2026-12-17 (owner): the rating panel he asked for, in the shape he specified.
 *
 * The rules, quoted from him: "a thumbs up give one star thumbs down -1 star on zero stars thumbs
 * down: zero stars so no change, all providers can share a star (the star is how the copilot knows
 * which works best and also what preferences the user likes best) once 2 or more providers are
 * involved in completion of a task then no full star they all share the percentage the star only
 * fills up to the percentage it's provider got once it reaches 100 percent then it's a full star".
 *
 * So a rating is worth exactly one star, and that star is DIVIDED among the providers that served
 * the turn. One provider takes the whole star and it reads full at 100 percent. Two providers that
 * split the work take half each, and each star fills to its own half. The star is therefore a
 * share of the credit, not a count of taps, which is why the same reply cannot be tapped twice into
 * a bigger number.
 *
 * Everything here is pure except the two stores and the composables, so the arithmetic is asserted
 * without Android or a screen.
 */
object RatingRules {

    /** A star is whole at 1.0. Reaching it means 100 percent, which is what the owner called full. */
    const val FULL = 1.0

    /** A reply with no recorded attribution is still counted, honestly, under this name. */
    const val UNATTRIBUTED = "unattributed"

    /**
     * The star each provider earns from one rating: an equal split of the single star across the
     * providers that took part. Empty in, one unattributed share out, so a rating is never lost.
     */
    fun shares(providers: List<String>): Map<String, Double> {
        val clean = providers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return mapOf(UNATTRIBUTED to FULL)
        val each = FULL / clean.size
        return clean.associateWith { each }
    }

    /**
     * One tap. Up adds the provider's share, down takes it away, and a star never goes below zero:
     * "on zero stars thumbs down: zero stars so no change".
     */
    fun apply(current: Double, up: Boolean, share: Double): Double {
        val next = if (up) current + share else current - share
        return next.coerceIn(0.0, FULL)
    }

    /** How full the star is drawn. 100 is a full star. */
    fun percent(stars: Double): Int = (stars.coerceIn(0.0, FULL) * 100).roundToInt()
}

/** One provider's standing, as the panel shows it. */
data class ProviderScore(
    val provider: String,
    val stars: Double,
    val up: Int,
    val down: Int,
) {
    val percent: Int get() = RatingRules.percent(stars)
}

/**
 * The ratings, kept on disk so they survive a restart, and reduced to per-provider stars.
 *
 * Append-only: a line per tap. The LAST line for a reply wins, so changing your mind replaces your
 * earlier answer instead of adding to it, and tapping the same thumb twice changes nothing.
 */
object RatingStore {

    private const val SEP = "\u001f"

    fun file(context: android.content.Context): File =
        File(File(context.filesDir, "reply-feedback"), "ratings-stars.jsonl")

    /** Same reply, same key. Trimmed so a stray newline cannot split one reply into two. */
    fun key(text: String): String {
        val t = text.trim()
        return Integer.toHexString(t.hashCode()) + "-" + t.length
    }

    fun encodeShares(shares: Map<String, Double>): String =
        shares.entries.joinToString("|") { it.key + "=" + it.value }

    fun decodeShares(raw: String): Map<String, Double> =
        raw.split("|").mapNotNull { part ->
            val i = part.lastIndexOf('=')
            if (i <= 0) return@mapNotNull null
            val name = part.substring(0, i).trim()
            val value = part.substring(i + 1).trim().toDoubleOrNull()
            if (name.isEmpty() || value == null) null else name to value
        }.toMap()

    fun save(
        context: android.content.Context,
        text: String,
        up: Boolean?,
        providers: List<String>,
    ): Boolean = saveIn(file(context), text, up, providers)

    /**
     * The file-level core, so the rule can be asserted without an Android Context.
     *
     * 2026-12-18 (owner): "Make the clearing clear the star as you recommended". A cleared mark is
     * written as its own tap rather than by editing or deleting a line, because the file is
     * append-only and a rewrite is how a ledger starts lying. Replay already keeps the last tap per
     * reply, so "none" needs no special ordering rule: it simply wins, and that reply stops
     * contributing. Nothing that happened is erased; the withdrawal is on the record too.
     */
    fun saveIn(f: File, text: String, up: Boolean?, providers: List<String>): Boolean = runCatching {
        f.parentFile?.mkdirs()
        val verdict = when (up) {
            true -> "up"
            false -> "down"
            null -> "none"
        }
        f.appendText(
            key(text) + SEP + verdict + SEP +
                encodeShares(RatingRules.shares(providers)) + SEP +
                System.currentTimeMillis() + "\n",
        )
        true
    }.getOrDefault(false)

    /**
     * Replay the file: keep the last tap per reply, then apply every kept tap to its providers.
     * The result is ordered best first, because the question it answers is "which works best".
     */
    fun scores(context: android.content.Context): List<ProviderScore> = scoresIn(file(context))

    fun scoresIn(f: File): List<ProviderScore> {
        if (!f.isFile) return emptyList()
        // 2026-12-18 (owner): the last tap wins, and a withdrawal is a tap. A cleared reply
        // contributes nothing, so its star goes back rather than being subtracted twice.
        val lastPerReply = LinkedHashMap<String, Pair<Boolean?, Map<String, Double>>>()
        runCatching {
            f.readLines().forEach { line ->
                val parts = line.split(SEP)
                if (parts.size < 4) return@forEach
                val up = when (parts[1]) {
                    "up" -> true
                    "down" -> false
                    else -> null
                }
                val shares = decodeShares(parts[2])
                if (shares.isEmpty()) return@forEach
                lastPerReply[parts[0]] = up to shares
            }
        }
        if (lastPerReply.isEmpty()) return emptyList()
        val stars = LinkedHashMap<String, Double>()
        val ups = LinkedHashMap<String, Int>()
        val downs = LinkedHashMap<String, Int>()
        lastPerReply.values.forEach { (up, shares) ->
            if (up == null) return@forEach
            shares.forEach { (provider, share) ->
                stars[provider] = RatingRules.apply(stars[provider] ?: 0.0, up, share)
                if (up) ups[provider] = (ups[provider] ?: 0) + 1
                else downs[provider] = (downs[provider] ?: 0) + 1
            }
        }
        return stars.entries
            .map { ProviderScore(it.key, it.value, ups[it.key] ?: 0, downs[it.key] ?: 0) }
            .sortedWith(compareByDescending<ProviderScore> { it.stars }.thenBy { it.provider })
    }
}

/**
 * Which providers served a given reply.
 *
 * The row that carries the thumbs only knows its own text, so the turn records its providers
 * against the reply it produced. When two or more took part the star is shared, which is exactly
 * the owner's rule; when only one did, it takes the whole star and reads full.
 */
object RatingProviders {

    private const val SEP = "\u001f"

    fun file(context: android.content.Context): File =
        File(File(context.filesDir, "reply-feedback"), "providers.jsonl")

    fun record(
        context: android.content.Context,
        replyText: String,
        providers: List<String>,
    ): Boolean = recordIn(file(context), replyText, providers)

    fun recordIn(f: File, replyText: String, providers: List<String>): Boolean = runCatching {
        val clean = providers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (replyText.isBlank() || clean.isEmpty()) return false
        f.parentFile?.mkdirs()
        f.appendText(RatingStore.key(replyText) + SEP + clean.joinToString("|") + "\n")
        true
    }.getOrDefault(false)

    fun forReply(context: android.content.Context, replyText: String): List<String> =
        forReplyIn(file(context), replyText)

    fun forReplyIn(f: File, replyText: String): List<String> {
        if (!f.isFile) return emptyList()
        val k = RatingStore.key(replyText)
        return runCatching {
            f.readLines().lastOrNull { it.startsWith(k + SEP) }
                ?.substringAfter(SEP)
                ?.split("|")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }
}

/**
 * A five-point star, filled from the left to [percent] and outlined beyond it. Drawing the fill as a
 * clip of the same path is what makes a half-shared star read as half a star rather than a smaller
 * icon.
 */
@Composable
fun StarGlyph(
    percent: Int,
    tint: Color,
    idle: Color,
    size: Dp = 14.dp,
) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val star = starPath(w, h)
        drawPath(star, idle, style = Stroke(width = 1.1.dp.toPx()))
        val f = percent.coerceIn(0, 100) / 100f
        if (f > 0f) {
            clipRect(0f, 0f, w * f, h) { drawPath(star, tint) }
        }
    }
}

/**
 * The star, built at the box size rather than scaled after the fact, so the outline and the fill
 * are the same geometry and a clipped fill cannot drift off the outline.
 */
private fun starPath(w: Float, h: Float): Path {
    val p = Path()
    val outer = 0.5f
    val inner = 0.5f * 0.42f
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outer else inner
        val a = -PI / 2 + i * PI / 5
        val x = (0.5f + (r * cos(a)).toFloat()) * w
        val y = (0.5f + (r * sin(a)).toFloat()) * h
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    return p
}

/**
 * The panel the owner asked to keep: every provider, its star filled to its percentage, and the
 * counts behind it. Read-only; nothing here changes a reply.
 */
@Composable
fun RatingSection(
    context: android.content.Context,
    revision: Int,
    accent: Color,
    textPri: Color,
    textSec: Color,
    panel: Color,
) {
    val scores = remember(revision) { RatingStore.scores(context) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(panel)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text("Ratings by provider", color = textPri, fontSize = 13.sp)
        if (scores.isEmpty()) {
            Text(
                "No ratings yet. A thumbs up gives a star, a thumbs down takes one away.",
                color = textSec, fontSize = 11.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            return@Column
        }
        scores.forEach { s ->
            Row(
                Modifier.fillMaxWidth().padding(top = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StarGlyph(percent = s.percent, tint = accent, idle = textSec.copy(alpha = 0.45f))
                Text(s.provider, color = textPri, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(s.percent.toString() + "%", color = accent, fontSize = 11.sp)
                Text("+" + s.up + " / -" + s.down, color = textSec, fontSize = 10.sp)
            }
        }
        Text(
            "A star is one vote, shared by every provider that helped. It fills to a provider's " +
                "share and is full at 100%.",
            color = textSec, fontSize = 10.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
