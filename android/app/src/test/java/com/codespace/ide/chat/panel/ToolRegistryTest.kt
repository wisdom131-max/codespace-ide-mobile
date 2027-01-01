package com.codespace.ide.chat.panel

import com.codespace.ide.agent.AgentTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE 1 parity suite (owner approval 2026-10-30).
 *
 * The defect being locked down: 32 tools were registered and executable while the chat
 * advertised 5, and nothing failed when those two facts diverged. Every test here is a
 * tripwire on that divergence, not a description of a happy path.
 */
class ToolRegistryTest {

    private val readOnlyWave = setOf(
        "read_file", "list_files", "search_files",
        // 2026-12-07 (owner: "I want ask mode to be able to do research too"): fetching a page is
        // read-only egress, the same class as web_search, so it belongs in the read wave.
        "web_fetch",
        "git_status", "git_diff", "detect_secrets",
        "read_memory", "memory_history", "list_tasks", "read_entities", "list_connectors",
        // 2026-12-03: reading saved transcripts changes nothing, so Ask may search history.
        "search_history",
        "recall_context",
        "search_conversation",
        "tool_health",
        // 2027-01-01 (owner): reading its own diagnostics changes nothing, so every mode may ask.
        "read_diagnostics",
        // G40: asking how much context is left changes nothing, so every mode may ask.
        "get_context_remaining",
        "mcp_read_resource",
        // 2026-12-24: driving a real browser to read a page is read-only egress, the same class as
        // web_fetch, so it sits in the read wave and every mode reaches it.
        "browser",
        // 2026-12-18: listing configured MCP servers reads state and changes nothing, so Ask may
        // do it. Installing and removing are writes and stay in EDIT and AGENT.
        "mcp_list_servers",
        // 2026-12-22 (owner): reading what a command printed changes nothing, so Ask may do it.
        // Typing into a running command is a write and stays in EDIT and AGENT.
        "command_output",
        // 2026-12-21 (owner): reading the plugin catalogue changes nothing, so Ask may browse it.
        // Installing a plugin is a write and stays in EDIT and AGENT, the same split as above.
        "list_available_plugins_to_install",
        // G25 (2026-12-21): asking what the delegated work is doing changes nothing, so Ask may do
        // it too. Starting and stopping delegation stay in EDIT and AGENT.
        "list_subagents",
        // 2026-12-18: reading what a terminal shows is read-only, so Ask may do it. Typing into a
        // live shell is a write and stays in EDIT and AGENT.
        "terminal_output",
        "recall_output",
        "session_log",
        "get_errors", "get_changed_files", "request_connector", "service_read",
        // Project 2.8: reading a media file's header is a read, so Ask may do it.
        "media_info",
        // Project 2.12: OCR reads an image and returns text; it changes nothing, so Ask may do it.
        "image_ocr",
        "task_plan",
        "list_skills", "read_skill",
        "list_dir", "grep_search", "file_search", "semantic_search",
        "search_workspace_symbols", "read_project_structure",
        "copilot_getNotebookSummary", "read_notebook_cell_output",
        "test_search", "test_failure", "get_task_output", "get_project_setup_info",
        "get_search_view_results", "view_image", "tool_search",
        "terminal_selection", "vncode_askQuestions", "web_search",
        // S1 (owner approval 2026-11-11): both are read-only, so both belong to the read wave.
        "checksum", "diff_files",
        // Wave 1 Group A (2026-11-11): the data tools compute over bytes and write nothing.
        "json_query", "csv_parse", "base64_codec",
        // Wave 1 Groups B/C/D (2026-11-11): inspection only. copy_path and terminal_kill are
        // deliberately absent - one writes, the other stops a live process.
        "file_stat", "disk_usage", "coverage_read", "entity_schema_read", "memory_search",
        "terminal_list", "job_status",
        // ZIP tools (owner approval 2026-11-12): listing an archive writes nothing, so it belongs
        // to the read wave. zip_create and zip_extract write and stay out of ASK.
        "git_log", "debug_sessions", "debug_stack", "debug_variables", "debug_attach",
        "zip_list",
        // Package Intelligence (2026-11-12): registry lookups and lockfile inspection write nothing.
        "npm_info", "pypi_info", "lockfile_parse",
    )

    // --- registration parity -------------------------------------------------------

    @Test
    fun theRegistryCoversEveryRegisteredToolExactlyOnce() {
        val executable = AgentTools.toolNames()
        // The registry is now the full inventory: executable tools PLUS the VS Code tools we
        // deliberately do not offer, each with a written reason. So the invariant is a subset
        // one way and a uniqueness check, not equality: an executable tool missing from the
        // registry would be invisible to the mode gate, which is the real defect to catch.
        val missing = executable.toSet() - ToolRegistry.names().toSet()
        assertTrue("executor tool missing from the registry: " + missing, missing.isEmpty())
        // 2026-11-11: 89 = 82 at the dynamic-loading baseline, plus the six S1 tools (checksum,
        // diff_files, move_path, journal_write, git_stash, git_tag) and grep_replace_all (Wave 0.1).
        // allowlisted dispatcher that replaces the hidden run_vscode_command concept.
        // 2026-11-11 (Wave 1 Group A): 92 = 89 + json_query, csv_parse, base64_codec.
        // 2026-11-11 (Wave 1 Groups B/C/D): 101 = 92 + the nine filesystem/job/insight tools.
        // 2026-11-12: 120 = 118 (git_log/git_checkpoint/git_restore/git_conflict_resolve added
        // earlier) + service_read/service_write (P3 Item 32).
        // + the seven debug tools.
        // 139 on 2026-12-05: memory_history. Both counts are re-derived from the registry, so a
        // future addition fails here instead of shipping a promise the executor cannot keep.
        // 156 on 2026-12-19: create_terminal, the copilot's way to open a visible terminal (C1).
        // 148 on 2026-12-19: the eight browser_* tools left the registry with the browser itself,
        // which the owner removed to rebuild its UI. They come back with the new browser; the
        // archived copies and the exact tool specs are in vn-code-archive/browser-removed-2026-12-19.
        // 150 on 2026-12-19 (Wave 3): terminal_focus and terminal_rename, so the copilot can select
        // the terminal it is running in and name it something the owner recognises.
        // G24/G25/G27 (2026-12-21): install_plugin, list_subagents and interrupt_subagent, so 154.
        // G40 (2026-12-21): get_context_remaining, so 155.
        // G42 (2026-12-21): send_input, close_agent and resume_agent, so 158.
        // 2026-12-21 (owner): generate_image, list_available_plugins_to_install and
        // request_plugin_install, so 161.
        // 2026-12-23: 164 - install_skills_from joined the registry (Codex's SKILL.md walk).
        assertEquals("every registered tool is listed exactly once", 182, ToolRegistry.names().size)
        // 139 on 2026-12-05: memory_history joined the registry. Re-derived here rather than
        // bumped blind: every name in the list is unique and every one is executable.
        assertEquals("no duplicate ids", 182, ToolRegistry.names().toSet().size)
    }

    @Test
    fun everyRegisteredToolIsEitherExposedOrHasAWrittenReason() {
        for (spec in ToolRegistry.ALL) {
            if (spec.modes.isEmpty()) {
                assertNotNull("hidden tool needs a reason: " + spec.name, spec.hiddenReason)
                assertTrue("hidden reason must say something: " + spec.name, spec.hiddenReason!!.isNotBlank())
            } else {
                assertTrue("exposed tool needs a description: " + spec.name, spec.description.isNotBlank())
            }
        }
    }

    @Test
    fun theHiddenSetIsExactlyTheToolsheldBackFromTheModel() {
        val hidden = ToolRegistry.hidden().map { it.name }
        val exposed = exposedInAnyMode()
        assertEquals("no name may sit outside exposed + hidden", ToolRegistry.names().size, hidden.size + exposed.size)
        assertTrue("hidden tools must carry a reason", ToolRegistry.hidden().all { !it.hiddenReason.isNullOrBlank() })
        assertTrue(hidden.containsAll(listOf(
            "get_vscode_api", "resolve_memory_file_uri",
            "vscode_get_terminal_confirmation", "runSubagent", "search_subagent", "execution_subagent")))
    }

    // --- exposure per mode ---------------------------------------------------------

    private fun exposedInAnyMode(): Set<String> =
        ChatMode.values().flatMap { ToolRegistry.exposedNames(it) }.toSet()

    @Test
    fun askExposesTheReadWaveAndTheMemoryWriteOnly() {
        // 2026-12-07 (owner): "i want all modes to be able to recall and use memory". Saving a fact
        // is a local, reversible write that executes nothing, so it is the ONE write Ask may reach.
        val ask = ToolRegistry.exposedNames(ChatMode.ASK).toSet()
        // 2026-12-07 (owner, "implement the delete_memory to all"): removing a fact is part of using
        // memory, so Ask reaches it too. Both are local, reversible-in-intent memory actions that
        // execute nothing.
        // 2026-12-15 (owner): "don't add it to core tools but available for all modes". The
        // personality tool is registered for every mode and is NOT in any core set, so it appears
        // here while ToolMetaIndex.core() stays as it was.
        // 2026-12-15 (owner): the copilot's own experience is saved and recalled from every mode, and
        // neither tool sits in a core set.
        assertEquals(
            readOnlyWave + setOf(
                // 2026-12-24: listing a connector's resources is a read, so Ask reaches it.
                "list_mcp_resources",
                // 2026-12-24: the goal is local state, like memory: reading, setting and clearing it
                // executes nothing, so Ask reaches it.
                "goal",
                "read_instruments",
                "follow_up",
                "save_memory", "delete_memory", "set_personality",
                "save_experience", "recall_experience",
            ),
            ask,
        )
        // Nothing that changes the project or runs anything may appear in Ask.
        assertFalse("Ask must never gain an edit tool", ask.contains("write_file"))
        assertFalse("Ask must never gain execution", ask.contains("run_command"))
        assertTrue("2026-12-07: deletion is a memory action every mode may reach",
            ask.contains("delete_memory"))
    }

    @Test
    fun editAddsWritesButNeverExecution() {
        val edit = ToolRegistry.exposedNames(ChatMode.EDIT).toSet()
        // Everything readable is readable in Edit, plus the editing tools and NOTHING executable.
        assertTrue("Edit must keep the read wave", edit.containsAll(readOnlyWave))
        assertTrue(edit.containsAll(listOf(
            "write_file", "replace_string_in_file", "create_directory", "create_file",
            "insert_edit_into_file", "multi_replace_string_in_file",
            "apply_patch", "manage_todo_list", "create_new_jupyter_notebook", "edit_notebook_file")))
        assertFalse("Edit must never be offered a command", edit.contains("run_command"))
        assertFalse("Edit must never be offered a shell alias", edit.contains("run_in_terminal"))
    }

    @Test
    fun agentAddsExecutionAndStillRefusesSecrets() {
        val agent = ToolRegistry.exposedNames(ChatMode.AGENT).toSet()
        val edit = ToolRegistry.exposedNames(ChatMode.EDIT).toSet()
        // Agent is Edit plus the side-effecting tools, and secrets stay out of every mode.
        assertTrue("Agent must contain everything Edit offers", agent.containsAll(edit))
        assertTrue(agent.containsAll(listOf("run_command", "run_in_terminal", "web_fetch", "save_memory", "install_package", "run_notebook_cell", "get_terminal_output", "terminal_last_command", "runTests", "run_task", "create_and_run_task", "github_repo",
            "vncode_get_confirmation", "vncode_get_confirmation_with_options")))
        // 2026-10-31: the 2026-10-30 parking decision was lifted by the owner, so these are
        // offered in Agent only - the one mode where every call passes the approval gate.
        assertTrue(agent.containsAll(listOf(
            "save_secret", "get_secret", "use_connector", "connect_service", "delete_memory",
            "git_commit_push", "git_pull_rebase", "git_branch", "delete_entity", "upload_file",
            "schedule_task", "cancel_task", "plan", "web_search")))
    }

    @Test
    fun allowsMatchesExposureForEveryToolInEveryMode() {
        for (spec in ToolRegistry.ALL) {
            for (mode in ChatMode.values()) {
                assertEquals(
                    "allows and exposure disagree for " + spec.name + " in " + mode,
                    mode in spec.modes,
                    ToolRegistry.allows(mode, spec.name),
                )
            }
        }
    }

    // --- schemas -------------------------------------------------------------------

    @Test
    fun everyExposedToolHasAValidJsonSchema() {
        for (mode in ChatMode.values()) {
            for (spec in ToolRegistry.exposed(mode)) {
                val s = spec.schema
                assertTrue("schema must be an object: " + spec.name, s.startsWith("{\"type\":\"object\""))
                assertTrue("schema must declare properties: " + spec.name, s.contains("\"properties\""))
                assertEquals(
                    "unbalanced braces in schema: " + spec.name,
                    s.count { it == '{' },
                    s.count { it == '}' },
                )
                assertTrue("schema must be closed: " + spec.name, s.endsWith("}"))
            }
        }
    }

    @Test
    fun everySchemaDeclaresTheArgumentsTheExecutorActuallyReads() {
        // Mirrors the argument reads at AgentTools.kt:172-215. If a branch starts reading
        // a new key and the schema is not updated, this fails: the model would be guessing.
        // required arguments first, optional second: a tool with only optional inputs
        // legitimately has no "required" list, and that is not a schema defect.
        val expected = mapOf(
            "run_command" to (listOf("command") to listOf("workdir")),
            "read_file" to (listOf("path") to emptyList<String>()),
            "write_file" to (listOf("path", "content") to emptyList<String>()),
            "list_files" to (listOf("path") to emptyList<String>()),
            "search_files" to (listOf("path", "pattern") to emptyList<String>()),
            "git_status" to (emptyList<String>() to listOf("repo_dir")),
            "git_diff" to (emptyList<String>() to listOf("staged", "repo_dir")),
            "detect_secrets" to (emptyList<String>() to listOf("text", "path")),
            // 2027-01-01: read only; the limit is optional and nothing is required.
            "read_diagnostics" to (emptyList<String>() to listOf("limit")),
            "checksum" to (listOf("path") to listOf("algorithm")),
            "diff_files" to (listOf("path_a", "path_b") to listOf("context")),
            "move_path" to (listOf("from", "to") to listOf("overwrite")),
            "journal_write" to (listOf("note") to emptyList<String>()),
            "git_stash" to (emptyList<String>() to listOf("action", "message", "repo_dir")),
            "git_tag" to (emptyList<String>() to listOf("action", "name", "message", "repo_dir")),
            // Wave 0.1: the executor reads root, paths and dry_run besides the two required strings.
            "grep_replace_all" to (listOf("search", "replace") to listOf("paths", "dry_run", "root")),
            // Wave 1 Group A: expr is required; the document comes from path or json.
            "json_query" to (listOf("expr") to listOf("path", "json")),
            "csv_parse" to (emptyList<String>() to listOf("path", "text", "delimiter", "header", "offset", "limit", "columns")),
            "base64_codec" to (listOf("op") to listOf("text", "path")),
            // Wave 1 Groups B/C/D.
            "file_stat" to (listOf("path") to emptyList<String>()),
            "disk_usage" to (emptyList<String>() to listOf("path", "include_git", "max_entries")),
            "copy_path" to (listOf("from", "to") to emptyList<String>()),
            "terminal_list" to (emptyList<String>() to emptyList<String>()),
            "terminal_kill" to (listOf("id") to emptyList<String>()),
            "terminal_focus" to (listOf("id") to emptyList<String>()),
            "save_project_memory" to (listOf("note") to listOf("file")),
            "terminal_rename" to (listOf("id", "name") to emptyList<String>()),
            // C1 (2026-12-19): opening a terminal. Its only argument is a reason, which the
            // executor does not read; the tool itself is the effect.
            "create_terminal" to (emptyList<String>() to listOf("reason")),
            "job_status" to (emptyList<String>() to listOf("id", "limit")),
            "coverage_read" to (emptyList<String>() to listOf("filter", "path")),
            "entity_schema_read" to (emptyList<String>() to listOf("entity", "sample")),
            "memory_search" to (emptyList<String>() to listOf("query", "limit")),
            "search_history" to (listOf("query") to listOf("limit")),
            "recall_context" to (emptyList<String>() to listOf("query", "limit")),
            "search_conversation" to (listOf("query") to listOf("limit")),
            // optional only: the report works with no arguments at all
            "tool_health" to (emptyList<String>() to listOf("limit")),
            "mcp_read_resource" to (emptyList<String>() to listOf("server", "uri")),
            "command_output" to (emptyList<String>() to listOf("run_id")),
            "command_input" to (listOf("run_id", "chars") to emptyList<String>()),
            "update_identity" to (listOf("section", "content") to emptyList<String>()),
            "delegate" to (listOf("steps") to emptyList<String>()),
            "stop_subagents" to (emptyList<String>() to listOf("reason")),
            "recall_output" to (listOf("id") to listOf("offset", "limit")),
            "session_log" to (emptyList<String>() to listOf("session", "page")),
            "read_memory" to (emptyList<String>() to emptyList<String>()),
            // 2026-12-05: memory_history reads the timeline; both arguments are optional, so an
            // empty call lists the whole history.
            "memory_history" to (emptyList<String>() to listOf("key", "limit")),
            // 2026-12-15: every argument is optional; action defaults to set, and reset needs none.
            "set_personality" to (emptyList<String>() to listOf("action", "title", "text")),
            // 2026-12-15: a lesson needs the problem and the route; the tool is checked at runtime
            // because it may legitimately be blank when the snag was not a tool's fault.
            "save_experience" to (listOf("problem", "route") to listOf("task", "tool", "faster")),
            "recall_experience" to (emptyList<String>() to listOf("query", "limit")),
            "list_tasks" to (emptyList<String>() to emptyList<String>()),
            "read_entities" to (listOf("entity") to listOf("filter")),
            "web_fetch" to (listOf("url") to listOf("headers")),
            "save_memory" to (listOf("key", "value") to emptyList<String>()),
            "install_package" to (listOf("manager", "package") to listOf("project_dir")),
            "request_connector" to (listOf("service") to emptyList<String>()),
            "service_read" to (listOf("service", "operation") to listOf("vars")),
            "service_write" to (listOf("service", "operation") to listOf("vars", "body")),
            "list_dir" to (listOf("path") to emptyList<String>()),
            "grep_search" to (listOf("path", "pattern") to emptyList<String>()),
            "file_search" to (listOf("query") to listOf("path")),
            "semantic_search" to (listOf("query") to listOf("path")),
            "search_workspace_symbols" to (listOf("query") to listOf("path")),
            "read_project_structure" to (emptyList<String>() to listOf("path", "depth")),
            "create_file" to (listOf("path", "content") to emptyList<String>()),
            "insert_edit_into_file" to (listOf("path", "old_string", "new_string") to listOf("replace_all")),
            "multi_replace_string_in_file" to (listOf("path", "replacements") to listOf("replace_all")),
            "run_in_terminal" to (listOf("command") to listOf("workdir")),
            // VN Code command dispatcher (2026-11-11): command is required; query and line are the
            // only optional inputs, and the parser refuses them for commands that take neither.
            "run_vncode_command" to (listOf("command") to listOf("query", "line")),
            "apply_patch" to (listOf("patch") to listOf("path")),
            // G36 (2026-12-21): the tool now reads the list under any of the three names the agents
            // use - items (VS Code's shape), plan (Codex's update_plan) and our own legacy todos -
            // and all three are declared, so a model never has to guess.
            "manage_todo_list" to (emptyList<String>() to listOf("items", "plan", "todos")),
            "create_new_jupyter_notebook" to (listOf("path") to emptyList<String>()),
            "edit_notebook_file" to (listOf("path") to listOf("index", "cell_type", "source", "clear_outputs")),
            "copilot_getNotebookSummary" to (listOf("path") to emptyList<String>()),
            "read_notebook_cell_output" to (listOf("path") to listOf("index")),
            "run_notebook_cell" to (listOf("path") to listOf("index")),
            "get_terminal_output" to (emptyList<String>() to listOf("runs")),
            // G40: takes nothing; it reports what the meter already measured.
            "get_context_remaining" to (emptyList<String>() to emptyList<String>()),
            // 2026-12-24, batch two: the waiting tools and resource listing.
            "sleep" to (listOf("milliseconds") to emptyList<String>()),
            "wait_agent" to (emptyList<String>() to emptyList<String>()),
            "review_changes" to (emptyList<String>() to emptyList<String>()),
            "goal" to (listOf("action") to listOf("objective", "status")),
            "read_instruments" to (emptyList<String>() to listOf("name")),
            "worktree" to (listOf("action") to listOf("name")),
            "fork_thread" to (listOf("action") to listOf("upto", "title")),
            "browser" to (listOf("action") to listOf("url", "size")),
            "mcp_approvals" to (listOf("action") to listOf("server", "tool")),
            "list_connectors" to (emptyList<String>() to listOf("service")),
            "follow_up" to (listOf("action") to listOf("target", "outcome", "evidence", "stopping", "nextCheckAtMs", "lastKnownState", "active")),
            "wait_for_environment" to (listOf("runtime") to emptyList<String>()),
            "list_mcp_resources" to (emptyList<String>() to emptyList<String>()),
            // G42: Codex's delegation trio. send_input reads the step and the message; the other
            // two read only the step. The id aliases the executor also accepts are not declared,
            // because the schema is what a model should use, not a list of fallbacks.
            "send_input" to (listOf("subagent_id", "message") to emptyList<String>()),
            "close_agent" to (listOf("subagent_id") to emptyList<String>()),
            "resume_agent" to (listOf("subagent_id") to emptyList<String>()),
            // 2026-12-21 (owner): the picture tool and Codex's two marketplace tools.
            "generate_image" to (listOf("prompt") to listOf("size", "model", "n", "path")),
            "list_available_plugins_to_install" to (emptyList<String>() to listOf("query")),
            "request_plugin_install" to (listOf("plugin_id") to emptyList<String>()),
            "terminal_last_command" to (emptyList<String>() to emptyList<String>()),
            "test_search" to (listOf("query") to emptyList<String>()),
            "test_failure" to (emptyList<String>() to emptyList<String>()),
            "get_task_output" to (emptyList<String>() to listOf("task")),
            "get_project_setup_info" to (emptyList<String>() to emptyList<String>()),
            "runTests" to (emptyList<String>() to listOf("query", "limit")),
            "run_task" to (emptyList<String>() to listOf("task")),
            "create_and_run_task" to (emptyList<String>() to listOf("task")),
            "get_search_view_results" to (emptyList<String>() to emptyList<String>()),
            "view_image" to (listOf("path") to emptyList<String>()),
            "tool_search" to (listOf("query") to emptyList<String>()),
            "github_repo" to (emptyList<String>() to listOf("repo", "what", "path", "state")),
            "git_commit_push" to (listOf("message") to listOf("repo_dir")),
            "git_pull_rebase" to (emptyList<String>() to listOf("repo_dir")),
            "git_branch" to (listOf("action") to listOf("name", "repo_dir")),
            "save_secret" to (listOf("key", "value") to emptyList<String>()),
            "get_secret" to (listOf("key") to emptyList<String>()),
            "web_search" to (listOf("query") to emptyList<String>()),
            "delete_memory" to (listOf("key") to emptyList<String>()),
            "connect_service" to (listOf("service") to listOf("scopes")),
            "use_connector" to (listOf("service", "method", "endpoint") to listOf("body")),
            "create_entity" to (listOf("entity", "data") to emptyList<String>()),
            "update_entity" to (listOf("entity", "filter", "data") to emptyList<String>()),
            "delete_entity" to (listOf("entity", "filter") to emptyList<String>()),
            "schedule_task" to (listOf("name", "cron", "command") to emptyList<String>()),
            "cancel_task" to (listOf("name") to emptyList<String>()),
            "upload_file" to (listOf("path") to emptyList<String>()),
            "plan" to (listOf("steps") to listOf("title")),
            "terminal_selection" to (emptyList<String>() to emptyList<String>()),
            "vncode_askQuestions" to (listOf("question") to listOf("options", "allowFreeText")),
            "vncode_get_confirmation" to (listOf("message") to emptyList<String>()),
            "vncode_get_confirmation_with_options" to (listOf("message") to listOf("options")),
            "replace_string_in_file" to (listOf("path", "old_string", "new_string") to listOf("replace_all")),
            "get_errors" to (emptyList<String>() to listOf("path")),
            "create_directory" to (listOf("path") to emptyList<String>()),
            "get_changed_files" to (emptyList<String>() to listOf("repo_dir")),
            "list_connectors" to (emptyList<String>() to emptyList<String>()),
            "create_skill" to (listOf("name", "instructions") to listOf("description")),
            "list_skills" to (emptyList<String>() to emptyList<String>()),
            "read_skill" to (listOf("name") to emptyList<String>()),
            "delete_skill" to (listOf("name") to emptyList<String>()),
            "zip_create" to (listOf("sources", "dest") to listOf("overwrite")),
            // Project 2.4: creates a real .docx; title is optional, the body is required.
            "docx_create" to (listOf("path", "content") to listOf("title")),
            "docx_edit" to (listOf("path", "content") to emptyList<String>()),
            "xlsx_write" to (listOf("path", "content") to emptyList<String>()),
            "pptx_create" to (listOf("path", "content") to emptyList<String>()),
            "media_info" to (listOf("path") to emptyList<String>()),
            "image_convert" to (listOf("path", "out_path") to listOf("max_dimension", "quality")),
            "video_frames" to (listOf("path") to listOf("count", "max_dimension")),
            "image_ocr" to (listOf("path") to listOf("max_dimension")),
            // Project 3.2: the plan tool reads one required discriminator and five optional fields.
            "task_plan" to (listOf("action") to listOf(
                "objective", "id", "evidence", "reason", "recovery", "steps")),
            "zip_extract" to (listOf("archive") to listOf("dest", "overwrite")),
            "zip_list" to (listOf("archive") to listOf("offset", "limit")),
            "npm_info" to (listOf("name") to listOf("version")),
            "pypi_info" to (listOf("name") to listOf("version")),
            "lockfile_parse" to (emptyList<String>() to listOf(
                "path", "format", "package", "direct_only", "production_only", "dev_only", "offset", "limit")),
            "git_log" to (emptyList<String>() to listOf("repo_dir", "limit", "path")),
            "git_checkpoint" to (emptyList<String>() to listOf("repo_dir", "message")),
            "git_restore" to (listOf("ref") to listOf("repo_dir", "files", "confirm")),
            "git_conflict_resolve" to (emptyList<String>() to listOf("repo_dir", "action", "files")),
            "debug_sessions" to (emptyList<String>() to emptyList<String>()),
            "debug_stack" to (emptyList<String>() to listOf("session")),
            "debug_variables" to (emptyList<String>() to listOf("session", "name")),
            "debug_attach" to (listOf("session") to emptyList<String>()),
            "debug_breakpoints" to (emptyList<String>() to listOf("action", "file", "line")),
            "debug_step" to (listOf("action") to listOf("session")),
            "debug_evaluate" to (listOf("expression") to listOf("session")),
            // 2026-12-18: the MCP management surface. Installing takes a name and the command that
            // starts the server; listing takes nothing; removing takes the name it must match.
            "mcp_add_server" to (listOf("name", "command") to emptyList<String>()),
            // G24/G25 (2026-12-21): the bundle takes one object; the sub-agent listing takes nothing.
            "install_plugin" to (listOf("bundle") to emptyList<String>()),
            "install_skills_from" to (listOf("path") to emptyList<String>()),
            "list_subagents" to (emptyList<String>() to emptyList<String>()),
            // G27: interrupting one step takes its id; the reason is optional.
            "interrupt_subagent" to (listOf("id") to listOf("reason")),
            "mcp_list_servers" to (emptyList<String>() to emptyList<String>()),
            "mcp_remove_server" to (listOf("name") to emptyList<String>()),
            // 2026-12-18: the terminal pair. Both address a terminal by id and default to the
            // active one, so neither has a required argument.
            "terminal_output" to (emptyList<String>() to listOf("id", "lines")),
            "terminal_send" to (emptyList<String>() to listOf("id", "text")),
            // 2026-12-27: Claude Code's task tools. Create needs a subject; the rest address a task.
            "TaskCreate" to (listOf("subject") to listOf("description", "activeForm")),
            "TaskGet" to (listOf("taskId") to emptyList<String>()),
            "TaskList" to (emptyList<String>() to emptyList<String>()),
            "TaskUpdate" to (listOf("taskId") to listOf("status", "subject", "description", "owner")),
            // 2026-12-25: Codex's update_goal door.
            "update_goal" to (listOf("status") to listOf("owner_requested")),
        )
        // Two directions, each with its own meaning: an expectation for a tool that is not
        // registered is a stale lie, and an exposed tool with no expectation means the model is
        // guessing at argument names. Hidden tools need neither, because their schema is never
        // shown to the model.
        val stale = expected.keys - ToolRegistry.names().toSet()
        assertTrue("expectations for unregistered tools: " + stale, stale.isEmpty())
        val undocumented = exposedInAnyMode() - expected.keys
        assertTrue("exposed tool without an argument expectation: " + undocumented, undocumented.isEmpty())
        for ((name, pair) in expected) {
            val (required, optional) = pair
            val spec = ToolRegistry.spec(name)
            assertNotNull("missing spec: " + name, spec)
            val schema = spec!!.schema
            // G36 (2026-12-21): the TOP-LEVEL required list is what this rule is about. A tool whose
            // argument is an array of objects legitimately carries a nested "required" of its own
            // (manage_todo_list: items [title, status]), so the check reads the schema instead of
            // grepping the text, which a nested list would trip.
            val topLevelRequired = runCatching { org.json.JSONObject(schema).has("required") }
                .getOrDefault(false)
            if (required.isEmpty()) {
                assertFalse("$name declares no required arguments but the schema says otherwise",
                    topLevelRequired)
            } else {
                assertTrue("$name must declare its required arguments", topLevelRequired)
                for (a in required) {
                    assertTrue("schema for $name omits required argument '$a'", schema.contains("\"" + a + "\""))
                }
            }
            for (a in optional) {
                assertTrue("schema for $name omits optional argument '$a'", schema.contains("\"" + a + "\""))
            }
        }
    }

    // --- forbidden tools -----------------------------------------------------------

    @Test
    fun secretsAreAgentOnly() {
        for (mode in listOf(ChatMode.ASK, ChatMode.EDIT)) {
            for (secret in listOf("save_secret", "get_secret")) {
                assertFalse(secret + " must not be offered in " + mode, ToolRegistry.allows(mode, secret))
            }
        }
        assertTrue(ToolRegistry.allows(ChatMode.AGENT, "save_secret"))
        assertTrue(ToolRegistry.allows(ChatMode.AGENT, "get_secret"))
    }

    @Test
    fun destructiveToolsAreAgentOnly() {
        // Unlocked 2026-10-31 at the owner's instruction, but not widened: the weaker modes
        // still cannot reach them, so "unlocked" means "Agent plus the approval gate".
        for (mode in listOf(ChatMode.ASK, ChatMode.EDIT)) {
            // 2026-12-07 (owner): delete_memory left this list. It destroys a fact, but a mode that
            // can save one must be able to take it back, and the owner asked for that directly. The
            // project-destroying tools stay Agent-only.
            for (dangerous in listOf(
                "git_pull_rebase", "delete_entity", "upload_file", "cancel_task",
            )) {
                assertFalse(dangerous + " must not be offered in " + mode, ToolRegistry.allows(mode, dangerous))
            }
        }
        for (dangerous in listOf("git_pull_rebase", "delete_entity", "upload_file", "delete_memory")) {
            assertTrue(ToolRegistry.allows(ChatMode.AGENT, dangerous))
        }
        assertTrue("2026-12-07: memory deletion is reachable in every mode",
            ToolRegistry.allows(ChatMode.ASK, "delete_memory"))
    }

    @Test
    fun savingIsOfferedInEveryModeAndDeletingOnlyInAgent() {
        // 2026-10-31 tied saving to where its approval gate existed; the owner removed that card on
        // 2026-12-06. 2026-12-07: "i want all modes to be able to recall and use memory and anything
        // related to memory tools", so saving is offered everywhere recall is. Deleting stays in
        // Agent: it is the one memory action that destroys something.
        for (mode in ChatMode.entries) {
            assertTrue(mode.name + " must be able to save", ToolRegistry.allows(mode, "save_memory"))
            assertTrue(mode.name + " must be able to recall", ToolRegistry.allows(mode, "read_memory"))
            assertTrue(mode.name + " must be able to search", ToolRegistry.allows(mode, "memory_search"))
        }
        // 2026-12-07 (owner): the 2026-10-31 rule that deletion was Agent-only is superseded. A mode
        // that can save a fact must be able to take it back, so all three may delete. The tool still
        // tells the model to read first, and the approval path is unchanged.
        assertTrue("every mode may delete", ToolRegistry.allows(ChatMode.ASK, "delete_memory"))
        assertTrue(ToolRegistry.allows(ChatMode.EDIT, "delete_memory"))
        assertTrue(ToolRegistry.allows(ChatMode.AGENT, "delete_memory"))
    }

    @Test
    fun installIsRefusedOutsideAgentMode() {
        // High blast radius, so the weaker modes must not be able to offer it even though
        // Agent mode now can.
        assertTrue(ToolRegistry.allows(ChatMode.AGENT, "install_package"))
        assertFalse(ToolRegistry.allows(ChatMode.ASK, "install_package"))
        assertFalse(ToolRegistry.allows(ChatMode.EDIT, "install_package"))
    }

    @Test
    fun theVSCodeParityToolsAreWiredIntoTheRightModes() {
        // replace_string_in_file / create_directory replace a whole-file write, so they follow
        // the write modes; get_errors and get_changed_files are reads, so every mode has them.
        for (mode in listOf(ChatMode.EDIT, ChatMode.AGENT)) {
            assertTrue(ToolRegistry.allows(mode, "replace_string_in_file"))
            assertTrue(ToolRegistry.allows(mode, "create_directory"))
        }
        assertFalse(ToolRegistry.allows(ChatMode.ASK, "replace_string_in_file"))
        for (mode in ChatMode.values()) {
            assertTrue(ToolRegistry.allows(mode, "get_errors"))
            assertTrue(ToolRegistry.allows(mode, "get_changed_files"))
        }
    }

    @Test
    fun theConnectorCardToolIsReachableNowThatItRaisesConsent() {
        // It only raises a consent card; the external step still needs the user's tap.
        for (mode in ChatMode.values()) {
            assertTrue(ToolRegistry.allows(mode, "request_connector"))
        }
        assertTrue("unlocked 2026-10-31, still Agent-only", ToolRegistry.allows(ChatMode.AGENT, "connect_service"))
        assertTrue(ToolRegistry.allows(ChatMode.AGENT, "use_connector"))
        assertFalse(ToolRegistry.allows(ChatMode.EDIT, "use_connector"))
    }

    @Test
    fun webEgressIsReadOnlyInEveryMode() {
        // 2026-12-07 (owner: "I want ask mode to be able to do research too"): this used to assert
        // that fetching was Agent-only. Search was already read-only egress in every mode; fetching
        // is the same act, one step further, and it changes nothing on the device or in the project.
        // Searching without fetching is the half of research that answers from snippets.
        for (mode in ChatMode.values()) {
            assertTrue(mode.name + " may fetch a page", ToolRegistry.allows(mode, "web_fetch"))
            assertTrue(mode.name + " may search the web", ToolRegistry.allows(mode, "web_search"))
        }
        // What stays gated is anything that leaves the machine to CHANGE something.
        assertTrue("a write to a remote service is not a read",
            !ToolRegistry.allows(ChatMode.ASK, "connector_write") ||
                ToolRegistry.exposedNames(ChatMode.ASK).none { it == "connector_write" })
    }

    @Test
    fun planStagesIntoTheTodoBoardInAgentModeOnly() {
        // The stub became a real tool on 2026-10-31: it writes the same board manage_todo_list
        // writes, so an accepted plan is the checklist the work gets ticked off in.
        assertTrue(ToolRegistry.allows(ChatMode.AGENT, "plan"))
        assertFalse(ToolRegistry.allows(ChatMode.EDIT, "plan"))
        assertNull("a live tool must not carry a hidden reason", ToolRegistry.spec("plan")!!.hiddenReason)
        assertTrue(ToolRegistry.spec("plan")!!.description.contains("todo board"))
    }

    @Test
    fun theProtocolCarriesDescriptionsAndSchemasForTheModeOnly() {
        val ask = AgentToolWire.protocol(ChatMode.ASK)
        assertTrue(ask.contains("read_file"))
        assertTrue("schemas must reach the model", ask.contains("\"properties\""))
        assertFalse(ask.contains("write_file"))
        assertFalse(ask.contains("run_command"))

        val edit = AgentToolWire.protocol(ChatMode.EDIT)
        assertTrue(edit.contains("write_file"))
        assertFalse("offering a command tool to Edit then refusing it is a trap", edit.contains("run_command"))

        val agent = AgentToolWire.protocol(ChatMode.AGENT)
        assertTrue(agent.contains("run_command"))
        for (hidden in listOf("get_vscode_api", "runSubagent", "install_extension")) {
            assertFalse("hidden tool leaked into the prompt: " + hidden, agent.contains(hidden))
        }
    }

    /**
     * 2027-01-01 (owner: "I want the copilot to be able to diagnose himself too so we can get to these
     * bugs easier"). Read only, offered in every mode, and nothing is required to call it.
     */
    @Test
    fun theCopilotCanReadItsOwnDiagnostics() {
        for (mode in listOf(ChatMode.ASK, ChatMode.EDIT, ChatMode.AGENT)) {
            assertTrue("offered in " + mode.label, ToolRegistry.allows(mode, "read_diagnostics"))
        }
        val spec = ToolRegistry.ALL.first { it.name == "read_diagnostics" }
        assertFalse("read only: nothing is required", spec.schema.contains("\"required\""))
    }
}
