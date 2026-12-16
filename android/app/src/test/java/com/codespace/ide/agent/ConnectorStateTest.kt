package com.codespace.ide.agent

import com.codespace.ide.data.ConnectorsApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): every listed service must carry one explicit state and its own next step, so
 * the copilot stops improvising a route.
 */
class ConnectorStateTest {

    private val now = 10_000_000L

    @Test
    fun connectedWinsOverEveryOtherInput() {
        assertEquals(
            ConnectorState.State.CONNECTED,
            ConnectorState.of(configured = false, connected = true, signInStartedAt = now, nowMs = now),
        )
        assertEquals("[CONNECTED]", ConnectorState.label(ConnectorState.State.CONNECTED))
        assertNull(
            "a connected service takes the permissions route, not a connect route",
            ConnectorState.next(ConnectorState.State.CONNECTED, "gmail", "Gmail", 0),
        )
    }

    @Test
    fun anUnconfiguredProviderSaysSoInsteadOfOfferingACard() {
        val state = ConnectorState.of(configured = false, connected = false, signInStartedAt = null, nowMs = now)
        assertEquals(ConnectorState.State.NOT_CONFIGURED, state)
        val next = ConnectorState.next(state, "slack", "Slack", 0).orEmpty()
        assertTrue(next.contains("has not set up this provider"))
        assertFalse("it must not send the owner to a card", next.contains("request_connector"))
    }

    @Test
    fun aReadyServiceCarriesTheCardRoute() {
        val state = ConnectorState.of(configured = true, connected = false, signInStartedAt = null, nowMs = now)
        assertEquals(ConnectorState.State.READY, state)
        assertEquals("[available]", ConnectorState.label(state))
        val next = ConnectorState.next(state, "gmail", "Gmail", 0).orEmpty()
        assertTrue(next.contains("request_connector(service \"gmail\")"))
    }

    @Test
    fun aLiveCardIsPendingAndNeverAsksForASecondOne() {
        val state = ConnectorState.of(
            configured = true, connected = false, signInStartedAt = now - 60_000L, nowMs = now,
        )
        assertEquals(ConnectorState.State.SIGN_IN_PENDING, state)
        assertEquals("[sign-in card open]", ConnectorState.label(state))
        val next = ConnectorState.next(state, "gmail", "Gmail", 9).orEmpty()
        assertTrue(next.contains("Do not call the service again"))
        assertTrue(next.contains("do not raise a second card"))
    }

    @Test
    fun aCardPastItsDeadlineIsExpiredAndPointsAtOneFreshCard() {
        val state = ConnectorState.of(
            configured = true, connected = false,
            signInStartedAt = now - ConnectorSignIn.DEADLINE_MS, nowMs = now,
        )
        assertEquals(ConnectorState.State.SIGN_IN_EXPIRED, state)
        assertEquals("[sign-in expired]", ConnectorState.label(state))
        assertNotNull(ConnectorState.next(state, "gmail", "Gmail", 0))
        assertTrue(ConnectorState.next(state, "gmail", "Gmail", 0)!!.contains("request_connector"))
    }

    @Test
    fun theListingNamesTheOpenCardForItsOwnServiceOnly() {
        val statuses = listOf(
            ConnectorsApiClient.ConnectorStatus(
                id = "gmail", name = "Gmail", connected = false, configured = true,
                scope = null, authType = "oauth",
            ),
            ConnectorsApiClient.ConnectorStatus(
                id = "notion", name = "Notion", connected = false, configured = true,
                scope = null, authType = "oauth",
            ),
        )
        val text = AgentConnectorManager.formatStatuses(
            statuses,
            signInServiceArg = "gmail",
            signInStartedAtArg = now - 60_000L,
            nowMs = now,
        )
        assertTrue("Gmail must read as an open card", text.contains("[sign-in card open] Gmail"))
        assertTrue("Notion must stay available", text.contains("[available] Notion"))
    }
}
