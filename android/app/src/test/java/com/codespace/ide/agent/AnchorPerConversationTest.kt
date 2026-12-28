package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-28 (owner: "a new chat ... continued the work from the last session which is a big leak").
 *
 * The pinned ask used to be one value for the whole process, so a new chat inherited the previous
 * chat's task. It is now owned by a conversation, in Codex's shape: the objective lives in the thread.
 */
class AnchorPerConversationTest {

    @Test
    fun aNewConversationStartsWithNoAsk() {
        RequestAnchor.claim("chat-one")
        RequestAnchor.anchor("install the skills from the zip")
        assertEquals("install the skills from the zip", RequestAnchor.current())

        RequestAnchor.claim("chat-two")
        assertEquals("a different conversation inherits nothing", "", RequestAnchor.current())
        assertFalse("and its block says nothing about the old task", RequestAnchor.block().contains("skills"))
    }

    @Test
    fun theSameConversationKeepsItsAskAcrossTurns() {
        RequestAnchor.claim("chat-three")
        RequestAnchor.anchor("install the skills from the zip")
        RequestAnchor.claim("chat-three")
        assertEquals(
            "re-claiming the same conversation must not wipe its own ask",
            "install the skills from the zip", RequestAnchor.current(),
        )
        assertTrue(RequestAnchor.block().contains("skills"))
    }
}
