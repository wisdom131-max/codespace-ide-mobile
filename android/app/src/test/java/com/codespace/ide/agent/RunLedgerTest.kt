package com.codespace.ide.agent

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * E9 (2026-12-19, owner: "I don't want any limits for mine, so fix it properly").
 *
 * The last silent hole: a command that was still running when the app died. The exit code cannot be
 * recovered because it never existed, so what is pinned here is that the truth is reported instead
 * of nothing, and that it is never dressed up as a completion.
 */
class RunLedgerTest {

    private lateinit var dir: File
    private lateinit var ledger: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("run-ledger").toFile()
        ledger = File(dir, "running-commands.tsv")
        RunLedger.attach(ledger)
        RunLedger.clear()
    }

    @After
    fun tearDown() {
        RunLedger.detach()
        dir.deleteRecursively()
    }

    @Test
    fun aRunInFlightIsWrittenDownAndRemovedWhenItFinishes() {
        RunLedger.begin(7L, "gradle assembleDebug")
        assertEquals(1, RunLedger.leftovers().size)
        assertEquals("gradle assembleDebug", RunLedger.leftovers().single().command)

        RunLedger.end(7L)
        assertTrue("a finished run is not a leftover", RunLedger.leftovers().isEmpty())
    }

    @Test
    fun thePidIsRecordedOnceTheProcessExists() {
        RunLedger.begin(8L, "sleep 100")
        assertEquals(-1, RunLedger.leftovers().single().pid)
        RunLedger.pid(8L, 4242)
        assertEquals(4242, RunLedger.leftovers().single().pid)
    }

    @Test
    fun aRunThatDiedWithTheAppIsReportedAsUnfinishedAndNotAsACompletion() {
        RunLedger.begin(9L, "./gradlew :app:assembleDebug")
        val said = mutableListOf<String>()
        RunLedger.reconcile(notify = { said.add(it) }, alive = { false })

        assertEquals(1, said.size)
        val line = said.single()
        assertTrue("it must say the run ended with the app", line.contains("ended while the app was closed"))
        assertTrue("it must say the exit code is unknown", line.contains("exit code was never recorded"))
        assertTrue("it must name the command", line.contains("./gradlew :app:assembleDebug"))
        assertTrue("it keeps the terminal shape the model already knows", line.startsWith("[Terminal 9 notification"))
        assertFalse("a run that did not finish must never be called completed", line.contains("completed"))
    }

    @Test
    fun aRunThatSurvivedIsReportedAsStillRunning() {
        RunLedger.begin(10L, "npm run dev")
        RunLedger.pid(10L, 5150)
        val said = mutableListOf<String>()
        RunLedger.reconcile(notify = { said.add(it) }, alive = { true })

        val line = said.single()
        assertTrue(line.contains("still running after the app restarted"))
        assertTrue(line.contains("pid 5150"))
        assertTrue("it must not pretend the output is still captured", line.contains("no longer captured"))
        assertFalse(line.contains("completed"))
    }

    @Test
    fun reconcilingEmptiesTheLedgerSoTheSameRunIsNotReportedTwice() {
        RunLedger.begin(11L, "make")
        val first = mutableListOf<String>()
        RunLedger.reconcile(notify = { first.add(it) }, alive = { false })
        assertEquals(1, first.size)

        val second = mutableListOf<String>()
        RunLedger.reconcile(notify = { second.add(it) }, alive = { false })
        assertTrue("a leftover is reported once, not on every reopen", second.isEmpty())
    }

    @Test
    fun aCommandWithALineBreakSurvivesTheFileRoundTrip() {
        val command = "for i in 1 2 3; do\n  echo \$i\ndone"
        RunLedger.begin(12L, command)
        assertEquals(command, RunLedger.leftovers().single().command)
    }

    @Test
    fun severalLeftoversAreEachReported() {
        RunLedger.begin(13L, "a")
        RunLedger.begin(14L, "b")
        val said = mutableListOf<String>()
        RunLedger.reconcile(notify = { said.add(it) }, alive = { false })
        assertEquals(2, said.size)
        assertTrue(said[0].contains(": a]"))
        assertTrue(said[1].contains(": b]"))
    }

    @Test
    fun nothingIsReportedWhenNothingWasLeftBehind() {
        val said = mutableListOf<String>()
        RunLedger.reconcile(notify = { said.add(it) }, alive = { false })
        assertTrue(said.isEmpty())
    }
}
