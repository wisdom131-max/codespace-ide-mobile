package com.codespace.ide.agent.guards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-25. The ledger screen reads the FILE, newest first, and skips a line it cannot parse. */
class ViolationLedgerReadTest {

    private fun dir(): java.io.File = java.nio.file.Files.createTempDirectory("viol").toFile()

    private fun write(d: java.io.File, vararg lines: String) {
        java.io.File(d, "copilot-violations.jsonl").writeText(lines.joinToString("\n") + "\n")
    }

    @Test
    fun anEmptyLedgerReadsEmpty() {
        assertEquals(emptyList<ViolationLedger.Entry>(), ViolationLedger.read(dir()))
        assertEquals(emptyList<ViolationLedger.Entry>(), ViolationLedger.read(null))
        assertEquals(0, ViolationLedger.count(dir()))
    }

    @Test
    fun entriesComeBackNewestFirst() {
        val d = dir()
        write(
            d,
            """{"at":1,"tool":"read_file","rule":"protected-path","detail":"/etc/shadow"}""",
            """{"at":2,"tool":"run_command","rule":"exec-policy","detail":"rm -rf /"}""",
        )
        val rows = ViolationLedger.read(d)
        assertEquals(2, rows.size)
        assertEquals("run_command", rows[0].tool)
        assertEquals("exec-policy", rows[0].rule)
        assertEquals(2L, rows[0].at)
        assertEquals("read_file", rows[1].tool)
        assertEquals(2, ViolationLedger.count(d))
    }

    @Test
    fun aBrokenLineIsSkippedNotShown() {
        val d = dir()
        write(
            d,
            """{"at":1,"tool":"read_file","rule":"protected-path","detail":"x"}""",
            "not json at all",
            """{"at":3,"tool":"run_command","rule":"exec-policy","detail":"y"}""",
        )
        val rows = ViolationLedger.read(d)
        assertEquals(2, rows.size)
        assertTrue(rows.none { it.tool.isBlank() })
    }

    @Test
    fun theLimitIsHonoured() {
        val d = dir()
        write(d, *(1..10).map { """{"at":$it,"tool":"t","rule":"r","detail":"d"}""" }.toTypedArray())
        assertEquals(3, ViolationLedger.read(d, limit = 3).size)
        assertEquals(10, ViolationLedger.count(d))
    }
}
