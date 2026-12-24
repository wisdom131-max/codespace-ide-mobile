package com.codespace.ide.agent.subagents

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 2026-12-24 (owner): "wait_agent polls once a second rather than waking on an event". The wait now
 * suspends on the board's own signal.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DelegationWaitTest {

    @Before
    fun idle() {
        DelegationCancel.end()
        DelegationState.clear()
    }

    @Test
    fun anIdleBoardReturnsImmediately() = runTest {
        assertTrue(DelegationState.awaitIdle(1_000L))
    }

    @Test
    fun aRunningBatchThatFinishesWakesTheWait() = runTest {
        DelegationCancel.begin()
        val job = launch {
            kotlinx.coroutines.delay(50)
            DelegationCancel.end()
            DelegationState.clear()
        }
        assertTrue("the wait must wake on the signal, not on a poll", DelegationState.awaitIdle(5_000L))
        job.join()
    }

    @Test
    fun theBudgetStillEndsAWaitThatNeverGoesIdle() = runTest {
        DelegationCancel.begin()
        assertFalse(DelegationState.awaitIdle(100L))
        DelegationCancel.end()
    }
}
