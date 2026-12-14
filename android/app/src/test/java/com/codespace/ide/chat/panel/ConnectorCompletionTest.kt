package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): a finished sign-in must reach the copilot as a turn, and only a success may
 * start one. The failure wording must never look like a completion.
 */
class ConnectorCompletionTest {

    @Test
    fun onlyASuccessStartsATurn() {
        assertTrue(ConnectorCompletion.isConnected("Gmail connected."))
        assertFalse("an already-connected notice is not a fresh sign-in",
            ConnectorCompletion.isConnected("Gmail is already connected."))
        assertFalse("a failure must not start a turn",
            ConnectorCompletion.isConnected("Couldn't start connecting Gmail: timeout"))
        assertFalse(ConnectorCompletion.isConnected("Authorise Gmail in your browser. Then come back."))
    }

    @Test
    fun theTurnCarriesBothRules() {
        val turn = ConnectorCompletion.turnFor("Gmail")
        assertTrue("it must resume a named task", turn.contains("carry that on now"))
        assertTrue("it must ask when no task was named", turn.contains("ask me what I want to use it for"))
        assertTrue("it must list what the tools allow", turn.contains("list the actions"))
        assertTrue("the service is named", turn.contains("Gmail"))
    }
}
