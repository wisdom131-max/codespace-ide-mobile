package com.codespace.ide.chat.panel

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 2026-12-15 (owner): the chosen provider and model must survive a new session and a continuation.
 * Before this, every session began at gemini / ai_GEMINI, which is why a continued session showed
 * "No key found for gemini" after the owner had picked something else.
 */
class SelectionStoreTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun dir(): File = tmp.newFolder()

    @Test fun nothingSavedMeansTheDefaults() {
        val loaded = SelectionStore.load(dir())
        assertEquals("gemini", loaded.providerId)
        assertEquals("ai_GEMINI", loaded.keySlot)
    }

    @Test fun aChoiceSurvivesANewSession() {
        val d = dir()
        val chosen = PanelSelection(
            providerId = "grok",
            keySlot = "ai_GROK",
            modelId = "custom_grok_5",
            baseUrl = "https://api.x.ai/v1/chat/completions",
        )
        assertTrue(SelectionStore.save(d, chosen))
        val loaded = SelectionStore.load(d)
        assertEquals("grok", loaded.providerId)
        assertEquals("ai_GROK", loaded.keySlot)
        assertEquals("custom_grok_5", loaded.modelId)
        assertEquals("https://api.x.ai/v1/chat/completions", loaded.baseUrl)
    }

    @Test fun theLastChoiceWins() {
        val d = dir()
        SelectionStore.save(d, PanelSelection(providerId = "a", keySlot = "ai_A", modelId = "m1", baseUrl = "https://a"))
        SelectionStore.save(d, PanelSelection(providerId = "b", keySlot = "ai_B", modelId = "m2", baseUrl = "https://b"))
        assertEquals("b", SelectionStore.load(d).providerId)
    }

    @Test fun aHalfWrittenFileFallsBackInsteadOfBreakingSending() {
        val d = dir()
        SelectionStore.file(d).writeText("grok\u001fai_GROK")
        assertEquals("gemini", SelectionStore.load(d).providerId)
        assertNull(SelectionStore.decode(""))
        assertNull(SelectionStore.decode("a\u001fb\u001fc\u001f"))
    }
}
