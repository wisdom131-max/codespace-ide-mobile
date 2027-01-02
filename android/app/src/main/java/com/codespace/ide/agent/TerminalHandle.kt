package com.codespace.ide.agent

/**
 * PHASE 8a: the wording and the rule for a command that outlives its inline window.
 *
 * Kept pure and separate from the coroutine machinery so the promise the model reads is testable:
 * it must say the command is STILL RUNNING, name how to poll, and must never suggest running it
 * again.
 */
internal object TerminalHandle {

    fun stillRunning(handle: String): String =
        "Still running and has printed nothing for " + (BackgroundCommands.IDLE_SILENCE_MS / 1000) +
            "s, so I stopped waiting on it. Nothing has failed " +
            "and the command was NOT stopped. You will be told when it finishes and with what exit " +
            "code, and command_output with run_id " + handle + " returns everything it has printed so " +
            "far and waits for more (yield_time_ms). Stop THAT RUN with terminal_kill using id " +
            handle + ". This " +
            "stops the run, not the terminal: never kill a terminal to stop a command. Do not start " +
            "it again."

    /**
     * B1: true when the run has been silent long enough to hand back a handle. There is no total
     * wait any more, so this takes silence, not elapsed time.
     */
    fun shouldHandOff(silentMs: Long): Boolean = silentMs >= BackgroundCommands.IDLE_SILENCE_MS
}
