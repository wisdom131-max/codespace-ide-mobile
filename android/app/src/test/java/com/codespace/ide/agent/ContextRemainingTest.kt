package com.codespace.ide.agent

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G40 (2026-12-21): the copilot can ask how much room is left. Codex ships this as
 * get_context_remaining; before this the measurement existed only for the owner's panel.
 */
class ContextRemainingTest {

    @Test
    fun anUnmeasuredConversationSaysSo() {
        val text = ContextRemaining.describe(null, null)
        assertTrue(text.contains("No context measurement"))
    }

    @Test
    fun aComfortableWindowReportsTheNumbers() {
        val text = ContextRemaining.describe(40_000, 200_000)
        assertTrue(text.contains("20% used"))
        assertTrue(text.contains("160000 tokens free"))
        assertTrue("no warning at 20%", !text.contains("running out"))
    }

    @Test
    fun threeQuartersWarnsToFinish() {
        val text = ContextRemaining.describe(150_000, 200_000)
        assertTrue(text.contains("75% used"))
        assertTrue(text.contains("Room is running out"))
    }

    @Test
    fun nearlyFullSaysSummarise() {
        val text = ContextRemaining.describe(195_000, 200_000)
        assertTrue(text.contains("97% used"))
        assertTrue(text.contains("Very little room is left"))
    }

    @Test
    fun billedUsageIsReportedWhenTheProviderGaveIt() {
        val text = ContextRemaining.describe(10_000, 100_000, 9_500, 500)
        assertTrue(text.contains("billed 9500 in and 500 out"))
    }

    @Test
    fun anOvershootIsClampedRatherThanShownAsOverFull() {
        val text = ContextRemaining.describe(250_000, 200_000)
        assertTrue(text.contains("100% used"))
        assertTrue(text.contains("0 tokens free"))
    }
}
