package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-29: the chat channel's line shape, pinned. A log nobody can read is not a log, so the
 * format is fixed: tag, name, verdict, detail, and the channel name in the line itself.
 */
class ChatTraceTest {

    @Test
    fun theChannelIsNamedInEveryLine() {
        val line = ChatTrace.format("turn", "Completed", true, "reason=natural")
        assertTrue(line.contains("[chat]"))
        assertTrue(line.contains("TURN Completed ok"))
        assertTrue(line.endsWith("reason=natural"))
    }

    @Test
    fun aFailureSaysSoInTheSamePosition() {
        val line = ChatTrace.format("request", "silent", false, "no bytes for 30000ms")
        assertTrue(line.contains("REQUEST silent FAILED"))
        assertFalse(line.contains(" ok "))
    }

    @Test
    fun anEmptyDetailDoesNotLeaveADanglingDash() {
        assertFalse(ChatTrace.format("reply", "empty", false).endsWith(" -"))
    }

    @Test
    fun aLongDetailIsBoundedSoOneLineCannotFloodTheTab() {
        val line = ChatTrace.format("decision", "Run", true, "x".repeat(2000))
        assertTrue(line.length < 300)
    }
}
