package com.codespace.ide.chat.ui

/**
 * 2026-12-31 (owner: "will the thinking trees... be persistent", then cluster C's scroll-shake).
 *
 * WHY THIS EXISTS. The transcript is a plain Column walked with `for (row in rows)`, so Compose
 * identifies a child by its POSITION. Insert or replace a row above and every later row inherits the
 * previous occupant's composition slot: the answer's cursor animation, the copy glyph's tick and the
 * text layout all land on the wrong row, and the screen only corrects itself when a scroll forces a
 * re-measure. That is the "scroll up and down to shake them out" symptom.
 *
 * THE SHAPE THE PRODUCTS USE. Every agent that renders a transcript gives its items their own
 * identity rather than trusting order. Juggler's ConversationItem carries `ItemID` with the comment
 * "Unique ID for every item (DOM diffing, tracking, context item identity)"
 * (cmd/juggler/worker/messages.go:1103-1104). Claude Code's items carry uuid/parentUuid; Voicetree's
 * node id is the file path; ThoughtDAG mints `edge-${parentId}-${newId}`. Ours already carries the
 * identity on the rows that animate (User.turnId, AssistantStream.replyId/turnId, Thinking.turnKey),
 * so the key is derived from what the row already is, never from where it sits.
 *
 * UNIQUENESS IS NOT OPTIONAL. Compose throws on a duplicate key, and two answers CAN legitimately
 * share a replyId across a seam continuation, so repeats are suffixed in order of appearance. A row
 * with no identity of its own (a note, a divider, a source list) falls back to its position, which is
 * safe because those rows carry no remembered state.
 */
internal object RowKeys {

    /** One key per row, in row order, guaranteed unique within the list. */
    fun keysFor(rows: List<ChatRowModel>): List<String> {
        val seen = HashMap<String, Int>(rows.size * 2)
        return rows.mapIndexed { i, row -> dedupe(base(row, i), seen) }
    }

    private fun base(row: ChatRowModel, i: Int): String = when (row) {
        is ChatRowModel.User -> "user:" + row.turnId.ifBlank { "at$i" }
        is ChatRowModel.AssistantStream ->
            "answer:" + row.replyId.ifBlank { row.turnId }.ifBlank { "at$i" } + ":" + row.kind.name
        is ChatRowModel.Thinking -> "thinking:" + row.turnKey.ifBlank { "at$i" }
        is ChatRowModel.DayDivider -> "day:" + row.label
        is ChatRowModel.Failed -> "failed:$i"
        is ChatRowModel.OverBudget -> "over:$i"
        is ChatRowModel.InfoNote -> "note:$i"
        is ChatRowModel.Checkpoint -> "ckpt:$i"
        is ChatRowModel.Sources -> "src:$i"
        is ChatRowModel.Attachments -> "att:$i"
        is ChatRowModel.ToolActivity -> "tool:$i"
        is ChatRowModel.NoCredits -> "credits:$i"
        is ChatRowModel.Offline -> "offline:$i"
    }

    private fun dedupe(base: String, seen: HashMap<String, Int>): String {
        val n = seen[base]
        if (n == null) {
            seen[base] = 1
            return base
        }
        seen[base] = n + 1
        return base + "#" + n
    }
}
