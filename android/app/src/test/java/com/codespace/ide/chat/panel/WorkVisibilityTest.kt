package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-18 (owner): "the work the copilot does can be made visible if I ask, and also hidden on
 * default so he can do work but I can't see it unless I ask him."
 *
 * The default is the whole contract, so it is pinned rather than assumed: a fresh install, a fresh
 * conversation and a cleared preference all resolve to hidden, and only an explicit yes shows work.
 */
class WorkVisibilityTest {

    @Test
    fun nothingChosenMeansHidden() {
        assertFalse("a fresh install must not show work", WorkVisibility.show(null))
    }

    @Test
    fun theDefaultItselfIsHidden() {
        assertFalse(WorkVisibility.DEFAULT)
    }

    @Test
    fun anExplicitYesShowsWork() {
        assertTrue(WorkVisibility.show(true))
    }

    @Test
    fun anExplicitNoStaysHidden() {
        assertFalse(WorkVisibility.show(false))
    }

    @Test
    fun eachStateSaysWhichItIs() {
        assertTrue(WorkVisibility.describe(true).startsWith("Work is visible"))
        assertTrue(WorkVisibility.describe(false).startsWith("Work is hidden"))
        assertTrue("hiding must not imply the work stopped",
            WorkVisibility.describe(false).contains("still runs and records"))
    }
}
