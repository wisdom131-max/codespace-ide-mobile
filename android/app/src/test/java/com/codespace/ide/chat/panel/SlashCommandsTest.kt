package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-24. The slash door: a command runs, an unknown one says so, prose is prose. */
class SlashCommandsTest {

    @Test
    fun aLeadingCommandIsParsedWithItsArgument() {
        val p = SlashCommands.parse("/fork 12")
        assertEquals("fork", p?.id)
        assertEquals("12", p?.argument)
    }

    @Test
    fun aCommandWithNoArgumentIsStillACommand() {
        assertEquals("help", SlashCommands.parse("/help")?.id)
        assertEquals("", SlashCommands.parse("/help")?.argument)
    }

    @Test
    fun caseAndLeadingSpaceDoNotMatter() {
        assertEquals("goal", SlashCommands.parse("   /GOAL ship it")?.id)
    }

    @Test
    fun proseWithASlashIsNotACommand() {
        assertNull(SlashCommands.parse("and/or this is a sentence"))
        assertNull(SlashCommands.parse("what does /fork do?"))
        assertNull(SlashCommands.parse("/"))
        assertNull(SlashCommands.parse("   "))
    }

    @Test
    fun anUnknownCommandIsNamedRatherThanSentAsProse() {
        assertEquals("nonsense", SlashCommands.unknown("/nonsense please"))
        assertNull(SlashCommands.unknown("/help"))
        assertNull(SlashCommands.unknown("plain words"))
        assertNull(SlashCommands.parse("/nonsense please"))
    }

    @Test
    fun everyListedCommandParsesAndAppearsInHelp() {
        val help = SlashCommands.help()
        for (c in SlashCommands.all) {
            assertEquals(c.id, SlashCommands.parse("/" + c.id)?.id)
            assertTrue("help must list /" + c.id, help.contains("/" + c.id))
        }
    }

    @Test
    fun theFourCommandsTheComposerAlreadyOfferedAreStillHere() {
        // No regression: the door widens, it does not replace.
        for (id in listOf("clear", "tools", "revert", "help")) {
            assertTrue(id, SlashCommands.isKnown(id))
        }
    }
}
