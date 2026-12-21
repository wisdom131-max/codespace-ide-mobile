package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 2026-12-21 (owner): the picture and audio model slots must survive a restart the way the chat
 * model already does, and a file written by an older build must still decode.
 */
class SelectionPictureSlotTest {

    @Test
    fun allThreeModelIdsSurviveARoundTrip() {
        val sel = PanelSelection(
            providerId = "openai", keySlot = "ai_OPENAI", modelId = "gpt-5.1",
            baseUrl = "https://api.openai.com/v1/chat/completions",
            imageModelId = "dall-e-3", audioModelId = "whisper-1",
        )
        val back = SelectionStore.decode(SelectionStore.encode(sel))
        assertEquals("gpt-5.1", back?.modelId)
        assertEquals("dall-e-3", back?.imageModelId)
        assertEquals("whisper-1", back?.audioModelId)
    }

    @Test
    fun anOlderFourFieldFileStillDecodesWithEmptySlots() {
        val raw = listOf("gemini", "ai_GEMINI", "gemini-3.8-flash", "https://x/y")
            .joinToString("\u001f")
        val back = SelectionStore.decode(raw)
        assertEquals("gemini-3.8-flash", back?.modelId)
        assertEquals("", back?.imageModelId)
        assertEquals("", back?.audioModelId)
    }

    @Test
    fun aBrokenFileStillYieldsNothingRatherThanAPairThatCannotSend() {
        assertNull(SelectionStore.decode("gemini\u001fai_GEMINI"))
    }
}
