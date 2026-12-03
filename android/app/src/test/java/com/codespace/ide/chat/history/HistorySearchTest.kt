package com.codespace.ide.chat.history

import com.codespace.ide.chat.StoredMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySearchTest {

    private fun msg(role: String, text: String, at: Long = 0L) = StoredMessage(role, text, true, at)

    private fun convos() = listOf(
        "conv-old" to listOf(
            msg("user", "please unzip 1.zip into the project", 1_000L),
            msg("assistant", "Loaded zip_extract and unzipped it.", 2_000L),
        ),
        "conv-new" to listOf(
            msg("user", "the zip tool is slow on big archives", 5_000L),
            msg("assistant", "The zip_list call walks the central directory first.", 6_000L),
        ),
    )

    @Test
    fun findsMatchesAcrossConversations() {
        val hits = HistorySearch.search(convos(), "zip")
        assertEquals(4, hits.size)
        assertEquals(setOf("conv-old", "conv-new"), hits.map { it.conversationId }.toSet())
    }

    @Test
    fun newestFirst() {
        val hits = HistorySearch.search(convos(), "zip")
        assertTrue(hits.first().atMs >= hits.last().atMs)
    }

    @Test
    fun isCaseInsensitive() {
        assertEquals(4, HistorySearch.search(convos(), "ZIP").size)
    }

    @Test
    fun aBlankQueryMatchesNothing() {
        assertTrue(HistorySearch.search(convos(), "   ").isEmpty())
    }

    @Test
    fun respectsTheLimit() {
        val hits = HistorySearch.search(convos(), "zip", limit = 2)
        assertEquals(2, hits.size)
    }

    @Test
    fun theCapCannotBeExceeded() {
        val many = listOf("c" to (1..200).map { msg("user", "zip " + it, it.toLong()) })
        assertEquals(HistorySearch.MAX_HITS, HistorySearch.search(many, "zip", limit = 999).size)
    }

    @Test
    fun snippetCentresOnTheMatchAndMarksTruncation() {
        val long = "a".repeat(500) + " needle " + "b".repeat(500)
        val at = long.indexOf("needle")
        val s = HistorySearch.snippet(long, at)
        assertTrue(s.contains("needle"))
        assertTrue(s.startsWith("..."))
        assertTrue(s.endsWith("..."))
        assertTrue(s.length <= 250)
    }

    @Test
    fun aShortMessageIsNotPaddedWithEllipses() {
        val s = HistorySearch.snippet("zip done", 0)
        assertEquals("zip done", s)
    }

    @Test
    fun noMatchesSaysSoRatherThanReturningNothing() {
        val out = HistorySearch.render(emptyList(), "quantum")
        assertTrue(out.contains("No saved conversation"))
        assertTrue(out.contains("searched"))
    }

    @Test
    fun renderListsEveryHitWithItsConversation() {
        val out = HistorySearch.render(HistorySearch.search(convos(), "zip"), "zip")
        assertTrue(out.contains("conv-old"))
        assertTrue(out.contains("conv-new"))
        assertTrue(out.contains("4 matches"))
    }

    @Test
    fun oneMatchIsSingular() {
        val out = HistorySearch.render(HistorySearch.search(convos(), "central directory"), "central directory")
        assertTrue(out.contains("1 match"))
    }
}
