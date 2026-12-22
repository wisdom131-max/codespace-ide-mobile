package com.codespace.ide.chat.panel

/**
 * The per-call repeat tiers: one IDENTICAL call, asked again and again in one turn.
 *
 * The key is the tool name plus its exact arguments, so ordinary work is never touched: reading
 * twenty different files is twenty different calls, and a model that changes its approach is never
 * counted here at all.
 *
 * 2026-12-22 (owner, "make the fixes match mostly codex"): the NAME tier added on 21 December is
 * gone. It refused a tool after eight calls of the same name regardless of arguments, which also
 * refused reading eight files or polling a build, and at eleven it closed the turn. Codex ships no
 * repeat guard at all and relies on the model plus the plan board; this file keeps only the
 * identical-call guard, which Codex cannot trip because it never repeats one call verbatim.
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

    /** The refusal for an identical call that is already answered: it says nothing was run. */
    internal fun refusal(count: Int, label: String): String =
        "Refused: " + label + " has already been asked for " + count + " times in this turn and " +
            "the answer has not changed. Nothing was run. Use the results you already have, try a " +
            "different approach, or tell the user what is blocking you."
}
