package com.codespace.ide.chat.panel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): "a normal message sent after the copilot finishes a turn must register the
 * switch, keep the old work as context rather than the plan, and act on the new direction."
 */
class TaskSwitchTest {

    @Test
    fun anExplicitSwitchIsAlwaysASwitch() {
        assertTrue(TaskSwitch.detect("instead, do the auth work", "fix the login screen"))
        assertTrue(TaskSwitch.detect("never mind that, let's do the parser", "rename the function"))
        assertTrue(TaskSwitch.detect("move on to the memory panel", "fix the connector card"))
        assertTrue(TaskSwitch.detect("change of plan: write the docs", "run the tests"))
    }

    @Test
    fun aDifferentSubjectWithNoSharedWordsIsASwitch() {
        assertTrue(
            TaskSwitch.detect(
                "summarise my unread mail",
                "the gradle build keeps failing on the splash screen",
            ),
        )
    }

    @Test
    fun aContinuationIsNotASwitch() {
        assertFalse(TaskSwitch.detect("and the tests?", "run the build"))
        assertFalse(TaskSwitch.detect("why?", "run the build"))
        assertFalse(
            TaskSwitch.detect(
                "now do the same for the splash screen",
                "fix the build on the login screen",
            ),
        )
    }

    @Test
    fun shortMessagesNeverCountOnVocabularyAlone() {
        assertFalse(TaskSwitch.detect("memory panel", "fix the connector card"))
    }

    @Test
    fun anEmptyPreviousAskIsNotASwitch() {
        assertFalse(TaskSwitch.detect("summarise my unread mail", null))
        assertFalse(TaskSwitch.detect("summarise my unread mail", "   "))
        assertFalse(TaskSwitch.detect("", "fix the build"))
    }

    @Test
    fun theBlockKeepsTheOldWorkInsteadOfDeletingIt() {
        val block = TaskSwitch.block()
        assertTrue(block.contains("TASK SWITCH"))
        assertTrue("the earlier work must stay as context", block.contains("Keep the earlier work as context"))
        assertTrue("it must not be resumed", block.contains("do not resume it"))
    }
}
