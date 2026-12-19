package com.codespace.ide.terminal

import com.codespace.ide.terminal.shellintegration.ShellIntegrationState

/**
 * T3 (2026-12-19, owner: "complete the wave 3 implementations").
 *
 * Running a command in the terminal the owner can see, and reading back what VS Code reads back.
 *
 * What was wrong: the copilot's `run_command` started a SEPARATE headless shell. The visible
 * terminal was somewhere else entirely, so the copilot could type into a terminal and it could run
 * a command, and the two never met. A command that needed to happen where the owner was looking did
 * not, and the owner saw a terminal sitting at a prompt while a build was supposedly running.
 *
 * VS Code's `run_in_terminal` sends the command into a real terminal, and gets its result from the
 * shell's own marks: exit code and working directory come from OSC 633 sequences the shell emits,
 * not from guessing at the output. This app already parses those marks (ShellIntegrationState), so
 * the missing half was only the decision to use them.
 *
 * Two rules make this safe rather than clever:
 *  - a terminal is only used when it is AT A PROMPT and has proven it is running our shell
 *    integration, because typing into a terminal that is mid-command would splice two commands
 *    together, and reading exit codes from an unvalidated session would trust whatever the program
 *    printed;
 *  - when no terminal qualifies, the caller falls back to the headless runner, which is the old
 *    behaviour and still correct.
 *
 * The pure decision and matching logic lives in [TerminalRunCore] so it can be tested without a
 * terminal, a shell or Android.
 */
internal object TerminalRun {

    /** What the caller gets back. [validated] is false when the exit code came from unvalidated marks. */
    data class Result(
        val terminalId: String,
        val exitCode: Int?,
        val cwd: String?,
        val output: String,
        val timedOut: Boolean,
        val validated: Boolean,
    )

    /** How long to wait for the shell's completion mark before handing the run back to the caller. */
    const val DEFAULT_WAIT_MS = 120_000L

    private const val POLL_MS = 100L

    /** True when a visible terminal could take a command right now. */
    fun available(): Boolean = core() != null

    /**
     * Run [command] in a visible terminal and wait for its completion mark.
     *
     * Null means "no terminal could take it", which the caller must treat as "use the headless
     * runner", never as a failure of the command.
     */
    fun run(command: String, waitMs: Long = DEFAULT_WAIT_MS): Result? {
        val c = core() ?: return null
        return c.run(command, waitMs)
    }

    private fun core(): TerminalRunCore? {
        val published = TerminalSessionRegistry.list()
        if (published.isEmpty()) return null
        val candidates = published.map { s ->
            val live = TerminalSessionRegistry.session(s.id)
            val state = live?.let { ShellIntegrationState.forSession(it) }
            TerminalRunCore.Candidate(
                id = s.id,
                name = s.name,
                running = s.running,
                isActive = s.isActive,
                atPrompt = state?.isAtPrompt() == true,
                records = state?.recentCommands()?.map {
                    TerminalRunCore.Record(it.seq, it.command, it.exitCode, it.cwd, it.nonceValidated)
                } ?: emptyList(),
            )
        }
        if (candidates.none { it.usable }) return null
        return TerminalRunCore(
            candidates = { candidates },
            send = { id, text -> TerminalSessionRegistry.sendText(id, text) },
            read = { id -> TerminalSessionRegistry.output(id) },
            sleep = { ms -> Thread.sleep(ms) },
        )
    }
}

/**
 * The decision and the waiting, with every external thing injected. Pure Kotlin, no Android, so the
 * behaviour that matters (which terminal, which record is ours, what the answer says) is testable.
 */
internal class TerminalRunCore(
    private val candidates: () -> List<Candidate>,
    private val send: (String, String) -> Boolean,
    private val read: (String) -> String?,
    private val sleep: (Long) -> Unit,
    private val pollMs: Long = 100L,
) {

    /**
     * A terminal that could take a command. [atPrompt] means the shell integration says it is
     * waiting for input; [records] is its command log, newest last.
     */
    data class Candidate(
        val id: String,
        val name: String,
        val running: Boolean,
        val isActive: Boolean,
        val atPrompt: Boolean,
        val records: List<Record>,
    ) {
        /** Only a running terminal sitting at a prompt, with integration proven, may be typed into. */
        val usable: Boolean get() = running && atPrompt
    }

    data class Record(
        val seq: Long,
        val command: String,
        val exitCode: Int?,
        val cwd: String?,
        val validated: Boolean,
    )

    /**
     * The active terminal first, then the first usable one: the owner is looking at the active tab,
     * so a command there is the one they can watch.
     */
    fun choose(list: List<Candidate> = candidates()): Candidate? =
        list.filter { it.usable }.let { usable ->
            usable.firstOrNull { it.isActive } ?: usable.firstOrNull()
        }

    fun run(
        command: String,
        waitMs: Long,
        idleSilenceMs: Long = 10_000L,
    ): TerminalRun.Result? {
        val chosen = choose() ?: return null
        val baseline = chosen.records.lastOrNull()?.seq ?: 0L
        val typed = send(chosen.id, command.trimEnd() + "\n")
        if (!typed) return null

        val deadline = System.currentTimeMillis() + waitMs
        var record: Record? = null
        var screen = read(chosen.id).orEmpty()
        var lastChangeAt = System.currentTimeMillis()
        var tick = 0
        while (System.currentTimeMillis() < deadline) {
            sleep(pollMs)
            tick++
            val now = candidates().firstOrNull { it.id == chosen.id } ?: break
            val fresh = now.records.filter { it.seq > baseline }
            // Only OUR record counts. A command the owner typed in the same window must not be
            // reported as the copilot's result, and its exit code must not become ours.
            record = fresh.firstOrNull { sameCommand(it.command, command) }
            if (record != null) break
            // B1's rule, applied to a terminal: silence is the only honest signal that the caller
            // should stop waiting. A command that keeps printing keeps the turn waiting.
            // The transcript is expensive to build, so the silence check runs once a second rather
            // than on every 100ms poll. Silence is a coarse signal; sampling it is enough.
            if (tick % 10 != 0) continue
            val screenNow = read(chosen.id).orEmpty()
            val nowMs = System.currentTimeMillis()
            if (screenNow != screen) {
                screen = screenNow
                lastChangeAt = nowMs
            } else if (nowMs - lastChangeAt >= idleSilenceMs) {
                break
            }
        }

        val output = slice(screen, command)
        return TerminalRun.Result(
            terminalId = chosen.id,
            exitCode = record?.exitCode,
            cwd = record?.cwd ?: chosen.records.lastOrNull()?.cwd,
            output = output,
            timedOut = record == null,
            validated = record?.validated == true,
        )
    }

    /**
     * The shell echoes the command it was given, sometimes wrapped or continued, so an exact match
     * is too strict and a prefix match is too loose. Normalised first-line comparison is the middle:
     * enough to tell our command from the owner's, without depending on the shell's quoting.
     */
    private fun sameCommand(recorded: String, sent: String): Boolean {
        val a = normalise(recorded)
        val b = normalise(sent)
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || a.startsWith(b) || b.startsWith(a)
    }

    private fun normalise(s: String): String = s.trim()
        .lineSequence()
        .firstOrNull { it.isNotBlank() }
        ?.trim()
        ?.replace(Regex("\\s+"), " ")
        .orEmpty()

    /**
     * The part of the screen that belongs to this command: everything after its echo. When the echo
     * cannot be found (the shell rewrote it, or the transcript scrolled), the tail of the screen is
     * returned and the cut is stated rather than silent.
     */
    internal fun slice(screen: String, command: String): String {
        if (screen.isBlank()) return ""
        val needle = normalise(command)
        val lines = screen.lines()
        val at = lines.indexOfLast { normalise(it) == needle || normalise(it).endsWith(needle) }
        val body = if (at >= 0) lines.drop(at + 1) else lines
        val text = body.joinToString("\n").trim()
        if (at >= 0) return text
        val tail = if (lines.size > 60) lines.takeLast(60) else lines
        return "[the command's own echo was not found on screen; showing the last " +
            tail.size + " lines]\n" + tail.joinToString("\n").trim()
    }
}
