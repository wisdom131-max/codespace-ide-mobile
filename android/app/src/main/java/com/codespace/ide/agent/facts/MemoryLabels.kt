package com.codespace.ide.agent.facts

/**
 * 2026-12-15 (owner): Base44's memory lists Fact, Instruction and Decision as separate kinds. VN
 * Code stores one kind and a category, so the label is derived for display and nothing stored is
 * rewritten. Decision is checked first, because "we decided to always use X" is a decision.
 */
object MemoryLabels {

    private val DECISION = listOf(
        "decided", "decision", "approved", "we chose", "i chose", "agreed", "settled on",
        "opted for", "rejected", "went with",
    )

    private val INSTRUCTION = listOf(
        "always ", "never ", "must ", "do not ", "don't ", "use ", "prefer ", "avoid ",
        "require", "keep ", "stop ",
    )

    fun isDecision(text: String): Boolean {
        val t = text.trim().lowercase()
        return t.isNotEmpty() && DECISION.any { t.contains(it) }
    }

    fun isInstruction(text: String): Boolean {
        val t = text.trim().lowercase()
        return t.isNotEmpty() && INSTRUCTION.any { t.startsWith(it) }
    }

    /** The label a memory row shows. Stored kinds win; a plain observation is labelled by shape. */
    fun of(fact: Fact): String = when (fact.kind) {
        FactKind.SUMMARY -> "Summary"
        FactKind.PROMPT -> "Prompt"
        FactKind.MANUAL -> "Manual"
        FactKind.OBSERVATION -> when {
            isDecision(fact.content) -> "Decision"
            isInstruction(fact.content) -> "Instruction"
            else -> "Fact"
        }
    }

    /** Counts per label, so the panel can say what it holds without opening every row. */
    fun counts(facts: List<Fact>): Map<String, Int> =
        facts.groupingBy { of(it) }.eachCount().toSortedMap()
}
