package com.codespace.ide.chat.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REPORT (2026-12-04): "done-work and other grey-box content moved into the thinking tree and
 * the separate grey boxes removed".
 *
 * A work note was drawn twice: as its own card and inside the turn's tree section. The card is the
 * copy that goes, because the tree is the permanent record. Everything else keeps its card: an app
 * notice or an engine verdict must be readable without expanding a collapsed section, and hiding a
 * failure to satisfy a layout rule would be the wrong trade.
 */
class WorkNoteIsNotACardTest {

    @Test
    fun aWorkStepIsNotDrawnAsItsOwnCard() {
        val note = ChatRowModel.InfoNote("Read Gradle files", ChatRowModel.NoticeKind.WORK_STEP)
        assertFalse(ChatRowGuard.isDrawnAsCard(note))
    }

    @Test
    fun appNoticesAreNotACardEither() {
        // 2026-12-28 (owner, third time): "I said I didn't want the grey box at all and you only
        // removed it for ask mode I want it out of all". The card is gone in EVERY mode; the fact is
        // written to the diagnostics log by appendRow as it arrives, which is where he asked for it.
        val note = ChatRowModel.InfoNote("Could not save this conversation", ChatRowModel.NoticeKind.APP_NOTICE)
        assertFalse("no notice is drawn as a card, in any mode", ChatRowGuard.isDrawnAsCard(note))
    }

    @Test
    fun engineVerdictsAreNotACardEither() {
        val note = ChatRowModel.InfoNote("The reply was cut short", ChatRowModel.NoticeKind.ENGINE_NOTICE)
        assertFalse("an engine verdict is logged, not drawn", ChatRowGuard.isDrawnAsCard(note))
    }

    @Test
    fun otherRowsAreUntouched() {
        assertTrue(ChatRowGuard.isDrawnAsCard(ChatRowModel.User("hello")))
        assertTrue(ChatRowGuard.isDrawnAsCard(ChatRowModel.Failed("verdict", "detail", true)))
    }
}
