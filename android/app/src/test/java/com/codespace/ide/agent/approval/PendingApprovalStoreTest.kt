package com.codespace.ide.agent.approval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 2026-12-06 - item 10: a pending approval survives the process, and the record never claims a
 * decision that was not made.
 *
 * The *In half takes a directory, so these rules are proved on the JVM with no Context and no
 * new dependency.
 */
class PendingApprovalStoreTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun dir(): File = tmp.newFolder()

    @Test
    fun aRecordedCardComesBackAfterARestart() {
        val d = dir()
        PendingApprovalStore.recordIn(d, "run_command", "run_command: ./gradlew test", 1_000L)
        val back = PendingApprovalStore.loadIn(d, now = 2_000L)
        assertNotNull("the pending card must survive a process death", back)
        assertEquals("run_command", back!!.toolName)
        assertTrue(back.argsSummary.contains("gradlew"))
        assertEquals(1_000L, back.requestedAt)
    }

    @Test
    fun settlingTheCardLeavesNothingBehind() {
        val d = dir()
        PendingApprovalStore.recordIn(d, "write_file", "write_file: src/A.kt", 1_000L)
        PendingApprovalStore.clearIn(d)
        assertNull("an answered card is not a pending one", PendingApprovalStore.loadIn(d, 2_000L))
    }

    @Test
    fun anOldRecordIsHistoryNotALiveQuestion() {
        val d = dir()
        PendingApprovalStore.recordIn(d, "run_command", "ls", 1_000L)
        val stale = PendingApprovalStore.loadIn(d, now = 1_000L + PendingApprovalStore.MAX_AGE_MS + 1)
        assertNull("a day-old card must not be presented as still waiting", stale)
    }

    @Test
    fun aCorruptRecordIsTreatedAsAbsentRatherThanGuessed() {
        val d = dir()
        File(d, PendingApprovalStore.FILE_NAME).writeText("not a record at all")
        assertNull(PendingApprovalStore.loadIn(d, 2_000L))
    }

    @Test
    fun anEmptyDirectoryIsNotAPendingCard() {
        assertNull(PendingApprovalStore.loadIn(dir(), 2_000L))
    }

    @Test
    fun newlinesAndPipesCannotBreakTheRecord() {
        val d = dir()
        PendingApprovalStore.recordIn(d, "write_file", "line one\nline two | with a pipe", 1_000L)
        val back = PendingApprovalStore.loadIn(d, 2_000L)
        assertNotNull(back)
        assertFalse("it stays one line", back!!.argsSummary.contains("\n"))
        assertTrue(back.argsSummary.contains("line one"))
        assertEquals("the tool survives the flattening", "write_file", back.toolName)
    }

    @Test
    fun theSentenceSaysNothingRanAndNeverClaimsADecision() {
        val p = PendingApprovalStore.Pending("run_command", "run_command: rm -rf build", 1_000L)
        val text = PendingApprovalStore.describe(p)
        assertTrue("it names the tool", text.contains("run_command"))
        assertTrue("it says nothing ran", text.contains("Nothing was run"))
        assertFalse("it does not claim a refusal", text.contains("declined"))
        assertFalse("it does not claim a grant", text.contains("approved"))
    }
}
