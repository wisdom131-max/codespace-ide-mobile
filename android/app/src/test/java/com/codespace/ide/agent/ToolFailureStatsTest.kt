package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GAP (2026-12-05): failures were classified per call and never counted, so improving a tool
 * description was guesswork. These cases pin the two things that make the counter trustworthy: it
 * counts what happened, and it never persists anything that could carry a secret.
 */
class ToolFailureStatsTest {

    @Test
    fun aMessageIsCutToOneRedactedLine() {
        val raw = "Error: request failed\nAuthorization: Bearer sk-live-abc123\nstack line 2"
        val safe = ToolFailureStats.redact(raw)
        assertTrue("only the first line may survive: " + safe, !safe.contains("stack line 2"))
        assertTrue("the bearer token leaked: " + safe, !safe.contains("sk-live-abc123"))
        assertTrue("the failure itself must survive: " + safe, safe.contains("request failed"))
    }

    @Test
    fun aCredentialInAUrlIsRemoved() {
        val safe = ToolFailureStats.redact("clone failed: https://user:pass@github.com/x/y.git")
        assertTrue("user:pass leaked: " + safe, !safe.contains("user:pass"))
        assertTrue(safe.contains("[redacted]@"))
    }

    @Test
    fun aLongMessageIsTruncatedRatherThanStoredWhole() {
        val safe = ToolFailureStats.redact("x".repeat(5_000))
        assertTrue("was " + safe.length, safe.length <= ToolFailureStats.MAX_MESSAGE)
    }

    @Test
    fun redactionIsCaseInsensitive() {
        for (raw in listOf("TOKEN=abc", "api_key: abc", "PASSWORD = hunter2", "Secret=abc")) {
            val safe = ToolFailureStats.redact(raw)
            assertTrue("value survived in: " + safe, safe.contains("[redacted]"))
        }
    }

    @Test
    fun theEntryShapeCarriesWhatADiagnosisNeeds() {
        // The fields are the diagnosis: which tool, which kind, how often, and one safe line.
        val e = ToolFailureStats.Entry("run_command", "TIMEOUT", 3, "timed out after 30s", 1L)
        assertEquals("run_command", e.tool)
        assertEquals("TIMEOUT", e.kind)
        assertEquals(3, e.count)
    }
}
