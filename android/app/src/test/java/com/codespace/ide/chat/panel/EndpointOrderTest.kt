package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-17 (owner): he numbers his custom endpoints and taps the check glyph, and "all their
 * positions resets to match the numbers that showed in the box and the ones that didn't get marked
 * all shows below the marked".
 *
 * These pin the two rules he stated plus the three ways a stored order could go wrong, because a
 * reorder that loses or duplicates a row would make a provider unreachable in the picker.
 */
class EndpointOrderTest {

    private val store = listOf("ep_a", "ep_b", "ep_c", "ep_d")

    @Test
    fun `the numbered ones come first in the order they were numbered`() {
        assertEquals(
            listOf("ep_c", "ep_a", "ep_b", "ep_d"),
            EndpointOrder.arrange(store, stored = listOf("ep_c", "ep_a")),
        )
    }

    @Test
    fun `the ones he did not number keep the store's order below the numbered`() {
        assertEquals(
            listOf("ep_d", "ep_a", "ep_b", "ep_c"),
            EndpointOrder.arrange(store, stored = listOf("ep_d")),
        )
    }

    @Test
    fun `an empty order leaves the store's order exactly as it was`() {
        assertEquals(store, EndpointOrder.arrange(store, stored = emptyList()))
    }

    @Test
    fun `a stored id that no longer exists is ignored rather than shown`() {
        // The endpoint was deleted after he numbered it. No gap, no phantom row.
        assertEquals(
            listOf("ep_b", "ep_a", "ep_c", "ep_d"),
            EndpointOrder.arrange(store, stored = listOf("ep_gone", "ep_b")),
        )
    }

    @Test
    fun `no endpoint can appear twice whatever the stored order claims`() {
        val arranged = EndpointOrder.arrange(store, stored = listOf("ep_b", "ep_b", "ep_a"))
        assertEquals(listOf("ep_b", "ep_a", "ep_c", "ep_d"), arranged)
        assertEquals(store.size, arranged.size)
        assertEquals(store.toSet(), arranged.toSet())
    }

    @Test
    fun `every endpoint survives a reorder, whatever the numbers were`() {
        val arranged = EndpointOrder.arrange(store, stored = store.reversed())
        assertEquals(store.toSet(), arranged.toSet())
    }

    @Test
    fun `the order survives the round trip through the preference`() {
        val ids = listOf("ep_c", "ep_a")
        assertEquals(ids, decodeOrder(encodeOrder(ids)))
    }

    @Test
    fun `an unreadable or absent order falls back to the store's order`() {
        assertEquals(emptyList<String>(), decodeOrder(null))
        assertEquals(emptyList<String>(), decodeOrder(""))
        assertEquals(emptyList<String>(), decodeOrder("not json"))
        assertEquals(store, EndpointOrder.arrange(store, stored = decodeOrder("not json")))
    }
}
