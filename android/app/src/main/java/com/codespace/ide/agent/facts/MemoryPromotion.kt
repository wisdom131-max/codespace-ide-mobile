package com.codespace.ide.agent.facts

/**
 * 2026-12-06 - WHO MAY WRITE WITHOUT A HUMAN, decided in one place.
 *
 * The problem this fixes, in the owner's words: memory "has only been able to remember 3 things
 * across sessions". The cause was not recall. `MemoryExtraction.capture` queued every candidate and
 * the Facts screen was the only code that promoted one, so automatic memory was a suggestion box
 * nobody opened and only the explicit `save_memory` calls ever became facts.
 *
 * The rule below is deliberately narrow, because a wrong fact costs prompt space and is wrong. It
 * auto-accepts only what the user stated about THEMSELVES in their own words, and only when the
 * extraction classified it as a preference, a standing rule or a decision. Everything else keeps the
 * human gate it had:
 *
 *  - a statement about the project can go stale and then mislead another repository, so it is
 *    reviewed;
 *  - anything that reads as a question is not a statement, so it is reviewed;
 *  - anything outside the extraction's own bounds is reviewed.
 *
 * Nothing here can raise a fact's confidence: an auto-accepted fact is still INFERRED, and the
 * review screen still says so.
 */
object MemoryPromotion {

    enum class Decision { AUTO_ACCEPT, REVIEW }

    /** Kinds the user stated about themselves, which are safe to keep without a second ask. */
    private val SELF_STATEMENTS = setOf(
        MemoryExtraction.Kind.PREFERENCE,
        MemoryExtraction.Kind.RULE,
        MemoryExtraction.Kind.DECISION,
    )

    /**
     * @param text the candidate as it would be stored.
     * @param rationale the extraction [MemoryExtraction.Kind] name, as the queue records it.
     * @param scope where the fact would land.
     */
    fun decide(text: String, rationale: String, scope: FactScope): Decision {
        val t = text.trim()
        if (t.length < MemoryExtraction.MIN_CHARS) return Decision.REVIEW
        if (t.length > MemoryExtraction.MAX_CHARS) return Decision.REVIEW
        if (t.endsWith("?")) return Decision.REVIEW
        if (scope == FactScope.PROJECT) return Decision.REVIEW
        val kind = MemoryExtraction.Kind.entries.firstOrNull { it.name == rationale }
            ?: return Decision.REVIEW
        return if (kind in SELF_STATEMENTS) Decision.AUTO_ACCEPT else Decision.REVIEW
    }
}
