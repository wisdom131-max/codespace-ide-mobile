package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowGuard
import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-29: Codex's warning family, pinned rule by rule. Each test names the source line it
 * mirrors, so a later change to the port can be checked against Codex rather than against memory.
 */
class WarningLinesTest {

    @Test
    fun aConfigWarningIsSummaryThenDetails() {
        // protocol.rs:465-469
        assertEquals("model not available: fell back to gpt-5", WarningLines.composed("model not available", "fell back to gpt-5"))
        assertEquals("model not available", WarningLines.composed("model not available", null))
        assertEquals("model not available", WarningLines.composed("model not available", "  "))
    }

    @Test
    fun aGuardianApprovalIsNotAWarningButEveryOtherGuardianMessageIs() {
        // protocol.rs:449-454
        assertNull(WarningLines.guardian("Automatic approval review approved (network)"))
        assertEquals("review denied: write outside the project", WarningLines.guardian("review denied: write outside the project"))
    }

    @Test
    fun aRecoveredAuthIsATickAndTheMessage() {
        // protocol.rs:428-432
        assertEquals("\u2713 signed in again", WarningLines.authRecovered("signed in again"))
    }

    @Test
    fun strictReviewIsCodexOwnSentence() {
        // protocol.rs:455-461
        assertEquals(
            "This request requires additional safety checks, some tool calls might take extra time",
            WarningLines.STRICT_REVIEW,
        )
    }

    @Test
    fun aWarningIsShownOnceAndNeverTwice() {
        // warnings.rs:44-48
        val seen = setOf("already said")
        assertFalse(WarningLines.shouldDisplay("already said", seen))
        assertTrue(WarningLines.shouldDisplay("new thing", seen))
        assertFalse("a blank warning is not a warning", WarningLines.shouldDisplay("   ", emptySet()))
    }

    @Test
    fun beforeStartupWarningsCoalesceIntoOneCell() {
        // protocol.rs:436-447
        assertEquals("first\nsecond", WarningLines.coalesced(listOf("first", " ", "second")))
        assertEquals("", WarningLines.coalesced(emptyList()))
    }

    @Test
    fun aWarningIsTheOneNoticeTheReaderActuallySees() {
        // the gap this closes: every note used to be undrawn (ChatRowGuard returned false for all)
        val warning = ChatRowModel.InfoNote("heads up", ChatRowModel.NoticeKind.WARNING)
        val appNote = ChatRowModel.InfoNote("saved", ChatRowModel.NoticeKind.APP_NOTICE)
        val engineNote = ChatRowModel.InfoNote("retry", ChatRowModel.NoticeKind.ENGINE_NOTICE)
        val workStep = ChatRowModel.InfoNote("edited a.kt", ChatRowModel.NoticeKind.WORK_STEP)
        assertTrue(ChatRowGuard.isDrawnAsCard(warning))
        assertFalse(ChatRowGuard.isDrawnAsCard(appNote))
        assertFalse(ChatRowGuard.isDrawnAsCard(engineNote))
        assertFalse(ChatRowGuard.isDrawnAsCard(workStep))
    }
}
