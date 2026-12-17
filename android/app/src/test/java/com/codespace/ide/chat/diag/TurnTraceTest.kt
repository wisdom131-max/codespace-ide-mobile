package com.codespace.ide.chat.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2026-12-17: the turn ledger's rules.
 *
 * The cases that matter are the ones that make the record TRUSTWORTHY rather than merely present:
 * a gap must be visible as a null, a secret must not survive into the file, a line must stay one
 * line, and the hash must actually change when the content does. A ledger that quietly rewrites
 * itself would make the comparison worthless.
 */
class TurnTraceTest {

    private fun trace(
        ownerTurn: String = "fix the reopen resend",
        finish: String = "NATURAL",
        tools: List<String> = listOf("read_file", "write_file"),
    ) = TurnTrace(
        runId = "proj/conv",
        turnId = "t1700000000000",
        at = 1_700_000_000_000L,
        build = "1.0.0",
        ownerTurn = ownerTurn,
        stateCheck = "provider=openai model=gpt-4o mode=agent",
        investigation = tools,
        cost = TurnTrace.Cost(
            toolCalls = tools.size,
            providerRequests = 2,
            replyChars = 120,
            elapsedMs = 4_500,
        ),
        finish = finish,
    )

    @Test
    fun aLineNamesItsLedgerAndItsHash() {
        val line = trace().line()
        assertTrue(line.contains("\"ledger\":\"copilot\""))
        assertTrue(line.contains("\"run\":\"proj/conv\""))
        assertTrue(line.contains("\"turn\":\"t1700000000000\""))
        assertTrue(line.contains("\"hash\":\""))
    }

    @Test
    fun theHashCoversTheContent() {
        val a = trace().line()
        val b = trace().line()
        assertEquals("the same turn must hash the same", a, b)
        assertNotEquals("a changed finish must change the hash", a, trace(finish = "FAILED").line())
        assertNotEquals("a changed turn must change the hash", a, trace(tools = listOf("read_file")).line())
    }

    @Test
    fun aFieldTheBuildDoesNotRecordIsWrittenAsNull() {
        // The gaps are the output: "no blast radius was declared" has to be visible.
        val line = trace().line()
        assertTrue(line.contains("\"intentClass\":null"))
        assertTrue(line.contains("\"decisionPoints\":null"))
        assertTrue(line.contains("\"drift\":null"))
        assertTrue(line.contains("\"verification\":null"))
        assertTrue(line.contains("\"blastRadius\":null"))
    }

    @Test
    fun aRecordedFieldIsNotWrittenAsNull() {
        val line = trace().copy(blastRadius = "tool-call turns only").line()
        assertTrue(line.contains("\"blastRadius\":\"tool-call turns only\""))
        assertFalse(line.contains("\"blastRadius\":null"))
    }

    @Test
    fun aSecretInTheOwnerTurnNeverReachesTheFile() {
        val line = trace(ownerTurn = "use sk-abcdefgh12345678 please").line()
        assertFalse("a provider key must not be stored", line.contains("sk-abcdefgh12345678"))
        assertTrue(line.contains("[redacted-key]"))
    }

    @Test
    fun aMultiLineTurnStaysOneLine() {
        val line = trace(ownerTurn = "line one\nline two\r\nline three").line()
        assertEquals("one trace must be one line", 1, line.lines().size)
        assertFalse(line.contains("\n"))
    }

    @Test
    fun aStoppedTurnKeepsItsVerdict() {
        // The 7d5edbe work made this field honest; the ledger must not lose it.
        assertTrue(trace(finish = "CANCELLED").line().contains("\"finish\":\"CANCELLED\""))
        assertTrue(trace(finish = "FAILED").line().contains("\"finish\":\"FAILED\""))
    }

    @Test
    fun theStoreAppendsAndReadsBackInOrder() {
        val dir = File.createTempFile("turns", "dir").let { it.delete(); it.mkdirs(); it }
        try {
            assertTrue(TurnTraceStore.append(dir, trace(finish = "NATURAL").line()))
            assertTrue(TurnTraceStore.append(dir, trace(finish = "FAILED").line()))
            val lines = TurnTraceStore.lines(dir)
            assertEquals(2, lines.size)
            assertTrue(lines[0].contains("\"finish\":\"NATURAL\""))
            assertTrue(lines[1].contains("\"finish\":\"FAILED\""))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aCorruptLineIsNotCountedAsATrace() {
        val dir = File.createTempFile("turns", "dir").let { it.delete(); it.mkdirs(); it }
        try {
            TurnTraceStore.append(dir, trace().line())
            TurnTraceStore.fileIn(dir).appendText("not json at all\n")
            assertEquals("only real records are read", 1, TurnTraceStore.lines(dir).size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun anEmptyStoreIsEmptyRatherThanAnError() {
        val dir = File.createTempFile("turns", "dir").let { it.delete(); it.mkdirs(); it }
        try {
            assertEquals(emptyList<String>(), TurnTraceStore.lines(dir))
        } finally {
            dir.deleteRecursively()
        }
    }
}

/**
 * 2026-12-17 (owner): "I've already toggled that stuff for sending my stuff to you but you don't
 * seem to get them".
 *
 * The backend refuses a line over 8 KB. The app could build one - a long question plus a long tool
 * list - and the uploader then stopped dead without advancing its cursor, so one oversized line
 * blocked every line after it for good. Two rules are asserted here: a line the app builds is
 * always small enough to be accepted, and a shortened field says so instead of pretending to be
 * the whole thing.
 */
class TurnTraceSizeTest {

    private fun trace(ownerTurn: String, tools: List<String>) = TurnTrace(
        runId = "proj/conv",
        turnId = "t1700000000000",
        at = 1_700_000_000_000L,
        build = "1.0.0",
        ownerTurn = ownerTurn,
        stateCheck = "provider=openai",
        investigation = tools,
        cost = TurnTrace.Cost(
            toolCalls = tools.size,
            providerRequests = 1,
            replyChars = 10,
            elapsedMs = 1_000,
        ),
        finish = "NATURAL",
    )

    @Test
    fun aVeryLongTurnStillBuildsALineTheServerWillAccept() {
        val line = trace(
            ownerTurn = "x".repeat(50_000),
            tools = List(500) { "read_file " + "y".repeat(500) },
        ).line()
        val bytes = line.toByteArray(Charsets.UTF_8).size
        assertTrue(
            "a line of " + bytes + " bytes would be refused by the 8 KB cap",
            bytes <= TurnTrace.MAX_LINE_BYTES,
        )
    }

    @Test
    fun aShortenedFieldIsMarkedSoItCannotReadAsTheWholeThing() {
        // Asserted on the cap itself, so a failure here names the truncation rule rather than the
        // whole line. A shortened field must never read as the complete one.
        val capped = TurnTrace.cap("z".repeat(50_000), TurnTrace.MAX_TEXT)
        assertTrue(
            "a field over the cap must be shortened, got " + capped.length,
            capped.length < 50_000,
        )
        assertTrue(
            "the shortening must be visible, ended with: " + capped.takeLast(24),
            capped.endsWith("[truncated]"),
        )
        // And the line built from it is still small enough for the server.
        val line = trace("z".repeat(50_000), listOf("read_file")).line()
        assertTrue(
            "the line built from a 50k question must fit the 8 KB cap, got " + line.length,
            line.toByteArray(Charsets.UTF_8).size <= TurnTrace.MAX_LINE_BYTES,
        )
    }

    @Test
    fun anOrdinaryTurnIsNotTouched() {
        val line = trace("fix the reopen resend", listOf("read_file", "write_file")).line()
        assertTrue("nothing to shorten, nothing shortened", !line.contains("truncated"))
        assertTrue(line.contains("fix the reopen resend"))
    }
}
