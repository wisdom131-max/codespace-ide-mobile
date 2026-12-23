package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowModel

/**
 * G2 (2026-12-19, owner: "duplicate replies ... it has become rampant").
 *
 * Where a growing answer row lives. The panel used to update the reply only when it happened to be
 * the LAST row, so anything appended after it (a tool card, a notice, a sources row) made the next
 * chunk append a SECOND answer row: one turn, two bubbles, and the owner saw a duplicate reply.
 *
 * Identity is the replyId, never position and never the text. PROGRESS rows are excluded on purpose:
 * the narration that introduces a tool round carries the same replyId but is work, so an answer must
 * never be written over it.
 *
 * Rows written before ids existed have a blank replyId and keep the old rule, which is the only rule
 * they can support: extend when the row is still at the end.
 */
internal object ReplyRowPlacement {

    /** The row this reply is already growing in, or -1 when it has none yet. */
    fun indexOf(rows: List<ChatRowModel>, replyId: String): Int {
        if (replyId.isBlank()) return -1
        return rows.indexOfLast {
            it is ChatRowModel.AssistantStream &&
                it.kind == ChatRowModel.StreamKind.ANSWER &&
                it.replyId == replyId
        }
    }

    /**
     * The rows after [text] arrived for [replyId]. A matching row is updated where it sits, so the
     * reply keeps one row and one place in the transcript.
     */
    fun extend(rows: List<ChatRowModel>, raw: String, replyId: String): List<ChatRowModel> {
        // 2026-12-23: a citation block (or half of one) is hidden while the answer streams, so the
        // tag never appears on screen even for a frame. The reply itself is unchanged.
        val text = com.codespace.ide.agent.facts.MemoryCitation.display(raw)
        val at = indexOf(rows, replyId)
        if (at >= 0) {
            return rows.toMutableList().also {
                it[at] = ChatRowModel.AssistantStream(text, true, replyId = replyId)
            }
        }
        if (replyId.isBlank() && rows.lastOrNull() is ChatRowModel.AssistantStream) {
            return rows.dropLast(1) + listOf(ChatRowModel.AssistantStream(text, true))
        }
        return rows + listOf(ChatRowModel.AssistantStream(text, true, replyId = replyId))
    }
}
