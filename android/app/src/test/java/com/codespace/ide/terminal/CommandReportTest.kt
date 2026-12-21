package com.codespace.ide.terminal

import com.codespace.ide.chat.provider.ToolRunJournal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B2/B3/B4 (2026-12-19). Owner: "it should know if a work is completed before it can continue",
 * and "several times the terminal says the work is done ... it just says the work is not done".
 *
 * Two questions are pinned here: what a finished command SAYS, and whether the app treats a
 * non-zero exit as success.
 */
class CommandReportTest {

    private fun ok(out: String) = ProotResult(out, exitCode = 0, timedOut = false, truncated = false, launchError = null)

    @Test
    fun aTimeoutKeepsTheOutputItAlreadyProduced() {
        val r = ProotResult("npm ERR! EACCES", exitCode = null, timedOut = true, truncated = false, launchError = null)
        val line = CommandReport.render("npm install", r, 60)
        assertTrue(line.contains("Timed out after 60s"))
        assertTrue("the reason it failed must survive", line.contains("npm ERR! EACCES"))
    }

    @Test
    fun aTimeoutWithNoOutputIsNotPaddedWithAnEmptySection() {
        val r = ProotResult("", exitCode = null, timedOut = true, truncated = false, launchError = null)
        val line = CommandReport.render("sleep 999", r, 60)
        assertTrue(line.endsWith("sleep 999"))
    }

    @Test
    fun aNonZeroExitNamesTheCodeAndTheOutput() {
        val r = ProotResult("Cannot find module 'x'", exitCode = 1, timedOut = false, truncated = false, launchError = null)
        assertEquals("Exit code 1\nCannot find module 'x'", CommandReport.render("node x.js", r, 60))
    }

    @Test
    fun aCleanExitWithNoOutputSaysSo() {
        assertEquals("(command completed, no output)", CommandReport.render("true", ok("  "), 60))
    }

    @Test
    fun aNonZeroExitIsJournalledAsAFailure() {
        assertEquals(
            ToolRunJournal.Step.FAILED,
            ToolRunJournal.classify("Exit code 127\nbash: rea: command not found"),
        )
    }

    @Test
    fun aZeroExitIsStillASuccess() {
        assertEquals(ToolRunJournal.Step.OK, ToolRunJournal.classify("Exit code 0\nall good"))
        assertEquals(ToolRunJournal.Step.OK, ToolRunJournal.classify("build finished"))
    }

    // ── G28 (2026-12-21): Codex's "Wall time" line ─────────────────────────────────────────────

    @Test
    fun aMeasuredFailureSaysHowLongItRan() {
        val r = ProotResult(
            stdout = "boom", exitCode = 1, timedOut = false, truncated = false,
            launchError = null, durationMs = 12_400L,
        )
        assertEquals("Exit code 1\nWall time: 12.4 seconds\nboom", CommandReport.render("x", r, 60))
    }

    @Test
    fun anUnmeasuredRunGetsNoWallTimeLineRatherThanAZero() {
        val r = ProotResult(
            stdout = "boom", exitCode = 1, timedOut = false, truncated = false,
            launchError = null, durationMs = 0L,
        )
        assertEquals("Exit code 1\nboom", CommandReport.render("x", r, 60))
    }

    @Test
    fun aTimeoutSaysHowLongItRanBeforeItWasStopped() {
        val r = ProotResult(
            stdout = "still going", exitCode = null, timedOut = true, truncated = false,
            launchError = null, durationMs = 60_000L,
        )
        assertEquals(
            "Timed out after 60s running: x\nWall time: 60.0 seconds\nOutput so far:\nstill going",
            CommandReport.render("x", r, 60),
        )
    }
}
