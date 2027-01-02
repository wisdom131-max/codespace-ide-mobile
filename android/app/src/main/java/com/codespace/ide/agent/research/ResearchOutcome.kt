package com.codespace.ide.agent.research

/**
 * 2027-01-01 (owner: "I think the problem may be more than we think not a prompt issue maybe a
 * mechanism so just check and compare with codex").
 *
 * WHY THIS EXISTS. The research brief used to END with an instruction: "Evidence above is partial:
 * state what is missing instead of presenting a confident answer, and do not describe the research as
 * complete" (ResearchSynthesis.kt). That sentence exists NOWHERE in Codex; it was invented here, and it
 * told the model to stop. The model obeyed, which is why a search that could have continued was
 * delivered as a partial answer.
 *
 * A sentence cannot carry this, because the loop has to act on it. So the fact that a research round
 * ended with work left moves OUT of the prose and into state: the tool records it here, and the turn's
 * gate reads it and continues with the searches the planner already worked out. Prose is never parsed
 * for it, and the model is never asked to obey a rule about stopping.
 *
 * One slot, not one per conversation: only one turn runs at a time, and a value is CONSUMED when the
 * gate reads it, so it can never leak into a later turn.
 */
internal object ResearchOutcome {

    data class Pending(
        /** The searches the planner already decided were worth running. Never empty. */
        val followUps: List<String>,
        /** What the evidence still cannot support, for the nudge to name. */
        val missing: List<String>,
        /** 2027-01-02: which conversation left this work. A different one must not inherit it. */
        val conversationId: String = "",
        val atMs: Long = System.currentTimeMillis(),
    )

    @Volatile
    private var pending: Pending? = null

    /** Called by the research tool when its round ended with evidence still missing. */
    fun record(followUps: List<String>, missing: List<String>, conversationId: String = "") {
        pending = if (followUps.isEmpty()) null else Pending(followUps, missing, conversationId)
    }

    /** Read once, by the turn's gate. Consuming it is what keeps it from leaking forward. */
    fun take(conversationId: String = ""): Pending? {
        val p = pending ?: return null
        // Another conversation's round is not this turn's work: leave it where it is.
        if (p.conversationId.isNotEmpty() && conversationId.isNotEmpty() &&
            p.conversationId != conversationId
        ) return null
        pending = null
        return p
    }

    /** Dropped when a turn starts, so a stale round can never drive a new ask. */
    fun clear() {
        pending = null
    }
}
