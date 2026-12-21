package com.codespace.ide.terminal

/**
 * B2/B3 (2026-12-19, owner: "several times the terminal says the work is done, but since it can't
 * get it, it just says the work is not done and the process is still running").
 *
 * ONE rendering of a finished command, so the legacy String callers and the agent's background runs
 * cannot disagree about what happened.
 *
 * Two defects are fixed here, both about throwing information away:
 *  - a timeout used to render as "Timed out after 60s" and nothing else, even though the command had
 *    already printed the reason it was stuck. The output it produced is now part of the answer.
 *  - a run that was stopped on purpose is not a timeout, and says so.
 *
 * Kept free of Android types so the wording is pinned by tests.
 */
object CommandReport {

    /**
     * G28: Codex's own line, "Wall time: 12.4 seconds", and nothing at all when the caller did not
     * measure the run - a made-up zero would read as "it was instant", which is a lie about a
     * command that took a minute.
     */
    private fun wall(r: ProotResult): String =
        if (r.durationMs > 0L) "Wall time: " + CommandOutcome.wallTime(r.durationMs) else ""

    fun render(command: String, r: ProotResult, timeoutSeconds: Long): String = when {
        r.launchError != null -> "Error running command in Ubuntu rootfs: " + r.launchError
        r.timedOut -> {
            val head = if (timeoutSeconds <= 0L) {
                "Stopped after it did not finish"
            } else {
                "Timed out after " + timeoutSeconds + "s running: " + command
            }
            val out = r.stdout.trim()
            val timed = wall(r)
            val head2 = if (timed.isEmpty()) head else head + "\n" + timed
            if (out.isBlank()) head2 else head2 + "\nOutput so far:\n" + out
        }
        r.exitCode == 0 -> r.stdout.trim().ifBlank { "(command completed, no output)" }
        // G26: the number, then what it means. "Exit code 137" alone reads like a program that
        // chose to exit 137, so the model retries the command that was actually killed.
        else -> {
            val w = wall(r)
            val line = CommandOutcome.exitLine(r.exitCode!!)
            if (w.isEmpty()) line + "\n" + r.stdout.trim() else line + "\n" + w + "\n" + r.stdout.trim()
        }
    }
}
