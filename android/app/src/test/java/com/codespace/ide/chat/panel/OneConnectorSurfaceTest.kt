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
    fun connectOnTheCardOpensSignInInOneStep() {
        // 2026-12-15 (owner): "it's supposed to be just 1 step I tap connect on the fancy one it
        // takes me to the signing page". Setup is now reached only for a personal-token service,
        // which has no page to open; an OAuth service goes straight to its sign-in page.
        assertTrue(
            "the card decides by service type",
            screen.contains("isPersonalTokenService(svc)"),
        )
        assertTrue(
            "an OAuth service opens its sign-in page from the card",
            screen.contains("connectService(svc, null, connectCtx)"),
        )
        assertFalse(
            "Connect must not hand an OAuth service to the second panel",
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
