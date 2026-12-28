package com.codespace.ide.agent

import com.codespace.ide.agent.guards.Guards
import com.codespace.ide.agent.guards.ViolationLedger
import com.codespace.ide.engine.HistoryMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24 (owner: "close all the gaps and match properly").
 *
 * The rows these pin, from the comparison table: the history window (Table 4), Codex's two extra
 * hook events (Table 9), secret reads (Table 11 / Area 8), and the violation record (Table 11).
 */
class GapClosureBatchOneTest {

    @Test
    fun noModeCutsTheThreadAndEachChoosesAShareOfTheWindow() {
        // 2026-12-28 (owner: "if it's not [helpful] match codex's own"). There is no message window
        // any more: Codex keeps the whole rollout and bounds it with ONE token limit. The three modes
        // choose that limit as a share of the model's real window, smallest first.
        assertEquals(60, HistoryMode.COMPACT.limitPercent)
        assertEquals(85, HistoryMode.BALANCED.limitPercent)
        assertEquals(100, HistoryMode.FULL.limitPercent)
        assertTrue(
            "compact must still be the small one",
            HistoryMode.COMPACT.limitPercent < HistoryMode.BALANCED.limitPercent,
        )
    }

    @Test
    fun codexHookEventNamesAreAccepted() {
        assertTrue(Hooks.EVENTS.contains("session_start"))
        assertTrue(Hooks.EVENTS.contains("user_prompt_submit"))
        // ours still work, so one config serves both agents
        assertTrue(Hooks.EVENTS.contains("PreToolUse"))
        assertTrue(Hooks.EVENTS.contains("Stop"))
    }

    @Test
    fun readingAProtectedPathIsRefusedAndAnOrdinaryReadIsNot() {
        assertNotNull("a private key must not be readable by the copilot", Guards.readRefusal("/repo/app.pem"))
        assertNotNull("a keystore must not be readable either", Guards.readRefusal("/repo/release.keystore"))
        assertNull("an ordinary source file must read", Guards.readRefusal("/repo/src/Main.kt"))
    }

    @Test
    fun aRefusalIsRecordedWithItsToolAndRule() {
        ViolationLedger.record("read", "protected-path-read", "/repo/app.pem")
        val recent = ViolationLedger.recent(5)
        assertTrue(recent.isNotEmpty())
        assertTrue(recent.first().contains("protected-path-read"))
        assertTrue(recent.first().contains("app.pem"))
    }
}
