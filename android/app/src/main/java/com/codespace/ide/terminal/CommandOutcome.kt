package com.codespace.ide.terminal

/**
 * G26 (2026-12-21). Owner: "check the delegate part again on codex side on how it tells their agent
 * of failed terminal commands like exit code 9 and others and compare it with mine".
 *
 * Verified in Codex's source (codex-rs/core/src/exec.rs): it hardcodes `SIGKILL_CODE = 9`,
 * `TIMEOUT_CODE = 64`, `EXIT_CODE_SIGNAL_BASE = 128` ("conventional shell: 128 + signal") and
 * `EXEC_TIMEOUT_EXIT_CODE = 124`. A process that dies from a signal is not reported as a plain code:
 * `exit_status.signal()` turns it into `SandboxErr::Signal(n)`, whose Display is "command was killed
 * by a signal" (protocol/src/error.rs). A timeout kills the process group and synthesises
 * `128 + 64 = 192` with `timed_out = true`, reported as `SandboxErr::Timeout { output }`, and the
 * recorded code becomes 124. The model-facing block is `Exit code: N`, `Wall time: X.X seconds`,
 * `Total output lines: N` (only when truncated), then `Output:` (core/src/tools/mod.rs).
 *
 * Our results said the number and never what it MEANT: "Exit code 137" is what a shell prints, but a
 * model reading it cannot tell a killed process from a program that chose to exit 137, so it retries
 * the same command. This names the signal, using Codex's own 128+n convention, and keeps the number
 * first so every existing parser still reads the code.
 *
 * Pure and Android-free: the wording is pinned by tests.
 */
internal object CommandOutcome {

    /** Conventional shell base for a signal death, matching Codex's EXIT_CODE_SIGNAL_BASE. */
    const val SIGNAL_BASE = 128

    /** What the shell reports when `timeout(1)` stops a command, matching Codex's EXEC_TIMEOUT_EXIT_CODE. */
    const val TIMEOUT_EXIT_CODE = 124

    /** Names for the signals a build actually dies from, numbered as on Linux. */
    private val SIGNALS = mapOf(
        1 to "SIGHUP", 2 to "SIGINT", 3 to "SIGQUIT", 4 to "SIGILL", 6 to "SIGABRT",
        7 to "SIGBUS", 8 to "SIGFPE", 9 to "SIGKILL", 11 to "SIGSEGV", 13 to "SIGPIPE",
        14 to "SIGALRM", 15 to "SIGTERM", 24 to "SIGXCPU", 25 to "SIGXFSZ",
    )

    /** The name of a signal number, or null when it is not one this app names. */
    fun signalName(signal: Int): String? = SIGNALS[signal]

    /**
     * What an exit code means, in words, or null when it means nothing special.
     *
     * A plain non-zero code stays null: "exit code 1" needs no gloss, and inventing one would put
     * words in the program's mouth. Only the codes with a fixed, conventional meaning are named.
     */
    fun meaning(exitCode: Int): String? = when {
        exitCode == TIMEOUT_EXIT_CODE -> "timed out"
        exitCode == 126 -> "not executable"
        exitCode == 127 -> "command not found"
        exitCode > SIGNAL_BASE -> {
            val signal = exitCode - SIGNAL_BASE
            val name = signalName(signal)
            if (name == null) "killed by signal $signal" else "killed by signal $signal, $name"
        }
        else -> null
    }

    /**
     * The exit-code line for a result, with the meaning beside the number.
     *
     * `Exit code 137 (killed by signal 9, SIGKILL)`. The number comes first and alone, so
     * `FailureTriage.exitCodeOf` and any other reader still parses it.
     */
    fun exitLine(exitCode: Int): String {
        val m = meaning(exitCode)
        return if (m == null) "Exit code $exitCode" else "Exit code $exitCode ($m)"
    }

    /** The short form used in a suffix or a delegated failure reason: "exit 137 (SIGKILL)". */
    fun short(exitCode: Int): String {
        val m = meaning(exitCode)
        return if (m == null) "exit $exitCode" else "exit $exitCode ($m)"
    }

    /**
     * Whether an exit code says the process was killed rather than choosing to exit.
     *
     * 137 (128+9) is the one a build hits: the kernel's out-of-memory killer, or our own timeout
     * kill. It is the code the owner asked about by name.
     */
    fun wasKilled(exitCode: Int): Boolean = exitCode > SIGNAL_BASE

    /** Wall time in Codex's shape, rounded to one decimal, e.g. "12.4 seconds". */
    fun wallTime(durationMs: Long): String {
        val seconds = (durationMs / 100.0).let { Math.round(it).toDouble() / 10.0 }
        return "$seconds seconds"
    }
}
