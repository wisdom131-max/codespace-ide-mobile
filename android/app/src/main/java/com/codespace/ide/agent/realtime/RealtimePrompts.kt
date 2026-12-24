package com.codespace.ide.agent.realtime

import android.content.Context

/**
 * 2026-12-24 (owner: "Implement all", board row "realtime prompt consumer").
 *
 * Codex ships three realtime prompt files and uses all three: `realtime_start.md` when a voice
 * session opens, `realtime_backend.md` on every utterance routed from the realtime layer, and
 * `realtime_end.md` when the session closes. The app had all three files on disk with no consumer
 * at all, which is the worst of both worlds: bytes shipped, behaviour unchanged.
 *
 * The state that matters is not a sentence in a prompt but WHETHER A VOICE SESSION IS OPEN. It is
 * published here by the voice loop as it changes state, and the instruction builder reads it, so a
 * typed message is byte-identical to before and a spoken one carries the realtime rules.
 */
object RealtimePrompts {

    /**
     * True while the voice loop is LISTENING, THINKING or SPEAKING. Set from the loop's own state,
     * never from a guess about who is talking.
     */
    @Volatile
    var active: Boolean = false
        private set

    /** How many utterances this session has routed. 0 means the opening rules have not gone yet. */
    @Volatile
    var routedUtterances: Int = 0
        private set

    /**
     * The session ended while the copilot still had work in flight, so Codex's closing rules still
     * owe one turn. Kept as state rather than dropped: a session that ends mid-task is exactly when
     * the closing rules ("say what is still running") matter.
     */
    @Volatile
    var closingOwed: Boolean = false
        private set

    fun setActive(value: Boolean) {
        if (value == active) return
        active = value
        if (!value) {
            closingOwed = routedUtterances > 0
            routedUtterances = 0
        }
    }

    /** A spoken utterance is about to be sent: the opening rules go once, the backend rules always. */
    fun noteUtterance() {
        routedUtterances += 1
    }

    /**
     * The block appended to a turn's instruction while a voice session is open, or "" when none is.
     * The opening rules are included only on the first routed utterance, exactly as Codex sends
     * `realtime_start` once per session rather than on every turn.
     */
    fun block(context: Context?): String {
        val ctx = context ?: return ""
        if (!active) {
            // One closing turn, then nothing. Consumed here because this is the only place an
            // instruction is built, so the rules cannot be lost and cannot be repeated.
            if (!closingOwed) return ""
            closingOwed = false
            return endBlock(ctx)
        }
        val start = if (routedUtterances <= 1) com.codespace.ide.agent.CodexPrompts.realtimeStart(ctx) else ""
        val backend = com.codespace.ide.agent.CodexPrompts.realtimeBackend(ctx)
        return compose(start, backend)
    }

    /** The closing rules, for the turn that ends the session. Empty when no session was open. */
    fun endBlock(context: Context?): String {
        val ctx = context ?: return ""
        val end = com.codespace.ide.agent.CodexPrompts.realtimeEnd(ctx)
        return if (end.isBlank()) "" else wrap("realtime_end", end)
    }

    /** The pure half: no files, no context, so the shape is testable. */
    fun compose(start: String, backend: String): String {
        val parts = listOf(start, backend).filter { it.isNotBlank() }
        if (parts.isEmpty()) return ""
        return wrap("realtime", parts.joinToString("\n"))
    }

    private fun wrap(source: String, body: String): String = buildString {
        append("\n<codex_internal_context source=\"").append(source).append("\">\n")
        append(body.trim())
        append("\n</codex_internal_context>\n")
    }
}
