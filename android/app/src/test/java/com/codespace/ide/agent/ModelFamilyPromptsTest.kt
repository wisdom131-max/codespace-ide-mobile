package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-24. Codex ships a different base instruction per model family; the app sent one to every
 * model. The longest family match must win, or gpt-5.1-codex-max is served the gpt-5.1 rules.
 */
class ModelFamilyPromptsTest {

    @Test
    fun theLongestFamilyMatchWins() {
        assertEquals("gpt_5_1_codex_max", ModelFamilyPrompts.familyOf("gpt-5.1-codex-max"))
        assertEquals("gpt_5_2_codex", ModelFamilyPrompts.familyOf("gpt-5.2-codex"))
        assertEquals("gpt_5_codex", ModelFamilyPrompts.familyOf("gpt-5.1-codex"))
        assertEquals("gpt_5_2", ModelFamilyPrompts.familyOf("gpt-5.2"))
        assertEquals("gpt_5_1", ModelFamilyPrompts.familyOf("gpt-5.1"))
    }

    @Test
    fun aProviderPrefixedOrUppercasedIdStillMatches() {
        assertEquals("gpt_5_1", ModelFamilyPrompts.familyOf("OpenAI/GPT-5.1"))
        assertEquals("gpt_5_codex", ModelFamilyPrompts.familyOf("  gpt-5-codex  "))
    }

    @Test
    fun aModelWithNoFamilyAddsNothing() {
        assertEquals("", ModelFamilyPrompts.familyOf("gemini-3.8-flash"))
        assertEquals("", ModelFamilyPrompts.familyOf("claude-opus-5-5"))
        assertEquals("", ModelFamilyPrompts.familyOf(""))
        assertEquals("", ModelFamilyPrompts.forModel(null, "gpt-5.1"))
    }
}
