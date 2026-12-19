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

    const val BOARD_PATH = ".codespace/todos.json"

    fun boardFile(context: Context): File = File(ToolPathResolver.resolve(context, BOARD_PATH))

    /** The stored board text, or null when there is no board yet. Never throws. */
    fun boardText(context: Context?): String? {
        if (context == null) return null
        val file = runCatching { boardFile(context) }.getOrNull() ?: return null
        if (!file.isFile) return null
        return runCatching { file.readText() }.getOrNull()
    }

    /** The plan as request context. Empty string when there is no plan, so it composes safely. */
    fun block(context: Context?): String =
        TodoBoard.contextBlock(boardText(context)).orEmpty()

    /** The one-line plan for the thinking tree, or null when there is no plan. */
    fun stepLine(context: Context?): String? = TodoBoard.progressLine(boardText(context))

    /** The open steps, for the done gate. Empty when the plan is finished or absent. */
    fun openSteps(context: Context?): List<String> = TodoBoard.openStepTexts(boardText(context))

    /** True when the board exists and still has work on it (used by the done gate). */
    fun hasOpenSteps(context: Context?): Boolean {
        val arr = TodoBoard.boardArray(boardText(context)) ?: return false
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("status") != "completed") return true
        }
        return false
    }
}
