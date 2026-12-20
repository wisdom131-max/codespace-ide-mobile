package com.codespace.ide.agent

import java.io.File

/**
 * OWNER ITEM (2026-12-04): the tool-output archive.
 *
 * Measured cost: one 4KB tool result is about 1,003 tokens and stays in every later request, so a
 * few big reads dominate the bill. The archive keeps the whole result on disk and puts a short
 * digest in its place, which bounds the cost without destroying information: the model can read the
 * rest back through `recall_output` instead of re-running the command.
 *
 * Two rules this file will not break:
 *  - nothing is archived unless a session id is known, so an unowned call behaves exactly as before;
 *  - the inline slice is never empty, so the model always sees something useful without a second call.
 */
internal object ToolOutputArchive {

    /** Below this, a result travels whole: archiving small output costs a read for no saving. */
    const val THRESHOLD = 4_000

    /** What stays inline when a result is archived. Enough to judge it, not enough to pay for it. */
    const val INLINE = 1_500

    /** Page size for `recall_output`. */
    const val PAGE = 4_000

    /** Tools whose output is already a pointer, so archiving them again would be a loop. */
    private val EXEMPT = setOf("recall_output", "recall_context", "session_log")

    fun dir(root: File, sessionId: String): File =
        File(File(root, "tool-output"), sanitise(sessionId))

    private fun sanitise(id: String): String =
        id.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
            .joinToString("")
            .take(80)
            .ifBlank { "session" }

    /**
     * Store the full text and return the id, or null when nothing was stored. A failed write is
     * reported as "not archived" by the caller, never as success.
     */
    fun archive(root: File, sessionId: String, tool: String, text: String, now: Long = System.currentTimeMillis()): String? {
        if (text.length < THRESHOLD) return null
        if (tool in EXEMPT) return null
        val id = sanitise(tool).take(24) + "-" + now.toString(36)
        return runCatching {
            val d = dir(root, sessionId)
            d.mkdirs()
            File(d, id + ".txt").writeText(text)
            id
        }.getOrNull()
    }

    /** Read a slice. Says how much exists so the model can ask for the right page. */
    fun read(root: File, sessionId: String, id: String, offset: Int = 0, limit: Int = PAGE): String? {
        val safeId = sanitise(id)
        if (safeId != id) return null
        val f = File(dir(root, sessionId), safeId + ".txt")
        if (!f.isFile) return null
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        val from = offset.coerceIn(0, text.length)
        val to = (from + limit.coerceIn(1, 20_000)).coerceAtMost(text.length)
        val more = if (to < text.length) " More: call again with offset=" + to + "." else " End of output."
        return "chars " + from + "-" + to + " of " + text.length + ":\n" + text.substring(from, to) + more
    }

    /**
     * G13 (2026-12-20): what stays inline, by kind of result.
     *
     * A head-only 1,500-character digest of a command log shows the part that worked and hides the
     * error at the end, which is the one thing the model needs. A log keeps BOTH ends within a
     * slightly larger budget; everything else keeps the front, where its meaning is.
     */
    fun inline(tool: String, text: String): String {
        val budget = ResultTruncation.inlineBudget(tool)
        if (text.length <= budget) return text
        return if (ResultTruncation.isLog(tool)) ResultTruncation.middle(text, budget)
        else text.take(budget) + "\n[... " + (text.length - budget) + " more characters, see the id below]"
    }

    /** The line that replaces the archived body in the prompt. */
    fun digest(id: String, totalChars: Int, tool: String): String =
        "[archived: " + totalChars + " chars from " + tool + ", id=" + id +
            ". Read more with recall_output(id=\"" + id + "\").]"
}
