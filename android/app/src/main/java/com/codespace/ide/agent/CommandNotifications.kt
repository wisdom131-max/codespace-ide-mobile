package com.codespace.ide.agent

/**
 * C2 (2026-12-19): a background command tells the model it finished.
 *
 * Owner's complaint was that a command that outlived the inline window became invisible: the run kept
 * going, its output went to the tree, and the model never learned the exit code, so it either polled
 * in a loop or assumed the worst and ran the command again.
 *
 * VS Code's answer, read from source
 * (src/vs/workbench/contrib/terminalContrib/chatAgentTools/browser/tools/runInTerminalTool.ts): the
 * prompt tells the model NOT to poll, and when a backgrounded command finishes the workbench injects
 * a steering message into the model's next request:
 *
 *   [Terminal <id> notification: command completed with exit code N: <command>]
 *
 * and, when the terminal itself exits, "terminal exited ... further commands cannot be sent". The
 * notification is delivered on the next turn, which is what makes "do not poll" honest.
 *
 * This is that mechanism: a queue filled when a run finishes and drained when the next request is
 * built, so the note rides in the prompt exactly once.
 *
 * A2 (2026-12-19, owner: "I don't want any limits for mine"): the queue is on DISK once the app has
 * attached a directory, so a command that finished while the app was closed is still reported on the
 * first request after it reopens. It used to be memory-only, which silently dropped exactly the case
 * a background command exists for: the owner backgrounds a long build, leaves, and comes back.
 *
 * What is still not claimed: a run that was killed with the app did not "finish", so nothing is
 * reported for it. That is not a limit, it is the truth - the exit code never existed.
 */
internal object CommandNotifications {

    /** How many finished runs may wait for the next request before the oldest is dropped. */
    private const val MAX_PENDING = 8

    /** How many trailing output lines travel with a notification. */
    const val TAIL_LINES = 6

    private val pending = ArrayDeque<String>()

    /** Where the queue lives on disk. Null until the app attaches its files directory (tests never
     *  do, so they exercise the in-memory path). */
    @Volatile private var sink: java.io.File? = null

    /** A2: make the queue durable. Called once at startup; safe to call again. */
    fun attach(file: java.io.File) {
        synchronized(pending) {
            sink = file
            runCatching { file.parentFile?.mkdirs() }
        }
    }

    /** A2: back to the in-memory queue. Used by tests, and by anything that must drop the file. */
    fun detach() {
        synchronized(pending) {
            sink = null
            pending.clear()
        }
    }

    private fun file(): java.io.File? = sink

    /** One notification per line; a line break inside one would split it, so it is escaped. */
    private fun escape(s: String): String =
        s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")

    /**
     * The exact inverse of [escape], decoded left to right. A chain of replaces cannot do this: after
     * a backslash has been doubled, "\\n" and a real newline both look like "\\" + "n" to a
     * pattern matcher, so one of them would decode wrong. A scanner cannot be ambiguous.
     */
    private fun unescape(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> { out.append('\n'); i += 2 }
                    'r' -> { out.append('\r'); i += 2 }
                    '\\' -> { out.append('\\'); i += 2 }
                    else -> { out.append(c); i++ }
                }
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun appendToDisk(f: java.io.File, line: String) {
        runCatching {
            val kept = readDisk(f)
            val all = (kept + line).takeLast(MAX_PENDING)
            f.writeText(all.joinToString("\n") { escape(it) })
        }
    }

    private fun readDisk(f: java.io.File): List<String> = runCatching {
        if (!f.exists()) emptyList()
        else f.readLines().filter { it.isNotBlank() }.map { unescape(it) }
    }.getOrDefault(emptyList())

    /**
     * Record a finished run. [output] is the same rendered result the tree shows; only its tail is
     * kept, because a notification is a pointer to the result, not the result itself.
     */
    fun note(runId: Long, command: String, exitCode: Int?, failed: Boolean, output: String) {
        val line = render(runId, command, exitCode, failed, output)
        synchronized(pending) {
            val f = file()
            if (f != null) {
                appendToDisk(f, line)
            } else {
                if (pending.size >= MAX_PENDING) pending.removeFirst()
                pending.addLast(line)
            }
        }
    }

    /**
     * E9 (2026-12-19): a note that is already written, for a run that did not finish. The standard
     * [note] renders "command completed with exit code N", which would be a lie for a run that died
     * with the app, so those come through here instead of being forced into a template that does not
     * fit them.
     */
    fun noteRaw(line: String) {
        synchronized(pending) {
            val f = file()
            if (f != null) {
                appendToDisk(f, line)
            } else {
                if (pending.size >= MAX_PENDING) pending.removeFirst()
                pending.addLast(line)
            }
        }
    }

    /** Everything waiting, and nothing waiting afterwards. Called once per request. */
    fun take(): List<String> = synchronized(pending) {
        val f = file()
        if (f == null) {
            val out = pending.toList()
            pending.clear()
            out
        } else {
            val out = readDisk(f)
            runCatching { f.writeText("") }
            out
        }
    }

    /** What is waiting, without consuming it. For diagnostics and tests. */
    fun peek(): List<String> = synchronized(pending) {
        val f = file()
        if (f == null) pending.toList() else readDisk(f)
    }

    fun clear() {
        synchronized(pending) {
            pending.clear()
            file()?.let { f -> runCatching { f.writeText("") } }
        }
    }

    /**
     * The prompt block for whatever is waiting. Empty when nothing is, so the prompt is unchanged in
     * the common case where every command finished inside its window.
     */
    fun block(): String {
        val notes = take()
        if (notes.isEmpty()) return ""
        return "\n\n## FINISHED WHILE YOU WERE NOT WAITING\n" +
            "These commands were still running when you last heard from them, and they have now " +
            "finished. Read the result and act on it. Do NOT run any of them again: they already " +
            "ran, and re-running repeats the side effects. The exception is a note that says the " +
            "command ended with the app: that one did not finish, so running it again is correct.\n" +
            notes.joinToString("\n\n")
    }

    /** The one notification line, in VS Code's shape. Pure, so the wording is testable. */
    fun render(runId: Long, command: String, exitCode: Int?, failed: Boolean, output: String): String {
        val what = when {
            failed -> "command FAILED"
            exitCode != null -> "command completed"
            else -> "command finished"
        }
        val code = if (exitCode != null) " with exit code " + exitCode else " (exit code unknown)"
        val head = "[Terminal " + runId + " notification: " + what + code + ": " + command.trim() + "]"
        val tail = output.lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .takeLast(TAIL_LINES)
        if (tail.isEmpty()) return head
        return head + "\n" + tail.joinToString("\n") { "  " + it }
    }
}
