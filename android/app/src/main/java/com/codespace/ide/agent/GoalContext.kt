package com.codespace.ide.agent

import android.content.Context
import com.codespace.ide.agent.goal.ThreadGoal

/**
 * 2026-12-24 (owner: "implement the remaining 12"). Codex keeps a GOAL as state, not as prose: a
 * user goal is carried into every turn as internal context,
 * codex-rs/core/src/context/user_goal.rs — the objective JSON-encoded as data, a status line, and a
 * hard 700-byte evidence limit past which the objective is replaced by an omission line rather than
 * silently truncated.
 *
 * 2026-12-25 (owner: "Codex's shape implement it"). The record is now Codex's ThreadGoal, not a bare
 * sentence: status, optional token budget, tokens used, seconds used, the no-progress run and
 * timestamps, all on disk. The old one-line format still reads, so a goal set yesterday is not lost.
 */
object GoalContext {

    /** Codex's own limit for the RENDERED evidence: MAX_OBJECTIVE_BYTES. */
    const val MAX_OBJECTIVE_BYTES = 700

    const val OPEN_TAG = "<codex_internal_context source=\"user_goal\">"
    const val CLOSE_TAG = "</codex_internal_context>"

    private const val SEP = "--"

    private fun file(dir: java.io.File, conversationId: String): java.io.File =
        java.io.File(java.io.File(dir, "goals"), conversationId.replace('/', '_') + ".txt")

    /** The goal for a conversation, or null when none is set. */
    fun load(dir: java.io.File?, conversationId: String): ThreadGoal? {
        if (dir == null || conversationId.isBlank()) return null
        val f = file(dir, conversationId)
        if (!f.isFile) return null
        return runCatching {
            val text = f.readText()
            val sep = text.indexOf("\n$SEP\n")
            if (sep < 0) {
                // Yesterday's format: "status=<word>" then the objective.
                val lines = text.lines()
                val status = lines.firstOrNull { it.startsWith("status=") }?.removePrefix("status=").orEmpty()
                val objective = lines.drop(1).joinToString("\n")
                if (objective.isBlank()) return@runCatching null
                ThreadGoal(objective = objective, status = ThreadGoal.normalise(status))
            } else {
                val head = text.substring(0, sep).lines()
                val objective = text.substring(sep + SEP.length + 2)
                fun num(key: String): Long? =
                    head.firstOrNull { it.startsWith("$key=") }?.removePrefix("$key=")?.trim()?.toLongOrNull()
                if (objective.isBlank()) return@runCatching null
                ThreadGoal(
                    objective = objective,
                    status = ThreadGoal.normalise(head.firstOrNull { it.startsWith("status=") }?.removePrefix("status=").orEmpty()),
                    tokenBudget = num("budget")?.toInt(),
                    tokensUsed = num("tokens") ?: 0L,
                    timeUsedSeconds = num("seconds") ?: 0L,
                    noProgressTurns = (num("noprogress") ?: 0L).toInt(),
                    createdAt = num("created") ?: 0L,
                    updatedAt = num("updated") ?: 0L,
                )
            }
        }.getOrNull()
    }

    /** Save and hand the same object back, so a caller can chain without a second read. */
    fun saveAndReturn(dir: java.io.File?, conversationId: String, goal: ThreadGoal): ThreadGoal? =
        if (save(dir, conversationId, goal)) goal else null

    fun save(dir: java.io.File?, conversationId: String, goal: ThreadGoal): Boolean {
        if (dir == null || conversationId.isBlank()) return false
        val objective = goal.objective.trim()
        if (objective.isEmpty()) return false
        val now = System.currentTimeMillis()
        val capped = if (objective.length > ThreadGoal.MAX_OBJECTIVE_CHARS) {
            objective.take(ThreadGoal.MAX_OBJECTIVE_CHARS)
        } else {
            objective
        }
        val f = file(dir, conversationId)
        return runCatching {
            f.parentFile?.mkdirs()
            val head = StringBuilder()
            head.append("status=").append(goal.status).append('\n')
            goal.tokenBudget?.let { head.append("budget=").append(it).append('\n') }
            head.append("tokens=").append(goal.tokensUsed).append('\n')
            head.append("seconds=").append(goal.timeUsedSeconds).append('\n')
            head.append("noprogress=").append(goal.noProgressTurns).append('\n')
            head.append("created=").append(if (goal.createdAt == 0L) now else goal.createdAt).append('\n')
            head.append("updated=").append(now).append('\n')
            f.writeText(head.toString() + SEP + "\n" + capped)
            true
        }.getOrDefault(false)
    }

    /** Kept for the callers written before the object existed; a blank objective still sets nothing. */
    fun set(dir: java.io.File?, conversationId: String, objective: String, status: String): Boolean =
        save(
            dir,
            conversationId,
            ThreadGoal(
                objective = objective,
                status = ThreadGoal.normalise(status),
                createdAt = System.currentTimeMillis(),
            ),
        )

    fun read(dir: java.io.File?, conversationId: String): Pair<String, String>? =
        load(dir, conversationId)?.let { it.objective to it.status }

    fun clear(dir: java.io.File?, conversationId: String): Boolean {
        if (dir == null || conversationId.isBlank()) return false
        val f = file(dir, conversationId)
        return runCatching { !f.exists() || f.delete() }.getOrDefault(false)
    }

    /** Usage accounting, Codex's tokens_used / time_used_seconds, and the budget transition with it. */
    fun addUsage(dir: java.io.File?, conversationId: String, tokens: Long, seconds: Long): ThreadGoal? {
        val goal = load(dir, conversationId) ?: return null
        val next = ThreadGoal.withBudget(
            goal.copy(
                tokensUsed = goal.tokensUsed + tokens.coerceAtLeast(0L),
                timeUsedSeconds = goal.timeUsedSeconds + seconds.coerceAtLeast(0L),
            ),
        )
        save(dir, conversationId, next)
        return next
    }

    /** One goal turn ended: record whether it produced anything, and let the blocked audit decide. */
    fun afterTurn(dir: java.io.File?, conversationId: String, madeProgress: Boolean): ThreadGoal? {
        val goal = load(dir, conversationId) ?: return null
        val next = ThreadGoal.withBudget(ThreadGoal.afterTurn(goal, madeProgress))
        save(dir, conversationId, next)
        return next
    }

    /** Codex's body, in Codex's words: the objective as JSON data, then the status and the budget. */
    fun render(goal: ThreadGoal): String {
        val quoted = jsonString(goal.objective)
        val body = StringBuilder()
        if (quoted.length <= MAX_OBJECTIVE_BYTES) {
            body.append("User set the goal: ").append(quoted).append('\n')
        } else {
            body.append("User set the goal: [objective omitted; exceeds the evidence limit].\n")
        }
        body.append("User set goal status: ").append(jsonString(goal.status)).append(".\n")
        val budget = goal.tokenBudget
        if (budget != null) {
            body.append("Token budget: ").append(budget).append(". Tokens used: ").append(goal.tokensUsed)
            body.append(". Tokens remaining: ").append(goal.remainingTokens()).append(".\n")
        }
        return OPEN_TAG + "\n" + body + CLOSE_TAG
    }

    fun render(objective: String, status: String): String =
        render(ThreadGoal(objective = objective, status = ThreadGoal.normalise(status)))

    /** The block that rides a turn: empty when no goal is set, so nothing changes for everyone else. */
    fun block(context: Context?, conversationId: String): String {
        val dir = context?.filesDir ?: return ""
        val goal = load(dir, conversationId) ?: return ""
        return "\n" + render(goal) + "\n"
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
