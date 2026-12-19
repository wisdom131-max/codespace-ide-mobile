package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D1 (2026-12-19). The owner's words: "it just marks them as failed ... it should be able to know
 * which is which, so it knows if a work is completed before it can continue".
 *
 * A failure message is only useful if it distinguishes causes. These pin the three shapes.
 */
class McpExitReportTest {

    @Test
    fun anExitCodeAndItsLastWordsAreBothReported() {
        val line = McpExitReport.reason("rea", 1, "Error: Cannot find module 'rea-agents'")
        assertEquals(
            "MCP server 'rea' exited with code 1: Error: Cannot find module 'rea-agents'",
            line,
        )
    }

    @Test
    fun anExitCodeAloneStillSaysHowItEnded() {
        assertEquals("MCP server 'rea' exited with code 127", McpExitReport.reason("rea", 127, null))
        assertEquals("MCP server 'rea' exited with code 127", McpExitReport.reason("rea", 127, "   "))
    }

    @Test
    fun aClosedPipeWithNoExitIsTheOnlyTimeTheOldWordingIsTrue() {
        val line = McpExitReport.reason("rea", null, null)
        assertEquals("MCP server 'rea' closed the connection", line)
    }

    @Test
    fun aCleanExitIsNotDescribedAsAFailureOfTheConnection() {
        val line = McpExitReport.reason("rea", 0, null)
        assertTrue(line.contains("code 0"))
        assertFalse(line.contains("closed the connection"))
    }

    @Test
    fun theLogLineCarriesTheSameFacts() {
        assertEquals(
            "mcp server 'rea' exited with code 2: bad flag",
            McpExitReport.logLine("rea", 2, "bad flag"),
        )
        assertEquals("mcp server 'rea' exited", McpExitReport.logLine("rea", null, null))
    }
}
