package com.codespace.ide.engine

/**
 * PROJECT NINE 9.95 (catalog 60 WIRED) - check a tool's arguments before the tool runs.
 *
 * SchemaCheck existed with no caller, so a call with a missing path reached the tool and
 * failed somewhere deep with a message about a null or an empty name. The model then
 * retried blind. This refuses the call up front and says which argument is missing.
 *
 * Only tools whose required arguments are certain are listed. A guessed schema would
 * refuse valid calls, which is worse than the failure it replaces.
 */
object ToolArgCheck {

    private fun field(name: String) = SchemaCheck.Field(name, SchemaCheck.Type.STRING)

    private val REQUIRED: Map<String, List<SchemaCheck.Field>> = mapOf(
        "read_file" to listOf(field("path")),
        "write_file" to listOf(field("path")),
        "run_command" to listOf(field("command")),
        "web_fetch" to listOf(field("url")),
        "docx_create" to listOf(field("path")),
        "xlsx_write" to listOf(field("path")),
    )

    /**
     * 2026-12-22 (owner): "what causes the problem I gave today". A refusal that only named the
     * field still left the model guessing at the shape, so it retried with another guess - the
     * exact shape of the freeze. The refusal now TEACHES: what was missing, what the call actually
     * carried, and the call it should have sent, taken from the tool's own schema. Codex's tools
     * answer a bad call with the expected input too, and that is the difference between a retry
     * that converges and a loop.
     */
    fun problem(tool: String, values: Map<String, String>, shape: String? = null): String? {
        val fields = REQUIRED[tool] ?: return null
        val problems = SchemaCheck.check(values, fields)
        if (problems.isEmpty()) return null
        val named = problems.joinToString(", ") { it.field + " (" + it.reason + ")" }
        val arrived = if (values.isEmpty()) "nothing"
            else values.keys.sorted().joinToString(", ")
        return buildString {
            append("Refused: ").append(tool).append(" needs ").append(named)
            append(". Nothing was run. The call arrived with: ").append(arrived).append('.')
            if (!shape.isNullOrBlank()) {
                append(" Send it again in this shape: ").append(shape)
                append(" (? marks an argument that is optional).")
            } else {
                append(" Send it again with ").append(fields.joinToString(", ") { it.name }).append('.')
            }
        }
    }


}
