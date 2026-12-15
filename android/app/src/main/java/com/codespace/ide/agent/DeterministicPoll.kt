package com.codespace.ide.agent

/**
 * 2026-12-15 (owner): deterministic re-polling. The app waits for the state to change instead of
 * asking the provider to look again, so waiting costs no tokens at all.
 *
 * The tool itself does the waiting because tools run synchronously and the chat loop is not a
 * suspend function; blocking inside the tool is the tool's own job, not the UI's. A read that
 * returns the same text is treated as "no change", which is the one signal available from a
 * rendered status without reaching into job internals.
 */
internal object DeterministicPoll {

    /**
     * Read the status, then keep reading while it is unchanged, until the allowed wait is spent.
     *
     * [read] is the real tool body, called repeatedly and cheaply: it only formats a status.
     * [sleepMs] is injectable so the ladder can be tested without real waiting.
     */
    fun run(
        rawKind: String?,
        read: () -> String,
        sleepMs: (Long) -> Unit = { ms -> Thread.sleep(ms) },
        now: () -> Long = { System.currentTimeMillis() },
    ): String {
        val kind = PollStrategy.parse(rawKind)
        val first = read()
        if (kind == PollStrategy.Kind.NONE) return first
        val allowed = PollStrategy.allowedMs(kind, PollWindow.remainingMs())
        if (allowed <= 0L) {
            return first + "\n\n" + PollStrategy.exhaustedNote(0L, 0L)
        }
        val started = now()
        var current = first
        while (now() - started < allowed) {
            sleepMs(PollStrategy.TICK_MS)
            current = read()
            if (current != first) {
                val waited = now() - started
                PollWindow.charge(waited)
                return current + "\n\nThe state changed after " + (waited / 1000) + "s of waiting."
            }
        }
        val waited = now() - started
        PollWindow.charge(waited)
        return current + "\n\n" + PollStrategy.exhaustedNote(waited, PollWindow.remainingMs())
    }
}
