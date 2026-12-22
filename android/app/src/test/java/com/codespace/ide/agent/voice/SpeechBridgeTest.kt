package com.codespace.ide.agent.voice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-22: the online voice. The HTTP call needs a provider, so what is tested here is the part
 * that must never be wrong without a network: which URL a chat endpoint's speech lives at, what the
 * request says, and the refusal that names the slot when nothing is set.
 */
class SpeechBridgeTest {

    @Test
    fun aChatEndpointPutsSpeechBesideCompletions() {
        assertEquals(
            "https://api.openai.com/v1/audio/speech",
            SpeechBridge.speechUrl("https://api.openai.com/v1/chat/completions"),
        )
        assertEquals(
            "https://openrouter.ai/api/v1/audio/speech",
            SpeechBridge.speechUrl("https://openrouter.ai/api/v1"),
        )
        assertEquals(
            "https://host.example/v1/audio/speech",
            SpeechBridge.speechUrl("https://host.example/v1/"),
        )
    }

    @Test
    fun anAlreadySpeechPathIsLeftAlone() {
        assertEquals(
            "https://host.example/v1/audio/speech",
            SpeechBridge.speechUrl("https://host.example/v1/audio/speech"),
        )
    }

    @Test
    fun providersWithoutASpeechPathAreRefused() {
        assertNull(SpeechBridge.speechUrl("https://api.anthropic.com/v1/messages"))
        assertNull(SpeechBridge.speechUrl("https://generativelanguage.googleapis.com/v1beta"))
        assertNull(SpeechBridge.speechUrl("  "))
    }

    @Test
    fun theRequestNamesTheModelTheTextAndTheFormat() {
        val body = JSONObject(SpeechBridge.body("hello there", "gpt-4o-mini-tts"))
        assertEquals("gpt-4o-mini-tts", body.getString("model"))
        assertEquals("hello there", body.getString("input"))
        assertEquals("mp3", body.getString("response_format"))
        assertEquals("alloy", body.getString("voice"))
    }

    @Test
    fun nothingConfiguredSaysWhichSlotToFill() {
        SpeechBridge.clear()
        val why = SpeechBridge.refusal()
        assertTrue("names the provider", why != null && why.contains("No provider"))
        SpeechBridge.configure("https://api.openai.com/v1", "k", "")
        val model = SpeechBridge.refusal()
        assertTrue("names the audio slot", model != null && model.contains("Audio model"))
        SpeechBridge.clear()
    }
}
