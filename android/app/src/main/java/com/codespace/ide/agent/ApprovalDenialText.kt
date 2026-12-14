package com.codespace.ide.agent

/**
 * 2026-12-14 (owner): a declined connector call reached the model as "NOT RUN (you declined)".
 * That names no tool, gives no reason and says nothing about retrying, so the copilot's only
 * sensible reading was "the tool failed" and it tried again. This is the sentence it should get:
 * what did not run, that nothing changed, and what to do instead.
 *
 * Kept pure and separate from ChatSession so the wording is asserted without Android.
 */
internal object ApprovalDenialText {

    /** Short note for the owner's transcript. */
    fun forOwner(toolName: String, timedOut: Boolean): String =
        "Skipped " + toolName + " - " + if (timedOut) "no answer in 10 minutes" else "you declined"

    /**
     * What the MODEL is told. Always starts with the machine-readable NOT RUN marker so existing
     * diagnostics keep matching, and then explains itself in words the model can act on.
     */
    fun forModel(toolName: String, timedOut: Boolean): String {
        val why = if (timedOut) "no answer in 10 minutes" else "the owner declined"
        return "NOT RUN (" + why + "). " + toolName + " did not execute and nothing changed. " +
            "This is a consent decision, not a tool fault: do not retry the same call and do not " +
            "switch to another way of doing the same thing. Tell the owner in one line what you " +
            "were about to do and ask how they want to proceed."
    }
}
