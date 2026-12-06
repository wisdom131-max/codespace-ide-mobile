package com.codespace.ide.agent.facts

/**
 * 2026-12-06 - what to do when the same fact arrives under a second name.
 *
 * Source: mem0 consolidates on write (extract, compare, then add or update) so repeated saves do not
 * accumulate. VN Code already corrected by KEY: `AgentMemory.saveIn` updates an entry whose key
 * matches. What it could not see was the same fact saved under a different key, which appended a
 * second copy and left retrieval ranking two identical memories.
 *
 * This decides, without touching disk, between three outcomes:
 *   CREATE  nothing matches, so this is new;
 *   UPDATE  the same value already exists (under this key or another), so the existing entry is the
 *           record and the save becomes a correction of it;
 *   NOOP    the same key already holds the same value, so the save would change nothing.
 *
 * Comparison ignores case, surrounding space and internal whitespace runs, because those differences
 * are typing, not meaning. It deliberately does NOT do fuzzy or semantic matching: two memories that
 * merely look similar are different facts, and merging them would destroy one.
 */
internal object MemoryConsolidation {

    internal enum class Decision { CREATE, UPDATE, NOOP }

    internal data class Outcome(
        val decision: Decision,
        /** The existing entry this save resolves to, or null for CREATE. */
        val existingId: String? = null,
        val existingKey: String? = null,
        /** True when the match came from a different key, which is worth telling the writer. */
        val underOtherKey: Boolean = false,
    )

    /** Collapse typing differences without changing words. */
    internal fun normalise(value: String): String =
        value.trim().lowercase().replace(Regex("\\s+"), " ")

    /**
     * Decide what this save means.
     *
     * @param existing every entry in the same scope, as (id, key, value). The caller scopes them;
     *   a fact in another project is not a match.
     */
    internal fun decide(
        existing: List<Triple<String, String, String>>,
        key: String,
        value: String,
    ): Outcome {
        val wantedKey = key.trim()
        val wanted = normalise(value)
        val sameKey = existing.firstOrNull { it.second.trim().equals(wantedKey, ignoreCase = true) }
        if (sameKey != null) {
            return if (normalise(sameKey.third) == wanted) {
                Outcome(Decision.NOOP, sameKey.first, sameKey.second)
            } else {
                Outcome(Decision.UPDATE, sameKey.first, sameKey.second)
            }
        }
        val sameValue = existing.firstOrNull { normalise(it.third) == wanted }
        if (sameValue != null) {
            return Outcome(Decision.UPDATE, sameValue.first, sameValue.second, underOtherKey = true)
        }
        return Outcome(Decision.CREATE)
    }
}
