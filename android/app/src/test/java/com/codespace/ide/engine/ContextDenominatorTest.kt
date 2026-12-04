package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER ITEM (2026-12-04): the panel's denominator when the catalogue has no row for the model.
 *
 * The old behaviour borrowed the last report's window, which is circular: the report was measured
 * against that borrowed number, so a wrong window confirmed itself.
 */
class ContextDenominatorTest {

    @Test
    fun aKnownCatalogueWindowIsUsedAsIs() {
        val d = ContextMeter.denominator(200_000, 50_000)
        assertEquals(200_000, d.tokens)
        assertFalse("a catalogue number is not an assumption", d.assumed)
    }

    @Test
    fun aRealMeasurementIsReusedButFlagged() {
        val d = ContextMeter.denominator(null, 128_000)
        assertEquals(128_000, d.tokens)
        assertTrue(d.assumed)
    }

    @Test
    fun nothingKnownFallsBackToTheDocumentedDefault() {
        val d = ContextMeter.denominator(null, null)
        assertEquals(ContextMeter.ASSUMED_WINDOW, d.tokens)
        assertTrue(d.assumed)
    }

    @Test
    fun aZeroOrNegativeCatalogueValueIsNotTrusted() {
        assertTrue(ContextMeter.denominator(0, 64_000).assumed)
        assertTrue(ContextMeter.denominator(-5, 64_000).assumed)
    }
}
