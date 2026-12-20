package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** F3 (2026-12-20): the too-large path steps down instead of dead-ending, and stops at the floor. */
class ContextReductionTest {

    @Test
    fun eachModeStepsDownExactlyOnce() {
        assertEquals(ContextReduction.BALANCED, ContextReduction.next(ContextReduction.FULL))
        assertEquals(ContextReduction.COMPACT, ContextReduction.next(ContextReduction.BALANCED))
    }

    @Test
    fun theFloorIsCompactAndItDoesNotLoop() {
        assertNull("COMPACT is the floor", ContextReduction.next(ContextReduction.COMPACT))
    }

    @Test
    fun modeNamesAreToleratedInAnyCaseOrPadding() {
        assertEquals(ContextReduction.BALANCED, ContextReduction.next(" full "))
        assertEquals(ContextReduction.COMPACT, ContextReduction.next("Balanced"))
    }

    @Test
    fun anUnknownOrMissingModeIsTreatedAsAlreadyMinimal() {
        assertNull(ContextReduction.next(null))
        assertNull(ContextReduction.next("weird"))
    }

    @Test
    fun onlyATooLargeFailureCanBeFixedByDroppingHistory() {
        val tooLarge = ChatError.PromptTooLarge(limit = 8192, requested = 20000, scope = "history", providerDetail = "")
        assertTrue(ContextReduction.canReduce(tooLarge))
        assertFalse(ContextReduction.canReduce(null))
        assertFalse(ContextReduction.canReduce(ChatError.RateLimited(30)))
    }

    @Test
    fun theNoteSaysWhatChangedAndThatNothingWasDeleted() {
        val note = ContextReduction.note(ContextReduction.BALANCED, ContextReduction.COMPACT)
        assertTrue(note.contains("older turns were dropped"))
        assertTrue(note.contains("BALANCED to COMPACT"))
        assertTrue(note.contains("Nothing was deleted"))
    }
}
