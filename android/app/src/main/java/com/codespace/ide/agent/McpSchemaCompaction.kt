package com.codespace.ide.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * G14 (2026-12-20): shrink an oversized MCP tool schema before the model ever sees it, ported from
 * Codex.
 *
 * Verified in source: `codex-rs/tools/src/json_schema/compaction.rs`. Codex measures the compact
 * serialised JSON in bytes against a 5,000-byte default (`DEFAULT_COMPACT_TOOL_SCHEMA_BYTES`) and,
 * while the schema is still over budget, applies four increasingly lossy passes in this exact order:
 *
 *   1. `strip_schema_descriptions`  - remove every "description" key, recursively;
 *   2. `drop_schema_definitions`    - rewrite local `$ref`s to empty schemas, then remove the
 *                                     definition tables ($defs / definitions);
 *   3. `collapse_deep_schema_objects_from_root` - at depth >= 3 (MAX_COMPACT_TOOL_SCHEMA_DEPTH),
 *                                     replace a complex schema object with {};
 *   4. `prune_schema_compositions`  - drop composition keywords (anyOf/oneOf/allOf/not).
 *
 * It is best effort, not a hard cap: if all four passes run and it is still large, Codex ships it
 * anyway rather than lying about the arguments. The same is true here.
 *
 * Why this app needed it: a server with hundreds of tools (rea exposes 288) sends schemas with long
 * per-property descriptions, and every one of them was entering the prompt whole. Nothing about the
 * TOP-LEVEL argument surface is lost - the pass that matters for calling a tool correctly.
 */
internal object McpSchemaCompaction {

    /** Codex's own default, in bytes of compact JSON. */
    const val DEFAULT_MAX_BYTES = 5_000

    /** Codex's MAX_COMPACT_TOOL_SCHEMA_DEPTH. */
    private const val MAX_DEPTH = 3

    private val DEFINITION_TABLE_KEYS = listOf("\$defs", "definitions")
    private val COMPOSITION_KEYS = listOf("anyOf", "oneOf", "allOf", "not")

    /**
     * Apply the passes in order, stopping as soon as the schema fits. Returns the input object
     * itself when it already fits, so a normal tool is byte-identical to before this existed.
     */
    fun compact(schema: JSONObject, maxBytes: Int = DEFAULT_MAX_BYTES): JSONObject {
        if (schema.toString().toByteArray(Charsets.UTF_8).size <= maxBytes) return schema
        var current = JSONObject(schema.toString())
        val passes = listOf(
            { v: JSONObject -> stripDescriptions(v) },
            { v: JSONObject -> dropDefinitions(v) },
            { v: JSONObject -> collapseDeep(v, 0) },
            { v: JSONObject -> pruneCompositions(v) },
        )
        for (pass in passes) {
            pass(current)
            if (current.toString().toByteArray(Charsets.UTF_8).size <= maxBytes) break
        }
        return current
    }

    // ── pass 1 ───────────────────────────────────────────────────────────────
    private fun stripDescriptions(value: Any?) {
        when (value) {
            is JSONObject -> {
                value.remove("description")
                for (key in value.keys().asSequence().toList()) {
                    stripDescriptions(value.opt(key))
                }
            }
            is JSONArray -> for (i in 0 until value.length()) stripDescriptions(value.opt(i))
        }
    }

    // ── pass 2 ───────────────────────────────────────────────────────────────
    private fun dropDefinitions(value: Any?) {
        rewriteLocalRefs(value)
        if (value is JSONObject) for (key in DEFINITION_TABLE_KEYS) value.remove(key)
    }

    private fun rewriteLocalRefs(value: Any?) {
        when (value) {
            is JSONObject -> {
                val ref = value.optString("\$ref")
                if (ref.startsWith("#/")) {
                    // Codex replaces the whole node with {} so a dangling ref can never be parsed.
                    val keys = value.keys().asSequence().toList()
                    for (k in keys) value.remove(k)
                    return
                }
                for (key in value.keys().asSequence().toList()) rewriteLocalRefs(value.opt(key))
            }
            is JSONArray -> for (i in 0 until value.length()) rewriteLocalRefs(value.opt(i))
        }
    }

    // ── pass 3 ───────────────────────────────────────────────────────────────
    private fun collapseDeep(value: Any?, depth: Int) {
        when (value) {
            is JSONObject -> {
                if (depth >= MAX_DEPTH && isComplexSchemaObject(value)) {
                    val keys = value.keys().asSequence().toList()
                    for (k in keys) value.remove(k)
                    return
                }
                for (key in value.keys().asSequence().toList()) collapseDeep(value.opt(key), depth + 1)
            }
            is JSONArray -> for (i in 0 until value.length()) collapseDeep(value.opt(i), depth)
        }
    }

    /** Codex's is_complex_schema_object: an object with structure worth dropping, not a plain leaf. */
    private fun isComplexSchemaObject(obj: JSONObject): Boolean {
        val type = obj.optString("type")
        return type == "object" || type == "array" || obj.has("properties") ||
            obj.has("items") || COMPOSITION_KEYS.any { obj.has(it) }
    }

    // ── pass 4 ───────────────────────────────────────────────────────────────
    private fun pruneCompositions(value: Any?) {
        when (value) {
            is JSONObject -> {
                for (key in COMPOSITION_KEYS) value.remove(key)
                for (key in value.keys().asSequence().toList()) pruneCompositions(value.opt(key))
            }
            is JSONArray -> for (i in 0 until value.length()) pruneCompositions(value.opt(i))
        }
    }
}
