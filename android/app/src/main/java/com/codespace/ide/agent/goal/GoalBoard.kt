package com.codespace.ide.agent.goal

import org.json.JSONArray

/**
 * 2026-12-27 (owner: "for the goals I'll need you to tell me the best of both ... let's go").
 *
 * Codex keeps the goal and the plan INDEPENDENT: the goal says active, the board says four steps
 * left, and nothing reconciles them. That is the drift the owner would feel as "it says it is done
 * while the board is not". This is the rule that ties them: the board is the evidence, the goal is
 * the verdict, and a verdict may not contradict the evidence.
 *
 * Pure, so every branch is testable without a chat.
 */
object GoalBoard {

    private const val DONE = "completed"
    private const val DOING = "in_progress"
    private const val TODO = "pending"

    /** What the board says the goal's status should be, or null when the board has no opinion. */
    fun verdict(boardJson: String?): String? {
        val statuses = items(boardJson)
        if (statuses.isEmpty()) return null
        val normal = statuses.map { normalise(it) }
        return when {
            normal.all { it == DONE } -> ThreadGoal.COMPLETE
            normal.any { it == DOING } -> ThreadGoal.ACTIVE
            normal.any { it == TODO } -> ThreadGoal.ACTIVE
            else -> null
        }
    }

    /**
     * The goal after the board has spoken. A goal is moved to COMPLETE only by a board whose every
     * step is complete, and a board with open steps reopens a goal that claimed complete. A budget
     * limited goal is never reopened, because the budget already decided.
     */
    fun reconcile(goal: ThreadGoal, boardJson: String?): ThreadGoal {
        val verdict = verdict(boardJson) ?: return goal
        if (goal.status == ThreadGoal.BUDGET_LIMITED) return goal
        if (verdict == ThreadGoal.COMPLETE && goal.status == ThreadGoal.ACTIVE) {
            return goal.copy(status = ThreadGoal.COMPLETE, updatedAt = System.currentTimeMillis())
        }
        if (verdict == ThreadGoal.ACTIVE && goal.status == ThreadGoal.COMPLETE) {
            return goal.copy(status = ThreadGoal.ACTIVE, updatedAt = System.currentTimeMillis())
        }
        return goal
    }

    private fun items(boardJson: String?): List<String> {
        if (boardJson.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(boardJson) }.getOrNull() ?: return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(o.optString("status"))
        }
        return out
    }

    private fun normalise(raw: String): String = when (raw.trim().lowercase()) {
        "completed", "done", "complete" -> DONE
        "in_progress", "in-progress", "in progress", "active", "doing" -> DOING
        "pending", "not-started", "not_started", "todo", "queued" -> TODO
        else -> TODO
    }
}
