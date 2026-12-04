package com.codespace.ide.agent

import org.json.JSONObject

/**
 * Argument tolerance at the single gate: the right intent spelled the wrong way.
 *
 * A model that sends `file_path` where the tool declares `path`, or the string "true" where the
 * tool declares a boolean, is not confused about what it wants. Every implementation surveyed on
 * 2026-12-04 normalises this instead of failing: Cline maps `file_path`/`filePath` onto `path` in
 * its schema, Zed deserialises stringified numbers, Continue enumerates the accepted path forms in
 * the description. Doing it once here costs nothing in the prompt, which is why it comes before
 * any argument description in the reliability ranking.
 *
 * Rules, all deliberately conservative:
 * - a canonical key is only filled when it is absent or blank, never overwritten;
 * - aliases are per tool, so one tool's `query` cannot silently become another tool's `pattern`;
 * - unknown keys pass through untouched;
 * - the caller's [JSONObject] is not mutated; a copy is returned;
 * - only a String is ever coerced, so an already-typed value is left alone.
 */
internal object ArgumentAliases {

    /** Canonical argument name to the spellings a model actually emits for it. */
    private val FILE_PATH = listOf(
        "path", "file_path", "filePath", "filepath", "filename", "file",
        "target_path", "targetPath", "abs_path", "absolute_path",
    )
    private val CONTENT = listOf("content", "contents", "file_content", "fileContent", "text_content")
    private val OLD_STRING = listOf(
        "old_string", "oldString", "old_text", "oldText", "search_text", "find", "target_text",
    )
    private val NEW_STRING = listOf(
        "new_string", "newString", "new_text", "newText", "replacement_text", "replace_with",
    )
    private val PATTERN = listOf("pattern", "regex", "search_pattern", "searchPattern")
    private val QUERY = listOf("query", "q", "search_query", "searchQuery", "term")
    private val COMMAND = listOf("command", "cmd", "command_line", "shell_command", "shellCommand")
    private val WORKDIR = listOf("workdir", "cwd", "dir", "working_dir", "workingDirectory", "work_dir")
    private val LINE = listOf("line", "line_number", "lineNumber", "start_line", "startLine")
    private val REPLACEMENTS = listOf(
        "replacements", "edits", "changes", "replacements_json", "replacementsJson",
    )
    private val ENTITY = listOf("entity", "entity_name", "entityName", "table")
    private val URL = listOf("url", "uri", "link", "href")

    /**
     * Tool name to its alias groups. Only tools whose argument is a file, search, command or
     * entity target appear here, because those are the names a model renames from habit; the rest
     * keep their exact schema.
     */
    private val table: Map<String, List<List<String>>> = mapOf(
        "write_file" to listOf(FILE_PATH, CONTENT),
        "create_file" to listOf(FILE_PATH, CONTENT),
        "read_file" to listOf(FILE_PATH),
        "view_image" to listOf(FILE_PATH),
        "list_dir" to listOf(FILE_PATH),
        "list_files" to listOf(FILE_PATH),
        "grep_search" to listOf(FILE_PATH, PATTERN, listOf("pattern", "query", "q", "term")),
        "search_files" to listOf(FILE_PATH, PATTERN, listOf("pattern", "query", "q", "term")),
        "file_search" to listOf(QUERY, FILE_PATH),
        "semantic_search" to listOf(QUERY, FILE_PATH),
        "insert_edit_into_file" to listOf(FILE_PATH, OLD_STRING, NEW_STRING),
        "replace_string_in_file" to listOf(FILE_PATH, OLD_STRING, NEW_STRING),
        "multi_replace_string_in_file" to listOf(FILE_PATH, REPLACEMENTS),
        "run_in_terminal" to listOf(COMMAND, WORKDIR),
        "run_vncode_command" to listOf(COMMAND, QUERY, LINE),
        "read_entities" to listOf(ENTITY),
        "entity_schema_read" to listOf(ENTITY),
        "web_fetch" to listOf(URL),
    )

    /** Keys the dispatcher reads with optBoolean, so a stringified boolean is a real failure. */
    private val BOOLEAN_KEYS = setOf(
        "replace_all", "overwrite", "staged", "dry_run", "clear_outputs", "include_git",
        "force", "recursive", "all", "allow_multiple", "is_background",
    )

    /** Keys the dispatcher reads with optInt or getInt, so a numeric string is a real failure. */
    private val INT_KEYS = setOf(
        "line", "offset", "limit", "depth", "max_entries", "max_dimension", "count",
        "index", "page", "runs", "quality", "timeout", "context",
    )

    /**
     * Returns a normalised copy of [args] for [tool]: aliases filled, stringified booleans and
     * integers coerced. Never throws and never drops a key.
     */
    fun normalise(tool: String, args: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = args.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            out.put(key, args.get(key))
        }
        table[tool]?.forEach { group -> applyAliases(out, group) }
        coerceBooleans(out)
        coerceInts(out)
        return out
    }

    /**
     * Fills the first name in [group] from the first other name that carries a value. The first
     * name is the canonical one, because every group in [table] starts with it.
     */
    private fun applyAliases(args: JSONObject, group: List<String>) {
        val canonical = group.first()
        if (hasValue(args, canonical)) return
        for (alias in group.drop(1)) {
            if (!hasValue(args, alias)) continue
            args.put(canonical, args.get(alias))
            return
        }
    }

    private fun hasValue(args: JSONObject, key: String): Boolean {
        if (!args.has(key)) return false
        val value = args.opt(key) ?: return false
        return when (value) {
            is String -> value.isNotBlank()
            JSONObject.NULL -> false
            else -> true
        }
    }

    private fun coerceBooleans(args: JSONObject) {
        BOOLEAN_KEYS.forEach { key ->
            val raw = args.opt(key) as? String ?: return@forEach
            when (raw.trim().lowercase()) {
                "true", "yes", "1" -> args.put(key, true)
                "false", "no", "0" -> args.put(key, false)
            }
        }
    }

    private fun coerceInts(args: JSONObject) {
        INT_KEYS.forEach { key ->
            val raw = args.opt(key) as? String ?: return@forEach
            raw.trim().toIntOrNull()?.let { args.put(key, it) }
        }
    }
}
