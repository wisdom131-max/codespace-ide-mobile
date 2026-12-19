package com.codespace.ide.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T3 (2026-12-19, Wave 3): a command runs in the terminal the owner can see, and the answer comes
 * from the shell's own marks.
 *
 * What is pinned here is the safety, not the plumbing: a terminal that is mid-command is never typed
 * into, the owner's own command is never reported as the copilot's, an exit code is never invented,
 * and a command that goes quiet is handed back rather than waited on forever.
 */
class TerminalRunCoreTest {

    /** Everything external is a field, so a test can change the world between polls. */
    private class Harness(initial: List<TerminalRunCore.Candidate>) {
        val list = initial.toMutableList()
        var screen: String = ""
        var sendWorks: Boolean = true
        val sent = mutableListOf<String>()
        var afterSend: (() -> Unit)? = null
        private var polls = 0

        val core: TerminalRunCore = TerminalRunCore(
            candidates = { list },
            send = { _, text -> sent.add(text); sendWorks },
            read = { screen },
            sleep = { _ ->
                polls++
                if (sent.isNotEmpty()) afterSend?.invoke()
            },
            pollMs = 1L,
        )

        fun pollCount(): Int = polls
    }

    private fun candidate(
        id: String,
        atPrompt: Boolean = true,
        running: Boolean = true,
        active: Boolean = false,
        records: List<TerminalRunCore.Record> = emptyList(),
    ) = TerminalRunCore.Candidate(id, "Ubuntu", running, active, atPrompt, records)

    private fun record(seq: Long, command: String, exit: Int? = 0, validated: Boolean = true) =
        TerminalRunCore.Record(seq, command, exit, "/root/project", validated)

    @Test
    fun theActiveTerminalIsChosenAndAnIdleOneIsTheFallback() {
        val h = Harness(listOf(candidate("1", active = false), candidate("2", active = true)))
        assertEquals("2", h.core.choose()?.id)

        val only = Harness(listOf(candidate("3", active = false)))
        assertEquals("3", only.core.choose()?.id)
    }

    @Test
    fun aTerminalThatIsNotAtAPromptIsNeverTypedInto() {
        // Mid-command: typing here would splice two commands into one.
        val h = Harness(listOf(candidate("1", atPrompt = false, active = true)))
        assertNull(h.core.choose())
        assertNull(h.core.run("ls", waitMs = 50))
        assertTrue("nothing may be sent", h.sent.isEmpty())
    }

    @Test
    fun aStoppedTerminalIsNeverTypedInto() {
        val h = Harness(listOf(candidate("1", running = false)))
        assertNull(h.core.choose())
    }

    @Test
    fun theCommandIsTypedWithANewlineSoTheShellRunsIt() {
        val h = Harness(listOf(candidate("1")))
        h.afterSend = {
            h.list[0] = h.list[0].copy(records = listOf(record(1, "ls")))
        }
        h.core.run("ls", waitMs = 2_000)
        assertEquals("ls\n", h.sent.single())
    }

    @Test
    fun theExitCodeAndDirectoryComeFromTheShellsMark() {
        val h = Harness(listOf(candidate("1")))
        h.afterSend = { h.list[0] = h.list[0].copy(records = listOf(record(1, "gradle build"))) }
        val result = h.core.run("gradle build", waitMs = 2_000)

        assertEquals(0, result?.exitCode)
        assertEquals("/root/project", result?.cwd)
        assertTrue(result?.validated == true)
        assertFalse(result?.timedOut == true)
    }

    @Test
    fun theOwnersOwnCommandIsNotReportedAsTheCopilots() {
        val h = Harness(listOf(candidate("1")))
        // The owner typed something else in the same window. It must not become our result.
        h.afterSend = { h.list[0] = h.list[0].copy(records = listOf(record(7, "git status", exit = 1))) }
        val result = h.core.run("gradle build", waitMs = 200)

        assertNull("another command's exit code must not be adopted", result?.exitCode)
        assertTrue("it was handed back, not called finished", result?.timedOut == true)
    }

    @Test
    fun anUnvalidatedMarkIsReportedAsUnconfirmedRatherThanTrusted() {
        val h = Harness(listOf(candidate("1")))
        h.afterSend = {
            h.list[0] = h.list[0].copy(records = listOf(record(1, "make", exit = 2, validated = false)))
        }
        val result = h.core.run("make", waitMs = 1_000)

        assertEquals(2, result?.exitCode)
        assertFalse("the caller must be able to say the code is unconfirmed", result?.validated == true)
    }

    @Test
    fun aSilentCommandIsHandedBackInsteadOfWaitedOnForever() {
        val h = Harness(listOf(candidate("1")))
        // Nothing ever completes and the screen never changes.
        val started = System.currentTimeMillis()
        val result = h.core.run("sleep 10000", waitMs = 30_000, idleSilenceMs = 20)

        assertTrue(result?.timedOut == true)
        assertTrue("it must hand back on silence, not at the ceiling", System.currentTimeMillis() - started < 5_000)
    }

    @Test
    fun aCommandThatKeepsPrintingKeepsTheTurnWaiting() {
        val h = Harness(listOf(candidate("1")))
        var tick = 0
        h.afterSend = {
            // The screen changes every poll, so silence never happens; the ceiling is what ends it.
            tick++
            h.screen = "line " + tick
        }
        val result = h.core.run("yes", waitMs = 150, idleSilenceMs = 20)

        assertTrue(result?.timedOut == true)
        assertTrue("the screen really did change", tick > 1)
    }

    @Test
    fun theOutputIsWhatFollowsTheCommandsEcho() {
        val core = Harness(emptyList()).core
        val screen = "root@ubuntu:~$ ls\nbuild.gradle\napp\nroot@ubuntu:~$ "
        assertEquals("build.gradle\napp\nroot@ubuntu:~$", core.slice(screen, "ls").trimEnd())
    }

    @Test
    fun aRewrittenEchoFallsBackToTheTailAndSaysSo() {
        val core = Harness(emptyList()).core
        val out = core.slice("1\n2\n3\n4\n", "something else entirely")
        assertTrue(out.contains("echo was not found"))
        assertTrue(out.contains("4"))
    }

    @Test
    fun aTerminalThatCannotBeTypedIntoReportsNullSoTheCallerFallsBack() {
        val h = Harness(listOf(candidate("1")))
        h.sendWorks = false
        assertNull("the headless runner must take over, not the command be lost", h.core.run("ls", waitMs = 50))
    }
}
