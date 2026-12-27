package com.codespace.ide.agent

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardRulesTest {

    private fun board(vararg rows: Pair<String, String>): String =
        rows.joinToString(",", "[", "]") { (t, s) -> "{\"id\":\"x\",\"text\":\"$t\",\"status\":\"$s\"}" }

    @Test
    fun twoStepsInProgressAreRefused() {
        val err = BoardRules.check(null, board("a" to "in_progress", "b" to "in_progress"))
        assertNotNull(err)
        assertTrue(err!!.contains("Only one task can be in_progress"))
    }

    @Test
    fun oneInProgressIsAllowed() {
        assertNull(BoardRules.check(null, board("a" to "in_progress", "b" to "pending")))
    }

    @Test
    fun aCompletedStepCannotGoBackwards() {
        val before = board("a" to "completed", "b" to "pending")
        val after = board("a" to "in_progress", "b" to "pending")
        val err = BoardRules.check(before, after)
        assertNotNull(err)
        assertTrue(err!!.contains("cannot go back"))
    }

    @Test
    fun addingAndCompletingStepsIsAllowed() {
        val before = board("a" to "in_progress")
        val after = board("a" to "completed", "b" to "pending")
        assertNull(BoardRules.check(before, after))
    }

    @Test
    fun theWiderVocabularyIsUnderstood() {
        // VS Code's not-started / in-progress / completed and Codex's pending / in_progress.
        val err = BoardRules.check(null, board("a" to "in-progress", "b" to "in_progress"))
        assertNotNull("both spellings must count as in progress", err)
    }
}
