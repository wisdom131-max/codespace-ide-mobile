package com.codespace.ide.chat.panel

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The HARD arguments keep their descriptions.
 *
 * `docs/ARGUMENTS-BY-DIFFICULTY.md` groups the 233 bare arguments into easy/medium/hard. Only the
 * hard ones are described, and this test is the contract that says which: an argument is hard when a
 * wrong value is a wrong ACTION - an action enumeration, an id the model has to find somewhere else,
 * a scope word, a boolean flag, or a filter whose matching rule cannot be guessed from the name.
 *
 * Why a test and not just the doc: the descriptions live inside the schema strings in
 * [ToolRegistry], so a future edit that rebuilds a schema can drop one silently, and the loss shows
 * up as a model guessing an action name rather than as a compile error. The cost is charged per
 * send in the native declarations, which is why the set stays small and this list stays explicit.
 */
class ArgumentDescriptionCoverageTest {

    /** tool to argument, for every hard argument that is live in at least one mode. */
    private val hard: Map<String, List<String>> = mapOf(
        "base64_codec" to listOf("op"),
        "connect_service" to listOf("service"),
        "coverage_read" to listOf("filter"),
        "debug_breakpoints" to listOf("action"),
        "debug_step" to listOf("action"),
        "debug_variables" to listOf("filter"),
        "delegate" to listOf("steps"),
        "entity_schema_read" to listOf("entity"),
        "get_secret" to listOf("key"),
        "git_branch" to listOf("action"),
        "git_conflict_resolve" to listOf("action"),
        "git_stash" to listOf("action"),
        "git_tag" to listOf("action"),
        "github_repo" to listOf("state", "what"),
        "insert_edit_into_file" to listOf("replace_all"),
        "job_status" to listOf("id"),
        "json_query" to listOf("json"),
        "manage_todo_list" to listOf("todos"),
        "multi_replace_string_in_file" to listOf("replace_all"),
        "plan" to listOf("steps"),
        "read_entities" to listOf("entity", "filter"),
        "recall_output" to listOf("id"),
        "request_connector" to listOf("service"),
        "save_memory" to listOf("key"),
        "save_secret" to listOf("key"),
        "service_read" to listOf("service", "vars"),
        "task_plan" to listOf("action", "id", "steps"),
        "terminal_kill" to listOf("id"),
        "update_identity" to listOf("section"),
        "zip_create" to listOf("overwrite"),
        "zip_extract" to listOf("overwrite"),
    )

    private fun spec(name: String): ToolSpec? =
        ToolRegistry.exposed(ChatMode.AGENT).firstOrNull { it.name == name }

    private fun described(schema: String, argument: String): String? {
        val start = schema.indexOf("\"" + argument + "\":{")
        if (start < 0) return null
        val end = schema.indexOf('}', start)
        if (end < 0) return null
        val property = schema.substring(start, end)
        val marker = "\"description\":\""
        val at = property.indexOf(marker)
        if (at < 0) return null
        return property.substring(at + marker.length).substringBefore('"')
    }

    @Test
    fun everyHardArgumentCarriesADescription() {
        val missing = ArrayList<String>()
        for ((tool, arguments) in hard) {
            val s = spec(tool)
            if (s == null) {
                missing.add(tool + " (not registered)")
                continue
            }
            for (argument in arguments) {
                if (described(s.schema, argument) == null) missing.add(tool + "." + argument)
            }
        }
        assertTrue("hard arguments must stay described: " + missing, missing.isEmpty())
    }

    @Test
    fun aDescriptionIsAnInstructionNotAPlaceholder() {
        for ((tool, arguments) in hard) {
            val s = spec(tool) ?: continue
            for (argument in arguments) {
                val text = described(s.schema, argument)
                assertNotNull(tool + "." + argument + " must be described", text)
                assertTrue(tool + "." + argument + " description is too short to help: " + text,
                    text!!.trim().length >= 10)
            }
        }
    }

    /**
     * The action enumerations name the values they accept. This is the whole reason the hard set
     * exists: a model that guesses `action=save` on git_branch wastes a call and a round trip.
     */
    @Test
    fun actionEnumerationsNameTheirValues() {
        val expectations = mapOf(
            "git_branch" to listOf("create", "switch", "list", "merge", "delete"),
            "git_stash" to listOf("push", "list", "pop", "apply", "drop"),
            "git_tag" to listOf("list", "create", "delete", "show"),
            "git_conflict_resolve" to listOf("list", "stage", "abort"),
            "debug_step" to listOf("over", "into", "out", "pause", "continue"),
            "debug_breakpoints" to listOf("list", "toggle"),
            "task_plan" to listOf("create", "show", "start", "complete", "fail", "reflect", "clear"),
            "github_repo" to listOf("overview", "issues", "prs", "commits", "ci", "file"),
            "base64_codec" to listOf("encode", "decode"),
            "update_identity" to listOf("copilot", "user"),
        )
        for ((tool, values) in expectations) {
            val s = spec(tool)
            assertNotNull(tool + " must be registered", s)
            val text = described(s!!.schema, if (tool == "github_repo") "what" else "action")
                ?: described(s.schema, "op")
                ?: described(s.schema, "section")
                ?: ""
            for (value in values) {
                assertTrue(tool + " must name '" + value + "' in its description, got: " + text,
                    text.contains(value))
            }
        }
    }
}
