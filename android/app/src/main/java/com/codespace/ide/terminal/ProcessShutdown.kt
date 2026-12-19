package com.codespace.ide.terminal

import java.util.concurrent.TimeUnit

/**
 * T5 (2026-12-19, owner: "do 1,2,3 in the sequence you recommended").
 *
 * How a child process is asked to leave. VS Code's MCP shutdown, read from source
 * (`extHostMcpNode.ts`): close the transport's input, wait for the process to exit, send SIGTERM,
 * wait again, and only then SIGKILL.
 *
 * The order is the whole point. A server killed outright never flushes what it was doing, and a
 * language server killed that way leaves its lock behind for the next start. This app called
 * `destroyForcibly()` first, everywhere, which is the one order that guarantees the worst outcome.
 *
 * The waits are bounded so a wedged child cannot hold a shutdown open, and the whole sequence can
 * run off the calling thread so a stop never blocks the UI.
 */
internal object ProcessShutdown {

    /** How long each step is given. Two steps, so a stop costs at most about a second. */
    const val GRACE_MS = 500L

    /**
     * Ask, then insist. [closeInput] is the protocol's own exit signal and is always tried first;
     * a process that exits on it is never signalled at all.
     */
    fun gently(process: Process, closeInput: (() -> Unit)? = null, graceMs: Long = GRACE_MS) {
        closeInput?.let { runCatching { it() } }
        if (exited(process, graceMs)) return
        runCatching { process.destroy() }
        if (exited(process, graceMs)) return
        runCatching { process.destroyForcibly() }
        exited(process, graceMs)
    }

    /** The same sequence on its own thread, for a caller that must not block (a UI stop). */
    fun gentlyAsync(process: Process, closeInput: (() -> Unit)? = null, graceMs: Long = GRACE_MS) {
        Thread({ gently(process, closeInput, graceMs) }, "gentle-stop").apply { isDaemon = true }.start()
    }

    private fun exited(process: Process, ms: Long): Boolean =
        runCatching { process.waitFor(ms, TimeUnit.MILLISECONDS) }.getOrDefault(false)
}
