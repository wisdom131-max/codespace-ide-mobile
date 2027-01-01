package com.codespace.ide.chat

import com.codespace.ide.chat.ui.ChatRowModel

/**
 * 2027-01-01 (owner: "I think I want all to have ids because I still see fall backs").
 *
 * WHY THIS EXISTS. Placement matches a stored turn to the row that carries that turn's id and falls
 * back to counting when a record has none. Records have none when they predate ids: the transcript
 * reads an eleventh field older records do not have (ChatTranscript.kt:462) and the store keeps a
 * blank turn id as null (ThinkingTreeStore.kt:247). The counting fallback is the drift he reports.
 *
 * Rather than tolerate the fallback, a legacy record is GIVEN ids once, at load, using the one
 * boundary the data still shows for itself: a turn begins at the owner's message and closes at its
 * checkpoint step. Nothing is invented about what a step did; only the group it belongs to is named.
 *
 * The prefix makes a backfilled id recognisable, so it can never be confused with a minted one, and
 * the numbering is deterministic, so the same file loads to the same ids every time.
 */
internal object LegacyIds {

    const val PREFIX = "legacy-t"

    /**
     * Rows. A row that already carries an id is never touched. A blank row inherits the id of the
     * turn it sits in, and the owner's message opens a new turn when it has no id of its own.
     */
    fun forRows(rows: List<ChatRowModel>): List<ChatRowModel> {
        var turn = 0
        var current: String? = null
        return rows.map { row ->
            when {
                row is ChatRowModel.User && row.turnId.isNotBlank() -> {
                    current = row.turnId
                    row
                }
                row is ChatRowModel.User -> {
                    turn++
                    current = PREFIX + turn
                    row.copy(turnId = current!!)
                }
                row is ChatRowModel.AssistantStream && row.turnId.isNotBlank() -> {
                    current = row.turnId
                    row
                }
                row is ChatRowModel.AssistantStream -> {
                    val id = current ?: run { turn++; PREFIX + turn }.also { current = it }
                    row.copy(turnId = id)
                }
                else -> row
            }
        }
    }

    /**
     * Stored steps. A step that already carries a turn id keeps it and becomes the current turn. A
     * blank step joins the current turn, and a checkpoint closes it, because a turn's checkpoint is
     * written when that turn ends.
     */
    fun forSteps(steps: List<ThinkingTreeStore.Step>, checkpointLabel: String = "Checkpoint"): List<ThinkingTreeStore.Step> {
        var turn = 0
        var current: String? = null
        return steps.map { step ->
            val id = step.turnId?.takeIf { it.isNotBlank() } ?: current ?: run {
                turn++
                PREFIX + turn
            }
            current = id
            val out = if (step.turnId?.isNotBlank() == true) step else step.copy(turnId = id)
            if (step.label == checkpointLabel) current = null
            out
        }
    }
}
