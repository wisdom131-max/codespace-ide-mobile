package com.codespace.ide.agent.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 2027-01-01 (owner: "the prompt told the copilot to report if it was partial but he didn't he just
 * stopped... maybe a mechanism"). A round that ends with evidence missing is WORK LEFT, carried as
 * state that the turn's gate consumes, so nothing depends on the model obeying a sentence.
 */
class ResearchOutcomeTest {

    @Test
    fun aPartialRoundIsHandedToTheGateOnceAndOnlyOnce() {
        ResearchOutcome.clear()
        ResearchOutcome.record(listOf("q2 rea.tools pricing"), listOf("version"))
        val taken = ResearchOutcome.take()
        assertEquals(listOf("q2 rea.tools pricing"), taken?.followUps)
        assertNull("consumed, so it cannot leak into a later turn", ResearchOutcome.take())
    }

    @Test
    fun aRoundWithNothingWorthRunningRecordsNothing() {
        ResearchOutcome.clear()
        ResearchOutcome.record(emptyList(), listOf("version"))
        assertNull("no follow-up searches means no reason to continue", ResearchOutcome.take())
    }

    @Test
    fun aNewAskDropsAStaleRound() {
        ResearchOutcome.record(listOf("q2"), emptyList())
        ResearchOutcome.clear()
        assertNull(ResearchOutcome.take())
    }
}
