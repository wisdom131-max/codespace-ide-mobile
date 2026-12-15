package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): the copilot must be able to act on a connected service, not just list one.
 * The family is admitted by intent rather than by core membership, so ordinary work still carries no
 * connector tool and the Agent prompt stays inside its cap.
 */
class ConnectorOfferAdmissionTest {

    private val services = listOf("gmail", "slack", "notion", "jira", "github", "sheets", "calendar")

    @Test
    fun namingAMailActionAdmitsTheFamily() {
        assertTrue(ConnectorOffer.admits("get my mail and summarise the unread ones", services))
        assertTrue(ConnectorOffer.admits("check the inbox for the invoice", services))
    }

    @Test
    fun namingAServiceAdmitsTheFamily() {
        assertTrue(ConnectorOffer.admits("post the release notes to slack", services))
        assertTrue(ConnectorOffer.admits("open the jira ticket and read the comments", services))
        assertTrue(ConnectorOffer.admits("list my github repos", services))
    }

    @Test
    fun ordinaryWorkAdmitsNothing() {
        for (request in listOf(
            "commit this change and push it",
            "rename the function and run the tests",
            "why does the build fail",
            "fix the error message on the login screen",
        )) {
            assertFalse("must not admit connectors: $request", ConnectorOffer.admits(request, services))
        }
    }

    @Test
    fun theOfferActuallyCarriesTheToolsForAMailRequest() {
        val offer = ToolOffer.plan(ChatMode.AGENT, "get my mail and summarise it").names
        assertTrue("use_connector must be offered for a mail request", offer.contains("use_connector"))
        assertTrue("request_connector must be offered too", offer.contains("request_connector"))
        assertTrue("the inventory stays reachable", offer.contains("list_connectors"))
    }

    @Test
    fun theAdmissionRespectsTheTarget() {
        val offer = ToolOffer.plan(ChatMode.AGENT, "get my mail and summarise it")
        assertTrue(
            "the offer must stay inside its target",
            offer.names.size <= ToolMetaIndex.target(ChatMode.AGENT),
        )
    }
}
