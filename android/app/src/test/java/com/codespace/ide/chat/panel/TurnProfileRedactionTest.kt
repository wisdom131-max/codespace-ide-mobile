package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-25 (Part 24 exposure audit). A turn profile is written to disk and read back by the
 * diagnostics screen. Its error text comes straight from a provider, and a provider's error body
 * can echo the request it refused, key included.
 */
class TurnProfileRedactionTest {

    private fun profile(error: String?) = TurnProfile(
        turnId = "t1",
        clientTurnId = null,
        startedAtMs = 1,
        completedAtMs = 2,
        durationMs = 1,
        timeToFirstTokenMs = null,
        idleCause = TurnIdleCause.FAILED,
        outcome = "failed",
        error = error,
    )

    @Test
    fun aKeyInAProviderErrorNeverReachesTheFile() {
        val line = TurnProfiles.encode(
            profile("401 Unauthorized: api_key=sk-live-abcdefgh12345678 for request"),
        )
        assertFalse("the raw key must not be stored", line.contains("sk-live-abcdefgh12345678"))
        assertTrue(line.contains("[redacted"))
        assertTrue(line.contains("401 Unauthorized"))
    }

    @Test
    fun aBearerHeaderIsStrippedToo() {
        val line = TurnProfiles.encode(profile("failed with Authorization: Bearer abcdefgh12345678xyz"))
        assertFalse(line.contains("abcdefgh12345678xyz"))
    }

    @Test
    fun aCleanErrorIsKeptWhole() {
        val line = TurnProfiles.encode(profile("rate limited, retry after 3s"))
        assertTrue(line.contains("rate limited, retry after 3s"))
    }

    @Test
    fun aMissingErrorStaysMissing() {
        val line = TurnProfiles.encode(profile(null))
        assertFalse(line.contains("\"error\":\"null\""))
    }
}
