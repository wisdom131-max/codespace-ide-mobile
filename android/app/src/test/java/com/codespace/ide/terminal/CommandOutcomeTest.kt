package com.codespace.ide.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G26 (2026-12-21): what an exit code MEANS, in Codex's own conventions.
 *
 * Verified against codex-rs/core/src/exec.rs: SIGKILL_CODE = 9, EXIT_CODE_SIGNAL_BASE = 128,
 * EXEC_TIMEOUT_EXIT_CODE = 124, and a signal death raised as SandboxErr::Signal(n) with the Display
 * "command was killed by a signal". The owner asked specifically about "exit code 9": the shell
 * reports a SIGKILL as 137, and before this the result said only the number.
 */
class CommandOutcomeTest {

    @Test
    fun aKillIsNamedRatherThanJustNumbered() {
        assertEquals("killed by signal 9, SIGKILL", CommandOutcome.meaning(137))
        assertEquals("killed by signal 15, SIGTERM", CommandOutcome.meaning(143))
        assertEquals("killed by signal 11, SIGSEGV", CommandOutcome.meaning(139))
    }

    @Test
    fun theConventionalCodesAreNamed() {
        assertEquals("timed out", CommandOutcome.meaning(124))
        assertEquals("command not found", CommandOutcome.meaning(127))
        assertEquals("not executable", CommandOutcome.meaning(126))
    }

    @Test
    fun anOrdinaryFailureIsNotGlossed() {
        // Exit code 1 is the program's own decision. Naming it would put words in its mouth.
        assertNull(CommandOutcome.meaning(1))
        assertNull(CommandOutcome.meaning(2))
        assertNull(CommandOutcome.meaning(128))
    }

    @Test
    fun anUnnamedSignalStillSaysWhatHappened() {
        assertEquals("killed by signal 34", CommandOutcome.meaning(162))
    }

    @Test
    fun theNumberStaysFirstSoEveryReaderStillParsesIt() {
        assertEquals("Exit code 137 (killed by signal 9, SIGKILL)", CommandOutcome.exitLine(137))
        assertEquals("Exit code 1", CommandOutcome.exitLine(1))
        assertEquals("exit 137 (killed by signal 9, SIGKILL)", CommandOutcome.short(137))
        assertEquals("exit 2", CommandOutcome.short(2))
    }

    @Test
    fun wasKilledSeparatesAKillFromAChoice() {
        assertTrue(CommandOutcome.wasKilled(137))
        assertTrue(CommandOutcome.wasKilled(143))
        assertFalse(CommandOutcome.wasKilled(1))
        assertFalse(CommandOutcome.wasKilled(128))
        assertFalse(CommandOutcome.wasKilled(0))
    }

    @Test
    fun wallTimeIsOneDecimal() {
        assertEquals("12.4 seconds", CommandOutcome.wallTime(12_400))
        assertEquals("0.0 seconds", CommandOutcome.wallTime(0))
        assertEquals("60.0 seconds", CommandOutcome.wallTime(60_000))
    }

    @Test
    fun theRenderedResultCarriesTheGlossAndStillParses() {
        val r = ProotResult(stdout = "Killed", exitCode = 137, timedOut = false, truncated = false, launchError = null)
        val rendered = CommandReport.render("npm run build", r, 60)
        assertEquals("Exit code 137 (killed by signal 9, SIGKILL)\nKilled", rendered)
        // The triage reader must still find 137 past the gloss.
        assertEquals(137, com.codespace.ide.agent.FailureTriage.exitCodeOf(rendered))
        val verdict = com.codespace.ide.agent.FailureTriage.classify(rendered, 137)
        assertEquals(com.codespace.ide.agent.FailureTriage.Kind.KILLED, verdict.kind)
    }
}
