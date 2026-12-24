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

    @Test fun `compact keeps the newest twelve`() {
        // 2026-12-24: the compact window moved 6 -> 12 with the rest of the widening.
        val h = (1..20).map { msg("$it", 10) }
        val sel = HistoryBudget.select(h, HistoryMode.COMPACT)
        assertEquals((9..20).map { "$it" }, sel.map { it.id })
    }

    @Test fun `short list returned as-is`() {
        val h = listOf(msg("a", 10))
        assertTrue(HistoryBudget.select(h, HistoryMode.COMPACT) === h)
    }

    @Test fun `char cap drops oldest first, newest always survives`() {
        val h = (1..10).map { msg("$it", 3_000) } // 30k chars, COMPACT cap 24k
        val sel = HistoryBudget.select(h, HistoryMode.COMPACT)
        assertEquals((3..10).map { "$it" }, sel.map { it.id })
    }

    @Test fun `unknown mode name falls back to balanced`() {
        assertEquals(HistoryMode.BALANCED, HistoryMode.parse("nope"))
        assertEquals(HistoryMode.FULL, HistoryMode.parse("full"))
    }
}
