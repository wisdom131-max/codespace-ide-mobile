package com.codespace.ide.chat.ui

/**
 * 2026-12-22 (owner): "mine doesn't do that, checked, read, read stuffs and more".
 *
 * The owner pointed at Base44's own activity list, where three reads are ONE row saying "Read" with
 * a count, and asked why his tree does not do it. It does not because every tool call became its own
 * row, so a turn that reads eight files is eight rows and the shape of the work is lost.
 *
 * The rule is deliberately conservative in one place: a FAILED step never collapses into a group.
 * It starts its own row, so a snag can never be hidden behind a count - the exact complaint that
 * made a stall invisible in the first place.
 */
internal object TreeRows {

    /** One rendered row: either a single step, or a run of same-labelled successes. */
    data class Group(val label: String, val steps: List<TreeStep>) {
        val collapsed: Boolean get() = steps.size > 1
        /** True when the run contains a failure, which is why it is never collapsed. */
        val hasSnag: Boolean get() = steps.any { !it.ok }
    }

    fun collapse(steps: List<TreeStep>): List<Group> {
        val out = ArrayList<Group>()
        var i = 0
        while (i < steps.size) {
            val head = steps[i]
            if (!head.ok) {
                out.add(Group(head.label, listOf(head)))
                i++
                continue
            }
            var j = i + 1
            while (j < steps.size && steps[j].ok && steps[j].label == head.label) j++
            out.add(Group(head.label, steps.subList(i, j).toList()))
            i = j
        }
        return out
    }
}
