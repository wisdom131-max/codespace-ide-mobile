package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel

/**
 * 2026-12-31: when a settled answer's clock should read.
 *
 * Extracted from ChatSession's event loop so the rule can be tested, because it is the exact line that
 * broke: the settled row was rebuilt without a time, so the clock that the streaming row carried
 * vanished the moment the turn ended, and the day divider (derived from the same times) never opened.
 *
 * The answer's FIRST chunk wins. A later chunk cannot move it, an absorbed continuation keeps the time
 * it started at, and only a genuinely new answer takes the current time.
 */
internal object AnswerTime {

    fun startedAt(
        rows: List<ChatRowModel>,
        replyId: String,
        carried: Boolean,
        nowMs: Long,
    ): Long {
        val answers = rows.filterIsInstance<ChatRowModel.AssistantStream>()
            .filter { it.kind == ChatRowModel.StreamKind.ANSWER && it.text.isNotBlank() }
        return answers.firstOrNull { replyId.isNotBlank() && it.replyId == replyId }
            ?.atMs?.takeIf { it > 0L }
            ?: (if (carried) answers.lastOrNull { it.atMs > 0L }?.atMs else null)
            ?: nowMs
    }
}
