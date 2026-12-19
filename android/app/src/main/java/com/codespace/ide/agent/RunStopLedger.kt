package com.codespace.ide.agent

/**
 * C3 (2026-12-19): a run stopped ON PURPOSE is not a completion.
 *
 * Cancelling the run's coroutine surfaces as a Throwable, so the same handler that reports a crash
 * would report "command finished" for a command the model or the owner had just stopped. VS Code
 * solves this with a killedByTool flag on the execution and suppresses the exited message for it
 * (src/vs/workbench/contrib/terminalContrib/chatAgentTools/browser/tools/runInTerminalTool.ts).
 *
 * This is that flag: [mark] when a stop is deliberate, [consume] in the failure path. Consuming
 * forgets the mark, so a second, unrelated death of the same id can still be reported.
 */
internal object RunStopLedger {

    private val stopped = java.util.Collections.synchronizedSet(HashSet<Long>())

    fun mark(runId: Long) {
        stopped.add(runId)
    }

    /** True when this run was stopped deliberately, and the mark is used up. */
    fun consume(runId: Long): Boolean = stopped.remove(runId)

    fun clear() = stopped.clear()
}
