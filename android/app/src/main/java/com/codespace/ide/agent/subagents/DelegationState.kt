package com.codespace.ide.agent.subagents

/**
 * G25 (2026-12-21, owner: "for delegation I said subagents are allowed in my app ... compare ours
 * with codex and fill the gaps").
 *
 * Verified in source: Codex exposes a family of delegation tools - spawn_agent, send_input,
 * wait_agent, list_agents, close_agent, interrupt_agent (codex-rs/core/src/tools/handlers). This app
 * had two: `delegate`, which runs a batch of steps and returns when it is done, and
 * `stop_subagents`, which stops the batch between steps. There was no way to ASK what the delegated
 * work is doing while it runs, which is Codex's list_agents.
 *
 * The board lived only inside the delegate() call, so this publishes it: the executor writes the
 * current board here after every pass and clears it when the batch ends, and the read-only
 * `list_subagents` tool renders it. Nothing else reads or writes it, and it never grants anything -
 * a task shown here still went through the same mode, approval and role checks to run.
 *
 * Deliberate divergence, stated: Codex's send_input and interrupt_agent act on one long-lived agent
 * mid-turn. Our children are steps in one batch, so the per-task stop that would match them is not
 * built; stopping is still the batch-level `stop_subagents`, which lets a step in flight finish.
 */
internal object DelegationState {

    @Volatile private var board: DelegationScheduler.Board? = null
    @Volatile private var startedAt: Long = 0L

    /** Called by the executor after every pass, so the board a reader sees is the live one. */
    fun publish(next: DelegationScheduler.Board, now: Long = System.currentTimeMillis()) {
        if (board == null) startedAt = now
        board = next
    }

    fun clear() {
        board = null
        startedAt = 0L
    }

    fun current(): DelegationScheduler.Board? = board

    fun running(): Boolean = DelegationCancel.running

    /** What the model sees. Empty is said plainly, never as a blank success. */
    fun render(now: Long = System.currentTimeMillis()): String {
        val b = board ?: return "No delegated work is running, and none is left from this task."
        val elapsed = if (startedAt == 0L) 0L else (now - startedAt) / 1000L
        return buildString {
            append("Delegated work: ").append(b.tasks.size).append(" task(s), ")
            append(elapsed).append("s elapsed")
            append(if (DelegationCancel.running) ", batch still running." else ", batch finished.")
            for (t in b.tasks) {
                append("\n- ").append(t.title)
                append(" [").append(t.state.name.lowercase().replace('_', ' ')).append("]")
                if (t.roleId.isNotBlank()) append(" role: ").append(t.roleId)
                if (t.tool.isNotBlank()) append(" tool: ").append(t.tool)
                if (t.isWriter) append(" (writes)")
            }
        }
    }
}
