package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorDataUseTest {

    private fun dir(): File =
        File.createTempFile("data-use", "d").let { it.delete(); it.mkdirs(); it }

    @Test
    fun aCallIsRememberedAfterTheTurn() {
        val d = dir()
        assertTrue(ConnectorDataUse.record(d, "gmail", "get", "/v1/messages", "ok", 1_000L))
        val entry = ConnectorDataUse.load(d).single()
        assertEquals("gmail", entry.service)
        assertEquals("GET", entry.method)
        assertEquals("ok", entry.outcome)
    }

    @Test
    fun theQueryStringNeverSurvives() {
        assertEquals("/v1/messages", ConnectorDataUse.redact("/v1/messages?token=abc123"))
        assertEquals("/v1/x", ConnectorDataUse.redact("/v1/x#frag"))
    }

    @Test
    fun aCredentialInThePathIsMasked() {
        val out = ConnectorDataUse.redact("/v1/token=abc123/messages")
        assertTrue(out.contains("<redacted>"))
        assertFalse(out.contains("abc123"))
    }

    @Test
    fun theJournalCannotGrowWithoutBound() {
        val d = dir()
        repeat(ConnectorDataUse.MAX + 5) {
            ConnectorDataUse.record(d, "slack", "get", "/x", "ok", it.toLong())
        }
        assertEquals(ConnectorDataUse.MAX, ConnectorDataUse.load(d).size)
    }

    @Test
    fun theSummaryCountsReadsAndWrites() {
        val d = dir()
        ConnectorDataUse.record(d, "gmail", "get", "/a", "ok", 1L)
        ConnectorDataUse.record(d, "gmail", "get", "/b", "ok", 2L)
        ConnectorDataUse.record(d, "gmail", "post", "/c", "error", 3L)
        val summary = ConnectorDataUse.summary(d, "gmail")
        assertTrue(summary, summary.contains("2 read"))
        assertTrue(summary, summary.contains("1 write"))
        assertTrue(summary, summary.contains("1 failed"))
    }
}
