package com.codespace.ide.chat.panel

import com.codespace.ide.agent.persona.CopilotPersona
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 2026-12-15 (owner): "don't add it to core tools but available for all modes". The copilot may
 * change its own personality, but the tool is loadable like the rest of memory rather than sitting
 * in every core set.
 */
class SetPersonalityToolTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun itIsReachableInEveryMode() {
        for (mode in ChatMode.entries) {
            assertTrue(
                "set_personality must be allowed in " + mode,
                ToolRegistry.allows(mode, "set_personality"),
            )
        }
    }

    @Test fun itIsInNoCoreSet() {
        for (mode in ChatMode.entries) {
            assertFalse(
                "the owner said not to put it in the core of " + mode,
                ToolMetaIndex.core(mode).contains("set_personality"),
            )
        }
    }

    @Test fun theDeclarationTellsTheModelBothActions() {
        val spec = ToolRegistry.spec("set_personality")
        assertNotNull("the registry entry is what makes it discoverable", spec)
        val d = spec!!.description.lowercase()
        assertTrue("set is explained", d.contains("action=set"))
        assertTrue("reset is explained", d.contains("action=reset"))
        assertTrue("it must not claim a change it did not make", d.contains("never claim"))
        assertTrue("the schema names the actions", spec.schema.contains("reset"))
    }

    @Test fun theDefaultComesBackThroughTheSameEngine() {
        val dir: File = tmp.newFolder("persona")
        assertNull(CopilotPersona.save(dir, "Warm Mentor", "Patient, one question at a time."))
        assertEquals("Warm Mentor", CopilotPersona.load(dir).title)
        assertTrue(CopilotPersona.reset(dir))
        assertEquals(CopilotPersona.DEFAULT_TITLE, CopilotPersona.load(dir).title)
        assertEquals(CopilotPersona.DEFAULT_TEXT, CopilotPersona.load(dir).text)
    }

    @Test fun thePromptNamesTheMechanism() {
        // The owner's rule: a mechanism the prompt never names is unimplemented.
        val prompt = java.io.File("src/main/java/com/codespace/ide/chat/panel/ChatModePrompts.kt").readText()
        assertTrue(prompt.contains("set_personality"))
        assertTrue("the rule must say reset restores the default", prompt.contains("reset restores default"))
    }
}
