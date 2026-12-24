package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 2026-12-24, batch three. The repeat guard now keys on the OUTCOME: the same call returning
 * something different is progress, not a loop, and the real result is never replaced.
 */
class StuckDetectorOutcomeTest {

    @Before
    fun clean() = StuckDetector.reset()

    @Test
    fun theSameCallWithADifferentResultIsNotALoop() {
        repeat(StuckDetector.LIMIT + 2) { i ->
            val out = StuckDetector.withAdvice("read_file", "a.kt", "content attempt $i")
            assertFalse("a changing result must never be called a loop", out.contains("STOP"))
            assertEquals("content attempt $i", out)
        }
    }

    @Test
    fun theSameCallWithTheSameOutcomeKeepsItsResultAndGainsTheAdvice() {
        var last = ""
        repeat(StuckDetector.LIMIT) {
            last = StuckDetector.withAdvice("run_command", "gradle test", "Exit code 1")
        }
        assertTrue("the real output must survive", last.startsWith("Exit code 1"))
        assertTrue("the advice must be appended", last.contains("STOP"))
        assertTrue(last.contains("gradle test"))
    }

    @Test
    fun adviceFiresOnceThenTheGuardClearsItself() {
        repeat(StuckDetector.LIMIT) { StuckDetector.withAdvice("t", "x", "same") }
        val after = StuckDetector.withAdvice("t", "x", "same")
        assertFalse("one stop must not cascade into permanent blocking", after.contains("STOP"))
    }

    @Test
    fun resetClearsTheOutcomeHistory() {
        repeat(StuckDetector.LIMIT - 1) { StuckDetector.withAdvice("t", "x", "same") }
        StuckDetector.reset()
        val out = StuckDetector.withAdvice("t", "x", "same")
        assertFalse(out.contains("STOP"))
    }
}
