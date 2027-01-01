package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-01 (owner: "the stuck still happens"). A silent stop is continued by an internal send that
 * used to draw nothing, so a working continuation looked exactly like a hang. These pin the two halves
 * of the fix: the reader is told, and a repeat answer is not mistaken for progress.
 */
class SilentContinuationTest {

    @Test
    fun theReaderIsToldWhichAskThisIs() {
        SilentContinuation.began(2, 3)
        assertEquals(
            "The copilot stopped without finishing. Asking it to continue (2 of 3)",
            SilentContinuation.snapshot(),
        )
    }

    @Test
    fun theLineGoesWhenTheTurnCloses() {
        SilentContinuation.began(1, 3)
        SilentContinuation.ended()
        assertEquals("", SilentContinuation.snapshot())
    }

    @Test
    fun anIdenticalReplyIsARepeat() {
        assertTrue(SilentContinuation.isRepeat("I found one source.", "I found one source."))
    }

    @Test
    fun whitespaceAndLineBreaksDoNotHideARepeat() {
        assertTrue(
            SilentContinuation.isRepeat("I found one source.\nStill missing.", "I found one source. Still missing."),
        )
    }

    @Test
    fun aDifferentReplyIsNotARepeat() {
        assertFalse(SilentContinuation.isRepeat("I found one source.", "I found three sources now."))
    }

    @Test
    fun theFirstSilentStopIsNeverARepeat() {
        assertFalse("nothing came before it, so it must be continued", SilentContinuation.isRepeat("", "anything"))
        assertFalse(SilentContinuation.isRepeat("", ""))
    }
}
