package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OWNER ITEM (2026-12-04): a large tool result lives on disk and a digest takes its place in the
 * prompt. The point is that nothing is destroyed: the whole text is still readable by id.
 */
class ToolOutputArchiveTest {

    private fun root(): File = java.nio.file.Files.createTempDirectory("toolout").toFile()

    @Test
    fun aSmallResultIsNotArchived() {
        assertNull(ToolOutputArchive.archive(root(), "s1", "read_file", "short"))
    }

    @Test
    fun aLargeResultIsArchivedAndReadableInFull() {
        val r = root()
        val big = "x".repeat(ToolOutputArchive.THRESHOLD + 500)
        val id = ToolOutputArchive.archive(r, "s1", "read_file", big)
        assertNotNull(id)
        val back = ToolOutputArchive.read(r, "s1", id!!, 0, big.length + 10)!!
        assertTrue(back.contains(big.take(200)))
        assertTrue("the reader is told how much exists", back.contains(big.length.toString()))
    }

    @Test
    fun pagingTellsTheModelHowToContinue() {
        val r = root()
        val big = "y".repeat(9_000)
        val id = ToolOutputArchive.archive(r, "s1", "run_command", big)!!
        val first = ToolOutputArchive.read(r, "s1", id, 0, 4_000)!!
        assertTrue(first.contains("offset=4000"))
        val last = ToolOutputArchive.read(r, "s1", id, 8_000, 4_000)!!
        assertTrue(last.contains("End of output"))
    }

    @Test
    fun theDigestNamesTheIdAndTheSize() {
        val d = ToolOutputArchive.digest("abc-1", 5_000, "read_file")
        assertTrue(d.contains("5000"))
        assertTrue(d.contains("read_file"))
        assertTrue(d.contains("recall_output"))
        assertTrue(d.contains("abc-1"))
    }

    @Test
    fun aRecallToolIsNeverArchivedAgain() {
        val r = root()
        val big = "z".repeat(5_000)
        assertNull("archiving a recall would be a loop",
            ToolOutputArchive.archive(r, "s1", "recall_output", big))
    }

    @Test
    fun aPathTraversalIdIsRefused() {
        val r = root()
        ToolOutputArchive.archive(r, "s1", "read_file", "q".repeat(5_000))
        assertNull(ToolOutputArchive.read(r, "s1", "../../etc/passwd"))
    }

    @Test
    fun sessionsDoNotSeeEachOthersArchive() {
        val r = root()
        val id = ToolOutputArchive.archive(r, "s1", "read_file", "a".repeat(5_000))!!
        assertNull(ToolOutputArchive.read(r, "s2", id))
    }
}
