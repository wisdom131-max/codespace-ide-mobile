package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): a connector failure must say what happened and what to do, or the model can
 * only call again and get stuck.
 */
class ConnectorFailureTest {

    @Test
    fun anExpiredSignInIsNotRetryableAndPointsAtTheCard() {
        val code = ConnectorFailure.classify("HTTP 401: unauthorized")
        assertEquals(ConnectorFailure.Code.NOT_CONNECTED, code)
        assertFalse(ConnectorFailure.retryable(code))
        assertTrue(ConnectorFailure.next(code).contains("request_connector"))
    }

    @Test
    fun aRateLimitAsksForAWaitNotARetry() {
        val code = ConnectorFailure.classify("HTTP 429: slow down")
        assertEquals(ConnectorFailure.Code.RATE_LIMIT, code)
        assertFalse(ConnectorFailure.retryable(code))
        assertTrue(ConnectorFailure.next(code).contains("Wait"))
    }

    @Test
    fun aColdStartIsTheOneRetryableCase() {
        val code = ConnectorFailure.classify("HTTP 503: service unavailable")
        assertEquals(ConnectorFailure.Code.UNREACHABLE, code)
        assertTrue(ConnectorFailure.retryable(code))
        assertEquals(
            ConnectorFailure.Code.UNREACHABLE,
            ConnectorFailure.classify(null, ioFailure = true),
        )
    }

    @Test
    fun aScopeRefusalIsForbiddenNotUnknown() {
        val code = ConnectorFailure.classify("HTTP 403: insufficient scope")
        assertEquals(ConnectorFailure.Code.FORBIDDEN, code)
        assertFalse(ConnectorFailure.retryable(code))
    }

    @Test
    fun aBadPathIsTheRequestsFault() {
        assertEquals(
            ConnectorFailure.Code.BAD_REQUEST,
            ConnectorFailure.classify("HTTP 404: no such endpoint"),
        )
    }

    @Test
    fun theReportCarriesTheCodeAndTheNextStep() {
        val report = ConnectorFailure.report("Gmail", "HTTP 401: unauthorized")
        assertTrue(report.contains("[NOT_CONNECTED]"))
        assertTrue(report.contains("Retryable now: no"))
        assertTrue(report.contains("request_connector"))
    }

    @Test
    fun anEmptyMessageStillProducesSomethingActionable() {
        val report = ConnectorFailure.report("Slack", null)
        assertTrue(report.contains("[UNKNOWN]"))
        assertTrue(report.contains("instead of"))
    }
}
