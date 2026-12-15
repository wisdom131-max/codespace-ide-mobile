package com.codespace.ide.agent

import com.codespace.ide.agent.facts.Fact

/**
 * 2026-12-15 (owner): "Do all". The four memory mechanisms picked from the research, as rules that
 * can be asserted without a device, each one traceable to the source it came from.
 *
 * - Disregard without deleting (memctrl's third axis): a fact can be suspended, so it stops being
 *   recalled and can come back, which deleting cannot do.
 * - Forget with a receipt (Cognee's find-read-confirm-delete): the answer states how many matched
 *   and whether any survived, instead of claiming success.
 * - Consolidation (Mem0's dream): near-duplicates are found as pairs so a later pass can merge them,
 *   which the save-time correction cannot do for facts written in different sessions.
 * - Recall routing (Supermemory's memory router): only the facts that answer THIS request are put in
 *   the prompt, so a turn pays for what it uses and nothing else.
 */
internal object MemoryLifecycle {

    private val STOP = setOf(
        "the", "a", "an", "and", "or", "to", "of", "in", "on", "for", "is", "are", "was", "were",
        "it", "this", "that", "with", "my", "me", "i", "you", "your", "be", "as", "at", "by",
    )

    /** Words a request and a fact can be compared on. Deterministic, no model, no network. */
    fun terms(text: String): Set<String> =
        text.lowercase()
            .split(Regex("[^a-z0-9_.]+"))
            .filter { it.length > 1 && it !in STOP }
            .toSet()

    /** The facts a turn may see: everything not suspended. Suspension is not deletion. */
    fun visible(facts: List<Fact>, suspendedIds: Set<String>): List<Fact> =
        facts.filterNot { it.id in suspendedIds }

    /** How alike two facts are, 0..1. Used to find what consolidation should merge. */
    fun similarity(a: Fact, b: Fact): Double {
        val ta = terms(a.content)
        val tb = terms(b.content)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val shared = ta.intersect(tb).size.toDouble()
        return shared / (ta.size + tb.size - shared)
    }

    /** Pairs worth merging, closest first, at most [limit]. Deterministic for a given input. */
    fun mergeCandidates(
        facts: List<Fact>,
        threshold: Double = 0.8,
        limit: Int = 20,
    ): List<Pair<Fact, Fact>> =
        facts.flatMapIndexed { i, a ->
            facts.drop(i + 1).mapNotNull { b ->
                val s = similarity(a, b)
                if (s >= threshold) Triple(a, b, s) else null
            }
        }
            .sortedWith(compareByDescending<Triple<Fact, Fact, Double>> { it.third }.thenBy { it.first.id })
            .take(limit)
            .map { it.first to it.second }

    /**
     * The facts this request actually needs, best first, capped at [budget]. A request that matches
     * nothing returns nothing: an unrelated fact in the prompt is a cost with no benefit.
     */
    fun route(
        request: String,
        facts: List<Fact>,
        suspendedIds: Set<String> = emptySet(),
        budget: Int = 6,
    ): List<Fact> {
        if (budget <= 0) return emptyList()
        val want = terms(request)
        if (want.isEmpty()) return emptyList()
        return visible(facts, suspendedIds)
            .map { it to want.intersect(terms(it.content)).size }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Fact, Int>> { it.second }.thenBy { it.first.id })
            .take(budget)
            .map { it.first }
    }

    /**
     * What a forget actually did. Never claims more than the two counts it was given, and says so
     * plainly when something survived.
     */
    fun forgetReceipt(matched: Int, remaining: Int): String = when {
        matched <= 0 -> "Nothing matched, so nothing was deleted."
        remaining > 0 ->
            "Deleted " + (matched - remaining) + " of " + matched + "; " + remaining +
                " still remain, so the forget is NOT complete."
        else -> "Deleted " + matched + " and verified " + remaining + " remain."
    }
}
