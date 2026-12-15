package com.codespace.ide.agent.facts

/**
 * 2026-12-15 (owner): Base44's memory shows a "Working on" panel: the project, progress, next steps,
 * decisions and blockers. VN Code already writes every one of those into its turn checkpoint, but
 * they were only ever visible to the model, never to the person. This turns a checkpoint into the
 * same six sections, and says plainly which are empty rather than hiding them.
 */
object WorkingOn {

    data class Section(val title: String, val lines: List<String>) {
        val isEmpty: Boolean get() = lines.isEmpty()
    }

    const val NONE = "Nothing recorded yet."

    fun sections(
        goal: String = "",
        state: String = "",
        progress: String = "",
        nextSteps: List<String> = emptyList(),
        decisions: List<String> = emptyList(),
        blockers: List<String> = emptyList(),
    ): List<Section> = listOf(
        Section("Goal", one(goal)),
        Section("Where it stands", one(state)),
        Section("Progress", one(progress)),
        Section("Next steps", clean(nextSteps)),
        Section("Decisions", clean(decisions)),
        Section("Blockers", clean(blockers)),
    )

    /**
     * 2026-12-15 (owner): "progress today and other days too". Checkpoints arrive newest first;
     * this keeps today's progress and the most recent earlier progress apart, dropping repeats so
     * the same sentence from three turns does not fill the card.
     */
    fun progressByDay(
        entries: List<Pair<Long, String>>,
        todayStartMs: Long,
        capPerDay: Int = 3,
    ): List<Section> {
        val today = LinkedHashSet<String>()
        val earlier = LinkedHashSet<String>()
        for ((ms, text) in entries.sortedByDescending { it.first }) {
            val line = text.trim().replace(Regex("\\s+"), " ")
            if (line.isEmpty()) continue
            if (ms >= todayStartMs) today.add(line) else earlier.add(line)
        }
        return listOf(
            Section("Progress today", today.take(capPerDay)),
            Section("Progress on earlier days", earlier.take(capPerDay)),
        )
    }

    /** True when the checkpoint carried nothing at all, so the panel can say so once. */
    fun empty(sections: List<Section>): Boolean = sections.all { it.isEmpty }

    private fun one(s: String): List<String> {
        val t = s.trim().replace(Regex("\\s+"), " ")
        return if (t.isEmpty()) emptyList() else listOf(t)
    }

    private fun clean(list: List<String>): List<String> =
        list.map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }
}
