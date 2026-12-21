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

    /**
     * G36 (2026-12-21). The same tool called over and over with DIFFERENT arguments.
     *
     * The per-call tiers above key on the exact arguments, so they cannot see this: a model that
     * re-asks one tool in a slightly different shape every round never repeats itself exactly. That
     * is precisely how the chat froze on "The todo list is empty" - every attempt was a different
     * string, so nothing escalated, and the turn never ended. The name is the right key for this
     * failure: it is the tool that is not being heard, not the call.
     *
     * Deliberately generous, because re-reading different files with one tool is normal work: the
     * name tier only speaks at [NAME_BLOCK_AT], and only ends the turn at [NAME_GIVE_UP_AT].
     */
    internal const val NAME_BLOCK_AT = 8
    internal const val NAME_GIVE_UP_AT = 11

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

    /** The name tier: BLOCK once one tool has been asked for [NAME_BLOCK_AT] times in a turn. */
    internal fun nameTier(count: Int): Tier = if (count >= NAME_BLOCK_AT) Tier.BLOCK else Tier.NORMAL

    /** The refusal for the name tier: it names the tool and says the arguments are the problem. */
    internal fun nameRefusal(count: Int, name: String): String =
        "Refused: " + name + " has been called " + count + " times in this turn with different " +
            "arguments and none of them was accepted. Stop calling it: say in one line what is " +
            "blocking you, or finish with the results you already have."

    /**
     * The last word, at [NAME_GIVE_UP_AT]: the turn is closed with a reason instead of spinning.
     * A turn that cannot make progress is not a turn that needs more attempts.
     */
    internal fun nameGiveUp(count: Int, name: String): String =
        name + " was called " + count + " times in this turn and none of the calls was accepted, " +
            "so this turn was stopped rather than left running. The last refusal says what the tool " +
            "needed."

    /** The refusal handed back instead of running the call a fifth time. */
    internal fun refusal(count: Int, label: String): String =
        "Refused: " + label + " has already been asked for " + count + " times in this turn and " +
            "the answer has not changed. Nothing was run. Use the results you already have, try a " +
            "different approach, or tell the user what is blocking you."
}
