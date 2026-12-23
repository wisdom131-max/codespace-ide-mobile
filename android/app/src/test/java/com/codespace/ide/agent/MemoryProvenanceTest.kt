package com.codespace.ide.agent

import com.codespace.ide.agent.facts.Fact
import com.codespace.ide.agent.facts.FactCategory
import com.codespace.ide.agent.facts.FactRetrieval
import com.codespace.ide.agent.facts.FactScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-23 (audit, his recording): the copilot answered "do you remember what we were talking
 * about" with memories from other sessions and never said so. Three separate faults, each pinned
 * here: a recalled memory did not name its source, a fact the copilot saved recorded no source at
 * all, and the injected block ignored session ownership entirely.
 */
class MemoryProvenanceTest {

    private fun fact(id: String, content: String, conversation: String? = null, owner: String = "") = Fact(
        id = id,
        content = content,
        scope = FactScope.USER,
        category = FactCategory.GENERAL,
        sourceConversationId = conversation,
        sessionOwner = owner,
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_000_000L,
    )

    @Test
    fun aFactFromAnotherChatSaysSoAndAFactFromThisOneDoesNot() {
        val mine = fact("a", "prefers dark themes", conversation = "chat-1")
        val theirs = fact("b", "uses Gradle 8", conversation = "chat-2")
        assertEquals("this chat", AgentMemory.sourceClause(mine, "chat-1"))
        assertTrue(AgentMemory.sourceClause(theirs, "chat-1").startsWith("from another chat"))
        assertEquals("source not recorded", AgentMemory.sourceClause(fact("c", "x"), "chat-1"))
    }

    @Test
    fun theInjectedBlockLabelsAFactFromAnotherChat() {
        val block = FactRetrieval.block(
            listOf(
                fact("a", "prefers dark themes", conversation = "chat-1"),
                fact("b", "uses Gradle 8", conversation = "chat-2"),
            ),
            maxChars = 900,
            nowMs = 1_700_000_100_000L,
            sessionId = "chat-1",
        )
        assertTrue("own chat is not labelled", block.contains("user/general] prefers dark themes"))
        assertTrue("another chat IS labelled", block.contains("user/general/other-chat] uses Gradle 8"))
    }

    @Test
    fun aSessionScopedFactNeverReachesAnotherSessionsBlock() {
        // The tool path already refused this; the prompt block did not. Same rule now.
        val other = fact("b", "secret to chat-2", conversation = "chat-2", owner = "chat-2")
        assertFalse(
            "a fact owned by another session must not be injectable",
            AgentMemory.sessionAllows(other.sessionOwner, MemoryScope.CURRENT_SESSION, "chat-1"),
        )
        assertTrue(
            "and it is injectable in its own session",
            AgentMemory.sessionAllows(other.sessionOwner, MemoryScope.CURRENT_SESSION, "chat-2"),
        )
    }

    @Test
    fun aGlobalFactIsStillVisibleEverywhere() {
        assertTrue(AgentMemory.sessionAllows("", MemoryScope.CURRENT_SESSION, "chat-1"))
    }
}
