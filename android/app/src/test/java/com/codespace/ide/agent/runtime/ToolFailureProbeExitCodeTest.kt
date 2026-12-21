package com.codespace.ide.agent.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G30 (2026-12-21): found by the end-to-end simulation, not by a unit test, which is why it lasted.
 *
 * `Exit code 137 (killed by signal 9, SIGKILL)` came back as NOT a failure, because the probe read
 * only the tool layer's sentences and never the exit code. Every caller that asks "did that call
 * fail?" therefore treated a killed build exactly like a finished one.
 */
class ToolFailureProbeExitCodeTest {

    @Test
    fun aKilledCommandIsAFailure() {
        assertTrue(
            ToolFailureProbe.looksFailed(
                "Exit code 137 (killed by signal 9, SIGKILL)\nWall time: 12.4 seconds\nKilled",
            ),
        )
    }

    @Test
    fun anyNonZeroExitIsAFailure() {
        assertTrue(ToolFailureProbe.looksFailed("Exit code 1\nCannot find module 'x'"))
        assertTrue(ToolFailureProbe.looksFailed("Exit code 127 (command not found)\nbash: rea: not found"))
        assertTrue(ToolFailureProbe.looksFailed("Exit code 124 (timed out)"))
    }

    @Test
    fun aZeroExitIsNotAFailure() {
        assertFalse(ToolFailureProbe.looksFailed("Exit code 0"))
        assertFalse(ToolFailureProbe.looksFailed("BUILD SUCCESSFUL in 49s"))
    }

    @Test
    fun theVisibleTerminalSuffixCounts() {
        assertTrue(ToolFailureProbe.looksFailed("terminal t1: exit 137 (killed by signal 9, SIGKILL)"))
        assertTrue(ToolFailureProbe.looksFailed("terminal t1: exit 2"))
        assertFalse(ToolFailureProbe.looksFailed("terminal t1: exit 0"))
    }

    @Test
    fun aTimeoutIsAFailure() {
        assertTrue(ToolFailureProbe.looksFailed("Timed out after 60s running: ./gradlew test\nWall time: 60.0 seconds"))
        assertTrue(ToolFailureProbe.looksFailed("Stopped after it did not finish"))
    }

    @Test
    fun aLaunchFailureIsAFailure() {
        assertTrue(ToolFailureProbe.looksFailed("Error running command in Ubuntu rootfs: no such file"))
    }

    @Test
    fun proseThatMentionsAnExitCodeIsNotAFailure() {
        // The conservative rule this file was written for must survive: a working call that talks
        // about an exit code is not a failed call, or it gets retried and the write happens twice.
        assertFalse(ToolFailureProbe.looksFailed("The test asserts the expected exit code 1 for a bad path."))
        assertFalse(ToolFailureProbe.looksFailed("0 errors, fixed the error in line 4"))
        assertFalse(ToolFailureProbe.looksFailed("BUILD SUCCESSFUL\n1 test asserted exit code 3"))
    }

    @Test
    fun theOldSentencesStillWork() {
        assertTrue(ToolFailureProbe.looksFailed("Error executing run_command: boom"))
        assertTrue(ToolFailureProbe.looksFailed("Refused: the user declined"))
        assertTrue(ToolFailureProbe.looksFailed("   "))
    }
}
