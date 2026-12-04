package com.codespace.ide.chat.history

import java.io.File

/**
 * OWNER ITEM (2026-12-04): the per-session log.
 *
 * A finished session should be readable as a narrative, not only searchable. Base44 keeps a
 * condensed transcript per session that holds user and assistant text verbatim and tool calls only
 * as a marker, and this is the same shape: the words that were said, plus the names of the tools
 * that ran, never their output.
 *
 * Bounded on purpose: a phone must not grow an unbounded log, so the newest N entries are kept and
 * reads are paged.
 */
internal object SessionLogStore {

    /** One line per exchange is enough to remember what a session was about. */
    const val MAX_LINES = 400

    /** How many lines a page returns. */
    const val PAGE = 50

    fun file(root: File, projectId: String, sessionId: String): File =
        File(File(File(root, "session-log"), sanitise(projectId)), sanitise(sessionId) + ".log")

    fun sanitise(id: String): String =
        id.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
            .joinToString("")
            .take(80)
            .ifBlank { "default" }

    /**
     * Append one exchange. Tool NAMES only: outputs live in the transcript and the archive, and a
     * log that carried them would double the cost this whole project exists to remove.
     */
    fun append(
        root: File,
        projectId: String,
        sessionId: String,
        userText: String,
        assistantText: String,
        tools: List<String> = emptyList(),
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        if (userText.isBlank() && assistantText.isBlank()) return false
        return runCatching {
            val f = file(root, projectId, sessionId)
            f.parentFile?.mkdirs()
            val line = buildString {
                append(now).append(" | U: ").append(oneLine(userText, 300))
                if (assistantText.isNotBlank()) append(" | A: ").append(oneLine(assistantText, 300))
                if (tools.isNotEmpty()) {
                    append(" | tools: ").append(tools.distinct().take(12).joinToString(", "))
                }
            }
            f.appendText(line + "\n")
            trim(f)
            true
        }.getOrDefault(false)
    }

    /** Session ids under a project, newest first, with the opening line of each. */
    fun list(root: File, projectId: String): List<Pair<String, String>> {
        val dir = File(File(root, "session-log"), sanitise(projectId))
        val files = runCatching { dir.listFiles() }.getOrNull() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && it.name.endsWith(".log") }
            .mapNotNull { f ->
                val first = runCatching { f.useLines { it.firstOrNull() } }.getOrNull()
                if (first.isNullOrBlank()) null
                else f.name.removeSuffix(".log") to first
            }
            .sortedByDescending { it.second }
            .toList()
    }

    /** A page of one session, oldest first within the page. Page 1 is the newest. */
    fun read(root: File, projectId: String, sessionId: String, page: Int = 1): String? {
        val f = file(root, projectId, sessionId)
        if (!f.isFile) return null
        val lines = runCatching { f.readLines().filter { it.isNotBlank() } }.getOrNull() ?: return null
        if (lines.isEmpty()) return null
        val size = PAGE.coerceAtLeast(1)
        val pages = ((lines.size + size - 1) / size).coerceAtLeast(1)
        val p = page.coerceIn(1, pages)
        val end = lines.size - (p - 1) * size
        val start = (end - size).coerceAtLeast(0)
        val slice = lines.subList(start, end)
        return "session " + sessionId + ", page " + p + " of " + pages +
            ", " + lines.size + " exchanges:\n" + slice.joinToString("\n")
    }

    private fun oneLine(text: String, max: Int): String =
        text.replace(Regex("\\s+"), " ").trim().take(max)

    private fun trim(f: File) {
        runCatching {
            val lines = f.readLines().filter { it.isNotBlank() }
            if (lines.size <= MAX_LINES) return
            f.writeText(lines.takeLast(MAX_LINES).joinToString("\n") + "\n")
        }
    }
}
