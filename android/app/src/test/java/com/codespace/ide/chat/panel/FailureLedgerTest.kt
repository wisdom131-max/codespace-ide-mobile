package com.codespace.ide.chat.panel

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): a failure must survive the turn that saw it, so a later turn cannot re-issue
 * the same call and report the retry as progress. These cases pin the block, the counting and the
 * redaction.
 */
class FailureLedgerTest {

    @After
    fun cleanUp() {
        FailureLedger.clear()
    }

    @Test
    fun aCleanSessionAddsNothingToThePrompt() {
        assertEquals("", FailureLedger.digest())
    }

    @Test
    fun aFailureIsNamedWithItsCause() {
        FailureLedger.record("run_command", "exit code 127: command not found")
        val digest = FailureLedger.digest()
        assertTrue(digest.contains("WHAT ALREADY FAILED"))
        assertTrue(digest.contains("run_command: exit code 127"))
        assertTrue("the rule must forbid a silent retry", digest.contains("do not re-issue it unchanged"))
    }

    @Test
    fun theSameFailureIsCountedNotDuplicated() {
        FailureLedger.record("read_file", "no such file")
        FailureLedger.record("read_file", "no such file")
        FailureLedger.record("read_file", "no such file")
        val digest = FailureLedger.digest()
        assertEquals("one row, counted", 1, digest.lines().count { it.startsWith("- read_file") })
        assertTrue("the count must be visible", digest.contains("(3 attempts)"))
        assertEquals(3, FailureLedger.attempts("read_file", "no such file"))
    }

    @Test
    fun aDifferentCauseIsADifferentRow() {
        FailureLedger.record("read_file", "no such file")
        FailureLedger.record("read_file", "permission denied")
        assertEquals(2, FailureLedger.digest().lines().count { it.startsWith("- read_file") })
    }

    @Test
    fun credentialsNeverReachThePrompt() {
        FailureLedger.record("use_connector", "Authorization: Bearer abcdef1234567890 rejected")
        FailureLedger.record("use_connector", "token=ghp_abcdefgh12345678 rejected")
        FailureLedger.record("use_connector", "login failed for ijeziewisdom5@gmail.com")
        val digest = FailureLedger.digest()
        assertFalse(digest.contains("abcdef1234567890"))
        assertFalse(digest.contains("ghp_abcdefgh12345678"))
        assertFalse(digest.contains("ijeziewisdom5@gmail.com"))
        assertTrue(digest.contains("[redacted]"))
    }

    @Test
    fun clearingEndsTheSessionMemory() {
        FailureLedger.record("git_commit_push", "no upstream branch")
        FailureLedger.clear()
        assertEquals("", FailureLedger.digest())
    }

    @Test
    fun theCauseIsCapped() {
        FailureLedger.record("run_command", "x".repeat(400))
        val row = FailureLedger.digest().lines().first { it.startsWith("- run_command") }
        assertTrue("a long cause must not flood the prompt", row.length < 160)
    }
}
