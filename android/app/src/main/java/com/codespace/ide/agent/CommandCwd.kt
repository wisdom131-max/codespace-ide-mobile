package com.codespace.ide.agent

/**
 * Which directory a command actually runs in, decided before anything executes.
 *
 * THE DEFECT THIS EXISTS FOR (owner report 2026-12-18, the "bridge" folder): commands run inside the
 * proot guest, but the chat panel advertises HOST project roots, so the model passes host paths as a
 * working directory. [com.codespace.ide.resolver.PathDialects.hostToGuest] documents its own contract:
 * it returns null when a host path is "not reachable inside proot at all", and "callers treat null as
 * do not pretend it is accessible and fail closed". runCommand did the opposite and passed the
 * unmapped path straight through, where the guest `[-d workdir]` guard failed SILENTLY and the
 * command ran in the guest home directory instead.
 *
 * The owner saw exactly that: `rm -rf bridge` printed nothing (rm on a path that does not exist is
 * silent and exits zero), the folder was still there, and the copilot could not say what it had
 * deleted, because it had deleted nothing. Two different filesystems were in play and nothing said so.
 *
 * So: honour the contract. A path that is already a guest path runs as given, a mapped host path runs
 * at its guest equivalent, and an unmapped one is REFUSED with the reason and the next step instead of
 * running somewhere else. Pure, so a JVM test can pin all four cases without a device.
 */
internal object CommandCwd {

    /** Directories that only exist inside the proot guest, so they are already the right dialect. */
    private val GUEST_ROOTS = listOf(
        "/root", "/home", "/tmp", "/usr", "/bin", "/sbin", "/etc", "/var", "/opt", "/srv",
        "/mnt", "/media", "/dev", "/proc", "/sys", "/lib", "/lib64", "/run",
    )

    sealed class Decision {
        /** Run here. An empty path means the guest's own home directory. */
        data class Guest(val path: String) : Decision()

        /** Do not run. [message] is the whole tool result, in the model's own terms. */
        data class Refuse(val message: String) : Decision()
    }

    /**
     * @param workdir what the model asked for, possibly blank.
     * @param translated the result of host→guest for that path, or null when it cannot be mapped.
     */
    fun decide(workdir: String?, translated: String?): Decision {
        if (workdir.isNullOrBlank()) return Decision.Guest("")
        if (translated != null && translated != workdir) return Decision.Guest(translated)
        val wd = workdir.trim().trimEnd('/').ifEmpty { "/" }
        if (GUEST_ROOTS.any { wd == it || wd.startsWith("$it/") }) return Decision.Guest(wd)
        return Decision.Refuse(refusal(workdir.trim()))
    }

    /**
     * C4/C5 (2026-12-19, owner: "it always uses slash root and the workspace and project may not be
     * located there. It doesn't even look up the location of the terminal before it starts working,
     * so it works only on root in terminal ... so he can see the active root before he starts
     * working").
     *
     * A command with no workdir runs in the guest's home, which is /root. That was invisible: the
     * result said nothing about where the command ran, so a model that had just written a file with
     * the file tools (which work in the project) ran a build in /root and could not tell why it
     * found nothing. Every result now states where it ran and where the project is, in both
     * dialects, so the next call can name the right directory instead of guessing.
     */
    fun whereLine(guestWorkdir: String?, projectRootHost: String?, projectRootGuest: String?): String {
        val ran = if (guestWorkdir.isNullOrBlank()) {
            "/root (the guest's home, because no workdir was given)"
        } else {
            guestWorkdir
        }
        val project = when {
            projectRootHost.isNullOrBlank() -> "no project folder is open"
            projectRootGuest.isNullOrBlank() -> projectRootHost
            else -> projectRootHost + " (in the guest: " + projectRootGuest + ")"
        }
        return "Where this ran: " + ran + "\nActive project: " + project
    }

    private fun refusal(asked: String): String = buildString {
        append("NOT RUN - the working directory you asked for does not exist where commands run.\n")
        append("You passed: ").append(asked).append("\n")
        append("Commands run inside the Ubuntu guest, and that path is not mounted there. Running it ")
        append("anyway would silently land in the guest's home directory, which is how a delete can ")
        append("report success while the folder you meant is untouched.\n")
        append("What IS mounted in the guest:\n")
        append("- /host-files/... the app's own files (its filesDir)\n")
        append("- /sdcard the phone's shared storage\n")
        append("- / the guest's own root\n")
        append("Do one of these instead:\n")
        append("- call again with the same path written in its guest form, or\n")
        append("- call again with no workdir when the guest's home is what you want, or\n")
        append("- ask the owner which of those locations they mean, then call again.\n")
        append("Do not repeat this exact call: it cannot succeed.")
    }
}
