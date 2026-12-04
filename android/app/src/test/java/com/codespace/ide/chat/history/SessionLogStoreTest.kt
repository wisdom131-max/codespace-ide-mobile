package com.codespace.ide.chat.history

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * OWNER ITEM (2026-12-04): a finished session reads back as a narrative - the words that were said
 * plus the NAMES of the tools that ran, never their output.
 */
class SessionLogStoreTest {

    private fun root(): File = java.nio.file.Files.createTempDirectory("sessionlog").toFile()

    @Test
    fun anExchangeIsWrittenAndReadBack() {
        val r = root()
        SessionLogStore.append(r, "p1", "s1", "fix the meter", "done, wired the key")
        val page = SessionLogStore.read(r, "p1", "s1", 1)!!
        assertTrue(page.contains("fix the meter"))
        assertTrue(page.contains("done, wired the key"))
    }

    @Test
    fun toolNamesAreKeptAndOutputsAreNot() {
        val r = root()
        SessionLogStore.append(
            r, "p1", "s1", "run the build",
            "build green", listOf("run_command", "run_command", "read_file"),
        )
        val page = SessionLogStore.read(r, "p1", "s1", 1)!!
        assertTrue(page.contains("tools: run_command, read_file"))
        assertTrue("a tool name is listed once", !page.contains("run_command, run_command"))
    }

    @Test
    fun anEmptyExchangeIsNotWritten() {
        val r = root()
        assertTrue(!SessionLogStore.append(r, "p1", "s1", "  ", ""))
        assertNull(SessionLogStore.read(r, "p1", "s1", 1))
    }

    @Test
    fun aSessionIsListedWithItsFirstLine() {
        val r = root()
        SessionLogStore.append(r, "p1", "s1", "first session", "ok")
        SessionLogStore.append(r, "p1", "s2", "second session", "ok")
        val all = SessionLogStore.list(r, "p1")
        assertTrue(all.size == 2)
        assertTrue(all.any { it.first == "s1" })
    }

    @Test
    fun projectsDoNotSeeEachOthersSessions() {
        val r = root()
        SessionLogStore.append(r, "p1", "s1", "hello", "hi")
        assertNull(SessionLogStore.read(r, "p2", "s1", 1))
    }

    @Test
    fun theLogIsBounded() {
        val r = root()
        repeat(SessionLogStore.MAX_LINES + 20) { SessionLogStore.append(r, "p1", "s1", "u$it", "a$it") }
        val page = SessionLogStore.read(r, "p1", "s1", 1)!!
        assertTrue("oldest lines are dropped, not the newest", page.contains("u" + (SessionLogStore.MAX_LINES + 19)))
    }
}
