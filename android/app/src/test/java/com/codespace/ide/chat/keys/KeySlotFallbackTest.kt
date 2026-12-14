package com.codespace.ide.chat.keys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 2026-12-14 (owner): a configured key must not be reported missing because the selection named a
 * different slot. The rule is pure, so the case that produced the false verdict is pinned here.
 */
class KeySlotFallbackTest {

    private fun slot(provider: String, name: String, hasKey: Boolean) =
        StoredKeySlot(providerId = provider, poolIndex = null, slotName = name, hasKey = hasKey)

    @Test
    fun aKeyHeldUnderAnotherSlotIsFound() {
        val slots = listOf(
            slot("gemini", "ai_GEMINI", hasKey = false),
            slot("gemini", "ai_GEMINI_2", hasKey = true),
        )
        assertEquals("ai_GEMINI_2", KeySlotFallback.pick(slots, "gemini", "ai_GEMINI"))
    }

    @Test
    fun theSlotAlreadyReadIsNeverOfferedBack() {
        val slots = listOf(slot("gemini", "ai_GEMINI", hasKey = true))
        assertNull(KeySlotFallback.pick(slots, "gemini", "ai_GEMINI"))
    }

    @Test
    fun anotherProvidersKeyIsNeverUsed() {
        val slots = listOf(slot("openai", "ai_OPENAI", hasKey = true))
        assertNull("a key for a different provider must not be borrowed", KeySlotFallback.pick(slots, "gemini", "ai_GEMINI"))
    }

    @Test
    fun anEmptySlotIsNotACandidate() {
        val slots = listOf(slot("gemini", "ai_GEMINI_2", hasKey = false))
        assertNull(KeySlotFallback.pick(slots, "gemini", "ai_GEMINI"))
    }

    @Test
    fun theSendNamesTheSlotThatSuppliedTheKey() {
        assertEquals("the named slot wins when it holds the key",
            "ai_GEMINI", KeySlotFallback.usedSlot("sk-live", "ai_GEMINI", null))
        assertEquals("a repaired send must not keep reporting the stale slot",
            "ai_GEMINI_2", KeySlotFallback.usedSlot(null, "ai_GEMINI", "ai_GEMINI_2"))
        assertEquals("no repair and no key still names what was read",
            "ai_GEMINI", KeySlotFallback.usedSlot("", "ai_GEMINI", null))
    }
}
