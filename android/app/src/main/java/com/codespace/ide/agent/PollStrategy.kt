package com.codespace.ide.agent

/**
 * How long a poll may wait, and what it says when the wait runs out.
 *
 * 2027-01-02 (owner: "make everything work", and his standing "no artificial limits"). This used to
 * carry a 16 minute pool shared by every poll in a turn ([TOTAL_CAP_MS] and PollWindow). Codex has
 * no turn-wide pool at all: its ceiling is PER CALL, write_stdin's yield_time_ms, documented in
 * shell_spec.rs:129-133 as "empty polls wait 5000-300000 ms by default". Ours now matches that, so a
 * long build costs one call with a long wait instead of many short looks, and nothing is carried
 * over between calls to run out later.
 */
internal object PollStrategy {

    /** Codex's own per-call ceiling for an empty poll: 300000 ms. */
    const val MAX_CALL_MS = 300_000L

    /** Granularity of the wait: a second is fine enough and cheap enough. */
    const val TICK_MS = 1_000L

    enum class Kind(val requestedMs: Long) {
        /** One look, exactly as before. The default when the copilot names nothing. */
        NONE(0L),

        /** A command expected to finish almost at once. */
        QUICK(10_000L),

        /** A test run or a small build. */
        SHORT(60_000L),

        /** A full build or a long test suite. */
        LONG(4L * 60L * 1000L),

        /** Wait as long as one call is allowed to. */
        UNTIL_DONE(MAX_CALL_MS),
    }

    /** What the copilot wrote, or [Kind.NONE] for anything unrecognised. */
    fun parse(raw: String?): Kind = when (raw?.trim()?.lowercase()) {
        "quick" -> Kind.QUICK
        "short" -> Kind.SHORT
        "long" -> Kind.LONG
        "until_done", "until-done", "done" -> Kind.UNTIL_DONE
        else -> Kind.NONE
    }

    /**
     * How long this call may wait: what it asked for, capped at the per-call ceiling. Never
     * negative, so nothing can turn into an accidental infinite wait.
     */
    fun allowedMs(kind: Kind): Long =
        if (kind == Kind.NONE) 0L else kind.requestedMs.coerceIn(0L, MAX_CALL_MS)

    /** Said alongside a poll that used its whole wait without seeing a change. */
    fun exhaustedNote(waitedMs: Long): String =
        "Waited " + (waitedMs / 1000) + "s with no change; the command is still running and was " +
            "NOT stopped. Call again with a longer wait if you need to keep waiting."
}
