package com.codespace.ide.agent.runtime

/**
 * PROJECT THREE RUNTIME (2026-11-16): one answer to "did that call fail?".
 *
 * The tool layer reports failures as text, not as exceptions, because a tool that returns a sentence
 * is easier for the model to read than a stack trace. That means every caller that wants to know
 * whether it should recover, retry or record a failure has to interpret the same conventions. Doing
 * that in four places is how the recovery path and the reflection path start disagreeing about
 * whether the same output was a success.
 *
 * The conventions this recognises are the ones the tool layer already writes:
 *
 *  - `Error executing <tool>:` from the dispatch catch
 *  - `Refused:` for a deliberate refusal (it did not run, which is a failure for the caller)
 *  - a bare `Unknown ...` / `Refused ...` opener used by a few older tools
 *
 * It is deliberately conservative: text that merely mentions an error inside a successful result
 * ("0 errors", "fixed the error in line 4") is NOT a failure, because treating it as one is how a
 * working call gets retried and a write happens twice.
 */
internal object ToolFailureProbe {

    private val hardPrefixes = listOf(
        "error executing ",
        "error running ",
        "refused:",
        "refused ",
        "unknown tool",
        "tool not found",
        "nothing to write:",
    )

    /**
     * G30 (2026-12-21). Owner: "run a simulation ... and monitor everything that happens from start
     * till end and give me the report."
     *
     * The simulation found this: `Exit code 137 (killed by signal 9, SIGKILL)` came back as NOT a
     * failure. The probe only ever read the tool layer's SENTENCE conventions and never the exit
     * code, so a killed build and a finished one were indistinguishable to every caller - which is
     * precisely the "he said it was done and the process was still running" complaint this file was
     * written for. A timeout was invisible for the same reason.
     *
     * The forms below are the ones THIS APP writes, never a guess at prose: our renderer's own
     * "Exit code N" line, the visible terminal's "terminal <id>: exit N" suffix, and the timeout
     * head. A result that merely mentions an exit code inside text ("expected exit code 1") is left
     * alone, because treating that as a failure is how a working call gets retried.
     */
    fun looksFailed(output: String): Boolean {
        val text = output.trimStart()
        if (text.isEmpty()) return true
        val lower = text.lowercase()
        if (hardPrefixes.any { lower.startsWith(it) }) return true
        // A result that STATES a non-zero exit code is a failure, whatever else it says.
        exitCodeIn(text)?.let { code -> if (code != 0) return true }
        // A command that was stopped was not a success, and neither was one that never launched.
        if (lower.lineSequence().any {
                val t = it.trimStart()
                t.startsWith("timed out after ") || t.startsWith("stopped after it did not finish")
            }
        ) return true
        // A refusal on its own line, mid-result, still means the call did not do its work.
        return lower.lineSequence().any { line ->
            val t = line.trimStart()
            t.startsWith("refused:") || t.startsWith("error executing ") || t.startsWith("error running ")
        }
    }

    /**
     * The exit code a result states in one of this app's own forms, or null.
     *
     * Two forms only: a line that starts with "Exit code", and the visible terminal's
     * "terminal <id>: exit <n>" suffix. Both are written by our own renderer, so neither can be
     * confused with a program that printed the words "exit code" inside its output.
     */
    private fun exitCodeIn(text: String): Int? {
        com.codespace.ide.agent.FailureTriage.exitCodeOf(text)?.let { return it }
        return Regex("""terminal\s+\S+:\s*exit\s+(\d+)""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.toIntOrNull()
    }
}
