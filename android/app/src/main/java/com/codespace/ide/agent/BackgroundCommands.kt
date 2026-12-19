package com.codespace.ide.agent

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.util.concurrent.ConcurrentHashMap

/**
 * PHASE 8a (2026-11-15): a slow command is POLLED, not killed and called a timeout.
 *
 * What was wrong: the agent's shell call blocked until the command returned. Anything longer than
 * the caller's patience came back as a failure, and a failure invites a retry - which runs the
 * same command a second time. That is the same class of mistake as re-sending a request.
 *
 * VS Code's own terminal tools hand the agent a terminal it can poll (run_in_terminal,
 * get_terminal_output, kill_terminal) rather than one blocking call expected to finish. This is
 * the same shape: the command starts immediately, the caller waits a bounded window, and past it
 * the call returns a handle for [com.codespace.ide.agent.AgentTerminalFeed] - which the existing
 * terminal_list / terminal_kill tools already read.
 *
 * B (2026-12-19, owner: "he needed to close the process ... instead of closing the right process, he
 * tried killing the terminal's process, making the terminal to show signal 9"). Three things were
 * untrue here and are fixed:
 *  - the run was still killed at 60 seconds by the executor behind this object, so a slow install
 *    died with no diagnosis and no output;
 *  - the handle told the model to stop it with terminal_kill, which only ever accepted a terminal
 *    TAB id, so following that instruction killed the whole visible terminal instead of this run;
 *  - the feed recorded a non-zero exit as DONE, and never received the exit code at all.
 */
internal object BackgroundCommands {

    /** How long a caller waits inline before being handed a handle. */
    const val INLINE_WAIT_MS = 20_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<Long, Deferred<String>>()

    /** B5: the live process per run, so a stop can reach the process and not just the coroutine. */
    private val processes = ConcurrentHashMap<Long, Process>()

    /**
     * Start the command now and return the token to poll with. The run is announced to the
     * terminal feed BEFORE exec, so it is visible while it runs instead of only afterwards.
     */
    fun start(
        context: Context,
        command: String,
        workdir: String?,
        runId: Long,
    ): Deferred<String> {
        val job = scope.async {
            try {
                // B1: no cap. The caller's inline wait is what is bounded, not the command: a slow
                // install keeps running and keeps its output instead of being killed at 60s.
                val result = com.codespace.ide.terminal.ProotInstaller.execTyped(
                    context,
                    command,
                    workdir,
                    timeoutSeconds = 0L,
                    maxLines = 2000,
                    logTag = "agent-run",
                    onProcess = { p -> processes[runId] = p },
                )
                val out = com.codespace.ide.terminal.ProotInstaller.renderResult(command, result, 0L)
                // B3/B4: the exit code reaches the feed, and a non-zero exit is FAILED, not DONE.
                // A command that failed used to be recorded as work that succeeded, which is how the
                // model was told a build passed when it had not.
                com.codespace.ide.agent.AgentTerminalFeed.finish(
                    runId,
                    out,
                    failed = !result.succeeded,
                    exitCode = result.exitCode,
                )
                // C2: the model is told, on its next request, that this finished and with what
                // exit code. Without it a backgrounded run was invisible to the model: it polled in
                // a loop or assumed failure and ran the command a second time.
                CommandNotifications.note(
                    runId = runId,
                    command = command,
                    exitCode = result.exitCode,
                    failed = !result.succeeded,
                    output = out,
                )
                com.codespace.ide.terminal.TerminalAiBridge.recordRun(command, out, workdir)
                com.codespace.ide.util.FsChangeNotifier.notifyChanged()
                out
            } catch (t: Throwable) {
                val why = t.message ?: t.toString()
                com.codespace.ide.agent.AgentTerminalFeed.finish(runId, why, failed = true)
                // A run that died without producing a result is exactly the case the model must
                // hear about: silence there reads as "still running". A run that was STOPPED on
                // purpose is the exception - reporting it as a completion would tell the model its
                // own stop was a result.
                if (!RunStopLedger.consume(runId)) {
                    CommandNotifications.note(
                        runId = runId, command = command, exitCode = null, failed = true, output = why,
                    )
                }
                throw t
            } finally {
                running.remove(runId)
                processes.remove(runId)
            }
        }
        running[runId] = job
        return job
    }

    /** True while the command handed out under this run id is still executing. */
    fun isRunning(runId: Long): Boolean = running.containsKey(runId)

    /**
     * B5: stop THIS run - the process the handle names - and nothing else.
     *
     * Returns true when a live run was stopped. The terminal tab is not touched: the owner's
     * complaint was that a polling command was stopped by killing the whole terminal, which also
     * killed everything else that terminal was doing.
     */
    fun stop(runId: Long): Boolean {
        val job = running[runId] ?: return false
        // C3: mark it before anything is cancelled, so the failure path knows this death was asked
        // for and does not report it as a finished command.
        RunStopLedger.mark(runId)
        val process = processes[runId]
        // Close input first, then terminate, then force - VS Code's order, and the reason a stop
        // reads as a stop instead of a signal 9.
        runCatching { process?.outputStream?.close() }
        runCatching { process?.destroy() }
        job.cancel()
        com.codespace.ide.agent.AgentTerminalFeed.finish(
            runId,
            "Stopped at the owner's request.",
            cancelled = true,
        )
        running.remove(runId)
        processes.remove(runId)
        return true
    }

    /** Every run still executing, newest first, so a stop can name one without a handle. */
    fun liveRuns(): List<Long> = running.keys.sortedDescending()

    /** The line the model is given instead of a false timeout. */
    fun handleText(runId: Long, sentinel: String = runId.toString()): String = TerminalHandle.stillRunning(sentinel)
}
