package com.codespace.ide.agent

import com.codespace.ide.chat.panel.ToolRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G36 (2026-12-21). The schema is part of the fix: a tool whose advertised shape no model sends is
 * a tool that answers "the list is empty" for ever.
 */
class TodoSchemaShapeTest {

    @Test
    fun theAdvertisedSchemaIsValidJsonAndDeclaresTheArrayModelsSend() {
        val spec = ToolRegistry.spec("manage_todo_list") ?: throw AssertionError("tool missing")
        val schema = JSONObject(spec.schema)
        val props = schema.getJSONObject("properties")
        assertTrue("items must be advertised", props.has("items"))
        val items = props.getJSONObject("items")
        assertEquals("array", items.getString("type"))
        val item = items.getJSONObject("items")
        val itemProps = item.getJSONObject("properties")
        assertTrue(itemProps.has("title"))
        assertTrue(itemProps.has("status"))
        assertEquals("not-started", itemProps.getJSONObject("status").getJSONArray("enum").getString(0))
        val required = item.getJSONArray("required")
        assertEquals(2, required.length())
        assertTrue("plan is accepted too", props.has("plan"))
    }
}
