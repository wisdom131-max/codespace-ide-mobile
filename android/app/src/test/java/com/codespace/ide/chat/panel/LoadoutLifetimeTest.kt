package com.codespace.ide.chat.panel

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): the loaded set must survive the session, reset when the task moves on, and
 * never leak across conversations. Each case starts from a known conversation and a clean set.
 */
class LoadoutLifetimeTest {

    private fun fresh(session: String = "conv-a") {
        ToolLoadout.beginSession(session)
        ToolLoadout.resetToDefault()
    }

    @After
    fun tearDown() = fresh("conv-after")

    private fun load(vararg names: String) =
        ToolLoadout.load(ChatMode.AGENT, names.toList())

    @Test
    fun `a loaded tool survives the next message in the same session`() {
        fresh()
        load("web_fetch")
        ToolLoadout.beginTask(ChatMode.AGENT, "fetch that page and tell me what it says")
        assertTrue("a tool loaded for the task stays loaded", "web_fetch" in ToolLoadout.extra())
    }

    @Test
    fun `an unrelated task resets the loadout to the default`() {
        fresh()
        load("web_fetch")
        ToolLoadout.beginTask(ChatMode.AGENT, "rename the variable in this file")
        assertFalse("the connector-era load must not follow an unrelated task",
            "web_fetch" in ToolLoadout.extra())
    }

    @Test
    fun `a follow-up with no task words keeps the set`() {
        fresh()
        load("web_fetch")
        ToolLoadout.beginTask(ChatMode.AGENT, "yes do it")
        assertTrue("a bare follow-up must not undo the load", "web_fetch" in ToolLoadout.extra())
    }

    @Test
    fun `a different conversation starts from the default`() {
        fresh("conv-a")
        load("web_fetch")
        ToolLoadout.beginSession("conv-b")
        assertTrue("a load in one chat cannot widen another", ToolLoadout.extra().isEmpty())
    }

    @Test
    fun `the internal reset empties the set and bumps the version`() {
        fresh()
        load("web_fetch")
        val before = ToolLoadout.version()
        ToolLoadout.resetToDefault()
        assertTrue(ToolLoadout.extra().isEmpty())
        assertEquals("a reset must rebuild the instruction", before + 1, ToolLoadout.version())
    }

    @Test
    fun `a loaded tool is offered again so it can actually be called`() {
        fresh()
        load("web_fetch")
        val plan = ToolOffer.plan(ChatMode.AGENT, "yes do it")
        assertTrue("the offer must carry a schema for every name the prompt shows",
            "web_fetch" in plan.names)
    }
}
