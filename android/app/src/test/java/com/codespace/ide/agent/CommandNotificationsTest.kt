package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C2 (2026-12-19). A command that outlives its inline window used to become invisible: the run kept
 * going, its output went to the tree, and the model never learned the exit code, so it polled in a
 * loop or ran the command again.
 *
 * VS Code injects "[Terminal <id> notification: command completed with exit code N: <command>]" into
 * the model's next request and tells it not to poll
 * (src/vs/workbench/contrib/terminalContrib/chatAgentTools/browser/tools/runInTerminalTool.ts). These
 * tests pin the same contract here.
 */
class CommandNotificationsTest {

    @After fun clean() {
        CommandNotifications.clear()
        CommandNotifications.detach()
    }

    @Test
    fun aFinishedCommandIsReportedWithItsExitCode() {
        val line = CommandNotifications.render(42, "npm install", 0, false, "added 12 packages")
        assertTrue(line.startsWith("[Terminal 42 notification: command completed with exit code 0"))
        assertTrue(line.contains("npm install"))
        assertTrue(line.contains("added 12 packages"))
    }

    @Test
    fun aFailedCommandSaysFailedNotCompleted() {
        val line = CommandNotifications.render(7, "npm run build", 2, true, "error TS2304")
        assertTrue(line.contains("command FAILED"))
        assertTrue(line.contains("exit code 2"))
    }

    @Test
    fun anUnknownExitCodeIsSaidPlainlyInsteadOfGuessed() {
        val line = CommandNotifications.render(9, "sleep 1", null, false, "")
        assertTrue(line.contains("command finished"))
        assertTrue(line.contains("exit code unknown"))
    }

    @Test
    fun onlyTheTailOfTheOutputTravels() {
        val output = (1..40).joinToString("\n") { "line " + it }
        val line = CommandNotifications.render(1, "build", 0, false, output)
        assertTrue("the last line must be there", line.contains("line 40"))
        assertFalse("the first line must be trimmed away", line.contains("line 1\n"))
        assertEquals(
            "the tail is bounded",
            CommandNotifications.TAIL_LINES,
            line.lines().count { it.startsWith("  ") },
        )
    }

    @Test
    fun theBlockIsDeliveredExactlyOnce() {
        CommandNotifications.note(1, "npm install", 0, false, "ok")
        val first = CommandNotifications.block()
        assertTrue(first.contains("npm install"))
        assertTrue(first.contains("Do NOT run any of them again"))
        assertEquals("", CommandNotifications.block())
        assertTrue(CommandNotifications.peek().isEmpty())
    }

    @Test
    fun nothingWaitingMeansNoPromptBlockAtAll() {
        assertEquals("", CommandNotifications.block())
    }

    @Test
    fun aCommandThatFinishedWhileTheAppWasClosedIsStillReported() {
        // A2 (2026-12-19, owner: "I don't want any limits for mine"). Memory-only lost exactly the
        // case a background command exists for: the owner backgrounds a long build, leaves the app,
        // and comes back. The queue is on disk, so the note survives the process.
        val dir = java.nio.file.Files.createTempDirectory("notif").toFile()
        val file = java.io.File(dir, "finished-commands.txt")
        CommandNotifications.attach(file)
        CommandNotifications.note(11, "npm run build", 0, false, "built in 40s")
        // Nothing was read yet, so this is the state after a restart: same file, same object, no memory.
        val block = CommandNotifications.block()
        assertTrue(block.contains("npm run build"))
        assertTrue(block.contains("exit code 0"))
        assertEquals("delivered once, then gone", "", CommandNotifications.block())
        dir.deleteRecursively()
    }

    @Test
    fun theDiskQueueDropsTheOldestToo() {
        val dir = java.nio.file.Files.createTempDirectory("notif2").toFile()
        CommandNotifications.attach(java.io.File(dir, "f.txt"))
        for (i in 1..12) CommandNotifications.note(i.toLong(), "cmd" + i, 0, false, "")
        val block = CommandNotifications.block()
        assertFalse(block.contains("cmd1:"))
        assertTrue(block.contains("cmd12"))
        dir.deleteRecursively()
    }

    @Test
    fun outputWithNewlinesAndBackslashesSurvivesTheRoundTrip() {
        // The rendered line has line breaks in it, and a path can contain a backslash. One line per
        // notification must not be broken by either.
        val dir = java.nio.file.Files.createTempDirectory("notif3").toFile()
        CommandNotifications.attach(java.io.File(dir, "f.txt"))
        CommandNotifications.note(3, "cat C:\\tmp\\a.txt", 1, true, "line one\nline two")
        val out = CommandNotifications.take()
        assertEquals("one notification, never split in two by its own line breaks", 1, out.size)
        assertTrue(out[0].contains("line one"))
        assertTrue(out[0].contains("line two"))
        assertTrue("the backslashes are not eaten", out[0].contains("C:\\tmp\\a.txt"))
        dir.deleteRecursively()
    }

    @Test
    fun theOldestIsDroppedRatherThanGrowingWithoutLimit() {
        for (i in 1..12) CommandNotifications.note(i.toLong(), "cmd" + i, 0, false, "")
        val block = CommandNotifications.block()
        assertFalse("the oldest is gone", block.contains("cmd1:"))
        assertTrue("the newest survives", block.contains("cmd12"))
        assertTrue(CommandNotifications.peek().isEmpty())
    }

    @Test
    fun theHandOffNamesTheDeclaredWaitInsteadOfALoop() {
        // 2027-01-02: the notification still arrives on the next request, and now the output is
        // also reachable inside this turn through a DECLARED wait, Codex's shape (yield_time_ms).
        val msg = TerminalHandle.stillRunning("42")
        assertTrue("the notification still arrives", msg.contains("You will be told when it finishes"))
        assertTrue("the output is reachable in one call", msg.contains("command_output"))
        assertTrue("through the declared wait, not a loop of looks", msg.contains("yield_time_ms"))
    }
}
