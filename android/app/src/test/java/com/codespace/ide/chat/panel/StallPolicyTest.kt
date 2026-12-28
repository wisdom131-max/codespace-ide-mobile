package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-28 (owner: "how does their streaming button know to stop or wait, and I want the permanent
 * fix other projects are actually adopting"). Silence only means something when nothing is running.
 */
class StallPolicyTest {

    @Test
    fun aRunningToolSilencesTheClock() {
        assertFalse("a command on screen is work, not a stall", StallPolicy.mayCount("run_command", false))
    }

    @Test
    fun anOpenRetryWaitSilencesTheClock() {
        assertFalse("a retry wait is ours and already said so", StallPolicy.mayCount("", true))
    }

    @Test
    fun aBareSilentRequestIsAllowedToCount() {
        assertTrue("nothing running and no wait: this is the case the clock is for", StallPolicy.mayCount("", false))
    }

    @Test
    fun theSoftRowFiresOnceAtThirtySeconds() {
        assertFalse(StallPolicy.softDue(StallNotice.SOFT_SILENCE_MS - 1, false))
        assertTrue(StallPolicy.softDue(StallNotice.SOFT_SILENCE_MS, false))
        assertFalse("not twice for one span", StallPolicy.softDue(StallNotice.SOFT_SILENCE_MS + 5_000, true))
    }

    @Test
    fun theHardEdgeIsTheTransportTimeout() {
        assertFalse(StallPolicy.hardDue(StreamProgressWatchdog.spanMs() - 1))
        assertTrue(StallPolicy.hardDue(StreamProgressWatchdog.spanMs()))
    }
}
