package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-22: the shape a refusal teaches comes from the tool's own schema, never invented. */
class ToolShapeTest {

    @Test
    fun requiredArgumentsComeFirstAndOptionalOnesAreMarked() {
        val shape = ToolShape.of(
            "{\"type\":\"object\",\"properties\":{" +
                "\"workdir\":{\"type\":\"string\"},\"command\":{\"type\":\"string\"}}," +
                "\"required\":[\"command\"]}",
        )
        assertEquals("{\"command\": string, \"workdir\": string?}", shape)
    }

    @Test
    fun anArrayArgumentKeepsItsType() {
        val shape = ToolShape.of(
            "{\"type\":\"object\",\"properties\":{\"items\":{\"type\":\"array\"}},\"required\":[\"items\"]}",
        )
        assertEquals("{\"items\": array}", shape)
    }

    @Test
    fun noSchemaMeansNoShape() {
        assertNull(ToolShape.of(null))
        assertNull(ToolShape.of(""))
        assertNull(ToolShape.of("not json"))
        assertNull(ToolShape.of("{\"type\":\"object\"}"))
    }

    @Test
    fun aPropertyWithoutATypeSaysValueRatherThanGuessing() {
        val shape = ToolShape.of("{\"properties\":{\"x\":{}},\"required\":[\"x\"]}")
        assertTrue(shape!!.contains("\"x\": value"))
    }
}
