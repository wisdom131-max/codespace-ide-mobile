package com.codespace.ide.agent.research

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-02 (owner: session B showing "No usable results" for research it never did). Both stores
 * were device-wide, so a second conversation inherited the first one's question, its 19 sources and
 * its follow-ups. Codex keeps a thread's work in that thread.
 */
class ResearchScopingTest {

    @After
    fun reset() {
        ResearchOutcome.clear()
    }

    @Test
    fun anotherConversationsFollowUpsAreNotTaken() {
        ResearchOutcome.record(listOf("search again"), listOf("version"), conversationId = "s_a")
        assertNull("session B must not inherit session A's work",
            ResearchOutcome.take("s_b"))
        assertTrue("and A still has it", ResearchOutcome.take("s_a") != null)
    }

    @Test
    fun theSameConversationGetsItsOwnFollowUps() {
        ResearchOutcome.record(listOf("search again"), emptyList(), conversationId = "s_a")
        val p = ResearchOutcome.take("s_a")
        assertEquals(listOf("search again"), p?.followUps)
    }

    @Test
    fun theHistoryFileIsKeyedByConversation() {
        assertEquals("default", ResearchHistory.fileKey(""))
        assertEquals("s_alpha", ResearchHistory.fileKey("s_alpha"))
        assertEquals("a_b_c", ResearchHistory.fileKey("a/b c"))
    }
}
