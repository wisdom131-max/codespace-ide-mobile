package com.codespace.ide.chat.provider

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
 * 2026-12-06 - Hard item 18: the journal answers "where did it stop", and the answer never invites a
 * blind repeat.
 */
class ToolRunJournalTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun dir(): File = tmp.newFolder()

    private fun rec(
        index: Int,
        step: ToolRunJournal.Step,
        turn: String = "t1",
        callId: String = "c$index",
        tool: String = "write_file",
    ) = ToolRunJournal.Record(turn, index, callId, tool, step, 1_000L + index)

    @Test
    fun aStepIsWrittenBeforeItRunsAndAgainWhenItReturns() {
        val d = dir()
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.STARTED))
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.OK))
        val all = ToolRunJournal.loadIn(d)
        assertEquals("one call, one record: the last word wins", 1, all.size)
        assertEquals(ToolRunJournal.Step.OK, all.single().step)
    }

    @Test
    fun aStepLeftStartedIsTheAnswerToWhereItStopped() {
        val d = dir()
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.OK))
        ToolRunJournal.appendIn(d, rec(1, ToolRunJournal.Step.STARTED))
        val unfinished = ToolRunJournal.unfinishedIn(d)
        assertNotNull("a call that never came back must be reported", unfinished)
        assertEquals(1, unfinished!!.index)
    }

    @Test
    fun anUnsureStepIsAlsoUnfinished() {
        val d = dir()
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.UNCERTAIN))
        assertEquals(ToolRunJournal.Step.UNCERTAIN, ToolRunJournal.unfinishedIn(d)?.step)
    }

    @Test
    fun aFinishedTurnHasNothingUnfinished() {
        val d = dir()
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.STARTED))
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.OK))
        ToolRunJournal.appendIn(d, rec(1, ToolRunJournal.Step.STARTED))
        ToolRunJournal.appendIn(d, rec(1, ToolRunJournal.Step.FAILED))
        assertNull("a failed call still finished; only silence is unknown", ToolRunJournal.unfinishedIn(d))
    }

    @Test
    fun onlyTheNewestTurnIsJudged() {
        val d = dir()
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.STARTED, turn = "t1"))
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.OK, turn = "t2"))
        assertNull("an older half-finished turn is history, not a live question", ToolRunJournal.unfinishedIn(d))
        assertEquals("t2", ToolRunJournal.lastTurnIdIn(d))
    }

    @Test
    fun settlingAReportStopsItRepeating() {
        val d = dir()
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.STARTED))
        val found = ToolRunJournal.unfinishedIn(d)!!
        ToolRunJournal.settleIn(d, found)
        assertNull("a reported step must not be reported again on the next load", ToolRunJournal.unfinishedIn(d))
    }

    @Test
    fun theJournalKeepsTheToolButNeverTheArguments() {
        val d = dir()
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.OK, tool = "run_command"))
        val raw = File(d, ToolRunJournal.FILE_NAME).readText()
        assertTrue("the tool is kept", raw.contains("run_command"))
        assertFalse("there is no field for arguments at all", raw.contains("arguments"))
    }

    @Test
    fun theResultTextDecidesTheStep() {
        assertEquals(ToolRunJournal.Step.OK, ToolRunJournal.classify("Replaced 1 occurrence(s)"))
        assertEquals(ToolRunJournal.Step.FAILED, ToolRunJournal.classify("FAILED: no such file"))
        assertEquals(ToolRunJournal.Step.UNCERTAIN, ToolRunJournal.classify("UNSURE: the command timed out"))
        assertEquals(
            "the unsure marker is matched without case, as the rest of the app does",
            ToolRunJournal.Step.UNCERTAIN,
            ToolRunJournal.classify("unsure: the command timed out"),
        )
    }

    @Test
    fun theSentenceNeverClaimsAnOutcome() {
        val started = ToolRunJournal.describe(rec(0, ToolRunJournal.Step.STARTED, tool = "run_command"))
        assertTrue(started.contains("run_command"))
        assertTrue(started.contains("Nothing was repeated"))
        assertFalse("it does not claim success", started.contains("succeeded"))
        assertFalse("it does not claim failure", started.contains("failed to"))
    }

    @Test
    fun aCorruptJournalLineIsSkippedRatherThanGuessed() {
        val d = dir()
        ToolRunJournal.appendIn(d, rec(0, ToolRunJournal.Step.OK))
        File(d, ToolRunJournal.FILE_NAME).appendText("garbage line\n")
        assertEquals("the readable record survives", 1, ToolRunJournal.loadIn(d).size)
    }
}
