package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): a raised Connect card must not leave the copilot waiting forever, and it must
 * not be called as if it were connected.
 */
class ConnectorSignInTest {

    @Test
    fun aFreshCardIsNotExpired() {
        val now = 1_000_000L
        assertFalse(ConnectorSignIn.expired(now, now + 60_000L))
        assertFalse(ConnectorSignIn.expired(now, now + ConnectorSignIn.DEADLINE_MS - 1))
    }

    @Test
    fun tenMinutesEndsTheWait() {
        val now = 1_000_000L
        assertTrue(ConnectorSignIn.expired(now, now + ConnectorSignIn.DEADLINE_MS))
        assertTrue(ConnectorSignIn.expired(now, now + ConnectorSignIn.DEADLINE_MS + 5_000L))
    }

    @Test
    fun noCardMeansNothingToExpire() {
        assertFalse(ConnectorSignIn.expired(null, 9_999_999L))
    }

    @Test
    fun theMinutesLeftRoundUpSoAFreshCardSaysTen() {
        val now = 0L
        assertEquals(10, ConnectorSignIn.minutesLeft(now, now))
        assertEquals(1, ConnectorSignIn.minutesLeft(now, now + ConnectorSignIn.DEADLINE_MS - 1))
        assertEquals(0, ConnectorSignIn.minutesLeft(now, now + ConnectorSignIn.DEADLINE_MS + 1))
    }

    @Test
    fun theWaitingMessageForbidsASecondCardAndAnotherCall() {
        val msg = ConnectorSignIn.waiting("Gmail", 7)
        assertTrue(msg.contains("about 7 minute"))
        assertTrue(msg.contains("Do not call the service again"))
        assertTrue(msg.contains("do not raise a second card"))
    }

    @Test
    fun theExpiredMessageSaysItWasNotCompletedAndHowToReturn() {
        val msg = ConnectorSignIn.expiredNotice("Gmail")
        assertTrue(msg.contains("expired after 10 minutes"))
        assertTrue(msg.contains("nothing was called"))
        assertTrue(msg.contains("request_connector"))
    }
}
