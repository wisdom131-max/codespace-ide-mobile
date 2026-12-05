package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * READ-BEFORE-WRITE (2026-12-05).
 *
 * Source: Harness Engineering 101 `src/harness/harness.py:157`, which keeps "path -> mtime when the
 * model last read it" and refuses an edit whose file moved since. The rules tested here are VN
 * Code's adaptation: never-read is allowed (exact-match edits refuse themselves, and creation must
 * stay possible), while a read file that changed is refused until it is read again.
 */
class ReadBeforeWriteTest {

    private val path = "/tmp/vncode-read-before-write/a.kt"

    @After
    fun clean() = ReadBeforeWrite.clear()

    @Test
    fun aFileThatWasNeverReadIsNotRefused() {
        ReadBeforeWrite.clear()
        // Creation and blind edits stay possible; nothing is known, so nothing is claimed.
        assertNull(ReadBeforeWrite.refusal(path, currentMtime = 5_000L, exists = true))
    }

    @Test
    fun aReadFileThatDidNotChangeIsWritable() {
        ReadBeforeWrite.clear()
        ReadBeforeWrite.record(path, 1_000L)
        assertNull(ReadBeforeWrite.refusal(path, currentMtime = 1_000L, exists = true))
    }

    @Test
    fun aReadFileThatChangedOnDiskIsRefused() {
        ReadBeforeWrite.clear()
        ReadBeforeWrite.record(path, 1_000L)
        val refusal = ReadBeforeWrite.refusal(path, currentMtime = 2_000L, exists = true)
        assertNotNull("an unseen external change must not be overwritten", refusal)
        assertEquals(true, refusal!!.startsWith("Refused:"))
        assertEquals(true, refusal.contains("changed on disk"))
        assertEquals("the refusal must say what to do", true, refusal.contains("Read it again"))
    }

    @Test
    fun aFileDeletedSinceTheReadIsNotARefusal() {
        ReadBeforeWrite.clear()
        ReadBeforeWrite.record(path, 1_000L)
        // It no longer exists, so there is no unseen change to destroy.
        assertNull(ReadBeforeWrite.refusal(path, currentMtime = 9_999L, exists = false))
    }

    @Test
    fun readingAgainClearsTheRefusal() {
        ReadBeforeWrite.clear()
        ReadBeforeWrite.record(path, 1_000L)
        assertNotNull(ReadBeforeWrite.refusal(path, 2_000L, true))
        ReadBeforeWrite.record(path, 2_000L)
        assertNull("the model did what it was told, so the write is allowed", ReadBeforeWrite.refusal(path, 2_000L, true))
    }

    @Test
    fun aWriteMovesTheRecordSoASecondWriteIsAllowed() {
        ReadBeforeWrite.clear()
        ReadBeforeWrite.record(path, 1_000L)
        // writeFile records the new mtime after writing; simulate that outcome.
        ReadBeforeWrite.record(path, 3_000L)
        assertNull(ReadBeforeWrite.refusal(path, 3_000L, true))
    }

    @Test
    fun anOlderMtimeNeverRefuses() {
        ReadBeforeWrite.clear()
        ReadBeforeWrite.record(path, 5_000L)
        assertNull("clock skew backwards must not block work", ReadBeforeWrite.refusal(path, 4_000L, true))
    }

    @Test
    fun aBlankPathIsIgnored() {
        ReadBeforeWrite.clear()
        ReadBeforeWrite.record("", 1_000L)
        assertNull(ReadBeforeWrite.recordedMtime(""))
    }

    @Test
    fun theLedgerIsBounded() {
        ReadBeforeWrite.clear()
        repeat(600) { ReadBeforeWrite.record("/tmp/f$it", it.toLong() + 1) }
        // Oldest entries are dropped, so the map cannot grow without limit on a long session.
        assertNull(ReadBeforeWrite.recordedMtime("/tmp/f0"))
        assertNotNull(ReadBeforeWrite.recordedMtime("/tmp/f599"))
    }
}
