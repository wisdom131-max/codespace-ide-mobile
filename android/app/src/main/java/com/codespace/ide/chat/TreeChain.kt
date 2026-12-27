package com.codespace.ide.chat

/**
 * 2026-12-27 (owner: "for the thinking tree fix I think Claude's path is better than ours").
 *
 * Claude Code's transcript is a LINK GRAPH, not an ordered list: every entry carries a uuid and a
 * parentUuid, and its resume path handles four named failures (verified in the shipped 2.1.358
 * binary): a cycle in the parent chain returns a PARTIAL transcript instead of hanging, a missing
 * link falls back to timestamps, tool results are recovered by call id, and records with no links
 * at all have their own path. A compaction boundary starts a fresh chain.
 *
 * This is that rule, small enough to test without a disk: place every step by its own link, never
 * by its position, and when the links are broken keep every step and say which link was cut. A
 * corrupted file can then never move a step onto another message, which is the symptom the owner
 * reported after a restart.
 */
internal object TreeChain {

    /** What the walk produced, and the links it had to cut to produce it. */
    data class Placed(
        val steps: List<ThinkingTreeStore.Step>,
        val cutEdges: List<String> = emptyList(),
        val unlinked: Int = 0,
    )

    private fun linkOf(s: ThinkingTreeStore.Step): String =
        s.uuid.ifBlank { s.nodeId }

    /**
     * Depth-first walk from every root, in file order, so a step always lands under the step that
     * produced it. A step whose parent is missing, blank or part of a cycle is attached to its
     * turn's root instead of being dropped, and the cut is named.
     */
    fun order(steps: List<ThinkingTreeStore.Step>): Placed {
        if (steps.isEmpty()) return Placed(emptyList())
        val byId = HashMap<String, ThinkingTreeStore.Step>()
        for (s in steps) byId[linkOf(s)] = s
        val children = HashMap<String?, MutableList<ThinkingTreeStore.Step>>()
        val cut = ArrayList<String>()
        var unlinked = 0
        for (s in steps) {
            val parent = s.parentUuid?.takeIf { it.isNotBlank() }
            if (parent == null) {
                unlinked++
                children.getOrPut(null) { ArrayList() }.add(s)
                continue
            }
            if (parent == linkOf(s)) {
                // A step that claims itself as its parent: the cut is the edge, not the step.
                cut.add(s.nodeId + " -> " + parent + " (self)")
                children.getOrPut(null) { ArrayList() }.add(s)
                continue
            }
            if (!byId.containsKey(parent)) {
                // Legacy file, or a parent that was pruned: keep the step, attach it to the root.
                cut.add(s.nodeId + " -> " + parent + " (missing)")
                children.getOrPut(null) { ArrayList() }.add(s)
                continue
            }
            children.getOrPut(parent) { ArrayList() }.add(s)
        }
        val out = ArrayList<ThinkingTreeStore.Step>(steps.size)
        val seen = HashSet<String>()
        // Iterative walk: a deep chain must not overflow the stack on a phone.
        val stack = ArrayDeque<ThinkingTreeStore.Step>()
        children[null]?.asReversed()?.forEach { stack.addLast(it) }
        while (stack.isNotEmpty()) {
            val s = stack.removeLast()
            val id = linkOf(s)
            if (!seen.add(id)) {
                cut.add(s.nodeId + " (cycle)")
                continue
            }
            out.add(s)
            children[id]?.asReversed()?.forEach { stack.addLast(it) }
        }
        // Anything still unseen sat in a closed cycle: keep it, at the end, rather than lose work.
        if (out.size < steps.size) {
            for (s in steps) if (seen.add(linkOf(s))) { cut.add(s.nodeId + " (cycle)"); out.add(s) }
        }
        return Placed(out, cut, unlinked)
    }
}
