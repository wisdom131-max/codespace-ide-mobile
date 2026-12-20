package com.codespace.ide.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G14 (2026-12-20): Codex's four compaction passes, in its order, over a 5,000-byte budget.
 * The invariant that matters: the TOP-LEVEL argument surface survives, because that is what a model
 * needs to call the tool correctly.
 */
class McpSchemaCompactionTest {

    private fun bigSchema(): JSONObject {
        val props = JSONObject()
        for (i in 0 until 40) {
            props.put(
                "argument$i",
                JSONObject()
                    .put("type", "string")
                    .put("description", "A long explanation of argument $i. ".repeat(20)),
            )
        }
        return JSONObject()
            .put("type", "object")
            .put("description", "top level description that should be stripped first")
            .put("properties", props)
            .put("required", JSONArray(listOf("argument0", "argument1")))
    }

    private fun sizeOf(o: JSONObject): Int = o.toString().toByteArray(Charsets.UTF_8).size

    @Test
    fun aSchemaThatAlreadyFitsIsReturnedUntouched() {
        val small = JSONObject().put("type", "object")
            .put("properties", JSONObject().put("path", JSONObject().put("type", "string")))
        assertTrue(sameJson(small, McpSchemaCompaction.compact(small)))
        assertTrue(McpSchemaCompaction.compact(small) === small)
    }

    @Test
    fun anOversizedSchemaIsBroughtUnderTheBudget() {
        val big = bigSchema()
        assertTrue("the fixture must start over budget", sizeOf(big) > McpSchemaCompaction.DEFAULT_MAX_BYTES)
        val out = McpSchemaCompaction.compact(big)
        assertTrue("compacted to the budget", sizeOf(out) <= McpSchemaCompaction.DEFAULT_MAX_BYTES)
    }

    @Test
    fun theTopLevelArgumentSurfaceSurvivesEveryPass() {
        val out = McpSchemaCompaction.compact(bigSchema())
        val props = out.optJSONObject("properties")!!
        assertEquals("every argument name must still be there", 40, props.length())
        assertTrue(props.has("argument0"))
        assertTrue(props.has("argument39"))
        val required = out.optJSONArray("required")!!
        assertEquals("argument0", required.getString(0))
    }

    @Test
    fun descriptionsAreStrippedBeforeAnythingStructuralIsDropped() {
        val out = McpSchemaCompaction.compact(bigSchema())
        assertFalse("pass 1 removes descriptions", out.toString().contains("A long explanation"))
    }

    @Test
    fun definitionTablesAndLocalRefsAreDropped() {
        // Structurally large, not description-large: stripping descriptions alone must NOT be
        // enough, so pass 2 has to run. That is the pass order Codex specifies.
        val defs = JSONObject()
        for (i in 0 until 40) {
            val inner = JSONObject()
            for (j in 0 until 12) {
                inner.put("field_${i}_$j", JSONObject().put("type", "string"))
            }
            defs.put("Def$i", JSONObject().put("type", "object").put("properties", inner))
        }
        val schema = JSONObject()
            .put("type", "object")
            .put("description", "d".repeat(1_000))
            .put("properties", JSONObject().put("a", JSONObject().put("\$ref", "#/\$defs/Def0")))
            .put("\$defs", defs)
        val out = McpSchemaCompaction.compact(schema)
        assertFalse(out.has("\$defs"))
        val a = out.optJSONObject("properties")!!.optJSONObject("a")!!
        assertEquals("a dangling ref becomes an empty schema", 0, a.length())
    }

    @Test
    fun aSchemaThatCannotBeShrunkEnoughIsStillReturnedRatherThanRefused() {
        // 300 short argument names: all four passes run and it may still be over budget. Codex ships
        // it anyway instead of pretending the tool has no arguments.
        val props = JSONObject()
        for (i in 0 until 300) props.put("a_very_long_argument_name_number_$i", JSONObject().put("type", "string"))
        val schema = JSONObject().put("type", "object").put("properties", props)
        val out = McpSchemaCompaction.compact(schema, maxBytes = 100)
        assertEquals(300, out.optJSONObject("properties")!!.length())
    }

    private fun sameJson(a: JSONObject, b: JSONObject): Boolean = a.toString() == b.toString()
}
