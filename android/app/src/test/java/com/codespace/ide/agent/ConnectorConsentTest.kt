package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-14 (owner): consent must tell a read from a write, and name what it is asking for. */
class ConnectorConsentTest {

    private fun call(method: String?, endpoint: String = "/messages") =
        """{"service":"gmail","method":""" + (method?.let { "\"$it\"" } ?: "null") +
            ""","endpoint":"$endpoint"}"""

    @Test
    fun onlyAReadMethodCountsAsARead() {
        assertTrue(ConnectorConsent.isReadOnly("GET"))
        assertTrue(ConnectorConsent.isReadOnly("get"))
        assertTrue(ConnectorConsent.isReadOnly(" HEAD "))
        assertTrue(ConnectorConsent.isReadOnly("OPTIONS"))
    }

    @Test
    fun anythingThatCouldChangeSomethingIsNotARead() {
        assertFalse(ConnectorConsent.isReadOnly("POST"))
        assertFalse(ConnectorConsent.isReadOnly("PATCH"))
        assertFalse(ConnectorConsent.isReadOnly("DELETE"))
        assertFalse(ConnectorConsent.isReadOnly("PUT"))
        assertFalse("a missing method is treated as a write", ConnectorConsent.isReadOnly(null))
        assertFalse(ConnectorConsent.isReadOnly(""))
    }

    @Test
    fun theCardNamesServiceMethodAndEndpoint() {
        assertEquals("gmail GET /messages", ConnectorConsent.describe(call("GET")))
        assertEquals("gmail POST /send", ConnectorConsent.describe(call("POST", "/send")))
        assertTrue(ConnectorConsent.describe(null).startsWith("connector CALL"))
    }

    @Test
    fun theVerbIsNeverHidden() {
        assertTrue(ConnectorConsent.intent(call("GET")).startsWith("Read"))
        assertTrue(ConnectorConsent.intent(call("POST")).startsWith("Change"))
        assertTrue("no method is a change", ConnectorConsent.intent(null).startsWith("Change"))
    }

    @Test
    fun aReadIsGatedButNotForced() {
        assertFalse(
            "a read may be allowed for the session",
            AgentFlowGate.requiresForcedApproval("use_connector", call("GET")),
        )
        assertTrue(
            "a write is always forced",
            AgentFlowGate.requiresForcedApproval("use_connector", call("POST")),
        )
        assertTrue(
            "no method named is a write",
            AgentFlowGate.requiresForcedApproval("use_connector", """{"service":"gmail"}"""),
        )
        assertTrue(
            "service_write keeps the hard rule",
            AgentFlowGate.requiresForcedApproval("service_write", call("GET")),
        )
        assertTrue(
            "MCP keeps the hard rule",
            AgentFlowGate.requiresForcedApproval("mcp_filesystem_read", call("GET")),
        )
        assertTrue(
            "the name-only form still forces every connector call",
            AgentFlowGate.requiresForcedApproval("use_connector"),
        )
    }
}
