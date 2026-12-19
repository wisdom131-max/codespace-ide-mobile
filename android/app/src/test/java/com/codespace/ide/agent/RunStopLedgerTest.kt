package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C3 (2026-12-19). Stopping a run cancels its coroutine, which surfaces as a Throwable in the same
 * handler that reports a crash. Without this flag the model would be told "command finished" for a
 * command it had just stopped, and would read its own stop as a result.
 */
class RunStopLedgerTest {

    @After fun clean() = RunStopLedger.clear()

    @Test
    fun aDeliberateStopIsRememberedOnceAndOnlyOnce() {
        RunStopLedger.mark(5)
        assertTrue("the failure path sees it was a stop", RunStopLedger.consume(5))
        assertFalse("a later death of the same id is not a stop", RunStopLedger.consume(5))
    }

    @Test
    fun aRunThatWasNeverStoppedIsReported() {
        assertFalse(RunStopLedger.consume(99))
    }
}
