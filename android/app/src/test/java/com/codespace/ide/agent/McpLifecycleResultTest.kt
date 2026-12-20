package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G12 (2026-12-20): an MCP answer past 8,000 characters is no longer destroyed.
 *
 * The archive gate stores any tool result at or above 4,000 characters on disk and ships a digest,
 * so the only thing an 8,000-character cap achieved was cutting the text BEFORE it could be archived.
 */
class McpLifecycleResultTest {

    @Test
    fun aLargeResultIsKeptWholeForTheArchiveGateToStore() {
        val body = "0123456789".repeat(5_000) // 50,000 chars, well past the old 8,000 cap
        val wrapped = McpLifecycle.wrapResult("srv", "read_file", body)
        assertTrue("the whole body must survive to be archived", wrapped.contains(body))
        assertFalse("nothing was dropped", wrapped.contains("truncated"))
    }

    @Test
    fun theWrapperStillMarksTheAnswerAsUntrustedData() {
        val wrapped = McpLifecycle.wrapResult("srv", "read_file", "hello")
        assertTrue(wrapped.startsWith("<mcp_result server=\"srv\" tool=\"read_file\">"))
        assertTrue(wrapped.trimEnd().endsWith("</mcp_result>"))
        assertTrue(wrapped.contains("hello"))
    }

    @Test
    fun theLastResortCeilingStillNamesWhatItDropped() {
        val body = "x".repeat(McpLifecycle.MAX_RESULT_CHARS + 1_000)
        val wrapped = McpLifecycle.wrapResult("srv", "read_file", body)
        assertTrue(wrapped.contains("1000 more characters"))
        assertTrue(wrapped.contains("could not be archived"))
    }

    @Test
    fun theCeilingIsAboveTheArchiveThresholdSoArchivingAlwaysWins() {
        assertTrue(McpLifecycle.MAX_RESULT_CHARS > ToolOutputArchive.THRESHOLD)
        assertTrue(McpLifecycle.MAX_RESULT_CHARS > ToolOutputArchive.INLINE)
        assertEquals(60_000, McpLifecycle.MAX_RESULT_CHARS)
    }
}
