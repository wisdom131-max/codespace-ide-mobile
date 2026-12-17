package com.codespace.ide.chat.panel

import com.codespace.ide.engine.FinishReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE 2b: the rule that decides whether an interrupted turn offers Resume.
 *
 * The cases that matter are the ones that must NOT offer it: a finished reply, and a
 * conversation with no assistant message at all.
 */
class TurnResumeTest {

    @Test
    fun anUnfinishedAssistantMessageOffersResume() {
        assertEquals(TurnResume.Action.OFFER_RESUME, TurnResume.afterRestore(lastAssistantComplete = false))
    }

    @Test
    fun aFinishedAssistantMessageOffersNothing() {
        assertEquals(TurnResume.Action.NONE, TurnResume.afterRestore(lastAssistantComplete = true))
    }

    @Test
    fun aConversationWithNoAssistantMessageOffersNothing() {
        assertEquals(TurnResume.Action.NONE, TurnResume.afterRestore(lastAssistantComplete = null))
    }

    @Test
    fun resumeIsRefusedWhileATurnIsAlreadyRunning() {
        assertFalse(TurnResume.canResume(TurnResume.Action.OFFER_RESUME, streaming = true))
    }

    @Test
    fun resumeIsAllowedWhenNothingIsRunning() {
        assertTrue(TurnResume.canResume(TurnResume.Action.OFFER_RESUME, streaming = false))
    }

    @Test
    fun nothingIsResumableWithoutAnOffer() {
        assertFalse(TurnResume.canResume(TurnResume.Action.NONE, streaming = false))
    }

    // ── 2026-12-06 (item 14): the decision is made from evidence, not one flag ──

    @Test
    fun anInterruptedTurnWithNothingInDoubtIsOfferedNeverSent() {
        // 2026-12-17 (owner report): this used to be AUTO_CONTINUE, which sent a resume request the
        // moment the chat was reopened. Nothing may dispatch on restore now, so it is an offer.
        assertEquals(
            TurnResume.Decision.REPORT_ONLY,
            TurnResume.plan(
                lastAssistantComplete = false,
                stepInDoubt = false,
                approvalPending = false,
                streaming = false,
            ),
        )
    }

    @Test
    fun aFinishedReplyIsNeverContinued() {
        assertEquals(
            TurnResume.Decision.NONE,
            TurnResume.plan(
                lastAssistantComplete = true,
                stepInDoubt = false,
                approvalPending = false,
                streaming = false,
            ),
        )
    }

    @Test
    fun aConversationWithNoAssistantMessageIsNeverContinued() {
        assertEquals(
            TurnResume.Decision.NONE,
            TurnResume.plan(null, false, false, streaming = false),
        )
    }

    @Test
    fun aStepInDoubtIsReportedAndNeverContinued() {
        // The rule that governs a lost provider response governs a lost process.
        assertEquals(
            TurnResume.Decision.REPORT_ONLY,
            TurnResume.plan(
                lastAssistantComplete = false,
                stepInDoubt = true,
                approvalPending = false,
                streaming = false,
            ),
        )
    }

    @Test
    fun aPendingApprovalIsTheUsersDecisionNotTheApps() {
        assertEquals(
            TurnResume.Decision.REPORT_ONLY,
            TurnResume.plan(
                lastAssistantComplete = false,
                stepInDoubt = false,
                approvalPending = true,
                streaming = false,
            ),
        )
    }

    @Test
    fun aRunningTurnIsNeverContinuedAgain() {
        assertEquals(
            TurnResume.Decision.NONE,
            TurnResume.plan(
                lastAssistantComplete = false,
                stepInDoubt = false,
                approvalPending = false,
                streaming = true,
            ),
        )
    }

    @Test
    fun theResumeInstructionForbidsRepeatingACompletedStep() {
        assertTrue(TurnResume.RESUME_INSTRUCTION.contains("Continue that reply"))
        assertTrue(TurnResume.RESUME_INSTRUCTION.contains("Do not repeat any step that already completed"))
    }

    @Test
    fun theBarSaysNothingWasResent() {
        assertTrue(TurnResume.TITLE.contains("Nothing has been resent"))
        assertEquals("Resume", TurnResume.BUTTON)
    }

    // ── 2026-12-17 (owner report): an unfinished reply is NOT proof of a killed process ──
    //
    // Closing and reopening the chat resent the last failed / rate-limited message on its own.
    // A failure, a rate limit and a user stop all leave the reply unfinished, so `complete = false`
    // alone could not tell them apart from an app kill. These pin the distinction.

    private fun decision(finish: FinishReason) = TurnResume.plan(
        lastAssistantComplete = false,
        stepInDoubt = false,
        approvalPending = false,
        streaming = false,
        finish = finish,
    )

    @Test
    fun aFailedTurnIsNeverContinuedByItself() {
        assertEquals(TurnResume.Decision.NONE, decision(FinishReason.FAILED))
    }

    @Test
    fun aStoppedTurnIsNeverContinuedByItself() {
        // The user pressed Stop. Reopening must not overrule that.
        assertEquals(TurnResume.Decision.NONE, decision(FinishReason.CANCELLED))
    }

    @Test
    fun anOutputLimitCutOffIsNotContinuedByTheResumeRule() {
        // Continue is offered by ContinuationState, never by an automatic resend.
        assertEquals(TurnResume.Decision.NONE, decision(FinishReason.OUTPUT_LIMIT))
    }

    @Test
    fun aTurnWithNoRecordedOutcomeIsOfferedNeverSent() {
        // UNKNOWN means nothing was recorded, which is what a process death leaves. That earns the
        // Resume offer, and still no request: the owner taps it.
        assertEquals(TurnResume.Decision.REPORT_ONLY, decision(FinishReason.UNKNOWN))
    }

    @Test
    fun noRestoredTurnIsEverDispatchedWithoutATap() {
        // The exhaustive guard: whatever the stored verdict, a restored turn is never sent.
        val everyVerdict = listOf(
            FinishReason.UNKNOWN, FinishReason.FAILED, FinishReason.CANCELLED,
            FinishReason.INTERRUPTED, FinishReason.OUTPUT_LIMIT, FinishReason.CONTENT_FILTER,
            FinishReason.NATURAL, FinishReason.STOP_SEQUENCE, FinishReason.TOOL_CALLS,
        )
        for (v in everyVerdict) {
            assertTrue(
                "a restored turn is only ever NONE or REPORT_ONLY, got " + decision(v),
                decision(v) == TurnResume.Decision.NONE || decision(v) == TurnResume.Decision.REPORT_ONLY,
            )
        }
    }

    @Test
    fun aFailedTurnOffersNoResumeBar() {
        assertEquals(TurnResume.Action.NONE, TurnResume.afterRestore(false, FinishReason.FAILED))
    }

    @Test
    fun aStoppedTurnOffersNoResumeBar() {
        assertEquals(TurnResume.Action.NONE, TurnResume.afterRestore(false, FinishReason.CANCELLED))
    }

    @Test
    fun aKilledProcessStillOffersResume() {
        assertEquals(TurnResume.Action.OFFER_RESUME, TurnResume.afterRestore(false, FinishReason.UNKNOWN))
    }
}
