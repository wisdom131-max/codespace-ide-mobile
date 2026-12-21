package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G21 (2026-12-21): approval per connector. The default must stay "ask", an unrecognised value must
 * read as "ask", and the gate must actually consult it - the last part is pinned against the source
 * because the gate takes no Context and this project has no Robolectric.
 */
class ConnectorApprovalTest {

    private fun source(path: String): String {
        val candidates = listOf(File(path), File("android/$path"), File("app/$path"))
        return candidates.firstOrNull { it.isFile }?.readText() ?: error("$path not found")
    }

    @After fun clean() = ConnectorApproval.clearForTest()

    @Test fun askingIsTheDefaultAndTheOnlySafeReading() {
        assertEquals(ConnectorApproval.REVIEW, ConnectorApproval.normalize(null))
        assertEquals(ConnectorApproval.REVIEW, ConnectorApproval.normalize(""))
        assertEquals(ConnectorApproval.REVIEW, ConnectorApproval.normalize("AUTO_MAYBE"))
        assertEquals(ConnectorApproval.REVIEW, ConnectorApproval.normalize("review"))
        assertEquals(ConnectorApproval.AUTO, ConnectorApproval.normalize("AUTO"))
        assertEquals(ConnectorApproval.AUTO, ConnectorApproval.normalize(" Auto "))
    }

    @Test fun anUntouchedConnectorStillAsks() {
        assertTrue(ConnectorApproval.requiresReview("gmail"))
        // An unknown service is still a connector call: it asks.
        assertTrue(ConnectorApproval.requiresReview(null))
        assertTrue(ConnectorApproval.requiresReview("   "))
    }

    @Test fun onlyTheTappedConnectorStopsAsking() {
        ConnectorApproval.primeForTest("gmail", ConnectorApproval.AUTO)
        assertFalse("gmail was set to automatic", ConnectorApproval.requiresReview("gmail"))
        assertFalse("and the id is matched case-insensitively", ConnectorApproval.requiresReview("GMAIL"))
        assertTrue("every other connector still asks", ConnectorApproval.requiresReview("slack"))
        assertTrue(ConnectorApproval.requiresReview("github"))
    }

    @Test fun theLabelSaysWhatItDoesRatherThanNamingTheMode() {
        assertTrue(ConnectorApproval.label(ConnectorApproval.REVIEW).contains("ask"))
        assertTrue(ConnectorApproval.label(ConnectorApproval.AUTO).contains("automatic"))
        assertEquals(ConnectorApproval.label(ConnectorApproval.REVIEW), ConnectorApproval.label("nonsense"))
    }

    @Test fun theGateAsksTheConnectorAndNotOnlyTheMethod() {
        val gate = source("src/main/java/com/codespace/ide/agent/AgentFlowGate.kt")
        assertTrue(
            "a connector write must consult the per-connector mode",
            gate.contains("ConnectorApproval.requiresReview(ConnectorConsent.service(argumentsJson))"),
        )
        assertTrue(
            "and the method check must survive, so a read is never forced by this change",
            gate.contains("!ConnectorConsent.isReadOnly(connectorMethod(argumentsJson))"),
        )
    }

    @Test fun theModesAreLoadedBeforeAnyToolCanRun() {
        val app = source("src/main/java/com/codespace/ide/CodeSpaceApplication.kt")
        assertTrue(
            "the gate reads a cache, so startup must fill it from disk",
            app.contains("ConnectorApproval.load(this)"),
        )
    }

    @Test fun theSheetIsTheOnlyPlaceAModeChanges() {
        val sheet = source("src/main/java/com/codespace/ide/ui/screens/ConnectorsHubSheet.kt")
        assertTrue(sheet.contains("ConnectorApproval.cycle(ctx, status.id)"))
        assertTrue("it is per row, so it cannot apply to every connector", sheet.contains("remember(status.id)"))
    }
}
