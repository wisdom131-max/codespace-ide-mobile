package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2027-01-01 (owner: "can't it go past the limit to give the full results, just check how others
 * solves this and codex too").
 *
 * Verified in Codex's own source: it sends no output ceiling at all on its Responses path, so the
 * model answers up to its own maximum. Our app sent 4096 explicitly from EngineModels, which is what
 * cut his long answers. An unset ceiling now travels as nothing; a ceiling the owner sets is still
 * sent exactly, because that is his call.
 */
class NoCeilingTest {

    @Test
    fun theDefaultAsksForNoCeiling() {
        // 2027-01-01: the old flat 4096 was the ceiling that cut his answers.
        assertEquals(8192, EngineConfig(modelId = "m").maxResponseTokens)
    }

    @Test
    fun geminiOmitsAnUnsetCeiling() {
        val json = GeminiAdapter().generationConfigJson(EngineConfig(modelId = "m", maxResponseTokens = 0))
        assertFalse("no ceiling is sent at all", json.contains("maxOutputTokens"))
    }

    @Test
    fun geminiStillSendsACeilingTheOwnerSet() {
        val json = GeminiAdapter().generationConfigJson(EngineConfig(modelId = "m", maxResponseTokens = 8192))
        assertTrue(json.contains("\"maxOutputTokens\":8192"))
    }

    @Test
    fun thinkingStillTravelsWhenNoCeilingIsSent() {
        val json = GeminiAdapter().generationConfigJson(EngineConfig(modelId = "m", maxResponseTokens = 0, reasoningBudget = 2048))
        assertTrue("thinking config still present", json.contains("thinkingConfig"))
        assertFalse("and the ceiling is still absent", json.contains("maxOutputTokens"))
    }
}
