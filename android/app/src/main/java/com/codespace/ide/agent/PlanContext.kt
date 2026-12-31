package com.codespace.ide.agent

import android.content.Context
import java.io.File

/**
 * F1 (2026-12-19, owner: "I think it'll be cool if it was built into the thinking tree that way he
 * never forgets").
 *
 * The plan is a file the app owns (`.codespace/todos.json`, the same one manage_todo_list writes).
 * Two things read it here, both FRESH on every call, because a cached plan is a stale plan:
 *
 *  - [block], the plan as a block of every request, so the copilot cannot lose it between turns;
 *  - [stepLine], the one line the turn's thinking tree shows at the start, so the owner sees the
 *    same plan the copilot is working from.
 *
 * Nothing here invents a plan. No board means no block and no line.
 */
internal object PlanContext {

    /** The pre-2026-12-22 project-wide board. Read only when no chat is known. */
    const val BOARD_PATH = ".codespace/todos.json"

    /** One board per conversation, so a new chat starts with no plan. */
    const val BOARD_DIR = ".codespace/todos"

    /**
     * 2026-12-22 (owner): the board belongs to a CHAT, not to the project. The plan "followed me to
     * a new session" because every chat of a project wrote the same file. The path is derived from
     * the conversation id, and a blank id keeps the old single file so nothing outside a chat (a
     * scheduled task, a test) starts writing files nobody reads.
     */
    fun relativePath(conversationId: String?): String {
        if (conversationId.isNullOrBlank()) return BOARD_PATH
        return BOARD_DIR + "/" + fileSafe(conversationId) + ".json"
    }

    /** A conversation id is used as a file name, so anything that is not a plain character becomes _ . */
    fun fileSafe(conversationId: String): String =
        conversationId.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
            .joinToString("")

    fun boardFile(
        context: Context,
        conversationId: String? = AgentScope.conversationId(),
    ): File = File(ToolPathResolver.resolve(context, relativePath(conversationId)))

    /** The stored board text, or null when there is no board yet. Never throws. */
    fun boardText(context: Context?, conversationId: String? = AgentScope.conversationId()): String? {
        if (context == null) return null
        val file = runCatching { boardFile(context, conversationId) }.getOrNull() ?: return null
        if (!file.isFile) return null
        return runCatching { file.readText() }.getOrNull()
    }

    /** The plan as request context. Empty string when there is no plan, so it composes safely. */
    fun block(context: Context?, conversationId: String? = AgentScope.conversationId()): String =
        TodoBoard.contextBlock(boardText(context, conversationId)).orEmpty()

    /** The one-line plan for the thinking tree, or null when there is no plan. */
    fun stepLine(context: Context?, conversationId: String? = AgentScope.conversationId()): String? =
        TodoBoard.progressLine(boardText(context, conversationId))

    /** The open steps, for the done gate. Empty when the plan is finished or absent. */
    fun openSteps(context: Context?, conversationId: String? = AgentScope.conversationId()): List<String> =
        TodoBoard.openStepTexts(boardText(context, conversationId))

    /**
     * WAVE 5 (2026-12-20): the CONVERSATION's goal, as opposed to the project's todo board above.
     *
     * These are two different things and the app had only one of them on the wire. The board is a
     * project file anyone can edit; the goal is the plan the `plan` tool maintains for THIS
     * conversation, with dependencies, evidence and revision history. It used to live only in
     * memory, so closing the app lost the goal and a bare "continue" had nothing to resume.
     *
     * Compact on purpose: the objective, the step to pick up next, and how far along the plan is.
     * The full step list is one `plan` call away, and a plan block that repeats itself every turn
     * is the narration the owner does not want. Empty when there is no plan with work left.
     */
    fun engineBlock(): String {
        val plan = com.codespace.ide.agent.goal.PlanState.plan() ?: return ""
        if (plan.isFinished()) return ""
        val next = plan.ready().firstOrNull()
        val running = plan.steps.firstOrNull { it.status == com.codespace.ide.agent.goal.TaskPlanEngine.Status.RUNNING }
        val sb = StringBuilder()
        sb.append("GOAL for this conversation (persisted; it survives a restart):\n")
        sb.append(plan.objective.trim()).append('\n')
        val pick = running ?: next
        if (pick != null) {
            sb.append("Pick up at: ").append(pick.id).append(". ").append(pick.title.trim())
            if (pick.note.isNotBlank()) sb.append(" (").append(pick.note.trim()).append(')')
            sb.append('\n')
        }
        sb.append(plan.progress().summary()).append('\n')
        sb.append("Mark it with the plan tool as you go; a step is only done with evidence.")
        // 2026-12-31 (cluster D, ported from the products' own rules, read at line level). Claude
        // Code's plan tool carries the two rules that keep a blocked turn honest, and we had
        // neither: "in_progress: Currently working on (limit to ONE task at a time)" (2.1.100,
        // cli.pretty.js:308108) and "If you encounter errors, blockers, or cannot finish, keep the
        // task as in_progress" (:308124). Codex's update_plan has the same three statuses and no
        // such rule, so Claude's wording is the one that closes it. It belongs in the block the
        // model reads EVERY turn, which is persistent state, not a one-off instruction.
        sb.append(" At most one step is in_progress at a time.")
        sb.append(" If you hit an error or a blocker, or you cannot finish a step, keep that step")
        sb.append(" in_progress and say in your reply what blocked it and what you need. Never end a")
        sb.append(" turn with a step still in_progress and no word about why.")
        return sb.toString()
    }

    /** True when the board exists and still has work on it (used by the done gate). */
    fun hasOpenSteps(context: Context?): Boolean {
        val arr = TodoBoard.boardArray(boardText(context)) ?: return false
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("status") != "completed") return true
        }
        return false
    }
}
