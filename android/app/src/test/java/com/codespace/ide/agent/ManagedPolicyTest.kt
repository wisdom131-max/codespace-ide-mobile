package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G22 (2026-12-21): the managed policy layer and the per-tool override, the last two links of the
 * approval chain Codex resolves (connectors/src/app_tool_policy.rs). The rules pinned here:
 *
 *  - a policy, when present, wins outright over the owner's setting; it is not combined with it;
 *  - Codex's own vocabulary (prompt, writes, approve, auto) is understood, not ignored;
 *  - anything unreadable reads as ASK, never automatic;
 *  - with no policy file at all, nothing changes from before this existed.
 */
class ManagedPolicyTest {

    @After fun clean() {
        ManagedPolicy.resetForTest()
        ConnectorApproval.clearForTest()
    }

    @Test fun noPolicyChangesNothing() {
        ManagedPolicy.resetForTest()
        ConnectorApproval.primeForTest("slack", ConnectorApproval.AUTO)
        assertFalse("the owner's automatic setting stands", ConnectorApproval.requiresReview("slack"))
        assertEquals(null, ManagedPolicy.connectorMode("slack"))
    }

    @Test fun aPolicyOutranksTheOwnersSetting() {
        ManagedPolicy.primeForTest(ManagedPolicy.Policy(connectors = mapOf("slack" to McpApproval.REVIEW), locked = true))
        ConnectorApproval.primeForTest("slack", ConnectorApproval.AUTO)
        assertTrue("the policy asks even though the owner said automatic", ConnectorApproval.requiresReview("slack"))
    }

    @Test fun aPolicyCanAlsoBeStricterThanTheDefault() {
        ManagedPolicy.primeForTest(ManagedPolicy.Policy(defaultMode = McpApproval.REVIEW))
        ConnectorApproval.primeForTest("gmail", ConnectorApproval.AUTO)
        assertTrue(ConnectorApproval.requiresReview("gmail"))
        assertEquals("and the default covers a connector nobody listed", McpApproval.REVIEW,
            ManagedPolicy.connectorMode("jira"))
    }

    @Test fun codexsOwnVocabularyIsUnderstood() {
        assertEquals(McpApproval.REVIEW, ManagedPolicy.normalize("prompt"))
        assertEquals(McpApproval.REVIEW, ManagedPolicy.normalize("writes"))
        assertEquals(McpApproval.AUTO, ManagedPolicy.normalize("auto"))
        assertEquals(McpApproval.AUTO, ManagedPolicy.normalize("approve"))
        assertEquals("an unknown word is never automatic", McpApproval.REVIEW, ManagedPolicy.normalize("whatever"))
        assertEquals(McpApproval.REVIEW, ManagedPolicy.normalize(null))
    }

    @Test fun theFileIsParsedInFull() {
        val p = ManagedPolicy.parse(
            """
            { "locked": true, "defaultApprovalMode": "prompt",
              "mcp": { "github": { "approvalMode": "writes",
                                   "tools": { "create_issue": { "approvalMode": "approve" } } } },
              "connectors": { "Slack": { "approvalMode": "review" } } }
            """.trimIndent()
        )
        assertEquals(McpApproval.REVIEW, p.defaultMode)
        assertEquals(McpApproval.REVIEW, p.mcp["github"])
        assertEquals(McpApproval.AUTO, p.mcpTools["github/create_issue"])
        assertEquals("connector ids are matched case-insensitively", McpApproval.REVIEW, p.connectors["slack"])
        assertTrue(p.locked)
    }

    @Test fun aToolBeatsItsServerAndTheServerBeatsTheDefault() {
        ManagedPolicy.primeForTest(
            ManagedPolicy.Policy(
                defaultMode = McpApproval.REVIEW,
                mcp = mapOf("github" to McpApproval.REVIEW),
                mcpTools = mapOf("github/list_issues" to McpApproval.AUTO),
            )
        )
        assertEquals(McpApproval.AUTO, ManagedPolicy.mcpToolMode("github", "list_issues"))
        assertEquals("an unlisted tool falls to its server", McpApproval.REVIEW,
            ManagedPolicy.mcpToolMode("github", "create_issue"))
        assertEquals("an unlisted server falls to the default", McpApproval.REVIEW,
            ManagedPolicy.mcpToolMode("other", "anything"))
    }

    @Test fun anUnreadableFileIsNotAPermissiveOne() {
        ManagedPolicy.resetForTest()
        var threw = false
        try { ManagedPolicy.parse("{ not json") } catch (_: Exception) { threw = true }
        assertTrue("parse must refuse rather than guess", threw)
        // load() turns that refusal into "no policy", and the gate then asks as before.
        ConnectorApproval.primeForTest("slack", ConnectorApproval.AUTO)
        assertEquals(null, ManagedPolicy.connectorMode("slack"))
        assertFalse(ConnectorApproval.requiresReview("slack"))
    }

    @Test fun aLockIsOnlyReportedWhenThePolicyActuallyNamesThatThing() {
        ManagedPolicy.primeForTest(
            ManagedPolicy.Policy(
                mcp = mapOf("github" to McpApproval.REVIEW),
                mcpTools = mapOf("github/create_issue" to McpApproval.REVIEW),
                connectors = mapOf("slack" to McpApproval.REVIEW),
                locked = true,
            )
        )
        assertTrue(ManagedPolicy.locks(ManagedPolicy.Kind.MCP_SERVER, "github"))
        assertTrue(ManagedPolicy.locks(ManagedPolicy.Kind.MCP_TOOL, "github/create_issue"))
        assertTrue(ManagedPolicy.locks(ManagedPolicy.Kind.CONNECTOR, "Slack"))
        assertFalse("a server the policy never names is still the owner's", ManagedPolicy.locks(ManagedPolicy.Kind.MCP_SERVER, "local"))
    }
}
