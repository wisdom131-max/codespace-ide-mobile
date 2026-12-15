package com.codespace.ide.agent

/**
 * 2026-12-15 (owner): "For the Deterministic re-polling I want different types so the copilot gets
 * to choose from whichever is best and then have the ability to extend the poll duration but capped
 * at a specific time 16min for all."
 *
 * Before this, a poll was one look: the tool returned the state as it was at that instant and the
 * turn went back to the provider with the whole prompt, so a five minute build cost a prompt every
 * second. The tool now waits for the state to CHANGE, which means one provider round instead of
 * hundreds, and the copilot picks how long to wait.
 *
 * The types are a ladder, not a preference: a quick check is right for a command that finishes in
 * seconds, and waiting the whole window is right for a build. Whatever the copilot asks for is
 * clamped to what is left of the turn's budget, so the cap cannot be exceeded by asking politely.
 */
internal object PollStrategy {

    /** The whole allowance for one turn, across every poll, whichever types are used. */
    const val TOTAL_CAP_MS = 16L * 60L * 1000L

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

        /** Wait as long as the turn's budget allows. */
        UNTIL_DONE(TOTAL_CAP_MS),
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
     * How long this call may wait: what it asked for, clamped to the turn's remaining budget.
     * Never negative, so a spent budget cannot turn into an accidental infinite wait.
     */
    fun allowedMs(kind: Kind, remainingMs: Long): Long {
        if (kind == Kind.NONE) return 0L
        if (remainingMs <= 0L) return 0L
        return kind.requestedMs.coerceAtMost(remainingMs)
    }

    /** Said alongside a poll that used its whole wait without seeing a change. */
    fun exhaustedNote(waitedMs: Long, remainingMs: Long): String =
        "Waited " + (waitedMs / 1000) + "s with no change; the command is still running and was " +
            "NOT stopped. " + (remainingMs / 1000) + "s of this turn's " + (TOTAL_CAP_MS / 60000) +
            " minute poll budget remains."
}

/**
 * The turn's poll allowance, in one place, so every strategy draws from the same 16 minutes and
 * none of them can reset it by asking again. Reset per turn by ChatSession.
 */
internal object PollWindow {

    private val lock = Any()
    private var spent = 0L

    fun beginTurn() = synchronized(lock) { spent = 0L }

    fun remainingMs(): Long = synchronized(lock) {
        (PollStrategy.TOTAL_CAP_MS - spent).coerceAtLeast(0L)
    }

    fun spentMs(): Long = synchronized(lock) { spent }

    fun charge(ms: Long) = synchronized(lock) {
        if (ms > 0L) spent = (spent + ms).coerceAtMost(PollStrategy.TOTAL_CAP_MS)
    }
}
