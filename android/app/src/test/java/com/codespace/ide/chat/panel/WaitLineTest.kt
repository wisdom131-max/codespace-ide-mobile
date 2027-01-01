package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-01 (a dead wire, closed). WorkingState.waitingLine had no caller anywhere, so a slow
 * provider's first word and a queued message were never explained on screen. The line is now drawn,
 * and this pins when: a queue always, silence only after the threshold, so a fast turn is not
 * narrated at.
 */
class WaitLineTest {

    @Test
    fun aQueuedMessageIsAlwaysExplained() {
        assertTrue(WorkingState.waitingLineVisible(queued = 1, awaitingFirstWord = false, waitedMs = 0L))
    }

    @Test
    fun silenceIsNotNarratedBeforeTheThreshold() {
        assertFalse(
            WorkingState.waitingLineVisible(
                queued = 0,
                awaitingFirstWord = true,
                waitedMs = WorkingState.WAIT_LINE_AFTER_MS - 1,
            ),
        )
    }

    @Test
    fun silenceIsExplainedAtTheThreshold() {
        assertTrue(
            WorkingState.waitingLineVisible(
                queued = 0,
                awaitingFirstWord = true,
                waitedMs = WorkingState.WAIT_LINE_AFTER_MS,
            ),
        )
    }

    @Test
    fun aTurnThatIsNotWaitingSaysNothing() {
        assertFalse(
            WorkingState.waitingLineVisible(queued = 0, awaitingFirstWord = false, waitedMs = 60_000L),
        )
    }
}
