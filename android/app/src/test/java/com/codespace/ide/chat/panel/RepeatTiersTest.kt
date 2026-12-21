package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-06 - the repetition tiers: allowed, noted, refused, and where each boundary sits. */
class RepeatTiersTest {

    @Test
    fun theFirstTwoAttemptsAreNormal() {
        assertEquals(RepeatTiers.Tier.NORMAL, RepeatTiers.tier(1))
        assertEquals(RepeatTiers.Tier.NORMAL, RepeatTiers.tier(2))
        assertEquals("", RepeatTiers.note(2, "read_file: A.kt"))
    }

    @Test
    fun theThirdAttemptIsNotedWithTheCount() {
        assertEquals(RepeatTiers.Tier.NOTE, RepeatTiers.tier(3))
        val note = RepeatTiers.note(3, "read_file: A.kt")
        assertTrue("the count is named", note.contains("attempt 3"))
        assertTrue("the call is named", note.contains("read_file: A.kt"))
        assertTrue("it asks for a change of approach", note.contains("change approach"))
    }

    @Test
    fun theFifthAttemptIsRefusedAndSaysWhatToDo() {
        assertEquals(RepeatTiers.Tier.BLOCK, RepeatTiers.tier(5))
        val refusal = RepeatTiers.refusal(5, "read_file: A.kt")
        assertTrue("it is a refusal", refusal.startsWith("Refused:"))
        assertTrue("it says nothing ran", refusal.contains("Nothing was run"))
        assertTrue("it offers a way forward", refusal.contains("different approach"))
        assertEquals("the tier keeps rising", RepeatTiers.Tier.BLOCK, RepeatTiers.tier(9))
    }

    @Test
    fun theNoteTierIsSilentAtTheBlockTier() {
        assertEquals("a blocked call is not also noted", "", RepeatTiers.note(5, "read_file: A.kt"))
    }

    @Test
    fun oneToolAskedForOverAndOverIsBlockedByName() {
        // G36: the per-call tiers key on the exact arguments, so a model that re-asks one tool in a
        // slightly different shape never repeats itself exactly - the freeze on "The todo list is
        // empty". The name is the right key for that failure.
        assertTrue(RepeatTiers.nameTier(1) == RepeatTiers.Tier.NORMAL)
        assertTrue(RepeatTiers.nameTier(RepeatTiers.NAME_BLOCK_AT - 1) == RepeatTiers.Tier.NORMAL)
        assertTrue(RepeatTiers.nameTier(RepeatTiers.NAME_BLOCK_AT) == RepeatTiers.Tier.BLOCK)
        assertTrue(RepeatTiers.nameTier(RepeatTiers.NAME_GIVE_UP_AT) == RepeatTiers.Tier.BLOCK)
    }

    @Test
    fun theNameRefusalSaysTheArgumentsAreTheProblemAndTheGiveUpClosesTheTurn() {
        val refusal = RepeatTiers.nameRefusal(RepeatTiers.NAME_BLOCK_AT, "manage_todo_list")
        assertTrue(refusal.contains("manage_todo_list"))
        assertTrue(refusal.contains("Stop calling it"))
        val giveUp = RepeatTiers.nameGiveUp(RepeatTiers.NAME_GIVE_UP_AT, "manage_todo_list")
        assertTrue("the last word must say the turn was stopped", giveUp.contains("stopped"))
    }
}
