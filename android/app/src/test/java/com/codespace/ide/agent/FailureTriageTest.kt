package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F2 (2026-12-19). The owner's complaint was a failed install that the copilot answered by killing
 * the terminal. The class of a failure is what decides the next route, so it is pinned here.
 */
class FailureTriageTest {

    @Test
    fun aMissingToolIsNotAFailedCommand() {
        val v = FailureTriage.classify("sh: 1: rea: not found", 127)
        assertEquals(FailureTriage.Kind.MISSING_TOOL, v.kind)
        assertTrue(v.next.contains("command -v"))
    }

    @Test
    fun missingToolWinsOverMissingFile() {
        // "not found" appears in both; the tool case must win because its next step differs.
        val v = FailureTriage.classify("bash: npm: command not found", 127)
        assertEquals(FailureTriage.Kind.MISSING_TOOL, v.kind)
    }

    @Test
    fun anEngineMismatchSaysTheVersionIsWrong() {
        val v = FailureTriage.classify(
            "npm ERR! code EBADENGINE\nnpm ERR! notsup Required: {\"node\":\"^22.19.0\"}\nnpm ERR! notsup Actual: {\"node\":\"20.19.5\"}",
            1,
        )
        assertEquals(FailureTriage.Kind.VERSION, v.kind)
        assertTrue(v.next.contains("version"))
    }

    @Test
    fun eachClassHasItsOwnNextRoute() {
        val cases = mapOf(
            "npm ERR! code EACCES\npermission denied, mkdir '/usr/lib/node_modules/x'" to FailureTriage.Kind.PERMISSION,
            "npm ERR! code ENOTFOUND\nrequest to https://registry.npmjs.org failed" to FailureTriage.Kind.NETWORK,
            "write error: No space left on device" to FailureTriage.Kind.DISK,
            "Error: listen EADDRINUSE: address already in use :::3000" to FailureTriage.Kind.PORT,
            "npm ERR! code ERESOLVE\nERESOLVE could not resolve" to FailureTriage.Kind.DEPENDENCY,
            "HTTP 401 Unauthorized" to FailureTriage.Kind.AUTH,
            "Killed" to FailureTriage.Kind.KILLED,
            "ls: cannot access 'src': No such file or directory" to FailureTriage.Kind.NOT_FOUND,
        )
        for ((output, kind) in cases) {
            assertEquals(output, kind, FailureTriage.classify(output, 1).kind)
        }
    }

    @Test
    fun aSuccessfulCommandGetsNoLecture() {
        assertNull(FailureTriage.explain("all good\nExit code 0\nadded 3 packages"))
        assertNull(FailureTriage.explain("(command completed, no output)"))
        assertNull(FailureTriage.explain(null))
    }

    @Test
    fun aFailedCommandGetsTheClassAndTheNextRoute() {
        val block = FailureTriage.explain("Exit code 127\nsh: 1: rea: not found")
        assertNotNull(block)
        block!!
        assertTrue(block.startsWith("Failure class: the tool is not installed"))
        assertTrue(block.contains("Next:"))
        assertTrue(block.endsWith("Do not repeat this command unchanged."))
    }

    @Test
    fun aTimeoutIsNotMistakenForAFailure() {
        // The rendered timeout keeps its output and states no exit code, so it must not be triaged
        // as a failure: it is still running, which is a different fact.
        assertNull(FailureTriage.explain("Stopped after it did not finish\nOutput so far:\nstill going"))
        assertNull(FailureTriage.exitCodeOf("Output so far:\nwarning: exit code unknown"))
    }

    @Test
    fun theExitCodeIsReadFromTheRenderedResult() {
        assertEquals(2, FailureTriage.exitCodeOf("Exit code 2\nsomething"))
        assertEquals(1, FailureTriage.exitCodeOf("line one\nExit code 1\nmore"))
        assertNull(FailureTriage.exitCodeOf("no code here"))
    }
}
