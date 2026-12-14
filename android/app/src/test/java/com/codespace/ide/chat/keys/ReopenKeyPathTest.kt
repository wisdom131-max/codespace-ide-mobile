package com.codespace.ide.chat.keys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 (owner): "verify the key reopen path end-to-end, not just by unit test".
 *
 * Reopening a chat restores the provider selection from storage, and that selection carries the
 * key slot name it was saved with. The reported bug was "No key found" appearing even though a key
 * was configured: the send read exactly one slot and reported a blank there as an absent key.
 *
 * This walks the reopen shape from the restored selection through to the slot that would actually
 * supply the key, in the orders a real store can present them. Honest limit: the encrypted store
 * read itself needs a Context, so what is exercised here is the decision chain over a store shaped
 * exactly as a reopen leaves it, plus a guard that the send really goes through that chain.
 */
class ReopenKeyPathTest {

    private fun slot(provider: String, name: String, hasKey: Boolean = true) =
        StoredKeySlot(providerId = provider, poolIndex = null, slotName = name, hasKey = hasKey)

    @Test
    fun aSelectionRestoredWithADeadSlotStillFindsItsKey() {
        // The restored selection points at "slot-a", which no longer exists in the store.
        val store = listOf(
            slot("openai", "slot-b"),
            slot("anthropic", "slot-c"),
        )
        assertEquals("slot-b", KeySlotFallback.pick(store, "openai", "slot-a"))
    }

    @Test
    fun aRestoredSlotThatExistsButIsBlankStillFindsItsKey() {
        // The reopen case that produced the false message: the named slot is present but empty.
        val store = listOf(
            slot("openai", "slot-a", hasKey = false),
            slot("openai", "slot-b", hasKey = true),
        )
        assertEquals("slot-b", KeySlotFallback.pick(store, "openai", "slot-a"))
    }

    @Test
    fun aReopenNeverBorrowsAnotherProvidersKey() {
        val store = listOf(
            slot("anthropic", "slot-c"),
            slot("gemini", "slot-d"),
        )
        assertNull(KeySlotFallback.pick(store, "openai", "slot-a"))
    }

    @Test
    fun theFirstWorkingSlotInStoreOrderWins() {
        val store = listOf(
            slot("openai", "slot-b"),
            slot("openai", "slot-e"),
        )
        assertEquals("slot-b", KeySlotFallback.pick(store, "openai", "slot-a"))
    }

    /**
     * The chain only helps if the send actually uses it. This fails if ChatSession goes back to
     * reading one slot and reporting it blank as "no key".
     */
    @Test
    fun theSendGoesThroughTheFallbackInsteadOfGivingUp() {
        val source = File("src/main/java/com/codespace/ide/chat/panel/ChatSession.kt").readText()
        assertTrue(
            "the send must consult the slot fallback",
            source.contains("KeySlotFallback.pick("),
        )
        assertTrue(
            "and only after the named slot came back blank",
            source.contains("namedKey.isNullOrBlank()"),
        )
        assertTrue(
            "with the slot it already read excluded",
            source.contains("sel.providerId, effectiveSlot"),
        )
    }
}
