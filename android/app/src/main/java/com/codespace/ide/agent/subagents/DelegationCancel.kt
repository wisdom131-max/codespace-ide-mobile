package com.codespace.ide.agent.subagents

/**
 * OWNER REQUEST (2026-12-04): "VN Code sub-agents must be user-invocable, stoppable and never exceed
 * the user's permissions."
 *
 * The scheduler already had CANCELLED, and `DelegationScheduler.cancel` existed with no caller, so a
 * delegated batch could not actually be stopped by anyone: the stop path existed and nothing could
 * reach it. This is the cooperative flag the running batch checks between steps.
 *
 * Cooperative, not preemptive: a step already inside `execute` finishes, because killing a write
 * half-way is worse than finishing it. The NEXT step does not start.
 */
object DelegationCancel {

    @Volatile
    private var stopped: Boolean = false

    /** Why it was stopped, so the report can say who asked and when. Never a guess. */
    @Volatile
    private var reason: String = ""

    /** True while a delegated batch is running; the stop tool uses it to answer honestly. */
    @Volatile
    var running: Boolean = false
        private set

    fun begin() {
        stopped = false
        reason = ""
        running = true
    }

    fun requestStop(why: String = "the user asked to stop") {
        reason = why
        stopped = true
    }

    fun isStopped(): Boolean = stopped

    fun stopReason(): String = reason

    /** Called when the batch ends, however it ends, so a later batch starts clean. */
    fun end() {
        running = false
        stopped = false
        reason = ""
    }
}
