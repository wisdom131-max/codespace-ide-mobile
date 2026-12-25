package com.codespace.ide.agent

import com.codespace.ide.chat.ThinkingTreeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-25 (owner, screenshot: "the install the skills step was already marked completed" while
 * the skills folder was empty). A recorded mark is not a verified outcome.
 */
class PlanEvidenceTest {

    private fun step(
        label: String,
        ok: Boolean = true,
        state: String = "DONE",
        interrupted: Boolean = false,
        detail: String = "",
    ) = ThinkingTreeStore.Step(
        nodeId = label, label = label, ok = ok, state = state, detail = detail,
        interrupted = interrupted,
    )

    @Test
    fun aDoneStepWhoseToolFailedIsUnsupported() {
        val rows = PlanEvidence.unsupported(listOf(step("install the rea skills", ok = false)))
        assertEquals(1, rows.size)
        assertEquals("install the rea skills", rows[0].label)
    }

    @Test
    fun aDoneStepThatSucceededIsEvidenceForCompletion() {
        assertTrue(PlanEvidence.unsupported(listOf(step("read the config", ok = true))).isEmpty())
    }

    @Test
    fun aStepCutOffMidRunIsNotEvidence() {
        val rows = PlanEvidence.unsupported(listOf(step("run the tests", interrupted = true)))
        assertEquals(1, rows.size)
    }

    @Test
    fun aRunningStepIsNotCounted() {
        assertTrue(
            PlanEvidence.unsupported(listOf(step("build", ok = false, state = "RUNNING"))).isEmpty(),
        )
    }

    @Test
    fun theRefusalNamesWhatWasClaimedAndWhatFailed() {
        val text = PlanEvidence.refusal(
            listOf(PlanEvidence.Unsupported("install the rea skills", "")),
        )
        assertTrue(text.contains("install the rea skills"))
        assertTrue(text.contains("not evidence"))
    }

    @Test
    fun theSameStepRecordedTwiceIsNamedOnce() {
        val rows = PlanEvidence.unsupported(
            listOf(step("install", ok = false), step("install", ok = false)),
        )
        assertEquals(1, rows.size)
    }
}
