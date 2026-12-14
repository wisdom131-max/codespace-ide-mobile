package com.codespace.ide.chat.panel

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): "instead of one popping up 2 did" and later "remove the second surface that
 * still mounts". One request is one surface: the card, whose Connect opens setup in place. The two
 * states must never be raised together, and setup must not offer a second dismissal of its own.
 */
class OneConnectorSurfaceTest {

    private val screen = File("src/main/java/com/codespace/ide/chat/panel/ChatPanelScreen.kt").readText()
    private val setup = File("src/main/java/com/codespace/ide/chat/panel/ConnectorSetupInline.kt").readText()

    @Test
    fun raisingTheCardClearsTheSetupPanel() {
        val raise = screen.substringAfter("connectCard = svc").substringBefore("connectorManageMode")
        assertTrue(
            "the card must clear the setup panel in the same breath",
            raise.contains("setupService = null") || screen.substringBefore("connectCard = svc").takeLast(400).contains("setupService = null"),
        )
    }

    @Test
    fun setupIsOnlyReachedFromTheCardsConnect() {
        assertTrue(
            "Connect hands the service to setup",
            screen.contains("onConnect = { setupService = svc; connectCard = null }"),
        )
    }

    @Test
    fun setupOffersNoSecondCancelCard() {
        assertFalse(
            "the owner ruled out a Cancel/Open sign-in page card",
            Regex("Text\\(\"Cancel\"").containsMatchIn(setup),
        )
    }
}
