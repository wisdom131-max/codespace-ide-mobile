package com.codespace.ide.agent.goal

/**
 * 2026-12-25 (owner: "Codex's shape implement it"). Codex does not keep "what we are working on" as
 * a pinned sentence: it keeps a GOAL OBJECT per thread and continues it while it is Active.
 *
 * Verified in openai/codex main, 2026-12-25:
 *  - protocol/src/protocol.rs:4683-4725 — ThreadGoalStatus { Active, Paused, Blocked, UsageLimited,
 *    BudgetLimited, Complete }; ThreadGoal { thread_id, objective, status, token_budget?,
 *    tokens_used, time_used_seconds, created_at, updated_at }; MAX_THREAD_GOAL_OBJECTIVE_CHARS 4000.
 *  - ext/goal/src/runtime.rs:443 continue_if_idle() — a continuation turn is started ONLY when the
 *    goal is Active, the thread is idle, tools are available and no continuation deferral is set;
 *    anything else clears the active goal.
 *  - ext/goal/src/templates/goals/continuation.md — the prompt that turn carries (verbatim in
 *    GoalContinuation.kt), including the no-progress check and the blocked audit: status "blocked"
 *    only after the SAME condition repeated for at least three consecutive goal turns.
 *  - ext/goal/src/templates/goals/budget_limit.md — at the budget the goal becomes budget_limited and
 *    the turn wraps up instead of starting new work.
 *
 * This is that object, with Codex's field names and Codex's transition rules, kept as data on disk.
 */
data class ThreadGoal(
    val objective: String,
    /** Codex's wire name: active, paused, blocked, usage_limited, budget_limited, complete. */
    val status: String = ACTIVE,
    val tokenBudget: Int? = null,
    val tokensUsed: Long = 0L,
    val timeUsedSeconds: Long = 0L,
    /** Consecutive goal turns that produced no progress. Codex's blocked audit threshold. */
    val noProgressTurns: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val isActive: Boolean get() = status == ACTIVE
    val isTerminal: Boolean get() = status == COMPLETE || status == BUDGET_LIMITED || status == USAGE_LIMITED

    /** Codex's remaining_tokens: "unbounded" when no budget is set, never negative. */
    fun remainingTokens(): Long? = tokenBudget?.let { (it.toLong() - tokensUsed).coerceAtLeast(0L) }

    fun spentFraction(): Float =
        tokenBudget?.takeIf { it > 0 }?.let { (tokensUsed.toFloat() / it.toFloat()).coerceIn(0f, 1f) } ?: 0f

    companion object {
        const val ACTIVE = "active"
        const val PAUSED = "paused"
        const val BLOCKED = "blocked"
        const val USAGE_LIMITED = "usage_limited"
        const val BUDGET_LIMITED = "budget_limited"
        const val COMPLETE = "complete"

        /** Codex's MAX_THREAD_GOAL_OBJECTIVE_CHARS. */
        const val MAX_OBJECTIVE_CHARS = 4_000

        /** Codex's blocked audit: the same blocking condition on three consecutive goal turns. */
        const val BLOCKED_AUDIT_TURNS = 3

        val ALL: List<String> =
            listOf(ACTIVE, PAUSED, BLOCKED, USAGE_LIMITED, BUDGET_LIMITED, COMPLETE)

        /** Accepts Codex's wire names and the older free-form words, so nothing saved is lost. */
        fun normalise(raw: String): String {
            val v = raw.trim().lowercase().replace('-', '_').replace(' ', '_')
            return when {
                v.isEmpty() -> ACTIVE
                ALL.contains(v) -> v
                v == "running" || v == "open" || v == "in_progress" -> ACTIVE
                v == "done" || v == "finished" || v == "achieved" -> COMPLETE
                v == "stopped" || v == "on_hold" -> PAUSED
                v == "stuck" || v == "impasse" -> BLOCKED
                v == "over_budget" -> BUDGET_LIMITED
                else -> ACTIVE
            }
        }

        /**
         * Codex's continue_if_idle gate, as a pure rule: only an Active goal with a live thread and
         * tools continues; every other case clears the active goal instead of starting a turn.
         */
        fun shouldContinue(
            goal: ThreadGoal?,
            toolsAvailable: Boolean,
            liveThread: Boolean,
            deferral: Boolean = false,
        ): Boolean {
            if (!toolsAvailable || !liveThread || deferral) return false
            return goal != null && goal.isActive
        }

        /** At the budget the goal becomes budget_limited, which outranks paused (Codex's template). */
        fun withBudget(goal: ThreadGoal): ThreadGoal {
            val budget = goal.tokenBudget ?: return goal
            return if (goal.tokensUsed >= budget && goal.status == ACTIVE) {
                goal.copy(status = BUDGET_LIMITED)
            } else {
                goal
            }
        }

        /**
         * One goal turn ended. A turn that ran no tool produced no progress, and the same brake
         * Codex's blocked audit uses applies: three consecutive no-progress turns means the goal is
         * blocked rather than continuing forever. A turn that did work resets the run.
         */
        fun afterTurn(goal: ThreadGoal, madeProgress: Boolean): ThreadGoal {
            val next = if (madeProgress) goal.copy(noProgressTurns = 0)
            else goal.copy(noProgressTurns = goal.noProgressTurns + 1)
            return if (next.noProgressTurns >= BLOCKED_AUDIT_TURNS && next.status == ACTIVE) {
                next.copy(status = BLOCKED)
            } else {
                next
            }
        }

        /**
         * The model's update_goal, in Codex's shape: complete, paused and blocked only. A pause the
         * model chose on its own is refused (Codex: "never pause on your own initiative"), and a
         * blocked claim is refused until the same condition has repeated for the audit threshold.
         */
        fun update(goal: ThreadGoal, requested: String, userAskedToPause: Boolean = false): Pair<ThreadGoal, String?> {
            return when (val want = normalise(requested)) {
                ACTIVE -> goal.copy(status = ACTIVE) to null
                COMPLETE -> goal.copy(status = COMPLETE) to null
                PAUSED ->
                    if (userAskedToPause) goal.copy(status = PAUSED) to null
                    else goal to "A goal is paused only when the owner asks for it, not on your own initiative."
                BLOCKED ->
                    if (goal.noProgressTurns >= BLOCKED_AUDIT_TURNS) goal.copy(status = BLOCKED) to null
                    else goal to "Not blocked yet: the same blocking condition has to repeat for " +
                        BLOCKED_AUDIT_TURNS + " consecutive goal turns (" + goal.noProgressTurns +
                        " so far). Keep the goal active, do the next thing that can be done, or say " +
                        "what is in the way."
                BUDGET_LIMITED, USAGE_LIMITED -> goal to "That status is set by the budget, not by you."
                else -> goal to "Unknown goal status: " + want
            }
        }
    }
}
