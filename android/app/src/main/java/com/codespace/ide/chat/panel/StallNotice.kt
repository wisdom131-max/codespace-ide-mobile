package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel

/**
 * 2026-12-27 (owner: "Cover all gaps").
 *
 * THE DEAD WIRE. The stall policy was written and tested in Stage 5 and then never polled: this
 * class is the missing half, the words and the two stages, and ChatSession's attempt now runs the
 * check.
 *
 * WHY TWO STAGES. Claude Code separates "slow" from "dead": its renderer has isStalled, a stalled
 * intensity and a recovering state beside the loading flag, so a reader is told the work is quiet
 * long before anything is given up. One hard timeout alone gives the owner two minutes of an
 * unchanged spinner and then a failure, with nothing in between.
 *
 *   soft  - one row, updated in place as the silence grows, removed the moment text arrives.
 *   hard  - the request is stopped and the turn is closed with a failure card.
 *
 * The hard edge is [StreamProgressWatchdog.DEFAULT_TIMEOUT_MS] itself, not a second number: the
 * socket's own read timeout is 120 s of byte silence, so a stall check that fired earlier would
 * kill streams the transport still considers healthy.
 */
internal object StallNotice {

    /** The row this object owns, and the only thing it matches on. */
    const val PREFIX = "Still waiting:"

    /**
     * When the reader is first told the stream has gone quiet. A reasoning model can think for a
     * long time before its first token, so this is deliberately well past a normal pause and well
     * short of the hard edge.
     */
    const val SOFT_SILENCE_MS: Long = 30_000L

    fun softText(silentMs: Long): String =
        PREFIX + " no output for " + duration(silentMs) +
            ". The provider has sent nothing yet; the request is still open."

    fun hardText(silentMs: Long): String =
        // 2027-01-01 (owner: "the stall card's wording"). "No output for 2:00" described the CLOCK,
        // so the reader was left wondering whether the app had died. The cause is that the provider
        // stopped sending mid-answer, and saying so costs one clause.
        "The provider stopped sending for " + duration(silentMs) + ", so the request was stopped. " +
            "Nothing was changed. Send again to retry."

    /** "0:35", "2:05". Seconds only, because a stall is never hours. */
    fun duration(ms: Long): String {
        val total = (ms.coerceAtLeast(0L) / 1000L)
        val m = total / 60
        val s = total % 60
        return m.toString() + ":" + (if (s < 10) "0" + s else s.toString())
    }

    private fun isNotice(row: ChatRowModel): Boolean =
        row is ChatRowModel.InfoNote && row.text.startsWith(PREFIX)

    /** The rows after this update. [text] null means text arrived: the notice is removed. */
    fun apply(rows: List<ChatRowModel>, text: String?): List<ChatRowModel> {
        val at = rows.indexOfLast { isNotice(it) }
        if (text == null) {
            if (at < 0) return rows
            return rows.filterIndexed { i, _ -> i != at }
        }
        val note = ChatRowModel.InfoNote(text, ChatRowModel.NoticeKind.ENGINE_NOTICE)
        if (at < 0) return rows + note
        return rows.mapIndexed { i, row -> if (i == at) note else row }
    }
}
