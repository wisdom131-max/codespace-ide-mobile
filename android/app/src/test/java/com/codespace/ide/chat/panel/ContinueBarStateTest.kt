package com.codespace.ide.chat.panel

import com.codespace.ide.engine.FinishReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Area 6 composer contract. The project has no Compose UI test harness, so the rule the composable
 * reads ([isVisibleContinuation]) and the session's own mapping are asserted directly.
 */
class ContinueBarStateTest {

    private val sessionMode = "agent"

    @Test fun visibleForAnOutputLimit() {
        assertTrue(isVisibleContinuation(ContinuationState.NEEDS_CONTINUATION))
        assertTrue(isVisibleContinuation(ContinuationState.CONTINUING))
    }

    @Test fun hiddenForCompleteUnknownCancelledAndInterrupted() {
        listOf(ContinuationState.COMPLETE, ContinuationState.UNKNOWN_OR_INTERRUPTED,
            ContinuationState.CONTINUED)
            .forEach { assertFalse("$it must not offer Continue", isVisibleContinuation(it)) }
    }

    /**
     * 2026-11-12 audit: a FAILED continuation used to hide the bar, which left a user with no way to
     * ask again for an answer the provider was still willing to give. Retry is offered; the *reason*
     * it failed is shown by the turn itself, not by removing the control.
     */
    @Test fun aFailedContinuationOffersRetry() {
        assertTrue(isVisibleContinuation(ContinuationState.CONTINUATION_FAILED))
    }

    @Test fun anOutputLimitMapsToTheVisibleState() {
        assertEquals(ContinuationState.NEEDS_CONTINUATION, ChatSession.continuationStateForTest(FinishReason.OUTPUT_LIMIT))
    }

    @Test fun aNaturalAnswerMapsToComplete() {
        assertEquals(ContinuationState.COMPLETE, ChatSession.continuationStateForTest(FinishReason.NATURAL))
    }

    @Test fun aLiveUnknownIsCompleteAndARestoredOneIsNot() {
        // 2026-12-28 (owner: match the shapes that work). Codex never reads a finish reason; a turn
        // ends because the response completed. A live stream that ended with no reason given is
        // therefore complete. A restored transcript keeps the unknown state, because there we truly
        // do not know, and it is what earns Continue rather than a claim of completion.
        assertEquals(ContinuationState.COMPLETE, ChatSession.continuationStateForTest(FinishReason.UNKNOWN))
        assertEquals(
            ContinuationState.UNKNOWN_OR_INTERRUPTED,
            ChatSession.continuationStateFor(FinishReason.UNKNOWN, restored = true),
        )
    }

    @Test fun cancellationAndInterruptionNeverOfferContinue() {
        assertEquals(ContinuationState.UNKNOWN_OR_INTERRUPTED, ChatSession.continuationStateForTest(FinishReason.CANCELLED))
        assertEquals(ContinuationState.UNKNOWN_OR_INTERRUPTED, ChatSession.continuationStateForTest(FinishReason.INTERRUPTED))
    }

    @Test fun repeatedCeilingStillOffersContinue() {
        assertEquals(ContinuationState.NEEDS_CONTINUATION, ChatSession.continuationStateForTest(FinishReason.OUTPUT_LIMIT))
        assertTrue(Continuation.plan(FinishReason.OUTPUT_LIMIT, "x", sessionMode).allowed)
    }

    @Test fun theSeamKeepsTheTwoAnswersDistinguishable() {
        assertTrue(ChatSession.SEAM.contains("continued"))
    }
}
