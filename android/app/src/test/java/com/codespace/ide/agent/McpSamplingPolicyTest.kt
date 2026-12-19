package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 2026-12-19 (owner): "just do it the way vs code does theirs".
 *
 * These pin the two decisions ported from `mcpSamplingService.ts`: who may sample, and which model
 * answers. Both are pure functions, so the branches VS Code takes can be checked exactly.
 */
class McpSamplingPolicyTest {

    @After
    fun reset() {
        McpSampling.clearSession()
        McpSampling.autoApprove = false
        McpSampling.complete = null
        McpSampling.currentModel = null
        McpSampling.isChatTurn = null
    }

    // ── who may sample ──────────────────────────────────────────────────────

    @Test
    fun `an unanswered server is asked, never assumed`() {
        assertEquals(
            McpSampling.Decision.ASK,
            McpSampling.decide(stored = null, session = null, autoApprove = false),
        )
    }

    @Test
    fun `a stored yes allows and a stored no refuses without asking again`() {
        assertEquals(
            McpSampling.Decision.ALLOWED,
            McpSampling.decide(stored = true, session = null, autoApprove = false),
        )
        assertEquals(
            McpSampling.Decision.DENIED,
            McpSampling.decide(stored = false, session = null, autoApprove = false),
        )
    }

    @Test
    fun `a session answer outranks a stored one, which is why Not Now works`() {
        assertEquals(
            McpSampling.Decision.DENIED,
            McpSampling.decide(stored = true, session = false, autoApprove = false),
        )
        assertEquals(
            McpSampling.Decision.ALLOWED,
            McpSampling.decide(stored = false, session = true, autoApprove = false),
        )
    }

    @Test
    fun `auto approve bypasses the question entirely`() {
        assertEquals(
            McpSampling.Decision.ALLOWED,
            McpSampling.decide(stored = false, session = false, autoApprove = true),
        )
    }

    @Test
    fun `the two scopes are separate, so answering one does not answer the other`() {
        assertEquals(
            McpSampling.Decision.ASK,
            McpSampling.decideFor("srv", duringChat = true, stored = null),
        )
        McpSampling.answer(null) // nothing pending: must not throw or record anything
        assertEquals(
            McpSampling.Decision.ASK,
            McpSampling.decideFor("srv", duringChat = false, stored = null),
        )
    }

    // ── which model answers ─────────────────────────────────────────────────

    @Test
    fun `a hint matches as a case-insensitive substring, like theirs`() {
        assertEquals(
            "claude-sonnet-4",
            McpSampling.pickModel(
                allowed = emptyList(),
                available = listOf("gpt-4o", "claude-sonnet-4"),
                hints = listOf("SONNET"),
            ),
        )
    }

    @Test
    fun `hints are tried in order and the first match wins`() {
        assertEquals(
            "gpt-4o-mini",
            McpSampling.pickModel(
                allowed = emptyList(),
                available = listOf("claude-sonnet-4", "gpt-4o-mini"),
                hints = listOf("nothing-matches", "mini"),
            ),
        )
    }

    @Test
    fun `no hint match falls back to the first allowed model`() {
        assertEquals(
            "gpt-4o",
            McpSampling.pickModel(
                allowed = emptyList(),
                available = listOf("gpt-4o", "claude-sonnet-4"),
                hints = listOf("gemini"),
            ),
        )
    }

    @Test
    fun `an allowlist narrows the candidates and a model it lacks is not used`() {
        assertEquals(
            "claude-sonnet-4",
            McpSampling.pickModel(
                allowed = listOf("claude-sonnet-4"),
                available = listOf("gpt-4o", "claude-sonnet-4"),
                hints = listOf("gpt"),
            ),
        )
        assertNull(
            McpSampling.pickModel(
                allowed = listOf("a-model-this-client-does-not-have"),
                available = listOf("gpt-4o"),
                hints = emptyList(),
            ),
        )
    }

    @Test
    fun `no available model at all is a refusal, not a guess`() {
        assertNull(McpSampling.pickModel(emptyList(), emptyList(), listOf("anything")))
    }
}
