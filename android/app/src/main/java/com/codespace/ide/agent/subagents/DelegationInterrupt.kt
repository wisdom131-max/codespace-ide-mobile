package com.codespace.ide.agent.subagents

import java.util.concurrent.ConcurrentHashMap

/**
 * G27 (2026-12-21). Owner: "fill all the gaps fully ... check the delegate part again on codex side".
 *
 * Codex has `interrupt_agent`, which aborts ONE agent's turn while the others keep going; this app
 * could only stop the whole batch (DelegationCancel), so a five-step delegation where one step went
 * wrong had two choices: let it finish or lose all five. Verified in Codex's source: the child's
 * status is derived from its own events and an interrupted child ends as `AgentStatus::Interrupted`
 * (core/src/agent/status.rs), which is exactly the state this mirrors.
 *
 * Cooperative, like the batch stop: a step already inside `execute` finishes, because killing a write
 * half-way is worse than finishing it. A step that has not started is marked cancelled and never
 * runs. A step that was already running when the interrupt arrived is recorded as interrupted, so the
 * parent's report never claims it stopped cleanly.
 */
object DelegationInterrupt {

    private val interrupted = ConcurrentHashMap<String, String>()

    /** Ask one delegated task to stop at the next safe point. */
    fun request(taskId: String, why: String = "the owner interrupted it") {
        if (taskId.isNotBlank()) interrupted[taskId] = why
    }

    /** True when this task was asked to stop. */
    fun isInterrupted(taskId: String): Boolean = interrupted.containsKey(taskId)

    /** Why it was interrupted, for the report. Never a guess. */
    fun reasonFor(taskId: String): String =
        interrupted[taskId] ?: "the owner interrupted it"

    /** Every task asked to stop, in the order they were asked. */
    fun ids(): List<String> = interrupted.keys.toList()

    /** A new batch starts with no stale interrupts. */
    fun clear() = interrupted.clear()
}
