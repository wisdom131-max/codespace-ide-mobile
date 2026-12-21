package com.codespace.ide.agent

/**
 * F2 (2026-12-19). Owner: "while I told him to install React MCP, he said it was done and the
 * process was still running, so he needed to close the process. Instead of closing the right
 * process ... he tried killing the terminal's process".
 *
 * The result of a failed command said WHAT failed (an exit code and a wall of output) and never said
 * what KIND of failure it was. A model reading "Exit code 1" with no class has nothing to plan with,
 * so it does the two things that waste a turn: it repeats the same command, or it changes something
 * unrelated. VS Code's own agent prompt tells the model to read the error and pick the next route;
 * the difference here is that the app names the class in the result, so the model does not have to
 * infer it from the text.
 *
 * Pure and Android-free: the wording is pinned by tests.
 */
internal object FailureTriage {

    /** What kind of failure this is, in the terms a next step can act on. */
    internal enum class Kind { MISSING_TOOL, VERSION, PERMISSION, NETWORK, DISK, PORT, DEPENDENCY, AUTH, KILLED, NOT_FOUND, UNKNOWN }

    internal data class Verdict(val kind: Kind, val label: String, val next: String)

    /**
     * The class of a failure, from the output and the exit code.
     *
     * Order is deliberate: "command not found" also contains "not found", and a missing tool is the
     * case that must win, because it has a different next step from a missing file.
     */
    fun classify(output: String, exitCode: Int): Verdict {
        val t = output.lowercase()
        fun has(vararg needles: String) = needles.any { t.contains(it) }
        // G26: a signal death is named by the CODE alone when nothing in the output says so.
        // Codex turns one into SandboxErr::Signal(n) for exactly this reason: 137 is not a failure
        // the program chose, so the next step is not "run it again".
        val killed = com.codespace.ide.terminal.CommandOutcome.meaning(exitCode)
            ?.takeIf { com.codespace.ide.terminal.CommandOutcome.wasKilled(exitCode) }
        if (killed != null) {
            return Verdict(Kind.KILLED, "the process was killed ($killed)",
                "Do not restart it the same way. If it was out of memory, reduce what it holds at " +
                    "once (fewer files, a smaller batch); if the app stopped it, the work needs to be " +
                    "smaller or quieter so it finishes before the stop.")
        }
        return when {
            has("command not found", "not recognized as an internal or external", ": not found", "executable file not found") ->
                Verdict(Kind.MISSING_TOOL, "the tool is not installed",
                    "Find out what exists before installing anything (`command -v <name>`, `node -v`, `npm -v`), " +
                        "then install the tool or use the one that is already there.")

            has("ebadengine", "unsupported engine", "requires node", "engine \"node\"", "requires python", "requires go >=") ->
                Verdict(Kind.VERSION, "the installed version is too old for this package",
                    "Read the version the package asks for, compare it with what is installed, and either " +
                        "install that version or pick a release that supports the installed one. Installing again " +
                        "without changing the version cannot work.")

            has("eacces", "permission denied", "operation not permitted", "read-only file system") ->
                Verdict(Kind.PERMISSION, "a permission was refused",
                    "Find out WHICH path or file was refused (it is in the output above) and whether it is " +
                        "outside the folder you are allowed to write. Do not run the same command with more force.")

            has("enotfound", "econnrefused", "etimedout", "eai_again", "getaddrinfo", "network is unreachable",
                "temporary failure in name resolution", "socket hang up", "could not resolve host") ->
                Verdict(Kind.NETWORK, "the network could not reach the host",
                    "Check that the host is reachable before retrying (`ping -c1 <host>` or a plain fetch). " +
                        "If it is a registry, the same command will work once the network is back; do not " +
                        "rewrite the command for a network failure.")

            has("enospc", "no space left on device") ->
                Verdict(Kind.DISK, "the disk is full",
                    "Free space first (the output above names the device). Retrying now cannot succeed.")

            has("eaddrinuse", "address already in use") ->
                Verdict(Kind.PORT, "the port is already taken",
                    "Something is already listening on that port. Find it and stop THAT process, or use a " +
                        "different port. Do not kill a terminal or the app.")

            has("eresolve", "peer dep", "unmet peer", "conflicting peer") ->
                Verdict(Kind.DEPENDENCY, "the dependency tree conflicts",
                    "Resolve the conflict it names (usually one package version), or install with the " +
                        "flag the package manager suggests. Repeating the install unchanged will fail the same way.")

            has("401", "403", "unauthorized", "forbidden", "authentication failed", "bad credentials", "invalid token") ->
                Verdict(Kind.AUTH, "a credential was refused",
                    "The request needs a valid credential. Ask the owner for it, or use the account that has " +
                        "access. Do not loop on the same call.")

            has("killed", "signal 9", "sigkill", "out of memory", "oom") ->
                Verdict(Kind.KILLED, "the process was killed, usually for memory",
                    "Do not restart it the same way. Reduce what it holds at once (fewer files, a smaller " +
                        "install, a longer-running step split in two) and say so in one line.")

            has("enoent", "no such file or directory", "404 not found", "does not exist") ->
                Verdict(Kind.NOT_FOUND, "a file or path it needed is not there",
                    "Check the path exists before using it (`ls`), and check which folder the command ran in: " +
                        "the result says where it ran.")

            else -> Verdict(Kind.UNKNOWN, "the command failed",
                "Read the output above for the actual reason before changing anything, and do not repeat the " +
                    "same command unchanged.")
        }
    }

    /**
     * The block to append to a finished command's result, or null when there is nothing to say (the
     * command succeeded, or the result does not carry an exit code).
     */
    fun explain(renderedResult: String?): String? {
        if (renderedResult.isNullOrBlank()) return null
        val code = exitCodeOf(renderedResult) ?: return null
        if (code == 0) return null
        val v = classify(renderedResult, code)
        val sb = StringBuilder()
        sb.append("Failure class: ").append(v.label).append(" (exit code ").append(code).append(").\n")
        sb.append("Next: ").append(v.next).append('\n')
        sb.append("Do not repeat this command unchanged.")
        return sb.toString()
    }

    /** The exit code a rendered result states, or null when it states none. */
    fun exitCodeOf(renderedResult: String): Int? {
        for (line in renderedResult.lineSequence()) {
            val s = line.trim()
            if (!s.startsWith("Exit code", ignoreCase = true)) continue
            // G26: the line may now carry a gloss after the number, e.g.
            // "Exit code 137 (killed by signal 9, SIGKILL)", so read the first integer after
            // the label instead of assuming the number is the last word.
            val n = Regex("""Exit code\s+(-?\d+)""", RegexOption.IGNORE_CASE)
                .find(s)?.groupValues?.get(1)?.toIntOrNull()
            if (n != null) return n
        }
        return null
    }
}
