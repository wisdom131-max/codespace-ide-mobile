package com.codespace.ide.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-24. Codex's connector store fields: developer, website, privacy, category. */
class ConnectorListingTest {

    @Test
    fun aKnownServiceCarriesItsListing() {
        val l = ConnectorListing.of("gmail")
        assertTrue(l.developer.contains("Google"))
        assertTrue(l.website.startsWith("https://"))
        assertTrue(l.privacy.startsWith("https://"))
        assertTrue(l.category.isNotBlank())
    }

    @Test
    fun anUnknownServiceSaysSoInsteadOfGuessing() {
        val l = ConnectorListing.of("something-new")
        assertTrue(l.developer == "not recorded")
        assertTrue(l.privacy == "not recorded")
        assertTrue(l.note.contains("no listing yet"))
        assertFalse(ConnectorListing.isKnown("something-new"))
    }

    @Test
    fun lookupIsCaseAndSpaceInsensitive() {
        assertTrue(ConnectorListing.isKnown("  GitHub  "))
    }

    @Test
    fun renderingNamesEveryField() {
        val text = ConnectorListing.render("slack")
        assertTrue(text.contains("developer:"))
        assertTrue(text.contains("website:"))
        assertTrue(text.contains("privacy:"))
        assertTrue(text.contains("category:"))
    }

    @Test
    fun theFullListIsCounted() {
        val text = ConnectorListing.renderAll()
        assertTrue(text.startsWith("Listings recorded for "))
        assertTrue(text.contains("github"))
    }
}
