package com.codespace.ide.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): "2 connect panels and that's not what I want I want just 1 which is the fancy
 * one". The fancy card's Connect opens the provider's sign-in page in one step; the inline form is
 * kept only for services that sign in with a personal token, because they have no page to open.
 */
class ConnectorOneStepTest {

    @Test fun oauthServicesDoNotNeedTheInlineForm() {
        assertFalse(AgentConnectorManager.isPersonalTokenService("slack"))
        assertFalse(AgentConnectorManager.isPersonalTokenService("gmail"))
        assertFalse(AgentConnectorManager.isPersonalTokenService("github"))
    }

    @Test fun tokenServicesStillGetTheForm() {
        assertTrue(AgentConnectorManager.isPersonalTokenService("vercel"))
        assertTrue(AgentConnectorManager.isPersonalTokenService("cloudflare"))
        assertTrue(AgentConnectorManager.isPersonalTokenService("render"))
    }

    @Test fun anUnknownNameIsNotTreatedAsATokenService() {
        assertFalse(AgentConnectorManager.isPersonalTokenService("not-a-service"))
        assertFalse(AgentConnectorManager.isPersonalTokenService(""))
    }
}
