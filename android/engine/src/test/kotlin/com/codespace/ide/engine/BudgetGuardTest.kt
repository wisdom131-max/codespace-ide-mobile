package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetGuardTest {

    @Test fun `within budget passes`() {
        assertNull(BudgetGuard.checkPayload(1_000, 48_000))
    }

    @Test fun `over budget refuses with plain verdict`() {
        val e = BudgetGuard.checkPayload(49_000, 48_000)
        assertTrue(e != null && e.userVerdict.contains("49k"))
    }

    @Test fun `token estimate is chars over four`() {
        assertEquals(25, BudgetGuard.estimateTokens("x".repeat(101)))
    }
}

class HistoryBudgetTest {

    private fun msg(id: String, len: Int) = ChatMessage(id, ChatRole.USER, "m".repeat(len))

    @Test fun `no mode cuts the thread by a message count`() {
        // 2026-12-28 (owner: "if it's not [helpful] match codex's own"). A count cut dropped a
        // conversation at 12 messages whatever the tokens weighed, which was the forgetting he
        // reported. Codex has no count: the whole thread travels until the TOKEN limit is reached.
        val h = (1..20).map { msg("$it", 10) }
        for (mode in HistoryMode.entries) {
            val sel = HistoryBudget.select(h, mode)
            assertEquals("$mode keeps the whole thread", h.map { it.id }, sel.map { it.id })
        }
    }

    @Test fun `short list returned as-is`() {
        val h = listOf(msg("a", 10))
        assertTrue(HistoryBudget.select(h, HistoryMode.COMPACT) === h)
    }

    @Test fun `the hard request budget still drops oldest first and keeps the newest`() {
        // A different bound, and a real one: what a provider will accept. Unchanged by the mode work.
        val h = (1..10).map { msg("$it", 3_000) }
        val fit = HistoryBudget.fit(h, HistoryMode.COMPACT, systemChars = 0, budgetChars = 24_000)
        assertEquals("newest always survives", "10", fit.messages.last().id)
        assertTrue("older turns were dropped to fit", fit.droppedMessages > 0)
    }

    @Test fun `unknown mode name falls back to balanced`() {
        assertEquals(HistoryMode.BALANCED, HistoryMode.parse("nope"))
        assertEquals(HistoryMode.FULL, HistoryMode.parse("full"))
    }
}
