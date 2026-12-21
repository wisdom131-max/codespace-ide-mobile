package com.codespace.ide.agent.subagents

/**
 * G42 (2026-12-21, owner: "Cover the 4 gaps fully").
 *
 * Codex's delegation family is spawn_agent, send_input, wait_agent, list_agents, close_agent,
 * interrupt_agent, resume_agent. This app had delegate, list_subagents, stop_subagents and
 * interrupt_subagent: everything except the three that act on ONE agent after it exists -
 * send_input, close_agent and resume_agent.
 *
 * Deliberate divergence, stated plainly: a Codex child is a long-lived thread with its own
 * conversation, so send_input is delivered mid-turn. Our children are steps of one batch, so an
 * input is delivered at the next boundary - before the step starts, or on a resume if it already
 * finished. The behaviour the owner asked for ("tell that agent something", "close it", "run it
 * again") is real either way; the timing is what differs.
 *
 * Pure functions over a board, so every rule is provable without a runtime.
 */
internal object DelegationControl {

    sealed class Result {
        data class Ok(val board: DelegationScheduler.Board, val message: String) : Result()
        data class Refused(val reason: String) : Result()
    }

    /** Ids first, then exact title, then a unique title prefix - the model may know either. */
    fun find(board: DelegationScheduler.Board, ref: String): DelegationScheduler.Task? {
        val want = ref.trim()
        if (want.isEmpty()) return null
        board.task(want)?.let { return it }
        board.tasks.firstOrNull { it.id.equals(want, ignoreCase = true) }?.let { return it }
        board.tasks.firstOrNull { it.title.equals(want, ignoreCase = true) }?.let { return it }
        val prefixed = board.tasks.filter { it.title.startsWith(want, ignoreCase = true) }
        return if (prefixed.size == 1) prefixed.first() else null
    }

    private fun finished(t: DelegationScheduler.Task): Boolean =
        t.state == DelegationScheduler.State.COMPLETED ||
            t.state == DelegationScheduler.State.FAILED ||
            t.state == DelegationScheduler.State.CANCELLED

    /**
     * send_input. Refused when the agent has finished, the way Codex refuses a closed thread
     * instead of accepting a message nobody will read.
     */
    fun sendInput(
        board: DelegationScheduler.Board,
        ref: String,
        message: String,
        now: Long,
    ): Result {
        val text = message.trim()
        if (text.isEmpty()) return Result.Refused("Refused: there is no message to send.")
        val task = find(board, ref)
            ?: return Result.Refused(
                "Refused: no delegated step is called '" + ref + "'. " +
                    board.tasks.joinToString(", ") { it.id + " (" + it.title + ")" },
            )
        if (finished(task)) {
            return Result.Refused(
                "Refused: '" + task.title + "' has already " + task.state.name.lowercase() +
                    ", so nothing would read the message. Use resume_agent to run it again with it.",
            )
        }
        val applied = if (task.state == DelegationScheduler.State.QUEUED) {
            "It will be applied when that step starts."
        } else {
            "It is applied when that step is resumed, because it is already running."
        }
        val next = board.copy(
            tasks = board.tasks.map {
                if (it.id == task.id) it.copy(input = text) else it
            },
        )
        return Result.Ok(next, "Told '" + task.title + "' to: " + text + " " + applied)
    }

    /**
     * close_agent. Codex closes one agent and its children; this marks the step cancelled and every
     * step it spawned, which is the hard version of interrupt_subagent (that one lets a running step
     * finish). Refused on a step that already ended, matching Codex's error on a closed agent.
     */
    fun closeAgent(board: DelegationScheduler.Board, ref: String, now: Long): Result {
        val task = find(board, ref)
            ?: return Result.Refused(
                "Refused: no delegated step is called '" + ref + "'. " +
                    board.tasks.joinToString(", ") { it.id + " (" + it.title + ")" },
            )
        if (finished(task)) {
            return Result.Refused("Refused: '" + task.title + "' is already " + task.state.name.lowercase() + ".")
        }
        val reason = "Closed by the owner"
        val next = board.copy(
            tasks = board.tasks.map { t ->
                val isChild = t.parentId == task.id
                if ((t.id == task.id && t.isOpen) || (isChild && t.isOpen)) {
                    t.copy(state = DelegationScheduler.State.CANCELLED, note = reason, endedAt = now)
                } else {
                    t
                }
            },
        )
        val also = next.tasks.count { it.parentId == task.id && it.state == DelegationScheduler.State.CANCELLED }
        return Result.Ok(
            next,
            "Closed '" + task.title + "'" +
                (if (also > 0) " and " + also + " step(s) it started" else "") +
                ". A step already running finishes before it stops.",
        )
    }

    /**
     * resume_agent. Codex resumes a closed agent; this puts a failed or closed step back in the
     * queue. A completed step is refused, because re-running finished work silently is not a resume.
     */
    fun resumeAgent(board: DelegationScheduler.Board, ref: String, now: Long): Result {
        val task = find(board, ref)
            ?: return Result.Refused(
                "Refused: no delegated step is called '" + ref + "'. " +
                    board.tasks.joinToString(", ") { it.id + " (" + it.title + ")" },
            )
        when (task.state) {
            DelegationScheduler.State.COMPLETED ->
                return Result.Refused("Refused: '" + task.title + "' already completed.")
            DelegationScheduler.State.QUEUED, DelegationScheduler.State.RUNNING ->
                return Result.Refused("Refused: '" + task.title + "' is still working.")
            DelegationScheduler.State.BLOCKED ->
                return Result.Refused(
                    "Refused: '" + task.title + "' is waiting on another step; resume that one first.",
                )
            else -> Unit
        }
        val next = board.copy(
            tasks = board.tasks.map {
                if (it.id == task.id) {
                    it.copy(
                        state = DelegationScheduler.State.QUEUED,
                        startedAt = null,
                        endedAt = null,
                        note = "Resumed by the owner",
                        verified = false,
                    )
                } else {
                    it
                }
            },
        )
        return Result.Ok(next, "Resumed '" + task.title + "'.")
    }
}
