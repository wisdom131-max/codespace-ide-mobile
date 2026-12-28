package com.codespace.ide.chat.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-28 (owner: "I just sent hi ... didn't give a reply at all", and before that "I want the
 * grey box out of all modes").
 *
 * Both instructions have to hold at once: no grey box, and no invisible outcome. The split is the
 * kind of the note, not its wording: process notes stay in the log and the tree, an OUTCOME is drawn
 * as a plain transcript line.
 */
class OutcomeNoticeTest {

    @Test
    fun anOutcomeIsDrawn() {
        assertTrue(
            ChatRowGuard.isDrawnAsCard(
                ChatRowModel.InfoNote("The model returned an empty reply twice in a row.", ChatRowModel.NoticeKind.OUTCOME),
            ),
        )
    }

    @Test
    fun processNotesAreNot() {
        assertFalse(ChatRowGuard.isDrawnAsCard(ChatRowModel.InfoNote("saved", ChatRowModel.NoticeKind.APP_NOTICE)))
        assertFalse(ChatRowGuard.isDrawnAsCard(ChatRowModel.InfoNote("retry 2/5", ChatRowModel.NoticeKind.ENGINE_NOTICE)))
        assertFalse(ChatRowModel.NoticeKind.entries.any { it.name == "WORK_STEP" && ChatRowGuard.isDrawnAsCard(ChatRowModel.InfoNote("x", it)) })
    }

    @Test
    fun aFailureCardIsAlwaysDrawn() {
        assertTrue(ChatRowGuard.isDrawnAsCard(ChatRowModel.Failed("v", "d", true)))
    }
}
