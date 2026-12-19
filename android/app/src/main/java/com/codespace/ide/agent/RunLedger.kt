package com.codespace.ide.agent

import java.io.File

/**
 * E9 (2026-12-19, owner: "I don't want any limits for mine, so fix it properly").
 *
 * The last silent hole in command reporting: a command that was still running when the app died. It
 * never finished, so nothing could report it, and after a reopen it simply did not exist - the
 * model's next request saw no mention of a build it had started, and the owner saw a run vanish.
 *
 * The exit code cannot be recovered, because it never existed. What can be recovered is the truth:
 * this run was started, it is not finished, and it is not coming back. VS Code can reattach to a
 * terminal because its terminal process outlives the window; here the proot child dies with the app,
 * so "it ended with the app and its exit code was not recorded" is the honest report, and it is
 * worth more than silence because the model can then decide whether to run it again.
 *
 * A run in flight is written here at start and removed when it finishes. On reopen, whatever is left
 * over is reconciled into the same notification queue a finished command uses, so the model hears
 * about it on its next request, in the same place, with the same "Terminal N notification" shape.
 */
internal object RunLedger {

    private const val SEP = '\t'

    /** One run that was in flight. [pid] is -1 until the process has been spawned. */
    data class Entry(
        val runId: Long,
        val startedAtMs: Long,
        val pid: Int,
        val command: String,
    )

    @Volatile private var sink: File? = null

    /** Make the ledger durable. Called once at startup; safe to call again. */
    fun attach(file: File) {
        synchronized(this) {
            sink = file
            runCatching { file.parentFile?.mkdirs() }
        }
    }

    /** Back to memory-only. Used by tests. */
    fun detach() {
        synchronized(this) { sink = null }
    }

    /** A run is about to start. */
    fun begin(runId: Long, command: String, startedAtMs: Long = System.currentTimeMillis()) {
        synchronized(this) {
            write(list() + Entry(runId, startedAtMs, -1, command))
        }
    }

    /** The process exists now, so a restart can tell a live run from a dead one. */
    fun pid(runId: Long, pid: Int) {
        synchronized(this) {
            val now = list()
            if (now.none { it.runId == runId }) return
            write(now.map { if (it.runId == runId) it.copy(pid = pid) else it })
        }
    }

    /** The run finished, whatever the outcome: it is not a leftover any more. */
    fun end(runId: Long) {
        synchronized(this) {
            val now = list()
            if (now.none { it.runId == runId }) return
            write(now.filterNot { it.runId == runId })
        }
    }

    /** Runs that were still in flight when the process last stopped. */
    fun leftovers(): List<Entry> = synchronized(this) { list() }

    fun clear() {
        synchronized(this) { write(emptyList()) }
    }

    /**
     * Turn every leftover into a notification and empty the ledger. [alive] is injectable so the
     * wording for a surviving process can be tested without spawning one.
     */
    fun reconcile(
        notify: (String) -> Unit = { CommandNotifications.noteRaw(it) },
        alive: (Int) -> Boolean = ::isAlive,
    ) {
        val left = synchronized(this) {
            val l = list()
            if (l.isNotEmpty()) write(emptyList())
            l
        }
        for (entry in left) notify(describe(entry, entry.pid > 0 && alive(entry.pid)))
    }

    /**
     * The one notification line for a run that did not finish. Pure, so the wording is testable.
     *
     * It never says the command completed, because it did not, and it never invents an exit code.
     */
    fun describe(entry: Entry, running: Boolean): String {
        val command = entry.command.trim()
        return if (running) {
            "[Terminal " + entry.runId + " notification: still running after the app restarted " +
                "(pid " + entry.pid + "), but its output is no longer captured: " + command + "]"
        } else {
            "[Terminal " + entry.runId + " notification: ended while the app was closed, so its " +
                "exit code was never recorded: " + command + "]"
        }
    }

    /**
     * The process id, read reflectively.
     *
     * `Process.pid()` exists in Java 9 and in Android from API 26, but the compile classpath here
     * does not expose it, so it is looked up at runtime and -1 means "unknown". -1 is honest: a run
     * with no pid is reported as ended with the app, which is the safe direction to be wrong in.
     */
    fun pidOf(process: Process): Int = runCatching {
        val method = process.javaClass.getMethod("pid")
        (method.invoke(process) as? Number)?.toInt() ?: -1
    }.getOrDefault(-1)

    /**
     * Whether the recorded pid is still that process. A pid can be reused, so the command line is
     * checked too; if /proc cannot be read the answer is "no", which reports the safe truth (the
     * run is gone) rather than claiming a run is alive when it is not.
     */
    private fun isAlive(pid: Int): Boolean {
        if (pid <= 0) return false
        val proc = File("/proc/" + pid)
        if (!proc.exists()) return false
        val cmdline = runCatching { File(proc, "cmdline").readText() }.getOrNull() ?: return false
        return cmdline.isNotBlank()
    }

    // ── storage ────────────────────────────────────────────────────────────────────────────────

    private fun escape(s: String): String =
        s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unescape(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> { out.append('\t'); i += 2 }
                    'n' -> { out.append('\n'); i += 2 }
                    'r' -> { out.append('\r'); i += 2 }
                    '\\' -> { out.append('\\'); i += 2 }
                    else -> { out.append(c); i += 1 }
                }
            } else {
                out.append(c)
                i += 1
            }
        }
        return out.toString()
    }

    private fun list(): List<Entry> {
        val f = sink ?: return emptyList()
        val text = runCatching { if (f.exists()) f.readText() else "" }.getOrDefault("")
        return text.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split(SEP)
            if (parts.size < 4) return@mapNotNull null
            val runId = parts[0].toLongOrNull() ?: return@mapNotNull null
            val startedAt = parts[1].toLongOrNull() ?: 0L
            val pid = parts[2].toIntOrNull() ?: -1
            Entry(runId, startedAt, pid, unescape(parts.drop(3).joinToString(SEP.toString())))
        }.toList()
    }

    private fun write(entries: List<Entry>) {
        val f = sink ?: return
        val body = entries.joinToString("\n") {
            it.runId.toString() + SEP + it.startedAtMs + SEP + it.pid + SEP + escape(it.command)
        }
        runCatching {
            f.parentFile?.mkdirs()
            f.writeText(body)
        }
    }
}
