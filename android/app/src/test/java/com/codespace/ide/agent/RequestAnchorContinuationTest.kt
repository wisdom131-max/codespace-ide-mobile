package com.codespace.ide.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REPORT (2026-12-01, device screenshot): the copilot asked a question, the owner answered
 * "yes", and every later tool target was reported as a wrong target, including the load it needed.
 * A confirmation must continue the ask, not replace it.
 */
class RequestAnchorContinuationTest {

    @After fun clean() = RequestAnchor.clear()

    @Test
    fun `a confirmation keeps the real ask`() {
        RequestAnchor.anchor("unzip 1.zip into the project root")
        RequestAnchor.anchor("yes")
        assertEquals("unzip 1.zip into the project root", RequestAnchor.current())
    }

    @Test
    fun `a confirmation keeps what the turn already did`() {
        RequestAnchor.anchor("unzip 1.zip")
        RequestAnchor.note("zip_list", org.json.JSONObject("""{"path":"1.zip"}"""))
        RequestAnchor.anchor("yes")
        assertTrue("the action ledger must survive a confirmation", RequestAnchor.doneSoFar().isNotEmpty())
    }

    @Test
    fun `a genuine new ask replaces the old one`() {
        RequestAnchor.anchor("unzip 1.zip")
        RequestAnchor.anchor("now write the tests")
        assertEquals("now write the tests", RequestAnchor.current())
    }

    @Test
    fun `a target named in the ask never drifts`() {
        RequestAnchor.anchor("unzip 1.zip into the project root")
        assertFalse(RequestAnchor.driftsFrom("1.zip"))
        assertFalse(RequestAnchor.driftsFrom("zip_list"))
    }

    @Test
    fun `the warning never tells the model to stop`() {
        RequestAnchor.anchor("unzip 1.zip")
        val warning = RequestAnchor.driftWarning("notion")
        assertFalse("a warning must not abandon legitimate work: " + warning, warning.contains("Stop and serve"))
        assertTrue(warning.contains("continue"))
    }
}
