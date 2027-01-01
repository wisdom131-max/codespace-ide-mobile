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

    /**
     * True when the run of work notes containing [index] ends at a row some section is anchored to.
     * A run whose reply produced no section keeps its notes as ordinary rows.
     */
    private fun runIsCovered(rows: List<ChatRowModel>, index: Int, anchors: Set<Int>): Boolean {
        var i = index
        while (i < rows.size) {
            if (!isWork(rows[i])) return anchors.contains(i)
            i++
        }
        // G95: a run at the very end of the transcript is covered when a section is anchored at the
        // end (the reply-less turn below). Without this its notes would be drawn twice.
        return anchors.contains(rows.size)
    }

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
    /**
     * Where this turn's section belongs: the reply that answers its work.
     *
     * 2026-12-14 (owner): "the thinking tree went back the message before are you done instead of
     * being with are you done". A message sent WHILE a turn is running becomes a user row in the
     * middle of that turn's work, and returning the first user row anchored the section above it, so
     * the tree read as belonging to the earlier message. The reply is the anchor now; a user row is
     * only the fallback for a turn that produced no reply at all, which is the failed-turn case the
     * old rule was written for.
     */
    private fun anchorFor(rows: List<ChatRowModel>, runEnd: Int): Int {
        var i = runEnd
        while (i < rows.size) {
            if (rows[i] is ChatRowModel.AssistantStream) return i
            i++
        }
        // G95 (owner 2026-12-27: the frozen turn's tree "left its position to stay with what's my
        // name"). A turn that produced NO reply - stopped, failed, or still stuck - used to anchor at
        // the NEXT message from the owner, so its section read as part of that message. Work with no
        // reply of its own goes to the end of the transcript, where it is the newest work and can
        // never be attributed to a message that is not its own.
        return runEnd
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
        // 2026-12-14 (owner: the old tree "merges to the new tree"): a mismatch used to return ONE
        // section holding every stored turn, which is the merge the owner reported. The turns that
        // can be paired are still paired in order; a run with no partner is left as loose rows by
        // apply(), so a count drift costs a section, never the whole history.
        // 2026-12-28 (owner: "the thinking tree doesn't stay to what belongs to it"). IDENTITY FIRST.
        // A row stamped with its turn id is matched to that turn and to nothing else, so one drift can
        // no longer shift every later section. Codex has no placement step at all because every item
        // in its rollout carries the sequence it belongs to; this is the same idea kept in a
        // transcript that has two kinds of row.
        val stamped = rows.withIndex()
            .filter { (_, r) -> r is ChatRowModel.AssistantStream && r.turnId.isNotBlank() }
            .associate { (i, r) -> (r as ChatRowModel.AssistantStream).turnId to i }
        val byIdentity = finishedGroups.mapIndexed { gi, group ->
            val id = group.firstOrNull()?.turnId?.takeIf { it.isNotBlank() }
                ?: return@mapIndexed null
            // A turn WITH a reply sits on its own answer. A turn with NO reply sits where its own work
            // ended - after its own message - never on the next message from the owner.
            val at = stamped[id] ?: run {
                val own = rows.indexOfFirst { it is ChatRowModel.User && it.turnId == id }
                if (own < 0) return@mapIndexed null
                var i = own + 1
                while (i < rows.size && isWork(rows[i])) i++
                i
            }
            Section(at, group)
        }
        // 2026-12-31 (owner: "Do it", "eliminate all limitations"). PER GROUP, NOT ALL OR NOTHING.
        // Identity used to be taken only when EVERY finished turn resolved, so one transcript written
        // before rows carried ids dragged the whole plan back to counting and threw away the identity
        // of every turn that did have one. Now each group resolves on its own: the ones with ids keep
        // them, and only the ones without fall back, paired in order against the runs that no identity
        // section claimed. A legacy turn costs its own section and nothing else.
        val placed = ArrayList<Section>()
        val unresolved = ArrayList<Int>()
        byIdentity.forEachIndexed { gi, section ->
            if (section != null) placed.add(section) else unresolved.add(gi)
        }
        if (unresolved.isEmpty()) return placed
        val usedAnchors = placed.map { it.anchor }.toHashSet()
        val freeRuns = finishedRuns.filter { r ->
            val at = anchorFor(rows, r)
            at >= 0 && at !in usedAnchors
        }
        unresolved.forEachIndexed { k, gi ->
            val run = freeRuns.getOrNull(k) ?: return@forEachIndexed
            val anchor = anchorFor(rows, run)
            if (anchor >= 0) placed.add(Section(anchor, finishedGroups[gi]))
        }
        return placed.sortedBy { it.anchor }
    }

    /**
     * 2026-12-14 (owner): a step changed shape when a turn ended. The live section drew row TEXT
     * while a finished section drew stored steps, so the command and output appeared only after the
     * turn closed - and because the renderer reads `tree`, not `steps`, the live section was a
     * header with no steps at all. The turn in flight is the last turn the store knows about, and
     * it now renders from the same steps as every finished turn.
     */
    /**
     * 2027-01-01 (owner: "the thinking tree it doesn't stay with the message that triggered it", and
     * "I want the way you have yours"). The live section used to be inserted before the LAST reply in
     * the transcript. During a turn that has not written its reply yet, the last reply belongs to the
     * PREVIOUS turn, so the running tree jumped up into older history and read as though an earlier
     * answer had produced it. A running turn's tree belongs under the message that started it, after
     * that turn's own work notes and before anything later. Pure so the position is testable without
     * Compose.
     */
    fun liveAnchor(rows: List<ChatRowModel>): Int {
        val startedAt = rows.indexOfLast { it is ChatRowModel.User }
        if (startedAt < 0) return rows.size
        var i = startedAt + 1
        while (i < rows.size && isWork(rows[i])) i++
        return i
    }

    fun liveTurn(stored: List<TreeStep>, turnId: String): List<TreeStep> {
        // 2026-12-17 (owner): this used to take the turn id from the newest stored step, which at
        // the start of a turn is the PREVIOUS turn. The live section then carried the old work,
        // running = true, so an old tree the reader had left collapsed opened itself. The id is
        // passed in now, and a turn with no steps yet is simply empty.
        if (turnId.isBlank()) return emptyList()
        return stored.filter { it.turnId == turnId }
    }

    /**
     * The rows to draw: the transcript, with each finished turn's section inserted before its reply
     * and the loose work notes removed, because the tree now carries them.
     */
    fun apply(rows: List<ChatRowModel>, stored: List<TreeStep>, running: Boolean, seconds: Int = 0): List<ChatRowModel> {
        val sections = plan(rows, stored, running).sortedBy { it.anchor }
        // A work note is only removed when a section is anchored at the reply that ends its run.
        // Otherwise the note stays as a plain row: losing the work entirely is worse than showing
        // it twice, and the planner can decline to pair a run.
        val covered = sections.map { it.anchor }.toHashSet()
        // G95: a section anchored at the END of the transcript holds the LAST run of notes, even when
        // a message from the owner follows it. That is the reply-less turn (stopped, failed, or still
        // stuck), whose work now goes to the end instead of attaching to the next message. Without
        // this its notes would be drawn as loose rows AND inside the section.
        val lastRunStart = rows.indexOfLast { isWork(it) }.let { last ->
            if (last < 0) -1 else {
                var i = last
                while (i > 0 && isWork(rows[i - 1])) i--
                i
            }
        }
        fun noteIsCovered(index: Int): Boolean =
            runIsCovered(rows, index, covered) ||
                (covered.contains(rows.size) && lastRunStart >= 0 && index >= lastRunStart)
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
            // asked to be rid of - but only where a tree exists to hold them.
            if (isWork(row) && noteIsCovered(index)) continue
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
