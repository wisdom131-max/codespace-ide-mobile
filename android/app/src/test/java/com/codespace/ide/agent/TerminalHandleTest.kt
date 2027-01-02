package com.codespace.ide.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE 8a: a long command must come back as "still running", never as a failure.
 *
 * The old behaviour reported a timeout, the model read that as failure, and retried - which ran
 * the same command twice. The wording is therefore part of the contract, not decoration.
 */
class TerminalHandleTest {

    @Test
    fun theMessageSaysNothingFailedAndNothingStopped() {
        val msg = TerminalHandle.stillRunning("42")
        assertTrue(msg.contains("Still running"))
        assertTrue(msg.contains("Nothing has failed"))
        assertTrue(msg.contains("NOT stopped"))
    }

    @Test
    fun theMessageNamesHowToPollAndHowToStop() {
        // 2027-01-02: the hand-off used to send the model to terminal_list, which lists terminal
        // SESSIONS and never returns a run's output. It names command_output with the run id now,
        // the tool that actually answers, and the stop tool is unchanged.
        val msg = TerminalHandle.stillRunning("42")
        assertTrue("names the tool that returns the output", msg.contains("command_output"))
        assertTrue("names how to stop that run", msg.contains("terminal_kill"))
        assertTrue("names the run", msg.contains("42"))
    }

    @Test
    fun theMessageForbidsStartingItAgain() {
        assertTrue(TerminalHandle.stillRunning("1").contains("Do not start it again"))
    }

    @Test
    fun theHandOffIsDecidedBySilenceAndHasNoTotalCeiling() {
        // B1 (2026-12-19, owner: "I don't want any limits for mine"). The flat 20-second cap is gone:
        // a command that keeps printing is waited on for as long as it takes. Only silence hands the
        // run back, and the window is short enough that a quiet command does not hold the turn.
        assertTrue(BackgroundCommands.IDLE_SILENCE_MS in 5_000L..30_000L)
        assertFalse(TerminalHandle.shouldHandOff(0))
        assertFalse(TerminalHandle.shouldHandOff(BackgroundCommands.IDLE_SILENCE_MS - 1))
        assertTrue(TerminalHandle.shouldHandOff(BackgroundCommands.IDLE_SILENCE_MS))
        // Ten minutes of patient waiting is still not a hand-off: nothing measures elapsed time.
        assertFalse(TerminalHandle.shouldHandOff(0))
    }
}
