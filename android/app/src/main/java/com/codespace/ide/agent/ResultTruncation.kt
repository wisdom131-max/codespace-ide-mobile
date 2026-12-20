package com.codespace.ide.agent

/**
 * G13 (2026-12-20): truncation with a policy PER KIND OF RESULT, ported from Codex.
 *
 * Verified in source: `codex-rs/utils/output-truncation/src/lib.rs` and
 * `codex-rs/utils/string/src/truncate.rs`. Codex has no single number for every tool. It declares a
 * `TruncationPolicy::Bytes(n) | Tokens(n)` at each call site, and its byte policy truncates the
 * MIDDLE (`truncate_middle_chars`): half the budget from the front, the rest from the back, with a
 * marker between them. `split_budget` is `(budget / 2, budget - budget / 2)`; the result is
 * assembled as prefix + marker + suffix. Both are matched below.
 *
 * Why it matters here: this app applied one 16,000-character, head-only cut to everything. For a
 * command log that is the wrong end of the string - the failure is in the last lines, while the head
 * is what the user already watched scroll past. That is the weakness this file removes.
 *
 * The one deliberate difference, stated: Codex also offers a token budget and chooses it per model.
 * There is no tokeniser at these call sites, so budgets are characters, chosen per kind.
 */
internal object ResultTruncation {

    enum class Mode {
        /** Keep the front: for a file read from an offset, the front is what was asked for. */
        HEAD,

        /** Keep both ends. Codex's byte behaviour, and the only correct choice for a log. */
        MIDDLE,

        /** Keep the back: for output whose meaning is its final state. */
        TAIL,
    }

    data class Policy(val chars: Int, val mode: Mode)

    /** Call-site budgets: the equivalent of a Codex policy at its own site, not a global ceiling. */
    val SOURCE = Policy(40_000, Mode.HEAD)
    val COMMAND = Policy(24_000, Mode.MIDDLE)
    val SEARCH = Policy(12_000, Mode.MIDDLE)
    val DOCUMENT = Policy(16_000, Mode.HEAD)
    val DATA = Policy(16_000, Mode.HEAD)

    /**
     * Anything not named. Codex's byte policy is a middle cut, and a middle cut is the safe default
     * for an unknown tool: it cannot hide the end of a result nobody classified.
     */
    val DEFAULT = Policy(16_000, Mode.MIDDLE)

    private val COMMAND_NAMES = setOf(
        "run_command", "command_status", "read_terminal", "send_command_input", "run_in_terminal",
        "terminal_run", "install_package", "build_targets", "test_targets", "manage_task",
        "start_job", "job_output", "git_commit", "git_push", "build_cleaner", "proot_install",
    )
    private val SEARCH_NAMES = setOf(
        "grep_search", "code_search", "find_by_name", "repo_search", "search_files",
        "file_search", "list_dir", "list_files", "glob",
    )
    private val SOURCE_NAMES = setOf(
        "read_file", "view_file", "sed_file", "replace_file_content",
        "multi_replace_file_content", "write_to_file", "read_url_content",
    )
    private val DOCUMENT_NAMES = setOf("read_document", "pdf_text", "extract_text")
    private val DATA_NAMES = setOf(
        "json_query", "csv_read", "csv_preview", "query_data", "sql_query", "codec",
        "read_entity_records", "aggregate_entities", "entity_schema", "db_query",
    )

    fun policyFor(tool: String): Policy = when (tool) {
        in COMMAND_NAMES -> COMMAND
        in SEARCH_NAMES -> SEARCH
        in SOURCE_NAMES -> SOURCE
        in DOCUMENT_NAMES -> DOCUMENT
        in DATA_NAMES -> DATA
        else -> DEFAULT
    }

    /** What stays inline when a result is archived. A log's digest must reach its error lines. */
    fun inlineBudget(tool: String): Int = if (tool in COMMAND_NAMES) 3_000 else 1_500

    /** True when this tool's output is a log, so a digest has to keep its tail. */
    fun isLog(tool: String): Boolean = tool in COMMAND_NAMES

    /**
     * Apply [policy]. Text that fits is returned untouched, character for character, so a small
     * result can never be altered by passing through here.
     */
    fun apply(text: String, policy: Policy): String {
        if (text.length <= policy.chars) return text
        // The marker is charged to the budget (Codex does the same), so the result can never come out
        // LARGER than the policy allowed. The worst case is used for the marker's own length,
        // because its character count depends on how much was removed.
        val worst = marker(text.length).length
        val keep = (policy.chars - worst).coerceAtLeast(1)
        return when (policy.mode) {
            Mode.HEAD -> text.take(keep) + marker(text.length - keep)
            Mode.TAIL -> marker(text.length - keep) + text.takeLast(keep)
            Mode.MIDDLE -> middle(text, policy.chars)
        }
    }

    /**
     * Codex's `truncate_middle_chars`: half the budget from the front, the rest from the back, the
     * marker between them, and the marker charged to the budget so the result cannot grow.
     */
    fun middle(text: String, budget: Int, markerText: String? = null): String {
        if (text.length <= budget) return text
        val worst = markerText ?: marker(text.length)
        val content = (budget - worst.length).coerceAtLeast(2)
        val left = content / 2
        val right = content - left
        val removed = (text.length - left - right).coerceAtLeast(0)
        val m = markerText ?: marker(removed)
        return text.take(left) + m + text.takeLast(right)
    }

    private fun marker(removed: Int): String =
        "\n[... TRUNCATED - " + removed +
            " chars not shown. Ask for a specific range/section to see the rest.]\n"
}
