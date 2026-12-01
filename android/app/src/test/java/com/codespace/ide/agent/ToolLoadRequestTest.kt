package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * OWNER REPORT (2026-12-01): the copilot was blocked from loading zip_list because it wrote the
 * loading syntax into the query field. Both shapes in the screenshot must now load.
 */
class ToolLoadRequestTest {

    @Test
    fun `load colon name in the query is a load request`() {
        val (q, names) = ToolLoadRequest.parse("load:zip_list", emptyList())
        assertEquals("", q)
        assertEquals(listOf("zip_list"), names)
    }

    @Test
    fun `the bracketed quoted shape from the screenshot is a load request`() {
        val (q, names) = ToolLoadRequest.parse("""load:["zip_list"]""", emptyList())
        assertEquals("", q)
        assertEquals(listOf("zip_list"), names)
    }

    @Test
    fun `several names in one bracketed list all load`() {
        val (q, names) = ToolLoadRequest.parse("""load:["zip_list", "zip_extract"]""", emptyList())
        assertEquals("", q)
        assertEquals(listOf("zip_list", "zip_extract"), names)
    }

    @Test
    fun `names given in both places are merged`() {
        val (_, names) = ToolLoadRequest.parse("load:zip_list", listOf("zip_extract"))
        assertEquals(listOf("zip_extract", "zip_list"), names)
    }

    @Test
    fun `an ordinary search is untouched`() {
        val (q, names) = ToolLoadRequest.parse("zip extract", listOf("zip_list"))
        assertEquals("zip extract", q)
        assertEquals(listOf("zip_list"), names)
    }

    @Test
    fun `a word merely starting with load is still a search`() {
        val (q, _) = ToolLoadRequest.parse("loader settings", emptyList())
        assertEquals("loader settings", q)
    }
}
