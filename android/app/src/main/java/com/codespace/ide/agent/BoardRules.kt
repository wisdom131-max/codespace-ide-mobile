package com.codespace.ide.agent

import org.json.JSONArray

/**
 * 2026-12-27 (owner: "for the goals I'll need you to tell me the best of both ... let's go").
 *
 * Two rules the field agrees on and this board did not enforce, taken from the sources that state
 * them plainly:
 *  - Gemini CLI's validator: "Only one task can be in_progress at a time."
 *    (packages/core/src/tools/write-todos.ts)
 *  - Roo Code's transition table: pending -> in_progress -> completed, a same-status write is a
 *    no-op, and nothing goes backwards (src/core/tools/UpdateTodoListTool.ts).
 *
 * A board with two steps in progress cannot answer "where am I", and a step that slides back out of
 * completed makes the progress count lie. Both are refused with the step named, so the model can
 * fix the list instead of guessing.
 */
internal object BoardRules {

    private fun normal(status: String): String = when (status.trim().lowercase()) {
        "in_progress", "in-progress", "active", "doing" -> "in_progress"
        "completed", "complete", "done" -> "completed"
        else -> "pending"
    }

    private fun items(json: String?): List<Pair<String, String>> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val text = o.optString("text", "").ifBlank { o.optString("title") }
                if (text.isBlank()) null else text to normal(o.optString("status"))
            }
        }.getOrDefault(emptyList())
    }

    /** Null when the board is acceptable, otherwise the refusal in the model's own terms. */
    fun check(previousBoard: String?, nextBoard: String): String? {
        val next = items(nextBoard)
        val running = next.filter { it.second == "in_progress" }
        if (running.size > 1) {
            return "Only one task can be in_progress at a time. In progress now: " +
                running.joinToString("; ") { it.first } +
                ". Mark the others pending or completed and send the whole list again."
        }
        val was = items(previousBoard).toMap()
        for ((text, status) in next) {
            if (was[text] == "completed" && status != "completed") {
                return "\"" + text + "\" was already completed and cannot go back to " + status +
                    ". If it needs more work, add a new step instead of reopening it."
            }
        }
        return null
    }
}
