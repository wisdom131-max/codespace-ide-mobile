package com.codespace.ide.agent

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-17 (owner): "tapping allow connector for this session and when he wants to use it again
 * in the same session it still prompts me".
 *
 * Two faults met in the gate. The forced rule was re-derived from the bare tool name inside
 * [AgentFlowGate.awaitApproval], so the 2026-12-14 read/write distinction never reached it and every
 * connector call asked no matter what the owner had already allowed. And the session key
 * fingerprinted the arguments, which for a connector means the exact query, so a second read was a
 * brand new question.
 *
 * These tests pin the fix AND the safety that must survive it: a command still fingerprints its
 * arguments, and a connector WRITE is still forced, so no session grant can cover it.
 */
class AgentFlowGateSessionScopeTest {

    private fun connector(service: String, method: String, endpoint: String) =
        """{"service":"$service","method":"$method","endpoint":"$endpoint"}"""

    @After
    fun cleanUp() {
        AgentFlowGate.clearSessionApprovals()
    }

    @Test
    fun aReadIsNotForcedButAWriteStillIs() {
        assertFalse(
            "a GET egresses but cannot change anything",
            AgentFlowGate.requiresForcedApproval("use_connector", connector("gmail", "GET", "/messages")),
        )
        assertTrue(
            "a POST is still forced, so no grant can cover it",
            AgentFlowGate.requiresForcedApproval("use_connector", connector("gmail", "POST", "/messages/send")),
        )
        assertTrue(
            "an unparseable call is treated as a write",
            AgentFlowGate.requiresForcedApproval("use_connector", null),
        )
    }

    @Test
    fun aConnectorGrantCoversTheServiceNotTheExactQuery() {
        val first = AgentFlowGate.sessionKeyFor(
            "use_connector", connector("gmail", "GET", "/messages?q=is:unread"), "gmail GET /messages?q=is:unread",
        )
        val second = AgentFlowGate.sessionKeyFor(
            "use_connector", connector("gmail", "GET", "/messages?q=is:read"), "gmail GET /messages?q=is:read",
        )
        assertEquals("the same connector must not ask twice for a new query", first, second)
    }

    @Test
    fun aGrantOnOneConnectorDoesNotCoverAnother() {
        val gmail = AgentFlowGate.sessionKeyFor("use_connector", connector("gmail", "GET", "/messages"), "s")
        val drive = AgentFlowGate.sessionKeyFor("use_connector", connector("gdrive", "GET", "/files"), "s")
        assertNotEquals("consent for one service is not consent for all of them", gmail, drive)
    }

    @Test
    fun aCommandGrantStillFingerprintsItsArguments() {
        // 8.4 must survive: allowing one command must not allow every later command.
        val status = AgentFlowGate.sessionKeyFor("run_command", null, "git status")
        val tests = AgentFlowGate.sessionKeyFor("run_command", null, "npm test")
        assertNotEquals("a different command is a different question", status, tests)
        assertEquals("the same command stays the same question", status, AgentFlowGate.sessionKeyFor("run_command", null, "git status"))
    }

    @Test
    fun aWritePathStillFingerprints() {
        val a = AgentFlowGate.sessionKeyFor("write_file", null, "path=src/A.kt")
        val b = AgentFlowGate.sessionKeyFor("write_file", null, "path=src/B.kt")
        assertNotEquals("allowing one write path must not allow another", a, b)
    }

    @Test
    fun aSessionGrantForAReadIsHonouredWithoutACard() = runBlocking {
        // The wiring itself: the resolved policy, not the bare tool name, decides.
        val verdict = AgentFlowGate.awaitDecision(
            toolName = "use_connector",
            argsSummary = "gmail GET /messages",
            autoApproved = false,
            sessionAllowed = true,
            forced = false,
        )
        assertEquals(AgentFlowGate.ApprovalVerdict.APPROVED, verdict)
    }

    @Test
    fun aForcedCallAsksEvenWhenEverythingElseSaysYes() = runBlocking {
        // A connector write: forced, so neither the session set nor AUTO_ALL may answer for it.
        // No card can be shown here, so it must NOT come back approved; the wait is bounded by the
        // injectable timeout rather than the production ten minutes.
        val verdict = AgentFlowGate.awaitDecision(
            toolName = "use_connector",
            argsSummary = "gmail POST /messages/send",
            autoApproved = true,
            sessionAllowed = true,
            forced = true,
            timeoutMs = 30L,
        )
        assertEquals(AgentFlowGate.ApprovalVerdict.TIMEOUT, verdict)
    }
}
