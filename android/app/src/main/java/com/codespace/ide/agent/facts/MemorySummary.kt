package com.codespace.ide.agent.facts

import java.io.File

/**
 * 2026-12-15 (owner): claude-mem has a `summary` kind and a `session_summary` source; VN Code's
 * MemoryExtraction is deliberately NOT a summariser, so work that never became a durable statement
 * left nothing behind. This writes a summary as its own record, from what the app already knows:
 * the turn's goal, its outcome, the tools it actually ran and its blockers. Deterministic, no model.
 */
object MemorySummary {

    /** Below this many characters of substance a summary says nothing worth keeping. */
    const val MIN_CHARS = 40
    const val MAX_CHARS = 480

    /** One compact paragraph, or null when there is nothing worth a record. */
    fun compose(goal: String, outcome: String, tools: List<String>, blockers: List<String>): String? {
        val g = oneLine(goal)
        val o = oneLine(outcome)
        if (g.isEmpty() && o.isEmpty()) return null
        val bits = ArrayList<String>(4)
        if (g.isNotEmpty()) bits.add("Worked on: " + g)
        if (o.isNotEmpty()) bits.add("Outcome: " + o)
        val t = tools.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(6)
        if (t.isNotEmpty()) bits.add("Ran: " + t.joinToString(", "))
        val b = blockers.map { oneLine(it) }.filter { it.isNotEmpty() }.distinct().take(3)
        if (b.isNotEmpty()) bits.add("Blocked on: " + b.joinToString("; "))
        val text = bits.joinToString(". ").trim()
        if (text.length < MIN_CHARS) return null
        return if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS - 1).trimEnd() + "."
    }

    /**
     * Writes the summary as a fact of kind SUMMARY under [topic]. Repeating the same summary for the
     * same session corrects the existing record instead of appending, because a session summary is
     * a running description of that session, not a new event each time.
     */
    fun write(
        d: File,
        sessionId: String,
        goal: String,
        outcome: String,
        tools: List<String>,
        blockers: List<String> = emptyList(),
        now: Long = System.currentTimeMillis(),
    ): String? {
        val text = compose(goal, outcome, tools, blockers) ?: return null
        val topic = if (sessionId.isBlank()) "session" else "session:" + sessionId.take(24)
        val existing = FactsStore.loadFrom(d).firstOrNull {
            it.kind == FactKind.SUMMARY && it.topic == topic
        }
        if (existing != null) {
            FactsStore.updateIn(d, existing.id, content = text)
            return existing.id
        }
        return when (val r = FactsStore.saveTo(
            d = d,
            content = text,
            scope = FactScope.USER,
            projectId = null,
            category = FactCategory.WORKFLOW,
            source = FactSource.INFERRED,
            confidence = FactConfidence.INFERRED,
            now = now,
        )) {
            is FactsStore.SaveResult.Saved -> {
                val all = FactsStore.loadFrom(d)
                FactsStore.writeTo(d, all.map {
                    if (it.id == r.fact.id) it.copy(kind = FactKind.SUMMARY, topic = topic) else it
                })
                r.fact.id
            }
            else -> null
        }
    }

    private fun oneLine(s: String): String =
        s.trim().replace(Regex("\\s+"), " ").take(180)
}
