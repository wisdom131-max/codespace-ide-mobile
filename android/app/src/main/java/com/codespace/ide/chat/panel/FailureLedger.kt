package com.codespace.ide.chat.panel

/**
 * 2026-12-14 (owner): "self-awareness must be universal across all app actions: on any failure
 * investigate and report the real cause rather than re-issuing, and recall earlier failed attempts
 * in the session."
 *
 * [TurnCallLedger] already refuses an identical call twice inside ONE turn. This is the other half:
 * a failure that survived into a later turn was forgotten, so the copilot could re-issue the same
 * call that had already failed and report the retry as progress. Entries are keyed by tool and cause,
 * so a repeat is counted rather than duplicated, and the prompt carries a short block naming them.
 *
 * Nothing here stores a tool result: the cause is [com.codespace.ide.agent.ToolResultCheck]'s own
 * short reason, capped, with anything that looks like a credential removed.
 */
internal object FailureLedger {

    data class Entry(
        val tool: String,
        val cause: String,
        var count: Int = 1,
    )

    private const val MAX_ENTRIES = 12
    private const val MAX_CAUSE = 120
    private val entries = LinkedHashMap<String, Entry>()

    private val secretShapes = listOf(
        Regex("(?i)bearer\\s+[A-Za-z0-9._-]{8,}"),
        Regex("(?i)(sk|pk|ghp|gho|xox[baprs])[-_][A-Za-z0-9._-]{8,}"),
        Regex("(?i)(api[_-]?key|token|password|secret)\\s*[=:]\\s*\\S+"),
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),
    )

    fun sanitize(cause: String): String {
        var text = cause.trim().replace(Regex("\\s+"), " ")
        for (shape in secretShapes) text = shape.replace(text, "[redacted]")
        return if (text.length > MAX_CAUSE) text.take(MAX_CAUSE - 1) + "…" else text
    }

    fun record(tool: String, cause: String) {
        val clean = sanitize(cause)
        if (tool.isBlank() || clean.isBlank()) return
        val key = tool + "|" + clean
        synchronized(entries) {
            val existing = entries[key]
            if (existing != null) {
                existing.count += 1
            } else {
                entries[key] = Entry(tool, clean)
                while (entries.size > MAX_ENTRIES) {
                    val oldest = entries.keys.firstOrNull() ?: break
                    entries.remove(oldest)
                }
            }
        }
    }

    fun attempts(tool: String, cause: String): Int = synchronized(entries) {
        entries[tool + "|" + sanitize(cause)]?.count ?: 0
    }

    /** The prompt block. Empty when nothing has failed, so it costs no budget on a clean session. */
    fun digest(limit: Int = 6): String {
        val rows = synchronized(entries) { entries.values.toList() }
        if (rows.isEmpty()) return ""
        val shown = rows.takeLast(limit)
        val lines = shown.joinToString("\n") { entry ->
            val times = if (entry.count > 1) " (" + entry.count + " attempts)" else ""
            "- " + entry.tool + ": " + entry.cause + times
        }
        return "WHAT ALREADY FAILED IN THIS SESSION. Read this before calling a tool again. A call " +
            "listed here has already been attempted and did not work: do not re-issue it unchanged. " +
            "Investigate the cause shown, change the approach, or tell the owner the real reason it " +
            "cannot be done. Never report a retry of a listed call as progress.\n" + lines
    }

    fun clear() = synchronized(entries) { entries.clear() }
}
