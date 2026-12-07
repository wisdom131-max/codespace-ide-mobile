package com.codespace.ide.chat.ui

/**
 * OWNER REPORT (2026-12-01): "the done work and others showed outside the new thinking tree and they
 * behave like those blank grey boxes I didn't want but containing information... and when I send a
 * fresh message it's done so I can't go back and look at what he searched for in the old ones, I want
 * them permanent."
 *
 * Two faults, one cause: the tree was ONE aggregate section pinned near the newest reply, while the
 * same work also existed as loose rows underneath it.
 *
 * The rows already record where the work happened: a turn's tool notes are appended in order, then
 * that turn's reply. The stored steps already record which turn they belong to ([TreeStep.turnId]),
 * and their ids come from the store, so nothing here invents a node id from a position.
 *
 * This planner matches the k-th run of work notes to the k-th stored turn and anchors a section just
 * before that turn's reply. When the two disagree (a trimmed transcript, a restored session), it
 * returns a single section rather than guessing, so the worst case is today's behaviour.
 */
internal object ThinkingPlacement {

    /** The label the turn-end checkpoint is stored under (see ChatSession and TurnSnapshot). */
    internal const val CHECKPOINT_STEP_LABEL = "Checkpoint"

    /** A tree to draw immediately before the row at [anchor]. */
    data class Section(val anchor: Int, val tree: List<TreeStep>)

    /** True for the notes the tree owns: tool work, not app notices. */
    private fun isWork(row: ChatRowModel): Boolean =
        row is ChatRowModel.InfoNote && row.kind == ChatRowModel.NoticeKind.WORK_STEP

    /** End index (exclusive) of the run of work notes starting at [start]. */
    private fun runEnd(rows: List<ChatRowModel>, start: Int): Int {
        var i = start
        while (i < rows.size && isWork(rows[i])) i++
        return i
    }

    /** Where a turn's section belongs: before that turn's reply, or at the end when it has none. */
    private fun anchorFor(rows: List<ChatRowModel>, runEnd: Int): Int {
        var i = runEnd
        while (i < rows.size) {
            val row = rows[i]
            if (row is ChatRowModel.AssistantStream) return i
            if (row is ChatRowModel.User) return i
            i++
        }
        return rows.size
    }

    /**
     * Sections for the turns already finished. [running] drops the newest turn, because the live
     * section above the composer's last reply is already drawing it.
     */
    fun plan(rows: List<ChatRowModel>, stored: List<TreeStep>, running: Boolean): List<Section> {
        if (rows.isEmpty() || stored.isEmpty()) return emptyList()

        val runEnds = ArrayList<Int>()
        var i = 0
        while (i < rows.size) {
            if (isWork(rows[i])) {
                val end = runEnd(rows, i)
                runEnds.add(end)
                i = end
            } else i++
        }
        if (runEnds.isEmpty()) return emptyList()

        // 2026-12-07 (owner video): "my thinking tree ... does not behave like yours, mine is supposed
        // to show like yours but it moves down to the next". A turn that ran no tool has stored ONE
        // step, its Checkpoint, and no work note in the transcript. Counting that turn as a group
        // made the runs and the groups disagree (5 turns, 3 runs), the pairing below gave up, and
        // every turn collapsed into the single "13 steps . Turn 1 ... Turn 5" block in the video.
        // A turn made only of its checkpoint has no run to pair with, so it is not a group here.
        // It still renders: the live section and the fallback both carry the full stored list.
        val groups = ArrayList<List<TreeStep>>()
        for ((_, turnSteps) in stored.groupBy { it.turnId }) {
            if (turnSteps.any { it.label != CHECKPOINT_STEP_LABEL }) groups.add(turnSteps)
        }

        val finishedRuns = if (running) runEnds.dropLast(1) else runEnds
        val finishedGroups = if (running) groups.dropLast(1) else groups

        // Only pair them when the counts agree: a mismatch means the transcript and the store have
        // drifted apart, and guessing which turn owns which run would mislabel the work.
        if (finishedRuns.size != finishedGroups.size) {
            val anchor = anchorFor(rows, runEnds.last())
            return if (anchor >= 0) listOf(Section(anchor, stored)) else emptyList()
        }
        return finishedRuns.mapIndexed { k, end -> Section(anchorFor(rows, end), finishedGroups[k]) }
    }

    /**
     * The rows to draw: the transcript, with each finished turn's section inserted before its reply
     * and the loose work notes removed, because the tree now carries them.
     */
    fun apply(rows: List<ChatRowModel>, stored: List<TreeStep>, running: Boolean, seconds: Int = 0): List<ChatRowModel> {
        val sections = plan(rows, stored, running).sortedBy { it.anchor }
        val out = ArrayList<ChatRowModel>(rows.size + sections.size)
        var s = 0
        for (index in rows.indices) {
            while (s < sections.size && sections[s].anchor == index) {
                out.add(
                    ChatRowModel.Thinking(
                        seconds = seconds,
                        tree = sections[s].tree,
                        running = false,
                        turnKey = sections[s].tree.firstOrNull()?.turnId.orEmpty(),
                    ),
                )
                s++
            }
            val row = rows[index]
            // The work notes belong to a tree now; drawing them again is the grey box the owner
            // asked to be rid of.
            if (isWork(row)) continue
            out.add(row)
        }
        while (s < sections.size) {
            out.add(
                    ChatRowModel.Thinking(
                        seconds = seconds,
                        tree = sections[s].tree,
                        running = false,
                        turnKey = sections[s].tree.firstOrNull()?.turnId.orEmpty(),
                    ),
                )
            s++
        }
        return out
    }
}
