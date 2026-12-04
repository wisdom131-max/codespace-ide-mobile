package com.codespace.ide.agent.subagents

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REQUEST (2026-12-04): sub-agents must be stoppable.
 *
 * The scheduler had a CANCELLED state and a `cancel` function with no caller, so a delegated batch
 * could not be stopped by anyone. This pins the flag the batch checks between steps.
 */
class DelegationCancelTest {

    @After
    fun clean() = DelegationCancel.end()

    @Test
    fun aFreshBatchIsNotStopped() {
        DelegationCancel.begin()
        assertTrue(DelegationCancel.running)
        assertFalse(DelegationCancel.isStopped())
    }

    @Test
    fun aStopRequestIsVisibleToTheRunningBatch() {
        DelegationCancel.begin()
        DelegationCancel.requestStop("user pressed stop")
        assertTrue(DelegationCancel.isStopped())
        assertEquals("user pressed stop", DelegationCancel.stopReason())
    }

    @Test
    fun theEndOfABatchClearsTheFlagSoTheNextOneRuns() {
        DelegationCancel.begin()
        DelegationCancel.requestStop()
        DelegationCancel.end()
        assertFalse(DelegationCancel.isStopped())
        assertFalse(DelegationCancel.running)
        assertEquals("", DelegationCancel.stopReason())
    }

    @Test
    fun beginningAgainNeverInheritsAnOldStop() {
        DelegationCancel.requestStop("old")
        DelegationCancel.begin()
        assertFalse(DelegationCancel.isStopped())
        assertTrue(DelegationCancel.running)
    }
}
