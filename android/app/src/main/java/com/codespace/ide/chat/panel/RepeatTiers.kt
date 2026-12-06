package com.codespace.ide.chat.panel

/**
 * 2026-12-06 - how many times the same call may be asked for in one turn.
 *
 * Source: Hermes and OpenClaw both tier this rather than blocking on the first repeat, because a
 * model legitimately re-reads a file it just changed. VN Code had only the positional ledger: a
 * duplicate was answered from the earlier result and the model was told so, but a model that kept
 * asking got no escalating signal and nothing ever stopped it.
 *
 * Three tiers, and the numbers are the owner's plan defaults (note at 3, block at 5):
 *   1-2  normal. Re-reading after an edit is not a loop.
 *   3-4  allowed, with a note naming the count so the model can change approach.
 *   5+   refused. The result says what to do instead; the turn is not ended, because the model may
 *        still answer with what it has.
 */
internal object RepeatTiers {

    internal const val NOTE_AT = 3
    internal const val BLOCK_AT = 5

    internal enum class Tier { NORMAL, NOTE, BLOCK }

    internal fun tier(count: Int): Tier = when {
        count >= BLOCK_AT -> Tier.BLOCK
        count >= NOTE_AT -> Tier.NOTE
        else -> Tier.NORMAL
    }

    /** The note for a repeat that is still allowed, or empty when the tier is NORMAL. */
    internal fun note(count: Int, label: String): String =
        if (tier(count) == Tier.NOTE) {
            "This is attempt " + count + " at " + label + " in this turn. If it has not given you " +
                "what you need, change approach rather than asking for it again."
        } else {
            ""
        }

    /** The refusal handed back instead of running the call a fifth time. */
    internal fun refusal(count: Int, label: String): String =
        "Refused: " + label + " has already been asked for " + count + " times in this turn and " +
            "the answer has not changed. Nothing was run. Use the results you already have, try a " +
            "different approach, or tell the user what is blocking you."
}
