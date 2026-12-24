package com.codespace.ide.agent

import android.content.Context

/**
 * 2026-12-24 (owner: "implement the remaining 12"). Codex keeps a GOAL as state, not as prose: a
 * user goal is carried into every turn as internal context,
 * codex-rs/core/src/context/user_goal.rs — the objective JSON-encoded as data, a status line, and a
 * hard 700-byte evidence limit past which the objective is replaced by an omission line rather than
 * silently truncated. The app had the silent-stop nudge and the plan board but nothing that survives
 * a long conversation as the one thing being worked towards.
 *
 * This is the mechanism: a goal per conversation, on disk, rendered into every turn.
 */
object GoalContext {

    /** Codex's own limit: MAX_OBJECTIVE_BYTES. */
    const val MAX_OBJECTIVE_BYTES = 700

    const val OPEN_TAG = "<codex_internal_context source=\"user_goal\">"
    const val CLOSE_TAG = "</codex_internal_context>"

    private fun file(dir: java.io.File, conversationId: String): java.io.File =
        java.io.File(java.io.File(dir, "goals"), conversationId.replace('/', '_') + ".txt")

    /** The goal for a conversation, or null when none is set. */
    fun read(dir: java.io.File?, conversationId: String): Pair<String, String>? {
        if (dir == null || conversationId.isBlank()) return null
        val f = file(dir, conversationId)
        if (!f.isFile) return null
        return runCatching {
            val lines = f.readLines()
            val status = lines.firstOrNull { it.startsWith("status=") }?.removePrefix("status=").orEmpty()
            val objective = lines.drop(1).joinToString("\n")
            if (objective.isBlank()) null else objective to status
        }.getOrNull()
    }

    /** Sets the goal. Returns false when the objective is blank, so "set" never clears by accident. */
    fun set(dir: java.io.File?, conversationId: String, objective: String, status: String): Boolean {
        if (dir == null || conversationId.isBlank()) return false
        val clean = objective.trim()
        if (clean.isEmpty()) return false
        val f = file(dir, conversationId)
        return runCatching {
            f.parentFile?.mkdirs()
            f.writeText("status=" + status.trim() + "\n" + clean)
            true
        }.getOrDefault(false)
    }

    fun clear(dir: java.io.File?, conversationId: String): Boolean {
        if (dir == null || conversationId.isBlank()) return false
        val f = file(dir, conversationId)
        return runCatching { !f.exists() || f.delete() }.getOrDefault(false)
    }

    /** Codex's body, in Codex's words: the objective as JSON data, then the status. */
    fun render(objective: String, status: String): String {
        val quoted = jsonString(objective)
        val body = StringBuilder()
        if (quoted.length <= MAX_OBJECTIVE_BYTES) {
            body.append("User set the goal: ").append(quoted).append('\n')
        } else {
            body.append("User set the goal: [objective omitted; exceeds the evidence limit].\n")
        }
        if (status.isNotBlank()) {
            body.append("User set goal status: ").append(jsonString(status)).append(".\n")
        }
        return OPEN_TAG + "\n" + body + CLOSE_TAG
    }

    /** The block that rides a turn: empty when no goal is set, so nothing changes for everyone else. */
    fun block(context: Context?, conversationId: String): String {
        val dir = context?.filesDir ?: return ""
        val (objective, status) = read(dir, conversationId) ?: return ""
        return "\n" + render(objective, status) + "\n"
    }

    /** A JSON string literal: quotes and control characters escaped, so the objective stays data. */
    private fun jsonString(text: String): String {
        val out = StringBuilder("\"")
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u").append(String.format("%04x", c.code))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
    }
}
