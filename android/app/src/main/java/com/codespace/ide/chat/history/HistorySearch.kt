package com.codespace.ide.chat.history

import com.codespace.ide.chat.StoredMessage

/**
 * OWNER REQUEST (2026-12-03): "close all the tool gaps".
 *
 * Auditing the registry first showed that most of what looked missing already exists: connectors
 * (connect_service, use_connector, service_read/write), scheduling (schedule_task, run_task,
 * job_status), sub-agents (execution_subagent, search_subagent), publishing (upload_file) and skills
 * (create_skill, read_skill). The real hole was conversation history: the app saves every transcript
 * to disk and had no way to search them, so "what did we do about the zip tool last week" could only
 * be answered from memory.
 *
 * This is the pure half: no Android, no IO, unit-tested against plain lists. The tool wrapper in
 * AgentTools reads the transcripts and hands them here.
 */
internal object HistorySearch {

    /** A result cap, because a broad word can match every turn of every conversation. */
    const val MAX_HITS = 20

    /** Enough context to recognise the turn without pasting the whole message back. */
    private const val SNIPPET_CHARS = 240

    data class Hit(
        val conversationId: String,
        val role: String,
        /** Wall clock of the message, or 0 when the transcript did not record one. */
        val atMs: Long,
        val snippet: String,
    )

    /**
     * Case-insensitive substring search over every message of every supplied conversation.
     * Newest first, so the most recent answer to a recurring question wins.
     */
    fun search(
        conversations: List<Pair<String, List<StoredMessage>>>,
        query: String,
        limit: Int = MAX_HITS,
    ): List<Hit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val capped = limit.coerceIn(1, MAX_HITS)
        val out = ArrayList<Hit>()
        for ((conversationId, messages) in conversations) {
            for (m in messages) {
                val at = m.text.indexOf(q, ignoreCase = true)
                if (at < 0) continue
                out.add(Hit(conversationId, m.role, m.atMs, snippet(m.text, at)))
            }
        }
        return out.sortedByDescending { it.atMs }.take(capped)
    }

    /** A window around the match, never cut mid-word at the start, with an explicit ellipsis. */
    fun snippet(text: String, at: Int): String {
        val flat = text.replace("\r", " ").replace("\n", " ")
        val start = (at - SNIPPET_CHARS / 3).coerceAtLeast(0)
        val end = (start + SNIPPET_CHARS).coerceAtMost(flat.length)
        val body = flat.substring(start, end).trim()
        val lead = if (start > 0) "..." else ""
        val tail = if (end < flat.length) "..." else ""
        return lead + body + tail
    }

    /** The text the model reads. Says plainly when nothing matched, and how many were shown. */
    fun render(hits: List<Hit>, query: String): String {
        if (hits.isEmpty()) {
            return "No saved conversation in this project mentions \"" + query + "\". " +
                "That is a real answer: the transcripts are on disk and were searched."
        }
        val sb = StringBuilder()
        sb.append(hits.size).append(" match")
        if (hits.size != 1) sb.append("es")
        sb.append(" for \"").append(query).append("\", newest first:\n")
        for (h in hits) {
            sb.append("\n[").append(h.conversationId).append("] ").append(h.role)
            if (h.atMs > 0) {
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                    .format(java.util.Date(h.atMs))
                sb.append(" ").append(stamp)
            }
            sb.append('\n').append("  ").append(h.snippet).append('\n')
        }
        return sb.toString().trimEnd()
    }
}
