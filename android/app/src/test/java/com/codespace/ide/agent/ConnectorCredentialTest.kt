package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorCredentialTest {

    @Test
    fun anOauthServiceSignsInOnItsOwnPage() {
        assertEquals(ConnectorCredential.Kind.OAUTH, ConnectorCredential.kindOf("slack", "oauth"))
        assertEquals(ConnectorCredential.Kind.OAUTH, ConnectorCredential.kindOf("gmail", "OAUTH"))
    }

    @Test
    fun aTokenServiceIsKnownFromTheOneList() {
        assertEquals(ConnectorCredential.Kind.PERSONAL_TOKEN, ConnectorCredential.kindOf("render", ""))
        assertEquals(ConnectorCredential.Kind.PERSONAL_TOKEN, ConnectorCredential.kindOf("stripe", "oauth"))
    }

    @Test
    fun anUnknownServiceHasNoCredential() {
        assertEquals(ConnectorCredential.Kind.NONE, ConnectorCredential.kindOf("nosuchservice", ""))
    }

    @Test
    fun aWrongKindNeverStandsInForTheRightOne() {
        assertTrue(ConnectorCredential.accepts(ConnectorCredential.Kind.OAUTH, ConnectorCredential.Kind.OAUTH))
        assertFalse(
            ConnectorCredential.accepts(
                ConnectorCredential.Kind.OAUTH,
                ConnectorCredential.Kind.PERSONAL_TOKEN,
            ),
        )
    }

    @Test
    fun theRouteSaysWhatTheOwnerMustDo() {
        assertTrue(ConnectorCredential.route(ConnectorCredential.Kind.OAUTH, "Slack").contains("own page"))
        assertTrue(
            ConnectorCredential.route(ConnectorCredential.Kind.PERSONAL_TOKEN, "Render")
                .contains("personal token"),
        )
        assertTrue(
            ConnectorCredential.route(ConnectorCredential.Kind.NONE, "Slack").contains("no credential"),
        )
    }
}
