package com.codespace.ide.chat.panel

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G18 (2026-12-20, owner: "no artificial limits or caps ... fix it properly").
 *
 * The old rule was MAX_EXTRA = 12 loaded tools per task, a number this app invented. It is replaced
 * by a budget measured in the thing that actually costs context: characters of tool definition text.
 * These cases pin the new rule and prove the old count is gone.
 */
class LoadoutBudgetTest {

    private val mode = ChatMode.AGENT

    /** Names that this mode really exposes, so the mode rule never interferes. */
    private val real: List<String> = ToolRegistry.exposedNames(mode)

    private fun fresh() {
        ToolLoadout.beginSession("budget-test")
        ToolLoadout.resetToDefault()
        ToolLoadout.clear()
    }

    @After
    fun tearDown() = fresh()

    @Test
    fun moreThanTwelveToolsCanLoadWhenTheDefinitionsAreSmall() {
        fresh()
        assertTrue("the fixture needs more than twelve exposed names", real.size > 12)
        val twelvePlus = real.take(20)
        val r = ToolLoadout.load(mode, twelvePlus, emptyList(), costOf = { 10 })
        assertEquals("the old cap of 12 is gone", 20, r.accepted.size)
        assertFalse(r.atCap)
    }

    @Test
    fun theBudgetIsMeasuredInDefinitionCharactersNotNames() {
        fresh()
        val names = real.take(10)
        // 10 names at 7,000 characters each is 70,000, over the 60,000 budget.
        val r = ToolLoadout.load(mode, names, emptyList(), costOf = { 7_000 })
        assertTrue("it stops when the characters run out", r.accepted.size < 10)
        assertTrue(r.atCap)
        assertEquals("60,000 characters holds eight 7,000-character tools", 8, r.accepted.size)
        assertEquals("and it reports what it spent", 56_000, r.usedChars)
        assertTrue(r.usedChars <= ToolLoadout.MAX_LOADOUT_CHARS)
    }

    @Test
    fun aNameAlreadyLoadedCostsNothingTwice() {
        fresh()
        val names = real.take(3)
        ToolLoadout.load(mode, names, emptyList(), costOf = { 1_000 })
        val again = ToolLoadout.load(mode, names, emptyList(), costOf = { 1_000 })
        assertEquals("a replay is not a new cost", 3_000, again.usedChars)
        assertEquals(names, again.accepted)
    }

    @Test
    fun oneHugeToolIsStillLoadableOnItsOwn() {
        fresh()
        val r = ToolLoadout.load(mode, listOf(real.first()), emptyList(), costOf = { 500_000 })
        assertEquals(
            "refusing the only tool asked for would be the old cap wearing a new name",
            listOf(real.first()),
            r.accepted,
        )
    }

    @Test
    fun theModeRuleStillRefusesWhatTheModeDoesNotExpose() {
        fresh()
        val notHere = ToolRegistry.exposedNames(ChatMode.ASK).firstOrNull { it !in real }
        if (notHere != null) {
            val r = ToolLoadout.load(mode, listOf(notHere), emptyList(), costOf = { 1 })
            assertTrue(r.accepted.isEmpty())
            assertFalse("a mode refusal is not a budget refusal", r.atCap)
        }
    }

    @Test
    fun aCustomBudgetIsHonoured() {
        fresh()
        val names = real.take(4)
        val r = ToolLoadout.load(mode, names, emptyList(), costOf = { 100 }, budgetChars = 250)
        assertEquals(2, r.accepted.size)
        assertTrue(r.atCap)
    }
}
