package com.codespace.ide.chat.provider

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-31: Codex's per-provider stream retry ceiling (model-provider-info/src/lib.rs:569-573):
 * null means 5, and nothing exceeds 100. Ours was a constant 5 for every provider.
 */
class ProviderCeilingTest {

    private val plain = ProviderProfile(
        providerId = "p", displayName = "P", models = emptyList(), verified = false,
    )

    @Test
    fun theDefaultIsCodexsFive() {
        assertEquals(5, plain.effectiveStreamMaxRetries())
    }

    @Test
    fun aProviderMayAskForFewer() {
        assertEquals(2, plain.copy(streamMaxRetries = 2).effectiveStreamMaxRetries())
    }

    @Test
    fun nothingExceedsCodexsHundred() {
        assertEquals(100, plain.copy(streamMaxRetries = 500).effectiveStreamMaxRetries())
    }
}
