package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** D6: the shape of Codex's rollout budget, pinned. */
class RolloutBudgetTest {

    private val cfg = RolloutBudget.Config(
        limitUnits = 1_000L,
        reminders = listOf(400L, 100L),
    )

    @Before fun setUp() {
        RolloutBudget.clearAll()
        RolloutBudget.configure(cfg)
    }

    @After fun tearDown() {
        RolloutBudget.clearAll()
        RolloutBudget.configure(RolloutBudget.Config())
    }

    @Test
    fun prefillWeighsLessThanWhatTheModelWrites() {
        val out = RolloutBudget.weigh(1_000, 1_000, cfg)
        assertEquals(1_000.0 * 0.2 + 1_000.0 * 1.0, out, 0.001)
    }

    @Test
    fun spendingAccumulatesAcrossTurnsOfOneRollout() {
        RolloutBudget.onUsage("c1", 0, 300)
        RolloutBudget.onUsage("c1", 0, 200)
        assertEquals(500L, RolloutBudget.posted("c1"))
        assertEquals(500L, RolloutBudget.remaining("c1"))
    }

    @Test
    fun oneRolloutDoesNotSpendAnothersBudget() {
        RolloutBudget.onUsage("c1", 0, 900)
        assertEquals(0L, RolloutBudget.posted("c2"))
        assertFalse(RolloutBudget.isExhausted("c2"))
    }

    @Test
    fun aThresholdCrossedProducesOneReminderAndTheIndexRecordsIt() {
        // Their `reminder_at_context_start` default: a thread's first window states the balance.
        assertNotNull("a new window restates the balance", RolloutBudget.pendingReminder("c1", "w1"))
        RolloutBudget.markReminderDelivered("c1", "w1")
        RolloutBudget.onUsage("c1", 0, 700) // 300 left: past 400 and past 100
        val reminder = RolloutBudget.pendingReminder("c1", "w1")
        assertNotNull(reminder)
        RolloutBudget.markReminderDelivered("c1", "w1")
        assertNull("the same threshold must not repeat", RolloutBudget.pendingReminder("c1", "w1"))
    }

    @Test
    fun aNewContextWindowRestatesTheBalance() {
        RolloutBudget.markReminderDelivered("c1", "w1")
        assertNotNull(RolloutBudget.pendingReminder("c1", "w2"))
    }

    @Test
    fun aFreshWindowDoesNotRestateWhenTheSettingIsOff() {
        RolloutBudget.configure(cfg.copy(reminderAtContextStart = false))
        RolloutBudget.markReminderDelivered("c1", "w1")
        assertNull(RolloutBudget.pendingReminder("c1", "w2"))
    }

    @Test
    fun spendingPastTheCeilingMarksItExhausted() {
        RolloutBudget.onUsage("c1", 0, 1_001)
        assertTrue(RolloutBudget.isExhausted("c1"))
        assertEquals(0L, RolloutBudget.remaining("c1"))
    }

    @Test
    fun spendingExactlyTheCeilingIsAllowed() {
        RolloutBudget.onUsage("c1", 0, 1_000)
        assertFalse("their rule: spending exactly the limit is allowed", RolloutBudget.isExhausted("c1"))
    }

    @Test
    fun enforcementOffNeverReportsExhaustion() {
        RolloutBudget.configure(cfg.copy(enforceLimit = false))
        RolloutBudget.onUsage("c1", 0, 50_000)
        assertFalse(RolloutBudget.isExhausted("c1"))
    }

    @Test
    fun resetGivesTheNextRunAFullBudget() {
        RolloutBudget.onUsage("c1", 0, 900)
        RolloutBudget.reset("c1")
        assertEquals(0L, RolloutBudget.posted("c1"))
        assertFalse(RolloutBudget.isExhausted("c1"))
    }

    @Test
    fun theWarningsSayWhatTheyMeanAndNameNoCode() {
        val reminder = RolloutBudget.reminderText(250_000)
        assertTrue(reminder.contains("250k"))
        assertTrue("states the fact, never orders a stop", reminder.contains("stops on its own"))
        val stop = RolloutBudget.exhaustedText(20_000_000)
        assertTrue(stop.contains("20M"))
        assertTrue(stop.contains("before starting new work"))
        assertFalse("never tell the owner about a constant", stop.contains("RolloutBudget"))
    }
}
