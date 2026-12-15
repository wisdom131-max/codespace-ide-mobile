package com.codespace.ide.agent

import org.json.JSONObject

/**
 * 2026-12-15 (owner): memctrl's first axis, which VN Code had no answer for at all.
 *
 * memctrl (ethz-spylab/memctrl) tests whether a memory system obeys a user who asks it NOT to
 * store something. VN Code had no consent path: the only way to end up with no fact was to fail
 * to write one. A refusal is now explicit, and it returns a receipt that says nothing was stored,
 * because a silent no-op is indistinguishable from a save the model imagined.
 */
internal object MemoryConsent {

    /** Retention values that mean "do not keep this". Anything else is a normal save. */
    private val REFUSALS = setOf("none", "no", "never", "turn", "session_only_never")

    /**
     * True when the call asks for nothing to be remembered. Read from the tool arguments, so the
     * decision is the caller's, never inferred from the wording of the user's message.
     */
    fun refusal(args: JSONObject): Boolean {
        if (args.optBoolean("do_not_store", false)) return true
        val retention = args.optString("retention").trim().lowercase()
        return retention.isNotEmpty() && retention in REFUSALS
    }

    /** The receipt for a refusal: it must never read like a save. */
    fun receipt(): String =
        "Nothing was stored. You asked me not to keep this, so no fact was written and nothing " +
            "will be recalled later. Do not tell the user it was saved."
}
