package com.codespace.ide.chat.panel

/**
 * 2027-01-01 (owner: "the stuck still happens", and his own log showed eight one-tool turns).
 *
 * A silent stop is continued by an INTERNAL send: no row is added, no line changes, and nothing on
 * screen moves for up to SILENT_STOP_RUN round trips. A working continuation is therefore
 * indistinguishable from a hang, which is exactly why he pressed Stop.
 *
 * Codex cannot have this problem: its continuation is a NEW TURN through the normal path
 * (ext/goal/src/runtime.rs:443 continue_if_idle starts a fresh turn), so the client always sees
 * turn_started. We keep one turn open, so the reader is told instead, through the same render-time
 * line the research round and the retry counter already use. Nothing is written to the transcript.
 */
internal object SilentContinuation {

    @Volatile
    private var text: String = ""

    /** The continuation being asked for, numbered so a second ask is visibly a second ask. */
    fun began(round: Int, of: Int) {
        text = "The copilot stopped without finishing. Asking it to continue (" +
            round + " of " + of + ")"
    }

    fun ended() {
        text = ""
    }

    fun snapshot(): String = text

    /**
     * Whether a continuation answered with materially the same words as the one before it. A repeat
     * is not progress: asking again buys nothing, so the caller ends the turn instead.
     */
    fun isRepeat(previous: String, next: String): Boolean {
        val a = normalize(previous)
        return a.isNotEmpty() && a == normalize(next)
    }

    private fun normalize(text: String): String = text.trim().replace(Regex("\\s+"), " ")
}
