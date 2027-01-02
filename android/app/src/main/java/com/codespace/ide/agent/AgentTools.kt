package com.codespace.ide.agent

import android.content.Context
import com.codespace.ide.chat.panel.RetryDecision
import com.codespace.ide.chat.panel.ToolOutcome
import com.codespace.ide.chat.panel.ToolRetry
import com.codespace.ide.data.SecureTokenStore
import com.codespace.ide.testing.TestDiscoveryService
import com.codespace.ide.testing.TestStore
import com.codespace.ide.testing.TestRunManager
import com.codespace.ide.testing.TestResultStore
import com.codespace.ide.project.TaskRunner
import com.codespace.ide.terminal.ProotInstaller
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * AgentTools — gives ANY AI launched in the app (via API or terminal) full
 * agent capabilities, mirroring what a Base44 Superagent can do.
 *
 * Capabilities (31 tools):
 *  Shell: run_command, read_file, write_file, list_files, search_files
 *  Git:   git_commit_push, git_pull_rebase, git_branch, git_status, git_diff
 *  Secret: save_secret, get_secret, detect_secrets (auto-scan for keys/tokens)
 *  Web:   web_fetch, web_search
 *  Memory: save_memory, read_memory, delete_memory
 *  Connectors: list_connectors, connect_service, use_connector
 *  Data:  create_entity, read_entities, update_entity, delete_entity
 *  Sched: schedule_task, list_tasks, cancel_task
 *  Media: upload_file
 *  Pkg:   install_package (npm, pip, apt)
 *
 * Tool-calling protocol (text-based, works with ANY model):
 *   <tool>{"name":"run_command","arguments":{"command":"ls -la"}}</tool>
 */
object AgentTools {

    /** Long enough for a dense page on a slow phone, short enough that a stuck detector cannot hang a turn. */
    private const val OCR_TIMEOUT_SECONDS = 45L

    const val TOOLS_DESCRIPTION = """
You have access to these tools for acting on the user's environment:

— Shell & Files —
1. run_command    — Run a shell command
   <tool>{"name":"run_command","arguments":{"command":"git status","workdir":"/path"}}</tool>
2. read_file      — Read file contents (max 500KB)
   <tool>{"name":"read_file","arguments":{"path":"/path/to/file"}}</tool>
3. write_file     — Write content to a file (creates or overwrites)
   <tool>{"name":"write_file","arguments":{"path":"/path/to/file","content":"..."}}</tool>
3b. replace_string_in_file — Change PART of an existing file. PREFER THIS over write_file for
   any edit to a file that already exists: you send only the old and new text, so a large file
   cannot be truncated or mangled by re-emitting it. old_string must appear EXACTLY once unless
   replace_all is true; on zero or several matches the call is refused with the count and the
   file is left untouched, so include enough surrounding lines to be unique.
   <tool>{"name":"replace_string_in_file","arguments":{"path":"/path/to/file","old_string":"exact text","new_string":"replacement","replace_all":false}}</tool>
3d. docx_create    — CREATE a real Word .docx (not a text file with a .docx name)
   content is markdown-ish: "# " heading 1, "## " heading 2, "### " heading 3, "- " bullet,
   any other line is a paragraph. Heading styles are written so the document's structure
   survives: reading it back with read_file lists its outline.
   <tool>{"name":"docx_create","arguments":{"path":"/path/report.docx","title":"Report","content":"# Summary\nThe build is green."}}</tool>
3e. docx_edit      — APPEND to an existing .docx without rebuilding it
   Only word/document.xml is rewritten; every other part (styles, images, headers) is copied
   through byte for byte, which is what "preserve formatting" can honestly mean here. It appends;
   it cannot rewrite a paragraph in place.
   <tool>{"name":"docx_edit","arguments":{"path":"/path/report.docx","content":"## New section\nMore words."}}</tool>
3f. xlsx_write     — CREATE a real Excel .xlsx
   content is CSV: one line per row, commas between cells. "## Name" starts a new sheet (default
   Sheet1). A cell starting with "=" becomes a REAL formula, numbers stay numbers, and the
   workbook is marked to calculate on open.
   <tool>{"name":"xlsx_write","arguments":{"path":"/path/book.xlsx","content":"item,qty\nWidget,4\n,,\nTotal,=SUM(B2:B2)"}}</tool>
3g. pptx_create    — CREATE a real PowerPoint .pptx
   content is markdown-ish: "# Slide title" starts a slide, "- text" adds a bullet, any other
   line is a bullet too. The package carries a master, two layouts and a theme, because a deck
   without them opens as a repair prompt.
   <tool>{"name":"pptx_create","arguments":{"path":"/path/deck.pptx","content":"# Roadmap\n- Ship it\n- Measure it"}}</tool>
3h. media_info     — What an audio, video or image file actually is
   Reads format and size FROM THE HEADER, never by decoding: audio and video (wav, flac, mp4/m4a/mov,
   mp3) give duration, sample rate and channels; images (png, jpeg, gif, webp, bmp) give pixel size
   and EXIF orientation. An MP3 duration is derived from one frame plus file size, so it is labelled
   "estimated" - trust that word.
   <tool>{"name":"media_info","arguments":{"path":"/path/recording.m4a"}}</tool>
3i. image_convert   — Convert or shrink an image, WITHOUT decoding it at full size
   Reads only the bounds first, then decodes at a power-of-two sub-sample and scales exactly, so a
   12MP photo does not allocate 48MB. Refuses to overwrite, never upscales, and jpeg/png/webp only.
   max_dimension is the long edge in pixels; quality 1-100.
   <tool>{"name":"image_convert","arguments":{"path":"/path/photo.jpg","out_path":"/path/small.jpg","max_dimension":1024,"quality":85}}</tool>
3j. video_frames   — Take still frames out of a video
   Frames are planned evenly across the whole video and never at 0ms or at the very end, where the
   last frame often refuses to decode. Frames land beside the video as <name>-frame01.jpg and an
   existing file is never overwritten.
   <tool>{"name":"video_frames","arguments":{"path":"/path/clip.mp4","count":4,"max_dimension":1024}}</tool>
3k. image_ocr      — Read the text in an image, offline
   Bundled ML Kit Latin. Returns reading order with paragraphs, keeps code indentation, and reports
   confidence only when the engine actually gave one. Nothing leaves the device.
   <tool>{"name":"image_ocr","arguments":{"path":"/path/screenshot.png"}}</tool>
3c. multi_replace_string_in_file — Several such edits to ONE file in one call
   <tool>{"name":"multi_replace_string_in_file","arguments":{"path":"/path/to/file","replacements":"[{\"old_string\":\"a\",\"new_string\":\"b\"}]","replace_all":false}}</tool>
4. list_files     — List files in a directory
   <tool>{"name":"list_files","arguments":{"path":"/path/to/dir"}}</tool>
5. search_files   — Search for a text pattern in files
   <tool>{"name":"search_files","arguments":{"path":"/path","pattern":"TODO"}}</tool>

— Planning (multi-step tasks) —
P1. plan           — Stage a structured plan / todo list for user review and
   progress tracking. Call BEFORE starting multi-step work; after approval call
   again with updated statuses after each step. Staging a plan ENDS your turn.
   <tool>{"name":"plan","arguments":{"steps":[{"title":"Fix parser","detail":"Lexer.kt off-by-one","status":"pending"},{"title":"Add tests","status":"pending"}]}}</tool>
   status: pending | in_progress | completed

— Git (full access: push, pull, commit, branch, merge) —
6.  git_commit_push — Stage all, commit, push
    <tool>{"name":"git_commit_push","arguments":{"message":"fix: update UI","repo_dir":"/path"}}</tool>
7.  git_pull_rebase — Pull with rebase
    <tool>{"name":"git_pull_rebase","arguments":{"repo_dir":"/path"}}</tool>
8.  git_branch      — create/switch/list/merge/delete branches
    <tool>{"name":"git_branch","arguments":{"action":"create","name":"feature-x","repo_dir":"/path"}}</tool>
9.  git_status      — Show working tree status
    <tool>{"name":"git_status","arguments":{"repo_dir":"/path"}}</tool>
10. git_diff        — Show changes (staged or unstaged)
    <tool>{"name":"git_diff","arguments":{"staged":true,"repo_dir":"/path"}}</tool>

— Secrets (detection + secure encrypted storage) —
12. save_secret    — Store a secret encrypted
    <tool>{"name":"save_secret","arguments":{"key":"OPENAI_API_KEY","value":"sk-..."}}</tool>
13. get_secret     — Retrieve a stored secret
    <tool>{"name":"get_secret","arguments":{"key":"OPENAI_API_KEY"}}</tool>
14. detect_secrets — Scan text/files for API keys, tokens, credentials
    <tool>{"name":"detect_secrets","arguments":{"text":"...or path":"/path"}}</tool>

— Web —
15. web_fetch      — Fetch content from a URL
    <tool>{"name":"web_fetch","arguments":{"url":"https://api.github.com/user"}}</tool>
16. web_search     — Search the web
    <tool>{"name":"web_search","arguments":{"query":"how to use ffmpeg"}}</tool>

— Memory (persistent across sessions) —
17. save_memory    — Save a fact or note
    <tool>{"name":"save_memory","arguments":{"key":"decision","value":"Use clip rendering"}}</tool>
18. read_memory    — Read all saved memories
    <tool>{"name":"read_memory","arguments":{}}</tool>
19. delete_memory  — Delete a memory entry
    <tool>{"name":"delete_memory","arguments":{"key":"old"}}</tool>
19b. memory_history — What happened to a memory (created/updated/deleted, with times)
    <tool>{"name":"memory_history","arguments":{"key":"build_flavour"}}</tool>

— Connectors (OAuth: Gmail, Calendar, Slack, etc.) —
20. list_connectors — Show available/connected connectors
    <tool>{"name":"list_connectors","arguments":{}}</tool>
21. connect_service — Initiate OAuth flow (returns auth URL)
    <tool>{"name":"connect_service","arguments":{"service":"gmail","scopes":["read","send"]}}</tool>
22. use_connector   — Call ANY connected service's own REST API with its stored token. This is the
    only tool there is for connectors: there are no per-service tools, so "no gitlab tool" is not a
    blocker — use this. endpoint is relative to the provider's API base; call list_connectors first
    to see which services are connected and which endpoints each one answers.
    <tool>{"name":"use_connector","arguments":{"service":"gmail","method":"GET","endpoint":"/messages"}}</tool>
    <tool>{"name":"use_connector","arguments":{"service":"gitlab","method":"POST","endpoint":"/projects","body":"{\"name\":\"my-repo\",\"visibility\":\"private\"}"}}</tool>
23. request_connector — Show the user the connector card in the chat. TWO uses, both call THIS
    tool: (a) a service that is NOT connected — the card sets it up (all connector types: sign-in,
    personal token, MCP server, on-device); (b) a service that IS connected but the owner wants
    DIFFERENT PERMISSIONS — pass purpose "permissions" and the card opens ready to re-consent (for
    example read-only to full access). When the owner names a service that is not connected, CALL
    THIS FIRST; never answer that you "can find" a connector. When they want wider or narrower access
    on a connected one, CALL THIS with purpose "permissions"; never tell them to reconnect from
    Settings.
    <tool>{"name":"request_connector","arguments":{"service":"sentry"}}</tool>
    <tool>{"name":"request_connector","arguments":{"service":"gmail","purpose":"permissions"}}</tool>
24. service_read  — Read GitHub, GitLab, or the project's own REST API with the credential the user
    stored for it. You name a NAMED OPERATION, never a URL: that is what keeps the credential on the
    host it belongs to. Values fill the operation's placeholders.
    <tool>{"name":"service_read","arguments":{"service":"github","operation":"issues","vars":{"owner":"octocat","repo":"hello","state":"open"}}}</tool>
    <tool>{"name":"service_read","arguments":{"service":"gitlab","operation":"pipelines","vars":{"id":"12345"}}}</tool>
    Services — github, gitlab, bitbucket, gitea, jira, custom. Reads include repositories,
    contents, branches, commits, issues, pull requests, releases, pipelines, workflow runs
    (github run_jobs), Jira search (vars.jql) and gitlab job_logs. An unknown operation lists
    the ones that service has, so one retry is enough to correct yourself.
25. service_write — Write to those services. It ALWAYS asks the user first, at every permission
    level, and it refuses a read operation. Needs a JSON body except DELETE.
    <tool>{"name":"service_write","arguments":{"service":"github","operation":"issue_create","vars":{"owner":"octocat","repo":"hello"},"body":"{\"title\":\"Crash on launch\",\"body\":\"Details\"}"}}</tool>
    Writes — issue_create, comment_create, pr_create / mr_create on every git host; jira
    issue_create, comment_create, transition_apply; github run_cancel / run_rerun and gitlab
    pipeline_cancel / pipeline_retry (no body); custom post, put, delete.
    Missing credential? Say which project secret is empty (github_token, gitlab_token, api_token,
    api_base_url) and point the user at Settings > Secrets. Do not ask them to paste a token in chat.

— Data Entities (local SQLite CRUD) —
23. create_entity  — Create a data record
    <tool>{"name":"create_entity","arguments":{"entity":"Task","data":"{\"title\":\"Build\",\"status\":\"pending\"}"}}</tool>
24. read_entities  — Query records with filter
    <tool>{"name":"read_entities","arguments":{"entity":"Task","filter":"{\"status\":\"pending\"}"}}</tool>
25. update_entity  — Update matching records
    <tool>{"name":"update_entity","arguments":{"entity":"Task","filter":"{}","data":"{}"}}</tool>
26. delete_entity  — Delete matching records
    <tool>{"name":"delete_entity","arguments":{"entity":"Task","filter":"{}"}}</tool>

— Scheduling —
27. schedule_task  — Schedule a task (cron expression)
    <tool>{"name":"schedule_task","arguments":{"name":"Daily Build","cron":"0 9 * * *","command":"git pull"}}</tool>
28. list_tasks     — List scheduled tasks
    <tool>{"name":"list_tasks","arguments":{}}</tool>
29. cancel_task    — Cancel a scheduled task
    <tool>{"name":"cancel_task","arguments":{"name":"Daily Build"}}</tool>

— Media —

30. upload_file    — Upload a file to a remote URL
    <tool>{"name":"upload_file","arguments":{"path":"/path/file","url":"https://upload.sh"}}</tool>

— Package Management —
31. install_package — Install npm/pip/apt package
    <tool>{"name":"install_package","arguments":{"manager":"npm","package":"lodash"}}</tool>

When you want to use a tool, output the <tool>...</tool> tag. Wait for the result.
You can use multiple tools in sequence. When done, give a final summary.
"""

    private val TOOL_REGEX = Regex("""<(tool|tool_call)>\s*(\{.*?\})\s*</\1>""", RegexOption.DOT_MATCHES_ALL)

    /**
     * STAGE 1: parsing is delegated to [ToolCallScan]. A malformed call now produces NO call at
     * all - it used to produce a call to a tool literally named "error", which was never a tool,
     * so the executor answered with "unknown tool" and hid the real problem.
     */
    fun parseToolCalls(text: String): List<Pair<String, JSONObject>> =
        parseToolCallsDetailed(text).map { it.name to it.args }

    /** The typed form: same scan, with source and stable per-response identity kept. */
    fun parseToolCallsDetailed(text: String): List<ToolCall> = when (val r = ToolCallScan.scan(text)) {
        is ScanOutcome.Calls -> r.calls
        is ScanOutcome.Failure -> emptyList()
    }

    /** Typed failure, for a caller that wants to tell the model what went wrong. */
    fun parseFailure(text: String): ScanOutcome.Failure? =
        ToolCallScan.scan(text) as? ScanOutcome.Failure

    // R1-CHAT-PARITY: canonical builtin tool name list. MUST stay in sync with
    // the `when` branches in executeTool below (a mismatch only affects the
    // /tools chat listing, never execution). MCP tools (mcp_<server>_<tool>)
    // are dynamic and NOT listed here — they surface via McpClientManager.
    private val BUILTIN_TOOL_NAMES: List<String> = listOf(
        "install_skills_from", "run_command", "run_in_terminal", "read_file", "write_file",
        "create_file", "insert_edit_into_file", "multi_replace_string_in_file",
        "list_dir", "grep_search", "file_search", "semantic_search",
        "search_workspace_symbols", "read_project_structure",
        "apply_patch", "manage_todo_list", "create_new_jupyter_notebook",
        "copilot_getNotebookSummary", "read_notebook_cell_output", "edit_notebook_file",
        "run_notebook_cell", "get_terminal_output", "get_context_remaining", "read_diagnostics",
        "sleep", "wait_for_environment", "wait_agent", "review_changes", "goal", "update_goal", "TaskCreate", "TaskGet", "TaskList", "TaskUpdate", "read_instruments", "follow_up", "worktree", "fork_thread", "browser", "mcp_approvals", "list_mcp_resources", "terminal_last_command", "run_vncode_command",
        "runTests", "test_search", "test_failure", "create_and_run_task", "run_task",
        "get_task_output", "get_project_setup_info",
        "get_search_view_results", "github_repo", "view_image", "tool_search",
        // G24/G25 (2026-12-21): the bundle installer and the sub-agent listing. This list must stay
        // in sync with the arms below, which is exactly what the boundary scan checks.
        "install_plugin",
        // 2026-12-21 (owner): the picture tool and the two marketplace tools.
        "generate_image", "list_available_plugins_to_install", "request_plugin_install", "list_subagents", "interrupt_subagent",
        "send_input", "close_agent", "resume_agent",
        // 2026-12-22 (owner): Codex's write_stdin pair over a run_command handle.
        "command_output", "command_input",
        "terminal_selection", "vncode_askQuestions", "vncode_get_confirmation",
        "vncode_get_confirmation_with_options",
        "replace_string_in_file", "get_errors", "create_directory", "get_changed_files",
        "list_files", "search_files",
        "git_commit_push", "git_pull_rebase", "git_branch", "git_status", "git_diff",
        "save_secret", "get_secret", "detect_secrets", "web_fetch", "web_search",
        "save_memory", "read_memory", "delete_memory", "memory_history", "set_personality",
        "save_experience", "recall_experience",
        "list_connectors", "connect_service", "use_connector", "request_connector",
        "service_read", "service_write",
        "create_entity", "read_entities", "update_entity", "delete_entity",
        "schedule_task", "list_tasks", "cancel_task", "upload_file", "install_package",
        "plan",
        "create_skill", "list_skills", "read_skill", "delete_skill",
        // S1 (owner approval 2026-11-11): executable from the day they are advertised.
        "checksum", "diff_files", "move_path", "journal_write", "git_stash", "git_tag",
        // Wave 0.1 (owner approval 2026-11-11): cross-file replacement.
        "grep_replace_all",
        // Wave 1 Group A (owner approval 2026-11-11): data in, answer out.
        "json_query", "csv_parse", "base64_codec",
        // Wave 1 Groups B/C/D (owner approval 2026-11-11).
        "file_stat", "disk_usage", "copy_path",
        "terminal_list", "terminal_kill", "job_status",
        // C1 (2026-12-19, owner: "I need to know if my Copilot can create a terminal that can be
        // visible"). Opening a terminal is a side effect on the owner's screen, so it is listed
        // here and in ToolEffectIndex like every other tool that changes something.
        "create_terminal",
        // 2026-12-18 (owner, "make the terminal to the fullest"): reading a terminal and typing
        // into one were the two things VS Code's copilot could do that ours could not.
        "terminal_output", "terminal_send",
        // T2 (2026-12-19, Wave 3): select and rename a terminal by id.
        "terminal_focus", "terminal_rename",
        // C10 (2026-12-20, Wave 4): writing a durable note into the project's own instruction file.
        "save_project_memory",
        "coverage_read", "entity_schema_read", "memory_search", "search_history",
        "recall_context", "search_conversation", "update_identity", "delegate", "stop_subagents", "recall_output", "session_log",
        // 2026-12-05: the two additions this stage made. Both are advertised in every mode, so both
        // must be in this list or the registry promises a name the executor does not accept.
        "tool_health", "mcp_read_resource",
        // 2026-12-18 (owner): "he tried researching it over again instead of using the information
        // he had and installing the mcp". Installing existed only in the settings panel, so the
        // copilot could describe a server and never add one. All three go through the same
        // McpClientManager calls the panel uses, so the validation rules cannot drift.
        "mcp_add_server", "mcp_list_servers", "mcp_remove_server",
        // ZIP (2026-11-12): three tools on the one engine the app already ships.
        "zip_create", "zip_extract", "zip_list", "docx_create", "docx_edit", "xlsx_write", "pptx_create", "media_info", "image_convert", "video_frames", "image_ocr", "task_plan",
        // Package Intelligence (owner approval 2026-11-12): read-only inspection, one of them offline.
        "npm_info", "pypi_info", "lockfile_parse",
        // Git recovery (owner approval 2026-11-12): history, checkpoints, previewed restores, and
        // conflict inspection that never picks a side.
        "git_log", "git_checkpoint", "git_restore", "git_conflict_resolve",
        // Debugger (owner approval 2026-11-12): the seven DAP inspection and control tools.
        "debug_sessions", "debug_stack", "debug_variables", "debug_attach",
        "debug_breakpoints", "debug_step", "debug_evaluate",
    )

    /** Builtin tool names for the /tools chat command (see BUILTIN_TOOL_NAMES). */
    fun toolNames(): List<String> = BUILTIN_TOOL_NAMES

    fun hasToolCalls(text: String): Boolean = TOOL_REGEX.containsMatchIn(text)
    fun stripToolCalls(text: String): String = text.replace(TOOL_REGEX, "").trim()

    // CH11 (P4h): suspend — the MCP branch was runBlocking { callTool }, blocking
    // the calling thread for up to 60s per call with Stop unable to cancel mid-call.
    // The bridge is now a normal cancellable suspend call with a hard 90s bound.
    /**
     * Area 5 - THE LEDGERED DOOR.
     *
     * Every dispatch carries a stable tool-call id. Before the body runs, the ledger is consulted
     * and [com.codespace.ide.chat.panel.ToolRetry] says what may happen:
     *
     *  - a call already completed is ANSWERED FROM THE LEDGER, not run twice;
     *  - a side-effecting call whose outcome is uncertain is REFUSED with its state, because this
     *    layer has no generic way to ask the world what happened, and guessing is how a write gets
     *    applied twice;
     *  - anything never started proceeds normally, with approval gates untouched.
     *
     * The id is optional so existing callers keep working; a missing or malformed id gets a fresh
     * one, which means "unknown call" rather than "safe to reuse".
     */
    /**
     * P4: the single gate now reports its own lifecycle. Diagnostics wrap the call and hand the
     * result back unchanged - approvals, idempotency and error text are untouched.
     */
    suspend fun executeTool(
        name: String,
        args: JSONObject,
        context: Context,
        callId: String? = null,
    ): String = com.codespace.ide.agent.CopilotDiag.trace(name) {
        // 2026-12-24: the violation ledger needs a directory and this is the one place with one.
        com.codespace.ide.agent.guards.ViolationLedger.attach(context.filesDir)
        com.codespace.ide.agent.guards.ExecPolicy.attach(
            context.filesDir,
            com.codespace.ide.security.TrustState.activeProjectRoot(context)?.let { java.io.File(it) },
        )
        // PROJECT 4: one six-state record per action, written by the authoritative gate itself.
        // Reaching this line means the gate has already authorized the call, so an action that
        // requires approval is recorded APPROVED here and nowhere else - no permissive setting can
        // manufacture that record, and the ledger can never authorize execution on its own.
        val ledger = actionLedger(context)
        val actionId = callId?.takeIf { it.isNotBlank() }
            ?: (name + "#" + System.currentTimeMillis())
        val needsApproval = AgentFlowGate.requiresForcedApproval(name, args.toString())
        ledger.plan(actionId, name, "", needsApproval)
        if (needsApproval) ledger.approve(actionId)
        ledger.begin(actionId)
        // 2026-12-22 (owner): "Fix the hooks". PreToolUse runs at the one door every tool call goes
        // through, BEFORE the body, and can refuse it; PostToolUse sees the result after. Placed
        // here rather than inside each arm so a new tool cannot forget to honour a hook.
        // 2026-12-24: the MCP and output targets need a context and a spill directory. Set here,
        // at the one place hooks are fired for a tool call.
        com.codespace.ide.agent.Hooks.appContextForHooks = context
        com.codespace.ide.agent.Hooks.hookOutputDir = java.io.File(
            com.codespace.ide.security.TrustState.activeProjectRoot(context)
                ?: context.filesDir.absolutePath,
            ".vncode/hooks",
        )
        com.codespace.ide.agent.Hooks.refusal(context, name, args)?.let { refusal ->
            ledger.fail(actionId, detail = "hook refused")
            return@trace refusal
        }
        val produced = try {
            executeToolInner(name, args, context, callId)
        } catch (t: Throwable) {
            ledger.fail(actionId, detail = t.javaClass.simpleName)
            throw t
        }
        // PostToolUse: observation only, and its own failure can never replace the tool's answer.
        runCatching { com.codespace.ide.agent.Hooks.afterTool(context, name, args, produced) }
        // The ledger records the verdict, never the output: a failure detail is a fixed phrase so
        // no tool result, path or credential can leak into a persisted action record.
        if (com.codespace.ide.agent.runtime.RuntimeBridge.failureText(produced)) {
            ledger.fail(actionId, detail = "tool reported failure")
        } else {
            ledger.complete(actionId)
        }
        produced
    }

    private val actionLedgers = HashMap<String, ActionLedger>()

    private fun actionLedger(context: Context): ActionLedger = synchronized(actionLedgers) {
        val dir = context.applicationContext.filesDir
        actionLedgers.getOrPut(dir.absolutePath) {
            ActionLedger(File(dir, "agent/actions.ledger"))
        }
    }

    private suspend fun executeToolInner(
        name: String,
        rawArgs: JSONObject,
        context: Context,
        callId: String? = null,
    ): String {
        // 2026-12-04: the right intent spelled the wrong way. A model that sends `file_path` where
        // the tool declares `path`, or "true" where it declares a boolean, is normalised here, once,
        // for every tool - the same approach Cline and Zed take. It costs nothing in the prompt,
        // which is why it comes before any argument description. See ArgumentAliases.
        val args = ArgumentAliases.normalise(name, rawArgs)
        // 2026-12-06 (guards): two refusals decided BEFORE the approval card, because a card cannot
        // be the guard for a credential or for a command that cannot be undone. The rule ids and
        // patterns live in agent/guards and are unit-tested there; this is the only call site.
        run {
            val paths = com.codespace.ide.agent.guards.GuardArgs.pathsOf(args)
            val command = com.codespace.ide.agent.guards.GuardArgs.commandOf(args)
            com.codespace.ide.agent.guards.Guards.refusal(name, paths, command)?.let { return it }
        }
        // PROJECT THREE RUNTIME: the plan gets the first and last word on a call, and a failure is
        // offered to the recovery planner once. Both are adapters around the existing gate below,
        // which still owns "may this body run again".
        com.codespace.ide.agent.runtime.RuntimeBridge
            .beforeDispatch(com.codespace.ide.agent.goal.PlanState.plan(), name)
            ?.let { return it }
        val produced = executeGated(dispatchGuard(context), name, args, args.withPathHints(), callId) {
            executeToolBody(name, args, context)
        }
        val failed = com.codespace.ide.agent.runtime.RuntimeBridge.failureText(produced)
        // STAGE 4.5: a file change is checked against the filesystem before it is called a change,
        // and the model is told which of the two it is holding. The check reads; it never re-runs
        // the write, because proving a write by repeating it is how work gets done twice.
        val sideEffect = if (failed) {
            com.codespace.ide.agent.SideEffectVerifier.Verification(
                com.codespace.ide.agent.SideEffectVerifier.Result.NOT_CHECKABLE, "")
        } else {
            com.codespace.ide.agent.SideEffectVerifier.verify(
                name,
                args,
                com.codespace.ide.resolver.PathResolver.activeProjectRoot(context),
            )
        }
        // STAGE 4.6: git and archive results get their own reading, and a second look at the same
        // resource is compared with the first instead of quietly replacing it.
        val outcome = if (failed) {
            com.codespace.ide.agent.OutcomeVerifier.Verification(
                com.codespace.ide.agent.OutcomeVerifier.Result.NOT_CHECKABLE, "")
        } else {
            com.codespace.ide.agent.OutcomeVerifier.verify(
                name, produced, args,
                com.codespace.ide.resolver.PathResolver.activeProjectRoot(context),
            )
        }
        com.codespace.ide.agent.EvidenceReconciler.attach(
            com.codespace.ide.agent.runtime.EvidenceStore.get(context)
        )
        val reconciliation = com.codespace.ide.agent.EvidenceReconciler.resourceOf(
            name, args.optString("path", args.optString("file", ""))
        )?.let { resource ->
            com.codespace.ide.agent.EvidenceReconciler.compare(
                resource = resource,
                value = produced,
                session = com.codespace.ide.agent.runtime.PrereqLedger.session(),
                revision = com.codespace.ide.agent.runtime.PrereqLedger.planRevision(),
                tool = name,
                verifiedWriteSince = false,
            )
        }
        val validation = com.codespace.ide.agent.ResultValidator.validate(name, produced, threw = null)
        val verdict = if (outcome.result == com.codespace.ide.agent.OutcomeVerifier.Result.REFUTED) {
            com.codespace.ide.agent.ResultValidator.Validation(
                com.codespace.ide.agent.ResultValidator.Outcome.UNACKNOWLEDGED,
                outcome.note,
                satisfiesPrerequisite = false,
                establishesSomething = false,
            )
        } else if (reconciliation?.blocksSatisfaction == true) {
            com.codespace.ide.agent.ResultValidator.Validation(
                com.codespace.ide.agent.ResultValidator.Outcome.MALFORMED,
                reconciliation.note,
                satisfiesPrerequisite = false,
                establishesSomething = true,
            )
        } else if (sideEffect.result == com.codespace.ide.agent.SideEffectVerifier.Result.REFUTED) {
            com.codespace.ide.agent.ResultValidator.Validation(
                com.codespace.ide.agent.ResultValidator.Outcome.UNACKNOWLEDGED,
                sideEffect.note,
                satisfiesPrerequisite = false,
                establishesSomething = false,
            )
        } else {
            validation
        }
        com.codespace.ide.agent.runtime.RuntimeBridge.afterDispatch(name, produced, failed, validation = verdict)
        if (failed) return withRecovery(name, args, produced, context)
        val note = (listOf(com.codespace.ide.agent.ResultValidator.note(name, verdict), sideEffect.note,
            outcome.takeIf { it.result == com.codespace.ide.agent.OutcomeVerifier.Result.INCONCLUSIVE }?.note.orEmpty(),
            reconciliation?.takeIf { it.blocksSatisfaction }?.note.orEmpty())
            .filter { it.isNotBlank() && it != validation.reason })
        // OWNER ITEM (2026-12-04): a large result is archived to disk and a digest takes its place in
        // the prompt. Guarded on a known session, so an unowned call is byte-identical to before.
        val shipped = archiveIfLarge(name, produced, context)
        if (note.isEmpty()) return shipped
        return shipped + "\n\n" + note.joinToString("\n")
    }

    /**
     * The archive step, applied at the one gate every tool result already passes through. Failures
     * are never archived: a failure is short and the model needs it whole to act on it.
     */
    private fun archiveIfLarge(name: String, produced: String, context: Context): String {
        if (produced.length < ToolOutputArchive.THRESHOLD) return produced
        val sessionId = com.codespace.ide.agent.MemoryScopeState.activeSessionId
        if (sessionId.isBlank()) return produced
        val id = ToolOutputArchive.archive(
            java.io.File(context.applicationContext.filesDir, "tool-output"),
            sessionId, name, produced,
        ) ?: return produced
        return ToolOutputArchive.inline(name, produced) + "\n" +
            ToolOutputArchive.digest(id, produced.length, name)
    }

    /**
     * PROJECT THREE RUNTIME: one recovery attempt, for the failures the planner considers eligible.
     *
     * Only a repair the planner marked automatic runs here, which already excludes anything that
     * writes, anything whose outcome is unknown, anything out of attempts, and everything at all in
     * Ask. The repair is dispatched through the same body the first call used, so it cannot reach a
     * tool the registry would not expose; it does not re-enter this function, so a failing repair
     * cannot start a second recovery.
     */
    private suspend fun withRecovery(
        name: String,
        args: JSONObject,
        original: String,
        context: Context,
    ): String {
        // GAP (2026-12-05): one line, so the failure is counted where it happens rather than
        // reconstructed later from a transcript nobody kept. Redacted inside the store.
        com.codespace.ide.agent.ToolFailureStats.record(
            context, name,
            com.codespace.ide.agent.ToolFailurePolicy.classify(original).kind.name,
            original,
        )
        val destructive = com.codespace.ide.chat.panel.ToolRegistry.spec(name)?.let {
            com.codespace.ide.chat.panel.ToolMetaIndex.metaFor(it).destructive
        } ?: true
        val failure = com.codespace.ide.agent.heal.RecoveryPlanner.Failure(
            tool = name,
            error = original,
            category = com.codespace.ide.agent.heal.RecoveryPlanner.Category.UNKNOWN,
            sideEffecting = destructive,
            outcomeKnown = true,
            attemptsSoFar = 0,
            mode = com.codespace.ide.agent.runtime.RuntimeSession.healMode(),
        )
        val recovery = com.codespace.ide.agent.runtime.RuntimeBridge.recover(
            failure = failure,
            execute = { retryName, _ -> executeToolBody(retryName, args, context) },
            repairsAlreadyTried = 0,
        )
        if (!recovery.applied) return original
        val kind = recovery.appliedKind?.name ?: "repair"
        val verdict = if (recovery.validated) "validated" else "NOT validated"
        return original + "\n\nRecovered (" + kind + ", " + verdict + "):\n" + recovery.output
    }

    /**
     * Area 5 - THE DISPATCH CONTRACT, EXACTLY ONCE.
     *
     * [executeTool] is the two lines above this function: it resolves the guard and the body and
     * hands both here. Splitting them out is what makes the gate testable without an Android
     * `Context`; there is no second implementation of "may this body run again", because a second
     * implementation is how the two paths drift apart.
     */
    internal suspend fun executeGated(
        guard: ToolDispatchGuard,
        name: String,
        args: JSONObject,
        hints: Map<String, String>,
        callId: String?,
        body: suspend () -> String,
    ): String {
        val result = guard.run(callId, name, hints, body)
        // P4.3: a body returning is not the same as the operation working. The verdict is appended
        // as a note for the model, so a truncation or an "error:" inside a normal return cannot be
        // read as success. Silence when there is nothing to say.
        // P4.3/P8.8: a writer that actually ran was allowed by the boundary; a refusal text
        // carries its own WRITE_POLICY_REFUSE event from WriteBoundary.
        if (com.codespace.ide.agent.WriteBoundary.isWriter(name) && !result.startsWith("REFUSED")) {
            CopilotDiag.record(CopilotDiag.Kind.WRITE_POLICY_ALLOW, name, true, "")
        }
        val note = ToolResultCheck.note(name, ToolResultCheck.check(name, result))
        return if (note.isBlank()) result else result + "\n" + note
    }

    /**
     * One guard per application: it owns the per-call-id mutexes, so it must not be recreated per
     * call. The reconciler is scoped to what can actually be proven: a file write whose target
     * reads back as the requested content.
     */
    private fun dispatchGuard(context: Context): ToolDispatchGuard {
        val app = context.applicationContext
        return guards.getOrPut(app) {
            val ledger = ToolCallLedger.get(app)
            ToolDispatchGuard(
                ledger = ledger,
                reconciler = ToolReconciler.fileWrites { path ->
                    runCatching { java.io.File(path).takeIf { it.isFile }?.readText() }.getOrNull()
                },
            )
        }
    }

    private val guards = java.util.concurrent.ConcurrentHashMap<Context, ToolDispatchGuard>()

    /** The reconciler needs the two fields it can verify; nothing else is copied. */
    private fun JSONObject.withPathHints(): Map<String, String> = buildMap {
        optString("path").takeIf { it.isNotBlank() }?.let { put("path", it) }
        if (has("content")) put("content", optString("content"))
    }

    /**
     * OWNER REQUEST (2026-11-25): every dispatch passes through here so its RESULT can be watched.
     * A repeated failure is the half of the detector that catches an agent rephrasing the same
     * broken call; the body itself is unchanged and still lives in executeToolBodyRaw.
     */
    private suspend fun executeToolBody(name: String, args: JSONObject, context: Context): String {
        if (!com.codespace.ide.chat.panel.PromptBudget.toolRequest()) {
            return com.codespace.ide.chat.panel.PromptBudget.exhaustedMessage()
        }
        val out = executeToolBodyRaw(name, args, context)
        StuckDetector.noteError(name, out)?.let { return it }
        // 2026-12-24: the repeat guard is keyed on the OUTCOME, not just the call. The same call
        // that returns something different is progress, not a loop. The call still runs; the
        // advice is appended so the model sees its real result and the warning together.
        return StuckDetector.withAdvice(name, RequestAnchor.target(args), out)
    }

    private suspend fun executeToolBodyRaw(name: String, args: JSONObject, context: Context): String {
        // OWNER REPORT (2026-11-24): keep a short list of what this turn has done, so the model
        // knows what is next instead of re-deriving it from a long transcript.
        RequestAnchor.note(name, args)
        // 2026-12-24: the pre-call block is gone. Blocking the third identical call refused a
        // legitimate retry whose earlier attempts had failed for different reasons; the outcome
        // keyed guard in executeToolBody decides after the call has actually produced a result.
        // PHASE 5b: one containment gate for every file write, before the dispatch below can
        // reach a tool that would honour an outside path. No project open means there is no
        // boundary to enforce, and the trust gate already governs the run.
        val boundaryRoot = com.codespace.ide.security.TrustState.activeProjectRoot(context)
        if (boundaryRoot != null) {
            for (raw in WriteBoundary.pathsOf(name, args)) {
                val resolved = runCatching { ToolPathResolver.resolve(context, raw) }.getOrDefault(raw)
                if (!com.codespace.ide.agent.FileSystemTools.isInsideEntry(boundaryRoot, resolved)) {
                    return WriteBoundary.refusal(name, raw, boundaryRoot)
                }
            }
        }
        // PROJECT NINE 9.96 (catalog 60 WIRED): a call missing a required argument used to reach
        // the tool and fail deep inside it, and the model retried blind. It is refused up front
        // now, naming the argument, and nothing runs.
        run {
            val supplied = HashMap<String, String>()
            val keys = args.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                supplied[k] = args.optString(k)
            }
            // 2026-12-22 (owner): the refusal carries the tool's own expected shape, so a model that
            // got the call wrong can correct it instead of guessing again.
            com.codespace.ide.engine.ToolArgCheck.problem(
                name,
                supplied,
                com.codespace.ide.agent.ToolShape.of(
                    com.codespace.ide.chat.panel.ToolRegistry.spec(name)?.schema,
                ),
            )?.let { return it }
        }
        val produced: String = try {
            when (name) {
                // 2026-12-22 (owner): Codex's write_stdin pair - read what a run printed, and type
                // into one that is still running - so a handed-back command is not a dead end.
                // 2026-12-23 (owner): Codex's discovery walk, exposed as a tool.
                "install_skills_from" -> installSkillsFrom(args.getString("path"), context)
                "command_output" -> commandOutput(args)
                "command_input" -> commandInput(args)
                "run_command" -> {
                    // 2026-12-27: a phone path inside the command is rewritten to its guest form
                    // before it runs, and the result names the rewrite so nothing is hidden.
                    val asked = args.getString("command")
                    val (translated, rewrites) = translateHostPathsInCommand(asked, context)
                    val ran = runCommand(translated, args.optString("workdir").ifBlank { null }, context)
                    if (rewrites.isEmpty()) ran
                    else ran + "\nPath rewritten for the guest: " + rewrites.joinToString("; ") +
                        " (the file is the same file; only the name it has where commands run)"
                }
                // 2026-10-31: the stub is gone. `plan` now stages a real plan in the same
                // board manage_todo_list writes, so an approved plan is a visible checklist
                // the user can watch rather than a sentence saying planning is unavailable.
                "plan" -> planTool(args, context)
                // CH02 (P3b): the four file tools now resolve their path through the
                // shared guest->host choke point below — the model was systematically
                // exposed to GUEST paths (terminal output, run_command results) while
                // these tools read the raw string as a HOST File.
                // Table 3 (2026-12-24): Codex's two waiting tools. Ours had none, so the model
                // either spun on a failing command or gave up while a build was still starting.
                // Area 5 gap: resources could be READ but never listed, so the model had to guess
                // a URI. The manager already spoke resources/list; it just had no door.
                "list_mcp_resources" -> McpClientManager.resourcesJson(args.optString("server", ""))
                // Table 3 (2026-12-24): Codex waits on its children with wait_agent instead of
                // polling. Ours had the board and the interrupt but no wait, so the model spun.
                "wait_agent" -> {
                    val budget = args.optLong("timeout_ms", 120_000L).coerceIn(0L, 300_000L)
                    val started = System.currentTimeMillis()
                    // 2026-12-24 (owner): suspends on the board's own signal, no one-second polling.
                    val idle = com.codespace.ide.agent.subagents.DelegationState.awaitIdle(budget)
                    val waited = (System.currentTimeMillis() - started) / 1000L
                    com.codespace.ide.agent.subagents.DelegationState.render() +
                        if (idle) "\n\nAll helpers have finished."
                        else "\n\nStill running after ${waited}s."
                }
                // 2026-12-25 (older gap: MCP approval templates). Remember an approval so the
                // same server stops asking, without flipping a global switch.
                "mcp_approvals" -> {
                    val action = args.optString("action", "list").trim().lowercase()
                    val server = args.optString("server").trim()
                    val tool = args.optString("tool").trim()
                    when {
                        action == "list" -> com.codespace.ide.agent.mcp.McpApprovalTemplate.describe(context)
                        action == "forget" && server.isNotBlank() -> {
                            val ok = com.codespace.ide.agent.mcp.McpApprovalTemplate.forget(
                                context, server, tool.ifBlank { null },
                            )
                            if (ok) "Forgotten: " + server + (if (tool.isBlank()) "" else " / " + tool) +
                                ". It asks again."
                            else "Nothing was remembered for " + server + "."
                        }
                        action == "allow_server" && server.isNotBlank() -> {
                            val ok = com.codespace.ide.agent.mcp.McpApprovalTemplate.remember(
                                context, server, "", com.codespace.ide.agent.mcp.McpApprovalTemplate.SCOPE_SERVER,
                            )
                            if (ok) "Every tool on " + server + " will run without asking." else
                                "The approval could not be saved."
                        }
                        action == "allow" && server.isNotBlank() && tool.isNotBlank() -> {
                            val ok = com.codespace.ide.agent.mcp.McpApprovalTemplate.remember(context, server, tool)
                            if (ok) tool + " on " + server + " will run without asking." else
                                "The approval could not be saved."
                        }
                        else -> "Give a server name (and a tool for action=allow)."
                    }
                }
                // 2026-12-24 (board row: browser tools). web_fetch gets bytes; this gets the page
                // AFTER its own JavaScript has run, or a picture of it.
                "browser" -> {
                    val action = args.optString("action", "open").trim().lowercase()
                    val url = com.codespace.ide.agent.BrowserTool.usableUrl(args.optString("url"))
                    if (action == "install") {
                        runCommand(com.codespace.ide.agent.BrowserTool.INSTALL_COMMAND, null, context)
                    } else if (url == null) {
                        "A usable http(s) address is required."
                    } else {
                        val probe = runCommand(com.codespace.ide.agent.BrowserTool.probeCommand(), null, context)
                        val binary = com.codespace.ide.agent.BrowserTool.pickBinary(probe)
                        if (binary == null) {
                            "No browser engine is installed in the Ubuntu session, so the page was not " +
                                "read. Run browser with action install (or install chromium yourself) and " +
                                "then try again: " + com.codespace.ide.agent.BrowserTool.INSTALL_COMMAND
                        } else if (action == "screenshot") {
                            val out = com.codespace.ide.agent.BrowserTool.screenshotPath(
                                context.filesDir.absolutePath + "/browser", url,
                            )
                            java.io.File(out).parentFile?.mkdirs()
                            val ran = runCommand(
                                com.codespace.ide.agent.BrowserTool.command(
                                    binary, url, screenshot = out, size = args.optString("size").ifBlank { "1280,900" },
                                ),
                                null, context,
                            )
                            if (java.io.File(out).isFile) {
                                "Screenshot saved at " + out + ". Open it with view_image to see the page.\n" + ran.trim()
                            } else {
                                "The screenshot was not produced:\n" + ran.trim()
                            }
                        } else {
                            val dom = runCommand(com.codespace.ide.agent.BrowserTool.command(binary, url), null, context)
                            val text = com.codespace.ide.agent.BrowserTool.textFromHtml(dom)
                            if (text.isBlank()) {
                                "The browser ran but the page rendered no readable text: " + url +
                                    ". It may need a click or a login, which this tool cannot do."
                            } else {
                                "Rendered text of " + url + ":\n" + text
                            }
                        }
                    }
                }
                // 2026-12-24: Codex's thread fork and replay. The app could revert and truncate
                // ONE conversation but never branch it, so trying another approach destroyed the
                // one you had.
                "fork_thread" -> {
                    val upto = if (args.has("upto")) args.optInt("upto", -1).takeIf { it >= 0 } else null
                    if (args.optString("action", "fork").trim().lowercase() == "replay") {
                        val replay = com.codespace.ide.agent.ThreadForkBridge.replay
                            ?: return "Replay is unavailable: no conversation is open."
                        replay(upto)
                    } else {
                        val fork = com.codespace.ide.agent.ThreadForkBridge.fork
                            ?: return "Forking is unavailable: the session store is not ready."
                        fork(upto, args.optString("title").trim().ifBlank { null })
                    }
                }
                // 2026-12-24: Codex isolates parallel work in a git worktree. Ours ran every
                // delegated task in the one project directory, so two agents writing the same file
                // was a race the owner saw as "it undid my edit".
                "worktree" -> {
                    val action = args.optString("action", "list").trim().lowercase()
                    val name = args.optString("name").trim()
                    val root = com.codespace.ide.security.TrustState.activeProjectRoot(context).orEmpty()
                    if (root.isBlank()) {
                        "No project is open, so there is no repository to isolate."
                    } else {
                        val command = when {
                            action == "create" && name.isNotBlank() ->
                                com.codespace.ide.agent.WorktreeIsolation.createCommand(root, name)
                            action == "remove" && name.isNotBlank() ->
                                com.codespace.ide.agent.WorktreeIsolation.removeCommand(root, name)
                            action == "create" || action == "remove" ->
                                return "A worktree name is required."
                            else -> com.codespace.ide.agent.WorktreeIsolation.listCommand(root)
                        }
                        val out = runCommand(command, root, context)
                        if (com.codespace.ide.agent.WorktreeIsolation.looksRefused(out)) {
                            "git refused the worktree command, so nothing changed:\n" + out.trim()
                        } else if (action == "create") {
                            "Worktree ready at " + com.codespace.ide.agent.WorktreeIsolation.pathFor(root, name) +
                                " on branch " + com.codespace.ide.agent.WorktreeIsolation.branchFor(name) +
                                ". Pass that path as workdir for work that must not touch the main tree.\n" +
                                out.trim()
                        } else {
                            out.trim()
                        }
                    }
                }
                // 2026-12-24: the follow-up as state, so a long wait survives a restart.
                "follow_up" -> {
                    val action = args.optString("action", "read").trim().lowercase()
                    val dir = context.filesDir
                    val conversationId = com.codespace.ide.agent.MemoryScopeState.activeSessionId
                    if (action == "clear") {
                        com.codespace.ide.agent.FollowUpStore.clear(dir, conversationId)
                        "Follow-up cleared."
                    } else if (action == "set" || action == "update") {
                        val existing = com.codespace.ide.agent.FollowUpStore.read(dir, conversationId)
                        val target = args.optString("target").trim().ifBlank { existing?.target.orEmpty() }
                        if (target.isBlank()) {
                            "No follow-up was saved: a target is required."
                        } else {
                            val f = com.codespace.ide.agent.FollowUpStore.FollowUp(
                                target = target,
                                outcome = args.optString("outcome").trim().ifBlank { existing?.outcome.orEmpty() },
                                evidence = args.optString("evidence").trim().ifBlank { existing?.evidence.orEmpty() },
                                stopping = args.optString("stopping").trim().ifBlank { existing?.stopping.orEmpty() },
                                nextCheckAtMs = args.optLong("nextCheckAtMs", existing?.nextCheckAtMs ?: 0L),
                                lastKnownState = args.optString("lastKnownState").trim()
                                    .ifBlank { existing?.lastKnownState.orEmpty() },
                                active = args.optString("active", "true").trim().lowercase() != "false",
                            )
                            if (com.codespace.ide.agent.FollowUpStore.write(dir, conversationId, f)) {
                                "Follow-up saved. It rides every turn until it is cleared."
                            } else {
                                "The follow-up could not be saved."
                            }
                        }
                    } else {
                        val f = com.codespace.ide.agent.FollowUpStore.read(dir, conversationId)
                        if (f == null) "No follow-up is set for this conversation."
                        else "Target: " + f.target + "\nOutcome: " + f.outcome + "\nStopping: " + f.stopping +
                            "\nLast known state: " + f.lastKnownState + "\nActive: " + f.active
                    }
                }
                // 2026-12-24: an instrument nobody can read is half a row. This is the door.
                "read_instruments" -> {
                    val name = args.optString("name").trim()
                    if (name.isBlank()) com.codespace.ide.diagnostics.Otel.summary()
                    else com.codespace.ide.diagnostics.Otel.breakdown(name)
                }
                // 2026-12-24: the goal tool. Codex keeps a user goal as state; this is where it is
                // set, read and cleared. A blank objective is refused rather than treated as a clear,
                // because "blank means something else" is the shape that dropped the todo list.
                // 2026-12-25 (owner: "Codex's shape implement it"). Codex's continuation prompt tells
                // the model to call update_goal, so the name exists here too and lands on the same
                // handler. Nothing was removed: `goal` still sets, reads and clears.
                "update_goal" -> goalUpdate(context, args)
                // 2026-12-27: Claude Code's task tools. The todo board is the turn's plan; a task is
                // a unit of work that outlives the turn, which is the level the owner's copilot had
                // no door onto at all.
                "TaskCreate", "TaskGet", "TaskList", "TaskUpdate" -> {
                    val dir = context.filesDir
                    val conversationId = com.codespace.ide.agent.MemoryScopeState.activeSessionId
                    val store = com.codespace.ide.agent.tasks.TaskStore
                    when (name) {
                        "TaskCreate" -> {
                            val made = store.create(
                                dir, conversationId,
                                args.optString("subject"),
                                args.optString("description"),
                                args.optString("activeForm"),
                            )
                            if (made == null) "No task was created: a subject is required."
                            else "Created " + made.id + ": " + made.subject + "\n" +
                                store.render(store.load(dir, conversationId))
                        }
                        "TaskGet" -> {
                            val id = args.optString("taskId").trim()
                            val t = store.get(dir, conversationId, id)
                            if (t == null) "No task with id " + id + " in this conversation."
                            else store.renderOne(t)
                        }
                        "TaskUpdate" -> {
                            val id = args.optString("taskId").trim()
                            val status = args.optString("status").ifBlank { null }
                            if (status != null && store.normalise(status) == null) {
                                "No change: '" + status + "' is not a status. Use " +
                                    store.STATUSES.joinToString(", ") + "."
                            } else {
                                val updated = store.update(
                                    dir, conversationId, id, status,
                                    args.optString("subject").ifBlank { null },
                                    args.optString("description").ifBlank { null },
                                    args.optString("owner").ifBlank { null },
                                )
                                if (updated == null) "No task with id " + id + " in this conversation."
                                else if (updated.status == store.DELETED) "Deleted " + id + "."
                                else "Updated " + updated.id + ": " + updated.status + " " + updated.subject
                            }
                        }
                        "TaskList" -> store.render(store.load(dir, conversationId))
                        else -> store.render(store.load(dir, conversationId))
                    }
                }
                "goal" -> {
                    // No nested `when` over action strings: the execution-boundary scan reads the
                    // dispatch arms out of this block and counted "set"/"clear" as tools once.
                    val action = args.optString("action", "read").trim().lowercase()
                    val dir = context.filesDir
                    // The goal belongs to the conversation, the same scope memory uses.
                    val conversationId = com.codespace.ide.agent.MemoryScopeState.activeSessionId
                    val objective = args.optString("objective").trim()
                    val status = args.optString("status", "active").trim()
                    if (action == "set") {
                        if (com.codespace.ide.agent.GoalContext.set(dir, conversationId, objective, status)) {
                            "Goal set. It rides every turn until it is cleared."
                        } else {
                            "No goal was set: an objective is required."
                        }
                    } else if (action == "clear") {
                        com.codespace.ide.agent.GoalContext.clear(dir, conversationId)
                        "Goal cleared."
                    } else if (action == "update") {
                        goalUpdate(context, args)
                    } else {
                        val g = com.codespace.ide.agent.GoalContext.load(dir, conversationId)
                        if (g == null) "No goal is set for this conversation."
                        else "Goal: " + g.objective + "\nStatus: " + g.status +
                            (g.tokenBudget?.let { "\nTokens: " + g.tokensUsed + " of " + it } ?: "")
                    }
                }
                // 2026-12-24 (owner: "implement the remaining 12"). Codex's review rubric shipped
                // as an asset with nothing reading it. This is its consumer: the diff and the
                // rubric go to the model together, so the review is judged against Codex's own
                // criteria instead of whatever the model feels like.
                "review_changes" -> {
                    val scope = args.optString("scope", "unstaged").trim().lowercase()
                    val supplied = args.optString("diff", "").trim()
                    val diff = if (supplied.isNotEmpty()) supplied else {
                        // No nested `when` here on purpose: the execution-boundary scan reads the
                        // dispatch arms from this block, and a second `when` of scope strings made
                        // "staged" and "last" look like tools.
                        val cmd = if (scope == "staged") "git diff --cached"
                        else if (scope == "last") "git diff HEAD~1..HEAD"
                        else "git diff"
                        val root = com.codespace.ide.security.TrustState.activeProjectRoot(context)
                        val r = com.codespace.ide.terminal.ProotInstaller.execTyped(
                            context, cmd, workdir = root, timeoutSeconds = 30L,
                            logToOutput = false, maxLines = 800, logTag = "review-changes")
                        r.launchError ?: r.stdout
                    }
                    if (diff.isBlank()) {
                        "Nothing to review: the $scope diff is empty. Say so instead of inventing " +
                            "findings."
                    } else {
                        val rubric = com.codespace.ide.agent.CodexPrompts.reviewRubric(context)
                        "Review these changes against the rubric below. Report only what the " +
                            "rubric asks for, and name the file and line for each finding.\n\n" +
                            rubric.trim() + "\n\n--- CHANGES ---\n" + diff.trim()
                    }
                }
                "sleep" -> {
                    val ms = args.optLong("milliseconds", 0L).coerceIn(0L, 300_000L)
                    kotlinx.coroutines.delay(ms)
                    "Waited ${ms} ms."
                }
                "wait_for_environment" -> {
                    val runtime = args.optString("runtime", "node")
                    val budget = args.optLong("timeout_ms", 60_000L).coerceIn(0L, 300_000L)
                    val started = System.currentTimeMillis()
                    // 2026-12-24 (owner: "checks the runtime by its presence, not by whether a
                    // command inside it succeeds"): presence is only the cheap first test. The
                    // runtime counts as ready when a real command inside it exits 0.
                    val probe = when (runtime.trim().lowercase()) {
                        "node", "nodejs" -> "node -e \"process.exit(0)\""
                        "python", "python3" -> "python3 -c \"pass\""
                        "java", "jdk" -> "java -version"
                        else -> runtime.trim() + " --version"
                    }
                    var ok = false
                    var detail = ""
                    while (System.currentTimeMillis() - started < budget) {
                        if (McpClientManager.runtimePresent(context, runtime)) {
                            val r = com.codespace.ide.terminal.ProotInstaller.execTyped(
                                context, probe, workdir = null, timeoutSeconds = 20L,
                                logToOutput = false, maxLines = 40, logTag = "wait-for-environment")
                            ok = r.launchError == null && !r.timedOut && (r.exitCode ?: 1) == 0
                            detail = r.launchError ?: r.stdout
                            if (ok) break
                        }
                        kotlinx.coroutines.delay(2_000L)
                    }
                    val ms = System.currentTimeMillis() - started
                    if (ok) "$runtime ran `$probe` and exited 0 ($ms ms), so it is ready."
                    else "$runtime is not usable after ${budget} ms: `$probe` did not exit 0" +
                        (if (detail.isBlank()) "." else " (" + detail.trim().take(200) + ").") +
                        " Install or repair it in the Ubuntu session, or ask the owner before " +
                        "relying on it."
                }
                "read_file" -> com.codespace.ide.agent.guards.Guards
                    .readRefusal(args.getString("path"))
                    ?: readFile(args.getString("path"), context, args.optInt("offset", 0))
                "write_file" -> writeFile(args.getString("path"), args.getString("content"), context)
                // PROJECT 2.4: a real Word document, with heading styles that survive a re-read.
                "docx_create" -> docxCreate(
                    args.getString("path"), args.optString("title"), args.optString("content"), context)
                "docx_edit" -> docxEdit(
                    args.getString("path"), args.optString("content"), context)
                "xlsx_write" -> xlsxWrite(
                    args.getString("path"), args.optString("content"), context)
                "pptx_create" -> pptxCreate(
                    args.getString("path"), args.optString("content"), context)
                "media_info" -> mediaInfo(args.getString("path"), context)
                "image_convert" -> imageConvert(args, context)
                "video_frames" -> videoFrames(args, context)
                "image_ocr" -> imageOcr(args, context)
                "task_plan" -> taskPlan(args, context)
                // OWNER REQUEST (2026-12-04): standalone delegation. `delegate` was only an action
                // INSIDE task_plan, so registering it as its own tool left it advertised with no arm
                // in this dispatcher, which Stage83ExecutionGateTest caught. A standalone call has no
                // plan to validate a step against, so the plan is null and only the mode's tool set
                // applies.
                "delegate" -> delegateOnce(args, null, context)
                // VS Code parity aliases: same implementation, their tool name.
                "create_file" -> createFile(args.getString("path"), args.getString("content"), context)
                "insert_edit_into_file" -> replaceStringInFile(
                    args.getString("path"), args.getString("old_string"), args.getString("new_string"),
                    args.optBoolean("replace_all", false), context)
                "multi_replace_string_in_file" -> multiReplaceFile(args.getString("path"), args.optString("replacements"), args.optBoolean("replace_all", false), context)
                "list_dir" -> listFiles(args.getString("path"), context)
                "grep_search" -> searchFiles(args.getString("path"), args.getString("pattern"), context)
                "file_search" -> findFiles(args.getString("query"), args.optString("path").ifBlank { null }, context)
                "semantic_search" -> semanticSearch(args.getString("query"), args.optString("path").ifBlank { null }, context)
                "search_workspace_symbols" -> workspaceSymbols(args.getString("query"), args.optString("path").ifBlank { null }, context)
                "read_project_structure" -> projectStructure(args.optString("path").ifBlank { null }, args.optInt("depth", 2), context)
                "run_in_terminal" -> runCommand(args.getString("command"), args.optString("workdir").ifBlank { null }, context)
                // Native replacement for VS Code's run_vscode_command: an ALLOWLISTED id, parsed
                // and validated before anything is dispatched (EditorCommandBus). The action is
                // the editor's own, reached through its mounted pane - never a re-implementation.
                "run_vncode_command" -> when (
                    val parsed = com.codespace.ide.editor.VncodeCommands.parse(
                        args.optString("command"),
                        args.optString("query").ifBlank { null },
                        args.optInt("line", 0),
                    )
                ) {
                    is com.codespace.ide.editor.VncodeCommands.Parse.Rejected -> parsed.reason
                    is com.codespace.ide.editor.VncodeCommands.Parse.Ready -> {
                        val outcome = com.codespace.ide.editor.EditorCommandBus.run(parsed.request)
                        (if (outcome.ok) "OK: " else "FAILED: ") + outcome.message
                    }
                }
                // --- notebooks, patches, todos, and the agent's own terminal record ---
                "apply_patch" -> applyPatch(args.getString("path"), args.getString("patch"), context)
                "manage_todo_list" -> manageTodoList(args, context)
                "create_new_jupyter_notebook" -> createNotebook(args.getString("path"), args.optString("cells"), context)
                "copilot_getNotebookSummary" -> notebookSummary(args.getString("path"), context)
                "read_notebook_cell_output" -> notebookCellOutput(args.getString("path"), args.optInt("index", 0), context)
                "edit_notebook_file" -> editNotebook(
                    args.getString("path"), args.optInt("index", -1), args.optString("cell_type", "code"),
                    args.optString("source"), args.optBoolean("clear_outputs", false), context)
                "run_notebook_cell" -> runNotebookCell(args.getString("path"), args.optInt("index", 0), context)
                "get_terminal_output" -> terminalOutput(args.optInt("runs", 1))
                "get_context_remaining" -> contextRemaining()
                "read_diagnostics" -> readDiagnostics(args.optInt("limit", 40))
                "terminal_last_command" -> terminalLastCommand()
                // --- tests and tasks: backed by the real test and task subsystems ---
                "runTests" -> runTestsTool(args.optString("query"), args.optInt("limit", 10), context)
                "test_search" -> testSearch(args.getString("query"), context)
                "test_failure" -> testFailures()
                "create_and_run_task" -> runTaskTool(args.optString("task"), context)
                "run_task" -> runTaskTool(args.optString("task"), context)
                "get_task_output" -> taskOutput(args.optString("task"))
                "get_project_setup_info" -> projectSetupInfo(context)
                // --- view state, GitHub, images, and the inventory itself ---
                "get_search_view_results" -> searchViewResults()
                "github_repo" -> githubRepoTool(
                    args.optString("repo"), args.optString("what", "overview"),
                    args.optString("path"), args.optString("state"), context)
                "view_image" -> viewImage(args.getString("path"), context)
                "tool_search" -> toolSearch(
                    args.getString("query"),
                    args.optJSONArray("load")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
                    context)
                "terminal_selection" -> terminalSelection()
                "vncode_askQuestions" -> askQuestions(args)
                "vncode_get_confirmation" -> getConfirmation(args.optString("message"), emptyList())
                "vncode_get_confirmation_with_options" -> getConfirmation(
                    args.optString("message"),
                    args.optJSONArray("options")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                    } ?: emptyList(),
                )
                // VS Code parity (2026-10-31): ToolName.ReplaceString, GetErrors,
                // CreateDirectory, GetScmChanges. The two that read are bounded like the
                // existing git tools so they cannot crowd the context window.
                "replace_string_in_file" -> replaceStringInFile(
                    args.getString("path"),
                    args.getString("old_string"),
                    args.getString("new_string"),
                    args.optBoolean("replace_all", false),
                    context,
                )
                "get_errors" -> com.codespace.ide.util.ToolOutputBounds.bound(
                    getErrors(args.optString("path").ifBlank { null })
                )
                "create_directory" -> createDirectory(args.getString("path"), context)
                "get_changed_files" -> com.codespace.ide.util.ToolOutputBounds.bound(
                    gitStatus(args.optString("repo_dir").ifBlank { null }, context)
                )
                "list_files" -> listFiles(args.getString("path"), context)
                "search_files" -> searchFiles(args.getString("path"), args.getString("pattern"), context)
                "git_commit_push" -> gitCommitPush(
                    args.getString("message"),
                    args.optJSONArray("paths")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
                    args.optString("repo_dir").ifBlank { null },
                    context,
                )
                "git_pull_rebase" -> gitPullRebase(args.optString("repo_dir").ifBlank { null }, context)
                "git_branch" -> gitBranch(args.getString("action"), args.optString("name", ""), args.optString("repo_dir").ifBlank { null }, context)
                // PHASE 1: inspected output is capped, so a giant diff/status can never
                // eat the context window. The marker states how much was dropped.
                "git_status" -> com.codespace.ide.util.ToolOutputBounds.bound(
                    gitStatus(args.optString("repo_dir").ifBlank { null }, context)
                )
                "git_diff" -> com.codespace.ide.util.ToolOutputBounds.bound(
                    gitDiff(args.optBoolean("staged", false), args.optString("repo_dir").ifBlank { null }, context)
                )
                "save_secret" -> saveSecret(args.getString("key"), args.getString("value"), context)
                "get_secret" -> getSecret(args.getString("key"), context)
                "detect_secrets" -> detectSecrets(args.optString("text").ifBlank { null }, args.optString("path").ifBlank { null })
                "web_fetch" -> webFetch(args.getString("url"), args.optString("headers").ifBlank { null })
                "web_search" -> webSearch(args.getString("query"), context)
                // M5: every memory access carries the owner's scope and the calling session,
                // so a "current session only" setting is enforced in the tool, not just in the UI.
                // Custom skill authoring (2026-10-31): the copilot writes reusable project
                // instructions once, then loads them by name instead of carrying them in every
                // prompt. No non-local returns here: Kotlin turns those into a synthetic class
                // that D8 refuses to dex.
                // S1 (owner approval 2026-11-11): structured file insight instead of shelling out.
                "checksum" -> FileInsightTools.checksum(
                    guestPath(args.getString("path"), context),
                    args.optString("algorithm", "sha256"))
                "diff_files" -> diffFiles(args.getString("path_a"), args.getString("path_b"),
                    args.optInt("context", 3), context)
                // Wave 0.1 (owner approval 2026-11-11): one operation across many files.
                // EDIT mode never reaches this branch with a write - ChatSession stages the same
                // plan instead, so the model cannot bypass the proposal strip.
                "grep_replace_all" -> grepReplaceAll(args, context)
                // Wave 1 Group A (owner approval 2026-11-11): data in, answer out. All three are
                // READ: they compute over bytes the caller already has and write nothing.
                "json_query" -> jsonQueryTool(args, context)
                "csv_parse" -> csvParseTool(args, context)
                "base64_codec" -> base64Tool(args, context)
                // Wave 1 Groups B/C/D (owner approval 2026-11-11). Each one delegates to a typed
                // module so a tool result and a UI preview cannot disagree.
                "file_stat" -> fileStatTool(args, context)
                "disk_usage" -> diskUsageTool(args, context)
                "copy_path" -> copyPathTool(args, context)
                // 2026-12-15 (owner): the tool itself waits for the state to change, so waiting
                // costs no provider round. The copilot picks the type; the 16 minute turn budget
                // clamps it.
                "terminal_list" -> DeterministicPoll.run(
                    args.optString("poll"),
                    read = { JobTools.terminalList() },
                )
                "create_terminal" -> JobTools.createTerminal()
                "terminal_kill" -> JobTools.terminalKill(args.optString("id"))
                    .render()
                // T2 (2026-12-19, Wave 3): select and rename by id.
                "terminal_focus" -> JobTools.terminalFocus(args.optString("id"))
                "terminal_rename" -> JobTools.terminalRename(args.optString("id"), args.optString("name"))
                "terminal_output" -> terminalOutput(args)
                "terminal_send" -> terminalSend(args)
                "job_status" -> DeterministicPoll.run(
                    args.optString("poll"),
                    read = {
                        JobTools.jobStatus(
                            context, args.optString("id").takeIf { it.isNotBlank() },
                            args.optInt("limit", 10))
                    },
                )
                "coverage_read" -> coverageReadTool(args, context)
                "entity_schema_read" -> InsightTools.entitySchema(
                    context, args.optString("entity"), args.optInt("sample", 5))
                // The session is whatever the chat host registered, so a search can never look
                // past the scope read_memory would show.
                "search_history" -> historySearch(args, context)
                "recall_context" -> recallContext(args, context)
                "list_subagents" -> listSubagents()
                "interrupt_subagent" -> interruptSubagent(args)
                "send_input" -> subagentSendInput(args)
                "close_agent" -> subagentCloseAgent(args)
                "resume_agent" -> subagentResume(args, context)
                "stop_subagents" -> stopSubagents(args)
                "recall_output" -> recallOutput(args, context)
                "session_log" -> sessionLog(args, context)
                "mcp_read_resource" -> com.codespace.ide.agent.McpClientManager.readResource(
                    context, args.optString("server"), args.optString("uri"),
                )
                "install_plugin" -> installPlugin(args, context)
                // 2026-12-21 (owner): the two remaining gaps, plus the picture model.
                "generate_image" -> generateImage(args, context)
                "list_available_plugins_to_install" -> listAvailablePlugins(args, context)
                "request_plugin_install" -> requestPluginInstall(args, context)
                "mcp_add_server" -> addMcpServer(args, context)
                "mcp_list_servers" -> listMcpServers(context)
                "mcp_remove_server" -> removeMcpServer(args, context)
                "tool_health" -> com.codespace.ide.agent.ToolFailureStats.report(
                    context, args.optInt("limit", 8),
                )
                "search_conversation" -> searchConversation(args, context)
                "update_identity" -> updateIdentity(args, context)
                "memory_search" -> InsightTools.memorySearch(
                    context, args.optString("query"),
                    MemoryScopeState.activeSessionId, args.optInt("limit", 10),
                    currentMemoryScope(), activeProjectId(context))
                "move_path" -> {
                    val moved = FileInsightTools.move(
                        guestPath(args.getString("from"), context),
                        guestPath(args.getString("to"), context),
                        args.optBoolean("overwrite", false))
                    if (!moved.startsWith("Moved")) moved else moved
                }
                // ZIP (2026-11-12): one engine, three thin entry points. The project root is the
                // containment boundary for every path these three touch.
                "npm_info" -> PackageTools.npmInfo(
                    args.optString("name"), args.optString("version").ifBlank { null })
                "pypi_info" -> PackageTools.pypiInfo(
                    args.optString("name"), args.optString("version").ifBlank { null })
                "lockfile_parse" -> PackageTools.lockfile(
                    zipRoot(context),
                    args.optString("path").ifBlank { null },
                    args.optString("format").ifBlank { null },
                    args.optString("package").ifBlank { null },
                    args.optBoolean("direct_only", false),
                    args.optBoolean("production_only", false),
                    args.optBoolean("dev_only", false),
                    args.optInt("offset", 0), args.optInt("limit", PackageTools.DEFAULT_PAGE),
                )
                // Git recovery (2026-11-12): every call goes through the same gitRun seam the
                // stash/tag tools use, so arguments are a checked vector, not a shell string.
                "git_log" -> GitRecoveryTools.log(
                    getRepoDir(args.optString("repo_dir").ifBlank { null }, context),
                    { list -> gitRun(*list.toTypedArray(),
                        repo = getRepoDir(args.optString("repo_dir").ifBlank { null }, context), context = context) },
                    args.optInt("limit", 20),
                    args.optString("path").ifBlank { null })
                "git_conflict_resolve" -> GitRecoveryTools.conflicts(
                    getRepoDir(args.optString("repo_dir").ifBlank { null }, context),
                    { list -> gitRun(*list.toTypedArray(),
                        repo = getRepoDir(args.optString("repo_dir").ifBlank { null }, context), context = context) },
                    args.optString("action", "list").ifBlank { "list" },
                    args.optString("file").ifBlank { null })
                "git_checkpoint" -> GitRecoveryTools.checkpoint(
                    getRepoDir(args.optString("repo_dir").ifBlank { null }, context),
                    { list -> gitRun(*list.toTypedArray(),
                        repo = getRepoDir(args.optString("repo_dir").ifBlank { null }, context), context = context) },
                    args.optString("message", ""),
                    java.time.Instant.now().toString().replace(":", "-"))
                "git_restore" -> GitRecoveryTools.restore(
                    getRepoDir(args.optString("repo_dir").ifBlank { null }, context),
                    { list -> gitRun(*list.toTypedArray(),
                        repo = getRepoDir(args.optString("repo_dir").ifBlank { null }, context), context = context) },
                    args.optString("ref", ""),
                    zipStrings(args, "files"),
                    args.optBoolean("confirm", false))
                // Debugger (2026-11-12): reads the existing UDM state, never a second runtime.
                "debug_sessions" -> DebugTools.sessions()
                "debug_stack" -> DebugTools.stack(args.optString("session").ifBlank { null })
                "debug_variables" -> DebugTools.variables(
                    args.optString("session").ifBlank { null },
                    args.optString("filter").ifBlank { null })
                "debug_attach" -> DebugTools.attach(args.optString("session"))
                "debug_breakpoints" -> DebugTools.breakpoints(
                    args.optString("action", "list").ifBlank { "list" },
                    args.optString("file").ifBlank { null },
                    args.optInt("line", 0))
                "debug_step" -> DebugTools.step(
                    args.optString("action", "over").ifBlank { "over" },
                    args.optString("session").ifBlank { null })
                "debug_evaluate" -> DebugTools.evaluate(
                    args.optString("expression"),
                    args.optString("session").ifBlank { null })
                "zip_create" -> ZipTools.create(
                    zipRoot(context), zipStrings(args, "sources"), args.optString("dest"),
                    args.optBoolean("overwrite", false), context)
                "zip_extract" -> {
                    val raw = args.optString("archive")
                    val resolved = File(resolveToolPath(context, raw))
                    if (ArchiveEngine.kindOf(resolved) == ArchiveEngine.Kind.ZIP) {
                        ZipTools.extract(
                            zipRoot(context), raw,
                            args.optString("dest").takeIf { it.isNotBlank() },
                            args.optBoolean("overwrite", false), context,
                            entries = args.optJSONArray("entries")?.let { arr ->
                                (0 until arr.length()).mapNotNull { i ->
                                    arr.optString(i).takeIf { it.isNotBlank() }
                                }
                            })
                    } else {
                        val destRaw = args.optString("dest").takeIf { it.isNotBlank() }
                        val dest = if (destRaw == null) zipRoot(context) else File(resolveToolPath(context, destRaw))
                        archiveExtract(raw, resolved, dest, args.optBoolean("overwrite", false))
                    }
                }
                "zip_list" -> {
                    // P2.B: one entry point for every archive the app can open. A ZIP still goes
                    // through ZipEngine (which owns the Slip/bomb rules); the other formats the build
                    // ships a reader for go through ArchiveEngine, and a format it cannot read says so
                    // instead of being guessed at.
                    val raw = args.optString("archive")
                    val resolved = File(resolveToolPath(context, raw))
                    if (ArchiveEngine.kindOf(resolved) == ArchiveEngine.Kind.ZIP) {
                        ZipTools.list(
                            zipRoot(context), raw,
                            args.optInt("offset", 0),
                            args.optInt("limit", com.codespace.ide.util.ZipEngine.DEFAULT_LIST),
                            context)
                    } else {
                        val listing = ArchiveEngine.list(
                            resolved, args.optInt("offset", 0),
                            args.optInt("limit", com.codespace.ide.util.ZipEngine.DEFAULT_LIST))
                        archiveListing(raw, listing)
                    }
                }
                "journal_write" -> FileInsightTools.journalWrite(
                    journalFile(context), args.getString("note"),
                    java.time.Instant.ofEpochMilli(System.currentTimeMillis()).toString().replace("T", " ").take(19))
                "git_stash" -> GitExtraTools.stash(
                    args.optString("action", "push").ifBlank { "push" },
                    args.optString("message", ""),
                    getRepoDir(args.optString("repo_dir").ifBlank { null }, context),
                ) { list -> gitRun(*list.toTypedArray(), repo = getRepoDir(args.optString("repo_dir").ifBlank { null }, context), context = context) }
                "git_tag" -> {
                    val repo = getRepoDir(args.optString("repo_dir").ifBlank { null }, context)
                    GitExtraTools.tag(
                        args.optString("action", "list").ifBlank { "list" },
                        args.optString("name", ""),
                        args.optString("message", ""),
                        repo,
                    ) { list -> gitRun(*list.toTypedArray(), repo = repo, context = context) }
                }
                // C10 (2026-12-20): the project memory file, which the app already reads as a
                // project instruction. Appends one dated bullet under a section the copilot owns
                // and never rewrites anything else in the file.
                "save_project_memory" -> runCatching {
                    val root = com.codespace.ide.security.TrustState.activeProjectRoot(context)
                    if (root.isNullOrBlank()) {
                        "NOT written: no project folder is open, so there is no project file to write."
                    } else {
                        com.codespace.ide.agent.ProjectMemoryFile
                            .append(
                                java.io.File(root),
                                args.getString("note"),
                                requested = args.optString("file").ifBlank { null },
                            )
                            .message
                    }
                }.getOrElse { "Could not write the project note: " + it.message }
                "create_skill" -> runCatching {
                    val path = com.codespace.ide.data.SkillStore.save(
                        context,
                        skillRoot(context),
                        args.getString("name"),
                        args.optString("description"),
                        args.getString("instructions"),
                    )
                    "Skill saved: " + path
                }.getOrElse { "Could not save skill: " + it.message }
                "list_skills" -> runCatching {
                    when (val r = com.codespace.ide.data.SkillStore.list(context, skillRoot(context))) {
                        is com.codespace.ide.data.SkillStore.ListResult.Unreadable ->
                            "Cannot read skills: " + r.reason
                        is com.codespace.ide.data.SkillStore.ListResult.Ok ->
                            if (r.skills.isEmpty()) "No skills yet in " + r.root
                            else r.skills.joinToString("\n") { sk ->
                                if (sk.description.isBlank()) "- " + sk.name
                                else "- " + sk.name + ": " + sk.description
                            }
                    }
                }.getOrElse { "Could not list skills: " + it.message }
                "read_skill" -> runCatching {
                    val skill = com.codespace.ide.data.SkillStore.read(
                        context, skillRoot(context), args.getString("name"),
                    )
                    if (skill == null) "No skill named " + args.getString("name") else skill.body
                }.getOrElse { "Could not read skill: " + it.message }
                "delete_skill" -> runCatching {
                    if (com.codespace.ide.data.SkillStore.delete(
                            context, skillRoot(context), args.getString("name"),
                        )
                    ) "Deleted skill " + args.getString("name")
                    else "No skill named " + args.getString("name")
                }.getOrElse { "Could not delete skill: " + it.message }
                "save_memory" -> MemoryTools.save(
                    context, args, currentMemoryScope(),
                    MemoryScopeState.activeSessionId, activeProjectId(context),
                )
                "read_memory" -> AgentMemory.readAll(
                    context, currentMemoryScope(), MemoryScopeState.activeSessionId,
                    activeProjectId(context), args.optString("query"),
                )
                // 2026-12-15 (owner): forget is permanent, so disregard gets its own mode.
                // 2026-12-15 (owner): suspend and resume are a MODE of delete_memory, not tools of
                // their own. The branch lives in AgentMemory so this gate keeps one arm per
                // advertised tool, which Stage83ExecutionGateTest enforces.
                "delete_memory" -> AgentMemory.forget(
                    args.getString("key"), context,
                    currentMemoryScope(), MemoryScopeState.activeSessionId,
                    args.optString("mode"),
                )
                // 2026-12-05: what happened to a memory. Read-only, and it answers from the
                // timeline the app already writes rather than from anything the model remembers.
                // 2026-12-15 (owner): the copilot can change its own personality, and restore the
                // default, without the user opening the panel. Not in any core set: it is
                // registered for every mode and reached like any other loadable tool.
                // 2026-12-15 (owner): the copilot records its own experience, so a snag solved one
                // way is not re-solved the hard way in the next session.
                "save_experience" -> {
                    com.codespace.ide.agent.facts.ExperienceStore.add(
                        dir = com.codespace.ide.agent.facts.FactsStore.memoryDir(context),
                        task = args.optString("task", ""),
                        tool = args.optString("tool", ""),
                        problem = args.optString("problem", ""),
                        route = args.optString("route", ""),
                        faster = args.optString("faster", ""),
                        nowMs = System.currentTimeMillis(),
                    ) ?: "Lesson saved. recall_experience brings it back in a later session."
                }
                "recall_experience" -> com.codespace.ide.agent.facts.ExperienceStore.render(
                    com.codespace.ide.agent.facts.ExperienceStore.recall(
                        com.codespace.ide.agent.facts.FactsStore.memoryDir(context),
                        query = args.optString("query", ""),
                        limit = args.optInt("limit", 5),
                    ),
                )
                "set_personality" -> {
                    val dir = com.codespace.ide.agent.facts.FactsStore.memoryDir(context)
                    val action = args.optString("action", "set").trim().lowercase()
                    if (action == "reset") {
                        if (com.codespace.ide.agent.persona.CopilotPersona.reset(dir)) {
                            "Personality reset to the default: " +
                                com.codespace.ide.agent.persona.CopilotPersona.DEFAULT_TITLE + "."
                        } else {
                            "Personality not reset: the write failed. Nothing was changed."
                        }
                    } else {
                        val err = com.codespace.ide.agent.persona.CopilotPersona.save(
                            dir,
                            args.optString("title", ""),
                            args.optString("text", ""),
                        )
                        if (err != null) {
                            err
                        } else {
                            val p = com.codespace.ide.agent.persona.CopilotPersona.load(dir)
                            "Personality saved (" + p.title + "). It applies from the next turn."
                        }
                    }
                }
                "memory_history" -> AgentMemory.history(
                    context,
                    key = args.optString("key", ""),
                    limit = args.optInt("limit", 20),
                    projectId = activeProjectId(context),
                )
                "list_connectors" -> {
                    // 2026-12-24: a service name returns the store listing (developer, website,
                    // privacy, category) so the copilot can answer "what am I giving access to".
                    val service = args.optString("service").trim()
                    if (service.isBlank()) AgentConnectorManager.listConnectors(context)
                    else com.codespace.ide.agent.ConnectorListing.render(service)
                }
                "connect_service" -> AgentConnectorManager.connectService(args.getString("service"), args.optJSONArray("scopes"), context)
                "use_connector" -> AgentConnectorManager.useConnector(args.getString("service"), args.getString("method"), args.getString("endpoint"), args.optString("body", "{}"), context)
                "request_connector" -> AgentConnectorManager.requestConnectorCard(
                    args.getString("service"),
                    context,
                    args.optString("purpose", AgentConnectorManager.PURPOSE_CONNECT),
                )
                "service_read" -> serviceApiCall(args, context, write = false)
                "service_write" -> serviceApiCall(args, context, write = true)
                "create_entity" -> AgentEntityManager.create(args.getString("entity"), args.getString("data"), context)
                "read_entities" -> AgentEntityManager.read(args.getString("entity"), args.optString("filter").ifBlank { null }, context)
                "update_entity" -> AgentEntityManager.update(args.getString("entity"), args.getString("filter"), args.getString("data"), context)
                "delete_entity" -> AgentEntityManager.delete(args.getString("entity"), args.getString("filter"), context)
                // IG02 (P2c): persist the project the task belongs to — the unattended run
                // gates on that project's TrustState entry (headless, fail closed).
                "schedule_task" -> AgentScheduler.schedule(
                    args.getString("name"), args.getString("cron"), args.getString("command"),
                    com.codespace.ide.security.TrustState.activeProjectRoot(context), context)
                "list_tasks" -> AgentScheduler.listTasks(context)
                "cancel_task" -> AgentScheduler.cancel(args.getString("name"), context)
                "upload_file" -> uploadFile(args.getString("path"), args.getString("url"))
                "install_package" -> installPackage(args.getString("manager"), args.getString("package"), args.optString("project_dir").ifBlank { null }, context)
                // MCP: external stdio MCP server tools (mcp_<server>_<tool>) bridge
                // through McpClientManager — SAME dispatch path, so the SAME
                // AgentFlowGate AUTO/MANUAL approval already gated this call.
                else -> if (name.startsWith("mcp_")) {
                    // OWED SINCE 7b73dcd (owner report: a connector call went to the wrong place /
                    // the model never asked which connector it meant). A tool name carries the
                    // connector, so when it names none of the configured ones and there is more than
                    // one to choose from, the honest answer is the LIST and the question - not a
                    // silent attempt against whichever server happened to be first.
                    val configured = runCatching {
                        McpClientManager.loadConfig(context).map { it.name }
                    }.getOrDefault(emptyList())
                    val named = configured.firstOrNull { n ->
                        name == "mcp_" + n || name.startsWith("mcp_" + n + "_") ||
                            name.startsWith("mcp__" + n + "__")
                    }
                    if (named == null && configured.size > 1) {
                        "Which connector? More than one is set up: " + configured.joinToString(", ") +
                            ". Nothing was sent. Call again as mcp__<connector>__<tool> naming the one " +
                            "meant, or ask the user which connector to use."
                    } else {

                    // CH11 (P4h): cancellable + hard-bounded; runBlocking is GONE.
                    kotlinx.coroutines.withTimeoutOrNull(90_000L) {
                        McpClientManager.callTool(name, args, context)
                    } ?: "MCP tool '$name' timed out after 90s — the call was abandoned (Stop now cancels it too). Check the server or retry."
                    }
                } else "Unknown tool: $name"
            }
        } catch (e: Exception) {
            // P4.4: name the failure's kind and the one action that can follow it, instead of a
            // bare message the model has to guess about. Retrying is never suggested for an
            // unknown-outcome side effect; that decision stays with the dispatch guard.
            val decision = ToolFailurePolicy.classify(e.message ?: "", e)
            "Error executing $name: ${e.message}\n" + ToolFailurePolicy.guidance(decision, keptResults = 0)
        }
        // PROJECT 3.7: one recording point for every tool result, so reflection judges what the
        // session observed rather than what the model says happened.
        com.codespace.ide.agent.reflect.ReflectionState.recordTool(name, produced)
        return produced
    }

    // ── CH06 (P4h): truncation honesty ─────────────────────────────────────
    // Every output cap used to slice SILENTLY — the model believed it saw the
    // whole output/file and answered about content it never received. Each
    // capped result now carries a marker naming the cap and the real size.
    private fun truncMark(raw: String, max: Int): String =
        if (raw.length <= max) raw
        else raw.take(max) + "\n[... TRUNCATED — showing " + max + " of " + raw.length + " chars. Ask for a specific range/section to see the rest.]"

    /**
     * G13 (2026-12-20): truncate by the KIND of result rather than one number for everything.
     *
     * A command log's meaning is at its END - the exit status, the compiler error, the failing test -
     * and a head-only cut threw exactly that away while keeping the part the user had already watched
     * scroll past. ResultTruncation carries the per-kind budgets, ported from Codex's per-call-site
     * TruncationPolicy with its middle cut.
     */
    private fun truncFor(tool: String, raw: String): String =
        ResultTruncation.apply(raw, ResultTruncation.policyFor(tool))

    // ── Shell & Files ────────────────────────────────────────────────────
    // Runs INSIDE the Ubuntu proot rootfs (git, npm, apt, etc. only exist there — the bare
    // host ProcessBuilder this used to call never had those binaries on PATH). workdir, if
    // given, must be a guest-side path (e.g. "/root/myproject"), not a host Android path.
    /**
     * Codex's write_stdin, read half. Everything a run printed, plus whether it is still going and
     * the exit code once it is known - the three facts a model needs to decide what to do next.
     */
    private fun commandOutput(args: org.json.JSONObject): String {
        val asked = args.optLong("run_id", 0L)
        val runId = if (asked > 0L) asked else
            com.codespace.ide.agent.BackgroundCommands.liveRuns().firstOrNull()
                ?: com.codespace.ide.agent.AgentTerminalFeed.runs.lastOrNull()?.id
                ?: return "No command has run in this session yet."
        var live = com.codespace.ide.agent.BackgroundCommands.isRunning(runId)
        // 2027-01-02: the declared wait is honoured, Codex's shape. write_stdin's empty poll waits
        // 5000-300000 ms (shell_spec.rs:129-133), so a live run gets one call that waits instead of
        // a loop of looks. A finished run returns at once.
        val yieldMs = args.optLong("yield_time_ms", 5_000L).coerceIn(0L, 300_000L)
        if (live && yieldMs > 0L) {
            val deadline = System.currentTimeMillis() + yieldMs
            val before = com.codespace.ide.agent.BackgroundCommands.output(runId)
            while (System.currentTimeMillis() < deadline &&
                com.codespace.ide.agent.BackgroundCommands.isRunning(runId)
            ) {
                runCatching { Thread.sleep(250L) }
                if (com.codespace.ide.agent.BackgroundCommands.output(runId) != before) break
            }
            live = com.codespace.ide.agent.BackgroundCommands.isRunning(runId)
        }
        val feed = com.codespace.ide.agent.AgentTerminalFeed.runs.lastOrNull { it.id == runId }
        val state = when {
            live -> "still running"
            feed == null -> "not known to this session"
            feed.status == com.codespace.ide.agent.AgentTerminalFeed.Status.DONE -> "finished"
            feed.status == com.codespace.ide.agent.AgentTerminalFeed.Status.FAILED ->
                "finished with exit code " + (feed.exitCode?.toString() ?: "unknown")
            feed.status == com.codespace.ide.agent.AgentTerminalFeed.Status.CANCELLED -> "stopped"
            else -> "no longer running"
        }
        val body = com.codespace.ide.agent.BackgroundCommands.output(runId)
            .ifBlank { feed?.output.orEmpty() }
        if (body.isBlank()) return "Run " + runId + " is " + state + " and printed nothing."
        return "Run " + runId + " is " + state + ".\n" + body.trim().takeLast(12_000)
    }

    /** Codex's write_stdin, write half: type into a command that is still running. */
    private fun commandInput(args: org.json.JSONObject): String {
        val runId = args.optLong("run_id", 0L)
        val chars = args.optString("chars")
        if (runId <= 0L) {
            return "Refused: command_input needs the run_id of a command that is still running. " +
                "run_command prints it when it hands a command back."
        }
        if (chars.isEmpty()) return "Refused: command_input needs the characters to type."
        val ok = com.codespace.ide.agent.BackgroundCommands.input(runId, chars)
        return if (ok) {
            "Typed " + chars.length + " characters into run " + runId +
                ". It is still running; read it with command_output."
        } else {
            "Refused: run " + runId + " is not accepting input (it has finished, or it has no stdin)."
        }
    }

    /**
     * 2026-12-23 (owner): "rea's skills install the way theirs do instead of me inventing a path."
     *
     * A folder the app can open is scanned directly. A folder that only exists inside the guest (a
     * globally installed npm package, for instance) is listed and read through the shell, so rea's
     * skills install wherever npm put them. Either way the rules are SkillDiscovery's, and every
     * file that fails them is named with its reason instead of disappearing.
     */
    /** A shell-safe single-quoted path, so a folder name with a space or quote cannot break the scan. */
    private fun quoted(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private suspend fun installSkillsFrom(path: String, context: Context): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return "A folder is needed: give the path to scan."
        val projectRoot = runCatching {
            com.codespace.ide.security.TrustState.activeProjectRoot(context)
        }.getOrNull()
        val existing = runCatching {
            val res = com.codespace.ide.data.SkillStore.list(context, projectRoot)
            if (res is com.codespace.ide.data.SkillStore.ListResult.Ok) res.skills.map { it.slug }.toSet()
            else emptySet<String>()
        }.getOrDefault(emptySet())
        val host = File(trimmed)
        if (host.isDirectory && host.canRead()) {
            return SkillDiscovery.install(context, projectRoot, host, existing).render()
        }
        // Guest path: list and read it through the same command runner the terminal uses.
        val listed = runCommand(
            "find " + quoted(trimmed) + " -maxdepth " + SkillDiscovery.MAX_SCAN_DEPTH +
                " -name " + SkillDiscovery.SKILL_FILE + " -type f 2>/dev/null | head -200",
            null,
            context,
        )
        val files = listed.lines().map { it.trim() }.filter { it.isNotEmpty() && it.contains("SKILL.md") }
        if (files.isEmpty()) {
            return "No " + SkillDiscovery.SKILL_FILE + " was found in " + trimmed +
                ", and the app cannot open that folder directly either."
        }
        val installed = ArrayList<String>()
        val refused = ArrayList<Pair<String, String>>()
        val seen = existing.toMutableSet()
        for (file in files) {
            val text = runCommand("cat " + quoted(file), null, context)
            if (text.startsWith("FAILED")) { refused.add(file to text); continue }
            val defaultName = file.substringBeforeLast('/').substringAfterLast('/')
            val (name, reason) = SkillDiscovery.installText(
                context, projectRoot, file, text, defaultName, seen,
            )
            if (name != null) { installed.add(name); seen.add(name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')) }
            else if (reason != null) refused.add(file to reason)
        }
        return SkillDiscovery.Report(installed, refused, files.size).render()
    }

    private suspend fun runCommand(command: String, workdir: String?, context: Context): String {
        // T3 (2026-12-19, Wave 3): run it in the terminal the owner can see.
        //
        // VS Code's run_in_terminal sends the command into a real terminal and takes the exit code
        // and working directory from the shell's own marks. Until now this app always started a
        // separate headless shell, so the owner could watch a terminal sitting at a prompt while a
        // build was supposedly running somewhere else. A visible terminal that is AT A PROMPT and
        // has proven it runs our shell integration now takes the command instead.
        //
        // Only when no workdir was asked for: an explicit directory is a request for that directory,
        // and the headless runner honours it exactly. The result says which path ran, so the model
        // is never guessing where its command went.
        if (workdir == null) {
            val live = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.codespace.ide.terminal.TerminalRun.run(command)
                }
            }.getOrNull()
            if (live != null) return terminalRunText(context, command, live)
        }
        // C-4 (audit #2854): the chat panel advertises HOST project roots, so the
        // model passes host paths as workdir — but execOnce runs inside the proot
        // GUEST, where the host path fails the `[-d workdir]` guard SILENTLY and the
        // command lands in guest HOME (git "not a git repository"). Translate
        // host->guest when the path maps (/host-files, /sdcard, rootfs); guest-style
        // paths and untranslatable paths pass through unchanged (old behavior).
        // 2026-12-18 (owner, the "bridge" folder): PathDialects documents that a null translation means
        // "do not pretend it is accessible" and that callers FAIL CLOSED. This caller used to pass the
        // unmapped path straight through, the guest `[-d]` guard then failed silently, and the command
        // ran in guest HOME instead - `rm -rf bridge` printed nothing, exited zero, and deleted nothing
        // in the folder the owner meant. The decision is now made before anything runs.
        val translatedWorkdir = workdir?.let { ProotInstaller.hostToGuestPath(context, it) }
        if (workdir != null && translatedWorkdir != null && translatedWorkdir != workdir) {
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "[C4] run_command workdir translated host->guest: " + workdir + " -> " + translatedWorkdir, "terminal")
        }
        val guestWorkdir = when (val decision = CommandCwd.decide(workdir, translatedWorkdir)) {
            is CommandCwd.Decision.Refuse -> return decision.message
            is CommandCwd.Decision.Guest -> decision.path.ifBlank { null }
        }
        // U6-c: announce the run BEFORE it executes, so a long-running command is visible
        // in the terminal pane while it runs, not only after it returns. execOnce is a
        // one-shot exec (not the user's interactive shell), so the honest thing to show is
        // this feed's record of the real command, status and output - typing it into the
        // live session instead would execute it a second time.
        // PHASE 8a: start now, wait a bounded window, then hand back a handle. A command that is
        // still working is NOT a failure and is NOT stopped - telling the model it failed is what
        // made it run the same command twice.
        val runId = AgentTerminalFeed.begin(command, guestWorkdir)
        val job = BackgroundCommands.start(context, command, guestWorkdir, runId)
        // C4/C5: where it ran and where the project is, stated on every result. Without this a
        // build in /root looked identical to a build in the project.
        val projectRoot = com.codespace.ide.security.TrustState.activeProjectRoot(context)
        val where = CommandCwd.whereLine(
            guestWorkdir,
            projectRoot,
            projectRoot?.let { ProotInstaller.hostToGuestPath(context, it) },
        )
        // B1: no flat cap. Wait while the command is producing output, hand off only when it goes
        // quiet, and never stop it.
        val out = BackgroundCommands.awaitOrHandOff(job, runId)
        if (out == null) {
            return where + "\n" + BackgroundCommands.handleText(runId)
        }
        // F2 (2026-12-19): a failed command says what KIND of failure it was and what the next
        // route is. Without the class the model repeats the same command or changes something
        // unrelated, which is what "he said it was done but the process was still running" looked
        // like from the outside.
        val triage = FailureTriage.explain(out)
        val tail = if (triage == null) "" else "\n\n" + triage
        return where + "\n" + truncFor("run_command", out) + tail  // G13: logs keep their tail
    }

    /**
     * T3/T4: what the model is told after a command ran in the visible terminal.
     *
     * Same shape as the headless result - where it ran, what it printed, how it ended - because the
     * model should not have to know which runner was used. The difference is stated in words: the
     * exit code came from the shell, and the terminal keeps the output, so a run that was handed back
     * is still readable with terminal_output rather than lost.
     */
    private fun terminalRunText(
        context: Context,
        command: String,
        r: com.codespace.ide.terminal.TerminalRun.Result,
    ): String {
        val projectRoot = runCatching {
            com.codespace.ide.security.TrustState.activeProjectRoot(context)
        }.getOrNull()
        val where = com.codespace.ide.agent.CommandCwd.whereLine(
            r.cwd,
            projectRoot,
            projectRoot?.let { runCatching { ProotInstaller.hostToGuestPath(context, it) }.getOrNull() },
        )
        val ending = when {
            r.timedOut && !r.validated ->
                "still running in terminal " + r.terminalId + ", or it ended without a completion " +
                    "mark. Read it with terminal_output, or stop it with terminal_kill " + r.terminalId +
                    ". It was NOT stopped and NOT run a second time."
            r.exitCode != null && !r.validated ->
                "terminal " + r.terminalId + ": the shell reported exit code " + r.exitCode +
                    ", but the mark was not validated, so treat the code as unconfirmed"
            // G26: the same gloss the headless result carries, so the two runners cannot
            // describe the same death differently.
            r.exitCode != null ->
                "terminal " + r.terminalId + ": " +
                    com.codespace.ide.terminal.CommandOutcome.short(r.exitCode)
            else ->
                "terminal " + r.terminalId + ": the shell did not report an exit code"
        }
        val body = truncFor("read_terminal", r.output.ifBlank { "(no output)" })
        return where + "\n" + body + "\n[" + ending + "]"
    }

    /** CH02/Round 1: one canonical host identity for direct and staged file operations. */
    /**
     * Where skills live. Project scoped when a project is open, so a skill travels with the repo;
     * app scoped otherwise (SkillStore falls back), so the copilot can still write one down.
     */
    private fun skillRoot(context: Context): String? =
        com.codespace.ide.security.TrustState.activeProjectRoot(context)

    private fun resolveToolPath(context: Context, path: String): String =
        ToolPathResolver.resolve(context, path)

    /**
     * The workspace boundary these tools enforce. It is the resolver's OWN root, so a path that
     * resolves inside the project is by construction the thing that is checked for containment.
     */
    /**
     * 2026-12-15 (owner): a refusal that names no next step is what made the copilot retry the same
     * call until the provider rate-limited it. This is the next step, in the model's own terms.
     */
    private val WORKSPACE_ACTION: String =
        "Ask the user which folder to use (or to open one), then call again. Do not retry this call " +
            "unchanged."

    private fun workspaceRoot(context: Context): String? =
        com.codespace.ide.security.TrustState.activeProjectRoot(context)

    /**
     * OWNER REPORT (2026-11-23): "he didn't ask me which project to put it in, he just put it in one
     * of the projects because he said the other was empty."
     *
     * A model must never pick a project on the user's behalf. When more than one project is open and
     * the requested path does not start with one of their folder names, the write is refused with a
     * question instead of being filed somewhere plausible. Reads stay permissive: guessing wrong on a
     * read costs a retry, guessing wrong on a write files the user's work in the wrong place.
     */
    private fun ambiguousProjectRefusal(context: Context, path: String): String? {
        val roots = runCatching {
            com.codespace.ide.resolver.PathResolver.workspaceRoots(context, null)
        }.getOrDefault(emptyList())
        if (roots.size < 2) return null
        if (java.io.File(path).isAbsolute) return null
        val first = path.trim().trimStart('/').substringBefore('/')
        if (roots.any { java.io.File(it).name == first }) return null
        val names = roots.joinToString(", ") { java.io.File(it).name }
        return "Two projects are open: " + names + ". Ask the user which project \"" + path +
            "\" belongs in, then call again with the project folder first, for example " +
            names.substringBefore(",") + "/" + path + "."
    }

    private fun readFile(path: String, context: android.content.Context, offset: Int = 0): String {
        // CH02: resolve either dialect first, then look up the staged overlay under
        // BOTH spellings (staging keys may predate this fix in either dialect).
        val resolvedPath = resolveToolPath(context, path)
        val staged = com.codespace.ide.chat.PendingChangesStore.overlayFor(path)
            ?: com.codespace.ide.chat.PendingChangesStore.overlayFor(resolvedPath)
        if (staged != null) {
            return truncMark("[staged pending version — not yet on disk]\n" + staged, 16000)  // CH06 (P4h)
        }
        val file = File(resolvedPath)
        if (!file.exists()) return "File not found: $path"
        if (file.isDirectory) return "Path is a directory: $path"
        // P2: a document is read as a DOCUMENT. PDF, DOCX, PPTX and XLSX are extracted to plain
        // text with a note about what could not be read, instead of arriving as mojibake. Anything
        // else that is not text is refused by name rather than decoded.
        val docKind = com.codespace.ide.agent.docs.DocText.kindOf(file.name)
        if (docKind != com.codespace.ide.agent.docs.DocText.Kind.PLAIN) {
            if (file.length() > com.codespace.ide.agent.docs.DocText.MAX_INPUT_BYTES) {
                return "File too large (${file.length()} bytes) for the document reader."
            }
            val bytes = try { file.readBytes() } catch (t: Throwable) {
                return "Could not read " + path + ": " + (t.message ?: "read failed")
            }
            val extracted = com.codespace.ide.agent.docs.DocText.extract(file.name, bytes)
            return truncMark("[document text — best effort, no OCR]\n" + extracted, 16000)
        }
        if (file.length() > 500_000) return "File too large (${file.length()} bytes). Use run_command with head/tail."
        val full = try { file.readText() } catch (t: Throwable) {
            return "Could not read " + path + ": " + (t.message ?: "read failed")
        }
        // 2026-12-05 (read-before-write): this is the only place that knows the file was read and
        // when. writeFile compares against it, so an unseen external change is refused instead of
        // silently overwritten (Harness src/harness/harness.py:157 keeps the same map).
        ReadBeforeWrite.record(file.absolutePath, file.lastModified())
        val cut = truncMark(full, 16000)  // CH06 (P4h)
        // PROJECT NINE 9.97 (catalog 34 read-back): a file this session wrote moments ago is
        // labelled when it is read back, so a step stops re-reading to work out whether its own
        // edit landed. One line; the content below it is untouched.
        val lastWritePath = com.codespace.ide.engine.Blackboard.read("last.write")
            ?.value?.substringBefore(" (")?.trim()
        val cutWithNote = if (lastWritePath != null && lastWritePath == resolvedPath)
            "[blackboard: you wrote this file moments ago]\n" + cut
        else cut
        // PROJECT EIGHT 8.55 (catalog 44 wiring): CodeChunker existed and nothing used it. A large
        // file used to arrive as its first 16000 characters with no sign that anything followed,
        // so the model believed it had read the whole file and answered from a fragment. The
        // outline names the sections that were cut, with line ranges, so the rest can be asked for
        // deliberately instead of guessed at.
        if (full.length <= 16000) return cutWithNote
        val outline = com.codespace.ide.engine.CodeChunker.chunk(full)
            .joinToString("\n") { "  " + it.header + " (lines " + it.startLine + "-" + it.endLine + ")" }
        // DEVICE REPORT (2026-11-23), owner's rule: a model does not need a whole large file, it
        // needs enough to JUDGE it - the opening, the middle and the ending. Head only was a guess:
        // the middle is where the function usually is, and the end is where the return lives. So a
        // large file now arrives as a three-part sample, and "I need more" is one deliberate call
        // with offset=<character position> rather than a blind re-read of the same first 16000.
        if (offset > 0 && offset < full.length) {
            val end = minOf(full.length, offset + 14000)
            val slice = full.substring(offset, end)
            return "[characters " + offset + " to " + end + " of " + full.length + "]\n" + slice +
                "\n\n[call read_file with offset=" + end + " to continue.]"
        }
        val headLen = 7000
        val midLen = 3000
        val tailLen = 6000
        val midStart = (full.length - midLen) / 2
        val omitted1 = midStart - headLen
        val omitted2 = full.length - tailLen - (midStart + midLen)
        return cutWithNote +
            "\n\n[this file is " + full.length + " characters: showing the start, the middle and the end]" +
            "\n\n" + full.substring(0, headLen) +
            "\n\n[... " + omitted1 + " characters omitted ...]\n\n" + full.substring(midStart, midStart + midLen) +
            "\n\n[... " + omitted2 + " characters omitted ...]\n\n" + full.substring(full.length - tailLen) +
            "\n\n[sections not shown:]\n" + outline +
            "\n[to read a specific stretch, call read_file again with offset=<character position>.]"
    }

    /**
     * PROJECT 2.12: read text out of an image, entirely on the device.
     *
     * The bitmap is bounded BEFORE it reaches the recogniser: ML Kit takes a full Bitmap, so handing
     * it a 12MP photo is a ~48MB allocation for no accuracy gain past about 1,600px on the long edge.
     * The recogniser is closed in a finally block because it holds a native detector, and the wait
     * is a bounded latch rather than an unbounded one - a stuck detector must return an error, not
     * hang the tool loop.
     */
    private fun imageOcr(args: org.json.JSONObject, context: android.content.Context): String {
        val srcPath = args.getString("path")
        val source = File(resolveToolPath(context, srcPath))
        if (!source.isFile) return "Not found: " + srcPath
        val maxDimension = args.optInt("max_dimension", 1600).coerceIn(320, 4096)

        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return srcPath + " is not an image Android can read."
        val sample = com.codespace.ide.agent.docs.ImagePipeline.sampleSizeFor(
            bounds.outWidth, bounds.outHeight, maxDimension)
        val decoded = android.graphics.BitmapFactory.decodeFile(
            source.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return "Android could not decode " + srcPath + "."
        val (tw, th) = com.codespace.ide.agent.docs.ImagePipeline.targetSize(decoded.width, decoded.height, maxDimension)
        val bitmap = if (tw > 0 && th > 0 && (tw != decoded.width || th != decoded.height))
            android.graphics.Bitmap.createScaledBitmap(decoded, tw, th, true) else decoded
        if (bitmap !== decoded) decoded.recycle()

        val recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val task = recognizer.process(
                com.google.mlkit.vision.common.InputImage.fromBitmap(bitmap, 0))
            val latch = java.util.concurrent.CountDownLatch(1)
            var recognition: com.google.mlkit.vision.text.Text? = null
            var failure: Throwable? = null
            task.addOnSuccessListener { value ->
                recognition = value
                latch.countDown()
            }.addOnFailureListener { error ->
                failure = error
                latch.countDown()
            }
            if (!latch.await(OCR_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)) {
                return "Reading " + srcPath + " took longer than " + OCR_TIMEOUT_SECONDS +
                    " seconds and was abandoned."
            }
            val error = failure
            if (error != null) return "Could not read " + srcPath + ": " + (error.message ?: "unknown error")
            val text = recognition ?: return "No text recognised in " + srcPath + "."
            val lines = ArrayList<com.codespace.ide.agent.docs.OcrStructure.Line>()
            text.textBlocks.forEach { block ->
                block.lines.forEach { line ->
                    val box = line.boundingBox ?: return@forEach
                    val confidences = line.elements.mapNotNull { it.confidence }
                    lines.add(
                        com.codespace.ide.agent.docs.OcrStructure.Line(
                            text = line.text,
                            left = box.left,
                            top = box.top,
                            right = box.right,
                            bottom = box.bottom,
                            confidence = if (confidences.isEmpty()) null else confidences.average().toFloat(),
                        )
                    )
                }
            }
            val assembled = com.codespace.ide.agent.docs.OcrStructure.assemble(lines)
            if (assembled.text.isBlank()) return "No text recognised in " + srcPath + "."
            val confidence = assembled.confidence
            val summary = (if (confidence == null) "confidence not reported by the engine"
                else "mean confidence " + Math.round(confidence * 100) + "%")
            "Text from " + srcPath + " (" + assembled.lineCount + " lines, " + summary +
                (if (assembled.looksLikeCode) ", read as code" else "") + "):\n\n" + assembled.text
        } catch (t: Throwable) {
            "Could not read " + srcPath + ": " + (t.message ?: "unknown error")
        } finally {
            try {
                recognizer.close()
            } catch (ignored: Throwable) {
            }
            bitmap.recycle()
        }
    }

    /**
     * PROJECT 2.11: still frames from a video.
     *
     * The retriever is released in a finally block: leaving one open holds a native decoder, and on
     * a phone that is a leak the app cannot afford. Every frame is bounded by the same
     * power-of-two sampler the image tool uses, and the count is clamped before anything decodes.
     */
    /**
     * OWNER REQUEST (2026-12-03): the one real tool gap. Every transcript is already on disk; this
     * reads them and hands the text to HistorySearch, which owns the matching and the rendering.
     */
    /**
     * STAGE A part 4: read back the structured checkpoints. The owner's rule is that a recall
     * mechanism nobody is told about counts as unimplemented, so this is named in the discovery
     * rule as well as described here.
     */
    /**
     * OWNER REQUEST (2026-12-03): "Search this conversation including compacted history".
     *
     * Reads the CURRENT conversation's transcript from disk, which keeps every turn even after the
     * visible window has dropped it. The conversation id comes from the same place memory_search
     * reads it, so both tools agree about which chat is open.
     */
    private fun searchConversation(args: org.json.JSONObject, context: android.content.Context): String {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return "Give a word or phrase to search for in this conversation."
        val limit = args.optInt("limit", com.codespace.ide.chat.history.HistorySearch.MAX_HITS)
        val projectId = activeProjectId(context)
            ?: return "No project is open, so there is no saved conversation to search."
        val conversationId = com.codespace.ide.agent.MemoryScopeState.activeSessionId
        if (conversationId.isBlank()) {
            return "This chat has no saved history yet; nothing has been written for it."
        }
        return try {
            val store = com.codespace.ide.chat.ChatTranscriptStore(context.applicationContext)
            val messages = store.readNow(projectId, conversationId).messages
            val hits = com.codespace.ide.chat.history.HistorySearch.search(
                listOf(conversationId to messages), query, limit,
            )
            com.codespace.ide.chat.history.HistorySearch.render(hits, query)
        } catch (t: Throwable) {
            "Could not read this conversation: " + (t.message ?: t.javaClass.simpleName)
        }
    }

    /**
     * OWNER REQUEST (2026-12-03): "Edit identity - update_identity - none".
     *
     * Writes one bounded identity section. It is injected into every later prompt through the
     * existing blocks channel, so a standing instruction stops depending on the model remembering it.
     */
    /**
     * 2026-12-18 (owner): the copilot installs the server itself instead of researching it twice.
     * Same path as the settings panel (addServerChecked), so name/command validation and the
     * duplicate rule are shared rather than reimplemented, and the answer names what the server
     * exposes so the next call can use it immediately.
     */
    /**
     * 2026-12-18 (owner, "make the terminal to the fullest"): the copilot could list a terminal and
     * kill one, never read one. VS Code's equivalent is getTerminalOutputTool. This reads the pane's
     * real transcript through the registry, which is the only thing that knows what a session
     * actually printed, and reduces it with the digest rather than cutting it off.
     */
    private fun terminalOutput(args: org.json.JSONObject): String {
        val open = com.codespace.ide.terminal.TerminalSessionRegistry.list()
        if (open.isEmpty()) return "No terminals are open, so there is no output to read."
        val asked = args.optString("id").trim()
        val target = if (asked.isNotEmpty()) {
            asked
        } else {
            open.firstOrNull { it.isActive }?.id ?: open.first().id
        }
        val maxLines = args.optInt("lines", 80).coerceIn(10, 400)
        val raw = com.codespace.ide.terminal.TerminalSessionRegistry.output(target)
        if (raw == null) {
            return "Terminal \"$target\" has no readable output. Open terminals: " +
                open.joinToString(", ") { it.id } + "."
        }
        return "Terminal $target:\n" + TerminalOutputDigest.digest(raw, maxLines)
    }

    /**
     * 2026-12-18 (owner): typing into a live terminal is what lets the copilot answer an
     * interactive prompt, press Enter for a program that is waiting, or drive a REPL. VS Code's
     * sendToTerminalTool is the same idea. The text goes through the pane's own session, so it is a
     * keystroke and not a second process, and an empty text sends only Enter, which is the case
     * that matters when a program is blocked on a question.
     */
    private fun terminalSend(args: org.json.JSONObject): String {
        val open = com.codespace.ide.terminal.TerminalSessionRegistry.list()
        if (open.isEmpty()) return "No terminals are open, so there is nothing to send to."
        val asked = args.optString("id").trim()
        val target = if (asked.isNotEmpty()) {
            asked
        } else {
            open.firstOrNull { it.isActive }?.id ?: open.first().id
        }
        val text = args.optString("text")
        val payload = if (text.isEmpty()) "\n" else text.trimEnd('\n') + "\n"
        val ok = com.codespace.ide.terminal.TerminalSessionRegistry.sendText(target, payload)
        return if (ok) {
            if (text.isEmpty()) {
                "Sent Enter to terminal $target."
            } else {
                "Sent to terminal $target: " + text.trim().take(120) +
                    ". Use terminal_output to read what it printed back."
            }
        } else {
            "Could not type into \"$target\": no pane accepted it. Open terminals: " +
                open.joinToString(", ") { it.id } + "."
        }
    }

    // ── Picture generation and the plugin marketplace (2026-12-21) ───────────
    /**
     * Codex's `image_gen.imagegen`, reached the same way: one call, the picture saved locally and
     * named, never printed as base64. Antigravity's `generateImage` step carries Prompt and
     * ModelName, which are the first two arguments here.
     */
    private suspend fun generateImage(
        args: org.json.JSONObject,
        context: android.content.Context,
    ): String {
        val prompt = args.optString("prompt").trim()
        if (prompt.isEmpty()) return "Refused: generate_image needs a prompt describing the picture."
        if (!com.codespace.ide.agent.ImageGenBridge.isReady()) {
            return "Refused: no provider is selected for this conversation, so there is no picture " +
                "endpoint to call. Pick a provider first, then try again."
        }
        // 2026-12-22 (owner): which model draws is decided by ONE rule, not by the chat model
        // silently standing in. If nothing resolves, the refusal names the picker slot to set
        // instead of sending an id the provider would reject.
        val routing = com.codespace.ide.engine.ModelRoleRouting.resolve(
            com.codespace.ide.engine.ModelKind.IMAGE,
            args.optString("model"),
            com.codespace.ide.agent.ImageGenBridge.ownerPictureModel(),
            com.codespace.ide.agent.ImageGenBridge.chatModel(),
        )
        if (routing.model.isBlank()) return "Refused: " + routing.reason
        val model = routing.model
        val size = args.optString("size").trim().ifEmpty { "1024x1024" }
        val n = args.optInt("n", 1).coerceIn(1, 4)
        val result = com.codespace.ide.agent.ImageGenBridge.generate(
            com.codespace.ide.agent.ImageGenBridge.Request(prompt, model, size, n)
        )
        if (result is com.codespace.ide.agent.ImageGenBridge.Result.Failed) {
            return "Refused: " + result.reason
        }
        val ok = result as com.codespace.ide.agent.ImageGenBridge.Result.Ok
        val rel = args.optString("path").trim().ifEmpty {
            "generated/" + com.codespace.ide.agent.ImageGeneration.fileName(prompt, 0, ok.ext)
        }
        val target = try {
            File(resolveToolPath(context, rel))
        } catch (t: Throwable) {
            return "Refused: could not work out where to save the picture (" +
                (t.message ?: "unknown path") + ")."
        }
        return try {
            target.parentFile?.mkdirs()
            target.writeBytes(ok.bytes)
            val kb = (ok.bytes.size / 1024).coerceAtLeast(1)
            "Generated a " + kb + "KB picture with " + model.ifEmpty { "the current model" } +
                " and saved it to " + target.absolutePath + ". Use view_image with that path to look " +
                "at it, and do not paste image data into the reply." +
                (ok.revised?.let { " The provider revised the prompt: " + it } ?: "")
        } catch (t: Throwable) {
            "Refused: the picture was generated but could not be saved (" +
                (t.message ?: "write failed") + ")."
        }
    }

    /** Codex's list_available_plugins_to_install, over the bundled catalogue. Read-only. */
    private fun listAvailablePlugins(
        args: org.json.JSONObject,
        context: android.content.Context,
    ): String {
        val catalog = com.codespace.ide.agent.PluginMarketplace.load(context)
        if (catalog.isEmpty()) return "The plugin catalogue could not be read in this build."
        val installed = com.codespace.ide.agent.McpClientManager.loadConfig(context).map { it.command }
        val entries = com.codespace.ide.agent.PluginMarketplace.merge(catalog, installed)
        val q = args.optString("query").trim()
        val shown = if (q.isEmpty()) entries else entries.filter {
            com.codespace.ide.agent.PluginMarketplace.search(listOf(it.plugin), q).isNotEmpty()
        }
        return com.codespace.ide.agent.PluginMarketplace.render(shown) +
            "\n\nInstall one with request_plugin_install and its id."
    }

    /** Codex's request_plugin_install: one exact plugin, through the same MCP path as a hand add. */
    private suspend fun requestPluginInstall(
        args: org.json.JSONObject,
        context: android.content.Context,
    ): String {
        val want = args.optString("plugin_id").trim().ifEmpty { args.optString("id").trim() }
        if (want.isEmpty()) return "Refused: request_plugin_install needs the plugin id."
        val catalog = com.codespace.ide.agent.PluginMarketplace.load(context)
        val plugin = com.codespace.ide.agent.PluginMarketplace.find(catalog, want)
            ?: return "Refused: no plugin in the catalogue matches \"" + want + "\". Call " +
                "list_available_plugins_to_install to see the ids."
        val installed = com.codespace.ide.agent.McpClientManager.loadConfig(context)
        val norm = { c: String -> c.trim().replace(Regex("\\s+"), " ") }
        if (installed.any { norm(it.command) == norm(plugin.command) }) {
            return plugin.name + " is already installed."
        }
        val name = plugin.id
        com.codespace.ide.agent.McpClientManager.addServerChecked(
            context, name, plugin.command, emptyMap(), emptyMap()
        )?.let { return "Not installed: " + it }
        runCatching { com.codespace.ide.agent.McpClientManager.refreshTools(context) }
        val tools = com.codespace.ide.agent.McpClientManager.cachedToolsFor(name)
        val listed = if (tools.isEmpty())
            "none discovered yet - it may still be starting" +
                (if (plugin.needsKey) ", or it may need the key its notes mention: " + plugin.notes else "")
        else tools.joinToString(", ") { it.name }
        return plugin.name + " is installed as MCP server \"" + name + "\". Tools discovered: " + listed
    }

    private suspend fun addMcpServer(
        args: org.json.JSONObject,
        context: android.content.Context,
    ): String {
        val name = args.optString("name").trim()
        val command = args.optString("command").trim()
        // 2026-12-19 (owner, "fill up all the gaps"): a server that needs an environment variable
        // or an API key can now be set up here. Values are written to SecureTokenStore and only
        // their slot names reach the config file, so no secret is ever stored in plain text.
        val env = mutableMapOf<String, String>()
        args.optJSONObject("env")?.let { o -> for (k in o.keys()) env[k] = o.optString(k) }
        val headers = mutableMapOf<String, String>()
        args.optJSONObject("headers")?.let { o -> for (k in o.keys()) headers[k] = o.optString(k) }
        com.codespace.ide.agent.McpClientManager.addServerChecked(context, name, command, env, headers)
            ?.let { return "Not added: $it" }
        val runtime = com.codespace.ide.agent.McpClientManager.requiredRuntime(command)
        val missing = runtime != null &&
            !com.codespace.ide.agent.McpClientManager.runtimePresent(context, runtime)
        // Discover now so the reply can name the tools instead of promising them later.
        runCatching { com.codespace.ide.agent.McpClientManager.refreshTools(context) }
        val tools = com.codespace.ide.agent.McpClientManager.cachedToolsFor(name)
        val listed = when {
            tools.isEmpty() -> "none discovered yet"
            tools.size > 12 -> tools.take(12).joinToString(", ") { it.name } +
                " and ${tools.size - 12} more"
            else -> tools.joinToString(", ") { it.name }
        }
        return buildString {
            append("Added MCP server \"").append(name).append("\" (").append(command).append("). ")
            if (missing) {
                append("Its runtime \"").append(runtime).append("\" is not installed, so it ")
                append("cannot start until it is. ")
            }
            append("Tools: ").append(listed).append(".")
            if (missing) append(" Tell the user which runtime is missing; do not claim the tools work yet.")
        }
    }

    /** The configured servers as they really are: enabled, running, and what each exposes. */
    private fun listMcpServers(context: android.content.Context): String {
        val servers = try {
            com.codespace.ide.agent.McpClientManager.loadConfig(context)
        } catch (_: Exception) {
            emptyList()
        }
        if (servers.isEmpty()) {
            return "No MCP servers are configured on this device. Add one with mcp_add_server."
        }
        val prompts = com.codespace.ide.agent.McpClientManager.cachedPrompts()
        val resources = com.codespace.ide.agent.McpClientManager.cachedResources()
        return servers.joinToString("\n") { cfg ->
            val tools = com.codespace.ide.agent.McpClientManager.cachedToolsFor(cfg.name)
            "- " + cfg.name +
                ": " + (if (cfg.enabled) "enabled" else "disabled") +
                ", " + (if (com.codespace.ide.agent.McpClientManager.isRunning(cfg.name))
                    "running" else "not running") +
                ", " + tools.size + " tools, " +
                prompts.count { it.server == cfg.name } + " prompts, " +
                resources.count { it.server == cfg.name } + " resources"
        }
    }

    private fun removeMcpServer(
        args: org.json.JSONObject,
        context: android.content.Context,
    ): String {
        val name = args.optString("name").trim()
        val exists = runCatching {
            com.codespace.ide.agent.McpClientManager.loadConfig(context)
                .any { it.name.equals(name, ignoreCase = true) }
        }.getOrDefault(false)
        if (!exists) return "No MCP server named \"$name\" is configured, so nothing was removed."
        com.codespace.ide.agent.McpClientManager.removeServer(context, name)
        return "Removed MCP server \"$name\". Its stored secrets and cached tools are gone too."
    }

    private fun updateIdentity(args: org.json.JSONObject, context: android.content.Context): String {
        val section = args.optString("section").trim().lowercase()
        if (section !in com.codespace.ide.chat.identity.IdentityStore.SECTIONS) {
            return "section must be one of " +
                com.codespace.ide.chat.identity.IdentityStore.SECTIONS.joinToString(", ") + "."
        }
        val content = args.optString("content")
        val ok = com.codespace.ide.chat.identity.IdentityStore.write(
            java.io.File(context.applicationContext.filesDir, "chat-identity"), section, content,
        )
        if (!ok) return "Could not save the identity note; nothing was changed."
        val stored = com.codespace.ide.chat.identity.IdentityStore.read(
            java.io.File(context.applicationContext.filesDir, "chat-identity"),
        )
        val now = stored[section]
        return if (now.isNullOrBlank()) {
            "Cleared the " + section + " identity section."
        } else {
            "Saved the " + section + " identity section (" + now.length + " characters). " +
                "It is read into every later prompt."
        }
    }

    /**
     * OWNER REQUEST (2026-12-04): stoppable sub-agents. The scheduler already had a CANCELLED state
     * and a `cancel` function with no caller, so nothing could stop a delegated batch. This is the
     * caller: it sets the cooperative flag the batch checks between steps and says exactly what will
     * happen, including when nothing was running.
     */
    /**
     * OWNER ITEM (2026-12-04): read the rest of an archived tool result instead of re-running the
     * command that produced it.
     */
    private fun recallOutput(args: org.json.JSONObject, context: android.content.Context): String {
        val id = args.optString("id").trim()
        if (id.isBlank()) return "Give the archive id the tool output line named."
        val ctx = context.applicationContext
        val sessionId = com.codespace.ide.agent.MemoryScopeState.activeSessionId
        if (sessionId.isBlank()) return "This chat has no session id yet, so nothing was archived for it."
        val offset = args.optInt("offset", 0).coerceAtLeast(0)
        val limit = args.optInt("limit", ToolOutputArchive.PAGE)
        return ToolOutputArchive.read(
            java.io.File(ctx.filesDir, "tool-output"), sessionId, id, offset, limit,
        ) ?: "No archived output with id \"" + id + "\" in this session."
    }

    /**
     * OWNER ITEM (2026-12-04): list or read this project's session logs. A blank session lists them,
     * because "what were we doing last time" is a listing question more often than a reading one.
     */
    private fun sessionLog(args: org.json.JSONObject, context: android.content.Context): String {
        val ctx = context.applicationContext
        val projectId = activeProjectId(context)
            ?: return "No project is open, so there are no session logs to read."
        val root = java.io.File(ctx.filesDir, "session-log")
        val session = args.optString("session").trim()
        if (session.isBlank()) {
            val all = com.codespace.ide.chat.history.SessionLogStore.list(root, projectId)
            if (all.isEmpty()) return "No saved sessions for this project yet."
            return all.take(20).joinToString("\n") { (id, first) ->
                id + " :: " + first.take(120)
            } + "\nCall again with session=<id> to read one."
        }
        return com.codespace.ide.chat.history.SessionLogStore.read(
            root, projectId, session, args.optInt("page", 1),
        ) ?: "No saved session named \"" + session + "\" in this project."
    }

    /** G24: one bundle, installed through the paths that already validate each part. */
    private fun installPlugin(args: org.json.JSONObject, context: Context): String {
        val obj = args.optJSONObject("bundle") ?: args.optJSONObject("plugin")
        if (obj == null) return "No bundle given: pass the plugin.json contents as \"bundle\"."
        return try {
            PluginBundle.install(context, PluginBundle.parse(obj.toString()))
        } catch (e: PluginBundle.Invalid) {
            "That bundle was not installed: " + e.message + "."
        }
    }

    /** G25: Codex's list_agents, over the board the executor publishes. */
    /**
     * G27: interrupt ONE delegated step (Codex's interrupt_agent).
     *
     * Cooperative, like the batch stop: a step already running finishes, and the answer says that
     * instead of claiming a clean stop.
     */
    /**
     * G42 (2026-12-21, owner: "Cover the 4 gaps fully"). Codex's send_input / close_agent /
     * resume_agent, which act on ONE delegated step after it exists. The rules are in
     * DelegationControl (pure, tested); these three only find the step and publish the result.
     */
    private fun delegationRef(args: org.json.JSONObject): String =
        args.optString("subagent_id").trim()
            .ifBlank { args.optString("id").trim() }
            .ifBlank { args.optString("agent_id").trim() }
            .ifBlank { args.optString("step").trim() }

    private fun subagentSendInput(args: org.json.JSONObject): String {
        val ref = delegationRef(args)
        if (ref.isEmpty()) return "Say which delegated step to message - list_subagents shows the ids."
        val message = args.optString("message").trim().ifBlank { args.optString("input").trim() }
        val board = com.codespace.ide.agent.subagents.DelegationState.current()
            ?: return "No delegated work is here to message. Nothing has been delegated in this task."
        return when (val r = com.codespace.ide.agent.subagents.DelegationControl.sendInput(
            board, ref, message, System.currentTimeMillis(),
        )) {
            is com.codespace.ide.agent.subagents.DelegationControl.Result.Refused -> r.reason
            is com.codespace.ide.agent.subagents.DelegationControl.Result.Ok -> {
                com.codespace.ide.agent.subagents.DelegationState.publish(r.board)
                val task = com.codespace.ide.agent.subagents.DelegationControl.find(r.board, ref)
                val schema = task?.tool?.let { com.codespace.ide.chat.panel.ToolRegistry.spec(it)?.schema }
                if (task != null && !SteeringArgs.canCarry(schema)) {
                    r.message + " Note: that step's tool takes no free-text instruction, so the " +
                        "message is recorded but will not change what it runs."
                } else {
                    r.message
                }
            }
        }
    }

    private fun subagentCloseAgent(args: org.json.JSONObject): String {
        val ref = delegationRef(args)
        if (ref.isEmpty()) return "Say which delegated step to close - list_subagents shows the ids."
        val board = com.codespace.ide.agent.subagents.DelegationState.current()
            ?: return "No delegated work is here to close. Nothing has been delegated in this task."
        return when (val r = com.codespace.ide.agent.subagents.DelegationControl.closeAgent(
            board, ref, System.currentTimeMillis(),
        )) {
            is com.codespace.ide.agent.subagents.DelegationControl.Result.Refused -> r.reason
            is com.codespace.ide.agent.subagents.DelegationControl.Result.Ok -> {
                // A hard close also asks the running step to stop, so it cannot be reported complete.
                com.codespace.ide.agent.subagents.DelegationControl.find(r.board, ref)?.let {
                    com.codespace.ide.agent.subagents.DelegationInterrupt.request(it.id, "closed by the owner")
                }
                com.codespace.ide.agent.subagents.DelegationState.publish(r.board)
                r.message
            }
        }
    }

    private suspend fun subagentResume(args: org.json.JSONObject, context: Context): String {
        val ref = delegationRef(args)
        if (ref.isEmpty()) return "Say which delegated step to resume - list_subagents shows the ids."
        val board = com.codespace.ide.agent.subagents.DelegationState.current()
            ?: return "No delegated work is here to resume. Nothing has been delegated in this task."
        val r = com.codespace.ide.agent.subagents.DelegationControl.resumeAgent(
            board, ref, System.currentTimeMillis(),
        )
        if (r is com.codespace.ide.agent.subagents.DelegationControl.Result.Refused) return r.reason
        r as com.codespace.ide.agent.subagents.DelegationControl.Result.Ok
        com.codespace.ide.agent.subagents.DelegationState.publish(r.board)
        val task = com.codespace.ide.agent.subagents.DelegationControl.find(r.board, ref)
            ?: return r.message
        if (com.codespace.ide.agent.subagents.DelegationState.running()) {
            return r.message + " It is back in the queue and runs in the current batch."
        }
        if (task.tool.isBlank()) return r.message + " It names no tool, so there is nothing to run."
        val spec = com.codespace.ide.chat.panel.ToolRegistry.spec(task.tool)
            ?: return r.message + " '" + task.tool + "' is not a tool here."
        val meta = com.codespace.ide.chat.panel.ToolMetaIndex.metaFor(spec)
        val autoOk = ChatPermissionStore.isAutoApproved(context, task.tool)
        if (meta.destructive && !autoOk) {
            return r.message + " It changes the project and needs your approval; a subagent does " +
                "not ask on your behalf, so nothing ran."
        }
        val started = com.codespace.ide.agent.subagents.DelegationScheduler.start(
            r.board, task.id, System.currentTimeMillis(),
        )
        com.codespace.ide.agent.subagents.DelegationState.publish(started)
        val output = runCatching {
            executeTool(task.tool, SteeringArgs.apply(task.args, spec.schema, task.input), context)
        }.getOrElse { "task failed: " + (it.message ?: "no message") }
        val ok = !com.codespace.ide.agent.runtime.ToolFailureProbe.looksFailed(output)
        val done = if (ok) {
            com.codespace.ide.agent.subagents.DelegationScheduler.complete(
                started, task.id, output.take(400), true, System.currentTimeMillis(),
            )
        } else {
            com.codespace.ide.agent.subagents.DelegationScheduler.fail(
                started, task.id,
                (FailureTriage.explain(output) ?: "the step did not succeed") + " " + output.take(300),
                System.currentTimeMillis(),
            )
        }
        com.codespace.ide.agent.subagents.DelegationState.publish(done)
        return r.message + (if (ok) " Ran again and succeeded: " else " Ran again and failed: ") +
            output.take(600)
    }

    private fun interruptSubagent(args: org.json.JSONObject): String {
        val id = args.optString("id").trim()
        if (id.isEmpty()) return "Give the step id that list_subagents shows."
        val why = args.optString("reason").trim().ifBlank { "the owner interrupted it" }
        val board = com.codespace.ide.agent.subagents.DelegationState.current()
            ?: return "No delegated work is running right now, so there is nothing to interrupt."
        val task = board.tasks.firstOrNull { it.id == id }
            ?: return "No delegated step has the id '" + id + "'. Call list_subagents to see the ids."
        com.codespace.ide.agent.subagents.DelegationInterrupt.request(id, why)
        return when (task.state) {
            com.codespace.ide.agent.subagents.DelegationScheduler.State.QUEUED ->
                "Asked '" + id + "' to stop before it starts. It will not run."
            com.codespace.ide.agent.subagents.DelegationScheduler.State.RUNNING ->
                "Asked '" + id + "' to stop. It is already running, so it finishes what it is doing " +
                    "and is then reported as interrupted, not completed."
            else ->
                "'" + id + "' has already ended (" + task.state.name.lowercase() +
                    "), so nothing was interrupted."
        }
    }

    private fun listSubagents(): String =
        com.codespace.ide.agent.subagents.DelegationState.render()

    private fun stopSubagents(args: org.json.JSONObject): String {
        val why = args.optString("reason").trim().ifBlank { "the user asked to stop" }
        if (!com.codespace.ide.agent.subagents.DelegationCancel.running) {
            return "No delegated batch is running, so nothing was stopped."
        }
        com.codespace.ide.agent.subagents.DelegationCancel.requestStop(why)
        return "Stop requested (" + why + "). A step already running finishes; no further step starts."
    }

    private fun recallContext(args: org.json.JSONObject, context: android.content.Context): String {
        val ctx = context.applicationContext
        val query = args.optString("query").trim()
        val limit = args.optInt("limit", 8).coerceIn(1, 20)
        // OWNER AUDIT (2026-12-03): this read every conversation's checkpoints, so "what were we doing"
        // could answer with another chat's work. The current conversation comes first; the cross-chat
        // log is only used when this chat has no checkpoints yet, and the reply says which it read.
        val root = java.io.File(ctx.filesDir, "chat-checkpoints")
        val conversationId = com.codespace.ide.agent.MemoryScopeState.activeSessionId
        val mine = if (conversationId.isBlank()) emptyList()
                   else com.codespace.ide.chat.checkpoint.CheckpointStore.load(root, conversationId, 200)
        val crossChat = mine.isEmpty()
        val all = if (crossChat) {
            com.codespace.ide.chat.checkpoint.CheckpointStore.loadAll(root, 200)
        } else {
            mine
        }
        if (all.isEmpty()) {
            return "No checkpoints yet. One is written each time a turn finishes, so this fills in as work happens."
        }
        val picked = if (query.isBlank()) all else all.filter { cp ->
            (cp.goal + " " + cp.state + " " + cp.progress + " " + cp.blockers.joinToString(" "))
                .contains(query, ignoreCase = true)
        }
        if (picked.isEmpty()) {
            return "No checkpoint mentions \"" + query + "\". " + all.size +
                " checkpoint(s) exist; call again with a blank query to see the newest ones."
        }
        val scope = if (crossChat) {
            "This chat has no checkpoints of its own yet, so these come from other conversations."
        } else {
            "From this conversation."
        }
        return scope + "\n" + picked.take(limit).joinToString("\n") { it.digest() }
    }

    private fun historySearch(args: org.json.JSONObject, context: android.content.Context): String {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return "Give a word or phrase to search for in past conversations."
        val limit = args.optInt("limit", com.codespace.ide.chat.history.HistorySearch.MAX_HITS)
        val projectId = activeProjectId(context)
            ?: return "No project is open, so there are no saved conversations to search."
        return try {
            val store = com.codespace.ide.chat.ChatTranscriptStore(context.applicationContext)
            // Newest conversations first, and a hard cap: a project can hold hundreds of transcripts.
            val ids = store.ids(projectId).takeLast(SEARCH_HISTORY_MAX_CONVERSATIONS)
            val conversations = ids.map { id -> id to store.readNow(projectId, id).messages }
            val hits = com.codespace.ide.chat.history.HistorySearch.search(conversations, query, limit)
            com.codespace.ide.chat.history.HistorySearch.render(hits, query)
        } catch (t: Throwable) {
            "Could not read the saved conversations: " + (t.message ?: t.javaClass.simpleName)
        }
    }

    /** Enough history to answer "last week" without reading every transcript a project ever saved. */
    private const val SEARCH_HISTORY_MAX_CONVERSATIONS = 50

    private fun videoFrames(args: org.json.JSONObject, context: android.content.Context): String {
        val srcPath = args.getString("path")
        val source = File(resolveToolPath(context, srcPath))
        if (!source.isFile) return "Not found: " + srcPath
        val count = com.codespace.ide.agent.docs.FramePlan.clampCount(args.optInt("count", 3))
        val maxDimension = if (args.has("max_dimension")) args.optInt("max_dimension", 0) else 0
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source.absolutePath)
            val durationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (durationMs <= 0) return "Could not read a duration from " + srcPath + "."
            val plan = com.codespace.ide.agent.docs.FramePlan.timestamps(durationMs, count)
            if (plan.isEmpty()) return "Nothing to do: the video is too short to plan frames."
            val done = ArrayList<String>()
            plan.forEachIndexed { index, atMs ->
                val name = com.codespace.ide.agent.docs.FramePlan.frameName(source.name, index, "jpg")
                val target = File(source.parentFile, name)
                if (target.exists()) {
                    done.add(name + " (skipped, already exists)")
                    return@forEachIndexed
                }
                val frame = try {
                    retriever.getFrameAtTime(atMs * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (t: Throwable) {
                    null
                }
                if (frame == null) {
                    done.add(name + " (frame unavailable)")
                    return@forEachIndexed
                }
                val (w, h) = com.codespace.ide.agent.docs.ImagePipeline.targetSize(
                    frame.width, frame.height, maxDimension)
                val scaled = if (w > 0 && h > 0 && (w != frame.width || h != frame.height))
                    android.graphics.Bitmap.createScaledBitmap(frame, w, h, true) else frame
                // OWNER REPORT (2026-12-02): a failed compress used to leave a truncated .jpg that
                // the gallery showed as a broken image. MediaOutput deletes the partial file.
                val frameFailure = com.codespace.ide.agent.docs.MediaOutput.attempt(target) {
                    target.outputStream().use { out ->
                        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
                    }
                }
                try {
                    if (frameFailure == null) {
                        done.add(name + " at " + (atMs / 1000) + "s (" + scaled.width + "x" + scaled.height + ")")
                    } else {
                        done.add(name + " (write failed: " + (frameFailure.message ?: "unknown") + ")")
                    }
                } finally {
                    if (scaled !== frame) scaled.recycle()
                    frame.recycle()
                }
            }
            "Frames from " + source.name + " (" + (durationMs / 1000) + "s): " + done.joinToString("; ")
        } catch (t: Throwable) {
            "Could not read " + srcPath + ": " + (t.message ?: "unknown error")
        } finally {
            try {
                retriever.release()
            } catch (ignored: Throwable) {
            }
        }
    }

    /**
     * PROJECT 2.10: convert or shrink an image with bounded memory.
     *
     * Bounds first, so the decode is never full-size; the sub-sample is a power of two because that
     * is all the decoder honours; the exact scale afterwards finishes the job. Never overwrites and
     * never upscales - inventing pixels and then charging the user disk for them is not a feature.
     */
    private fun imageConvert(args: org.json.JSONObject, context: android.content.Context): String {
        val srcPath = args.getString("path")
        val outPath = args.optString("out_path")
        if (outPath.isBlank()) return "image_convert needs out_path: refusing to overwrite the source."
        val source = File(resolveToolPath(context, srcPath))
        if (!source.isFile) return "Not found: " + srcPath
        val target = File(resolveToolPath(context, outPath))
        if (target.absolutePath == source.absolutePath) return "Refused: out_path is the input file."
        if (target.exists()) return "Refused: " + outPath + " already exists. Choose another out_path."
        val format = com.codespace.ide.agent.docs.ImagePipeline.formatOf(outPath)
        if (format.isEmpty()) return "Refused: out_path must end in .jpg, .jpeg, .png or .webp."
        val maxDimension = if (args.has("max_dimension")) args.optInt("max_dimension", 0) else 0
        val quality = com.codespace.ide.agent.docs.ImagePipeline.clampQuality(args.optInt("quality", 85))

        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return srcPath + " is not an image Android can read."
        val sample = com.codespace.ide.agent.docs.ImagePipeline.sampleSizeFor(
            bounds.outWidth, bounds.outHeight, if (maxDimension > 0) maxDimension else maxOf(bounds.outWidth, bounds.outHeight))
        val decode = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = try {
            android.graphics.BitmapFactory.decodeFile(source.absolutePath, decode)
        } catch (t: OutOfMemoryError) {
            return "Out of memory decoding " + srcPath + " at sample " + sample + ". Ask for a smaller max_dimension."
        } ?: return "Android could not decode " + srcPath + "."
        val (tw, th) = com.codespace.ide.agent.docs.ImagePipeline.targetSize(
            bitmap.width, bitmap.height, if (maxDimension > 0) maxDimension else maxOf(bitmap.width, bitmap.height))
        val scaled = if (tw == bitmap.width && th == bitmap.height) bitmap
            else android.graphics.Bitmap.createScaledBitmap(bitmap, tw, th, true)
        val compression = when (format) {
            "png" -> android.graphics.Bitmap.CompressFormat.PNG
            "webp" -> android.graphics.Bitmap.CompressFormat.WEBP
            else -> android.graphics.Bitmap.CompressFormat.JPEG
        }
        target.parentFile?.mkdirs()
        // OWNER REPORT (2026-12-02): a failed convert used to leave a truncated image that the
        // gallery showed as unplayable. MediaOutput removes the partial file.
        val failure = com.codespace.ide.agent.docs.MediaOutput.attempt(target) {
            target.outputStream().use { out -> scaled.compress(compression, quality, out) }
        }
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
        return if (failure == null) {
            "Wrote " + outPath + " (" + format + ", " + tw + "x" + th + ", from " + bounds.outWidth + "x" +
                bounds.outHeight + ", sample " + sample + ", " + target.length() + " bytes)"
        } else {
            "Failed to write " + outPath + ": " + (failure.message ?: "unknown error")
        }
    }

    /**
     * PROJECT 2.8: describe an audio or video file without playing it.
     *
     * Bounded to the first 4MB of the file: every duration this reader uses is in the header, and a
     * phone should not load a 300MB video to answer "how long is it".
     */
    private fun mediaInfo(path: String, context: android.content.Context): String {
        val resolved = resolveToolPath(context, path)
        val file = File(resolved)
        if (!file.isFile) return "Not found: " + resolved
        val head = try {
            file.inputStream().use { stream ->
                val buffer = ByteArray(minOf(file.length(), 4L * 1024L * 1024L).toInt())
                var read = 0
                while (read < buffer.size) {
                    val n = stream.read(buffer, read, buffer.size - read)
                    if (n <= 0) break
                    read += n
                }
                buffer.copyOf(read)
            }
        } catch (t: Throwable) {
            return "Could not read " + resolved + ": " + (t.message ?: "unknown error")
        }
        val described = com.codespace.ide.agent.docs.MediaMeta.render(head, file.name)
        return described + "\n" + resolved + " (" + file.length() + " bytes)"
    }

    /**
     * PROJECT 3.2 (2026-11-15): keep the plan while the work happens.
     *
     * The model proposes the steps once, then reports each one as it starts and finishes. Every action
     * answers with the plan's own lines, so the user reads the state of the work in the transcript
     * rather than inferring it from a run of tool calls. Nothing here executes a step: the plan is a
     * record of intent and evidence, and calling it cannot run, approve or widen anything.
     */
    /**
     * Stage 4.4: the plan block also states what the ledger proves. A step can say DONE while a
     * prerequisite never ran, and the reader deserves to see the difference without opening logs.
     */
    private fun proofLines(plan: com.codespace.ide.agent.goal.TaskPlanEngine.Plan): String {
        val entries = com.codespace.ide.agent.runtime.PrereqLedger.snapshot()
        if (entries.isEmpty()) return ""
        val proved = entries.filter { !it.failed }
        val broken = entries.filter { it.failed }
        val status = com.codespace.ide.agent.runtime.TurnRecovery.report(
            plan, entries,
            com.codespace.ide.agent.runtime.PrereqLedger.session(),
            com.codespace.ide.agent.runtime.PrereqLedger.planRevision(),
        )
        return buildString {
            if (proved.isNotEmpty()) {
                append("\nproved: ").append(proved.joinToString(", ") { it.capability + " by " + it.solvedBy })
            }
            if (broken.isNotEmpty()) {
                append("\nblocked: ").append(broken.joinToString(", ") { it.capability })
            }
            com.codespace.ide.agent.runtime.TurnRecovery.note(status)?.let { append("\n").append(it) }
        }
    }

    private suspend fun taskPlan(args: org.json.JSONObject, context: Context): String {
        val store = com.codespace.ide.agent.goal.PlanState
        val action = args.optString("action", "show").lowercase()
        val existing = store.plan()
        return when (action) {
            "create" -> {
                val raw = args.optJSONArray("steps")
                    ?: return "Refused: give the plan as a list of steps, each with an id and a title."
                val steps = (0 until raw.length()).mapNotNull { index ->
                    val row = raw.optJSONObject(index) ?: return@mapNotNull null
                    com.codespace.ide.agent.goal.TaskPlanEngine.Step(
                        id = row.optString("id"),
                        title = row.optString("title"),
                        dependsOn = row.optJSONArray("dependsOn")?.let { deps ->
                            (0 until deps.length()).map { deps.optString(it) }
                        } ?: emptyList(),
                        milestone = row.optString("milestone").takeIf { it.isNotBlank() },
                    )
                }
                if (steps.isEmpty()) return "Refused: no usable steps were given."
                reportPlan(com.codespace.ide.agent.goal.TaskPlanEngine.create(args.optString("objective"), steps))
            }
            "show" -> existing?.let { renderPlan(it) + proofLines(it) } ?: "No plan is active."
            "start" -> {
                val plan = existing ?: return "Refused: there is no plan to start a step in."
                reportPlan(com.codespace.ide.agent.goal.TaskPlanEngine.start(plan, args.optString("id")))
            }
            "complete" -> {
                val plan = existing ?: return "Refused: there is no plan to complete a step in."
                reportPlan(
                    com.codespace.ide.agent.goal.TaskPlanEngine.complete(
                        plan, args.optString("id"), args.optString("evidence"))
                )
            }
            "fail" -> {
                val plan = existing ?: return "Refused: there is no plan to record a failure in."
                reportPlan(
                    com.codespace.ide.agent.goal.TaskPlanEngine.fail(
                        plan = plan,
                        id = args.optString("id"),
                        reason = args.optString("reason"),
                        recoveryTitle = args.optString("recovery").takeIf { it.isNotBlank() },
                    )
                )
            }
            "reflect" -> reflectPlan(args, existing)
            "delegate" -> delegateOnce(args, existing, context)
            "clear" -> {
                store.clear()
                com.codespace.ide.agent.reflect.ReflectionState.clear()
                "Plan cleared."
            }
            else -> "Refused: unknown action '" + action + "'." +
                " Use create, start, complete, fail, show, reflect or clear."
        }
    }

    /**
     * PROJECT 3.7: the honest end-of-task question, answered from the record.
     *
     * `evidence` entries are {"claim", "level", "observed", "step"}; `criteria` entries are
     * {"text", "level"}. Both are optional, and a claim with no observation is treated as no claim,
     * because that is what it is.
     */
    /**
     * PROJECT THREE RUNTIME: hand named work to a specialist role, once.
     *
     * What this is NOT: a second permission system. The permitted set is exactly what the current
     * mode already exposes, a role can only narrow it, and a task that would change the project is
     * refused unless that tool is already auto-approved for this session. A subagent therefore
     * cannot do anything the user's own session could not do without being asked.
     */
    private suspend fun delegateOnce(
        args: org.json.JSONObject,
        plan: com.codespace.ide.agent.goal.TaskPlanEngine.Plan?,
        context: Context,
    ): String {
        val rows = args.optJSONArray("steps")
            ?: return "Refused: give the delegated work as steps, each with role, title and tool."
        val mode = when (com.codespace.ide.agent.runtime.RuntimeSession.mode()) {
            com.codespace.ide.agent.runtime.RuntimeSession.MODE_AGENT ->
                com.codespace.ide.chat.panel.ChatMode.AGENT
            com.codespace.ide.agent.runtime.RuntimeSession.MODE_EDIT ->
                com.codespace.ide.chat.panel.ChatMode.EDIT
            else -> com.codespace.ide.chat.panel.ChatMode.ASK
        }
        val permitted = com.codespace.ide.chat.panel.ToolRegistry.exposedNames(mode).toSet()
        // PROJECT NINE 9.60 (catalog 9 WIRED): the mesh assigns a peer to any delegated step that did
        // not name a role, round-robin across the roles this batch actually uses. A step that names
        // its role is untouched, so nothing changes for a fully-specified delegation.
        val meshPeers = (0 until rows.length())
            .mapNotNull { rows.optJSONObject(it)?.optString("role") }
            .filter { it.isNotBlank() }
            .distinct()
            .map { com.codespace.ide.engine.AgentMesh.Peer(it, it) }
        val requests = ArrayList<com.codespace.ide.agent.subagents.DelegationScheduler.Request>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val step = row.optString("step").takeIf { it.isNotBlank() }
            if (step != null && plan?.step(step) == null) {
                return "Refused: step '" + step + "' is not in the plan; a delegated task must serve a real step."
            }
            requests.add(
                com.codespace.ide.agent.subagents.DelegationScheduler.Request(
                    roleId = row.optString("role").ifBlank {
                        com.codespace.ide.engine.AgentMesh.nextRoundRobin(meshPeers, index)?.id ?: ""
                    },
                    title = row.optString("title"),
                    planStepId = step,
                    reads = row.optJSONArray("reads")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }.toSet()
                    } ?: emptySet(),
                    writes = row.optJSONArray("writes")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }.toSet()
                    } ?: emptySet(),
                    tool = row.optString("tool"),
                    args = row.optJSONObject("args")?.toString() ?: "{}",
                )
            )
        }
        if (requests.isEmpty()) return "Refused: no usable delegated steps were given."
        val delegated = com.codespace.ide.agent.runtime.RuntimeBridge.delegate(
            board = com.codespace.ide.agent.subagents.DelegationScheduler.Board(allowedTools = permitted),
            requests = requests,
            permitted = permitted,
            metaOf = { name ->
                com.codespace.ide.chat.panel.ToolRegistry.spec(name)?.let {
                    com.codespace.ide.chat.panel.ToolMetaIndex.metaFor(it)
                }
            },
            execute = { task ->
                if (task.tool.isBlank()) {
                    "Refused: this delegated task names no tool."
                } else if (task.tool == "task_plan") {
                    "Refused: a delegated agent may not start its own plan."
                } else {
                    val spec = com.codespace.ide.chat.panel.ToolRegistry.spec(task.tool)
                        ?: return@delegate "Refused: '" + task.tool + "' is not a tool here."
                    val meta = com.codespace.ide.chat.panel.ToolMetaIndex.metaFor(spec)
                    val autoOk = com.codespace.ide.agent.ChatPermissionStore
                        .isAutoApproved(context, task.tool)
                    if (meta.destructive && !autoOk) {
                        "Refused: " + task.tool + " changes the project and needs the owner's " +
                            "approval; a subagent does not ask on the owner's behalf."
                    } else {
                        // G42: a send_input message is delivered here, before the step starts.
                        executeTool(
                            task.tool,
                            SteeringArgs.apply(task.args, spec.schema, task.input),
                            context,
                        )
                    }
                }
            },
        )
        val report = com.codespace.ide.agent.subagents.DelegationScheduler.report(delegated.board)
        val results = delegated.results.entries.joinToString("\n") { "- " + it.key + ": " + it.value.take(400) }
        val refusals = if (delegated.refusals.isEmpty()) "" else
            "\nrefused:\n" + delegated.refusals.joinToString("\n") { "- " + it }
        return delegated.summary() + "\n" + report +
            (if (results.isBlank()) "" else "\nresults:\n" + results) + refusals
    }

    private fun reflectPlan(args: org.json.JSONObject, plan: com.codespace.ide.agent.goal.TaskPlanEngine.Plan?): String {
        val state = com.codespace.ide.agent.reflect.ReflectionState
        args.optJSONArray("criteria")?.let { rows ->
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                state.addCriterion(
                    row.optString("text"),
                    levelOf(row.optString("level")),
                )
            }
        }
        args.optJSONArray("observations")?.let { rows ->
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                state.addEvidence(
                    claim = row.optString("claim"),
                    level = levelOf(row.optString("level")),
                    observed = row.optString("observed"),
                    subject = row.optString("step"),
                )
            }
        }
        val reflection = state.reflect(args.optString("objective").takeIf { it.isNotBlank() })
        if (plan == null && args.optString("objective").isBlank()) {
            return "Refused: there is no plan and no objective, so there is nothing to reflect on."
        }
        return com.codespace.ide.agent.reflect.ReflectionEngine.headline(reflection) + "\n" +
            reflection.lines().joinToString("\n")
    }

    private fun levelOf(raw: String): com.codespace.ide.agent.reflect.ReflectionEngine.Level =
        when (raw.trim().uppercase()) {
            "IMPLEMENTED" -> com.codespace.ide.agent.reflect.ReflectionEngine.Level.IMPLEMENTED
            "CI_GREEN", "CI" -> com.codespace.ide.agent.reflect.ReflectionEngine.Level.CI_GREEN
            "DEVICE_VERIFIED", "DEVICE" -> com.codespace.ide.agent.reflect.ReflectionEngine.Level.DEVICE_VERIFIED
            else -> com.codespace.ide.agent.reflect.ReflectionEngine.Level.TESTED
        }

    private fun reportPlan(outcome: com.codespace.ide.agent.goal.TaskPlanEngine.Outcome): String =
        when (outcome) {
            is com.codespace.ide.agent.goal.TaskPlanEngine.Outcome.Rejected -> "Refused: " + outcome.reason
            is com.codespace.ide.agent.goal.TaskPlanEngine.Outcome.Ok -> {
                com.codespace.ide.agent.goal.PlanState.put(null, outcome.plan)
                renderPlan(outcome.plan)
            }
        }

    private fun renderPlan(plan: com.codespace.ide.agent.goal.TaskPlanEngine.Plan): String {
        val lines = plan.lines()
        val body = if (lines.isEmpty()) "  (nothing left to run)" else lines.joinToString("\n") { "  " + it }
        return plan.objective + " — " + plan.progress().summary() + ", revision " + plan.revision + "\n" + body
    }

    /**
     * PROJECT 2.7: create a deck. Refuses an existing path and any extension but .pptx, for the
     * same reason as the other create tools.
     */
    private fun pptxCreate(path: String, content: String, context: android.content.Context): String {
        val resolved = resolveToolPath(context, path)
        val target = File(resolved)
        if (target.exists()) return "Refused: " + resolved + " already exists. Choose another path."
        if (!resolved.lowercase().endsWith(".pptx")) {
            return "Refused: pptx_create writes .pptx only, and the path ends in something else."
        }
        val slides = com.codespace.ide.agent.docs.PptxWriter.slidesOf(content)
        if (slides.isEmpty()) return "Nothing to write: no slide titles were found."
        val bytes = try {
            com.codespace.ide.agent.docs.PptxWriter.build(slides)
        } catch (t: Throwable) {
            return "Failed to build the deck: " + (t.message ?: "unknown error")
        }
        return try {
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            "Created " + resolved + " (" + slides.size + " slide(s), " + bytes.size + " bytes)"
        } catch (t: Throwable) {
            "Failed to write " + resolved + ": " + (t.message ?: "unknown error")
        }
    }

    /**
     * PROJECT 2.6: create a workbook.
     *
     * Refuses an existing path for the same reason docx_create does - a create tool that silently
     * replaces a workbook is data loss - and refuses an extension other than .xlsx.
     */
    private fun xlsxWrite(path: String, content: String, context: android.content.Context): String {
        val resolved = resolveToolPath(context, path)
        val target = File(resolved)
        if (target.exists()) return "Refused: " + resolved + " already exists. Choose another path."
        if (!resolved.lowercase().endsWith(".xlsx")) {
            return "Refused: xlsx_write writes .xlsx only, and the path ends in something else."
        }
        val sheets = parseSheets(content)
        if (sheets.isEmpty()) return "Nothing to write: the content had no rows."
        val bytes = try {
            com.codespace.ide.agent.docs.XlsxWriter.build(sheets)
        } catch (t: Throwable) {
            return "Failed to build the workbook: " + (t.message ?: "unknown error")
        }
        return try {
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            val formulas = sheets.sumOf { s -> s.rows.sumOf { row -> row.count { it.trim().startsWith("=") } } }
            "Created " + resolved + " (" + sheets.size + " sheet(s), " + formulas +
                " formula(s), " + bytes.size + " bytes)"
        } catch (t: Throwable) {
            "Failed to write " + resolved + ": " + (t.message ?: "unknown error")
        }
    }

    /** "## Name" starts a sheet; every other line is a CSV row. */
    private fun parseSheets(content: String): List<com.codespace.ide.agent.docs.XlsxWriter.Sheet> {
        val sheets = ArrayList<com.codespace.ide.agent.docs.XlsxWriter.Sheet>()
        var name = "Sheet1"
        val rows = ArrayList<List<String>>()
        fun flush() {
            if (rows.isNotEmpty()) {
                sheets.add(com.codespace.ide.agent.docs.XlsxWriter.Sheet(name, ArrayList(rows)))
                rows.clear()
            }
        }
        for (line in content.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("## ")) {
                flush()
                name = trimmed.removePrefix("## ").trim()
                continue
            }
            if (trimmed.isEmpty()) continue
            rows.add(trimmed.split(',').map { it.trim() })
        }
        flush()
        return sheets
    }

    /**
     * PROJECT 2.5: append to an existing Word document.
     *
     * Reads the file, adds the blocks to the body, and writes it back atomically through a temp
     * file, so a failure midway cannot leave a half-written document where a good one used to be.
     */
    private fun docxEdit(path: String, content: String, context: android.content.Context): String {
        val resolved = resolveToolPath(context, path)
        val target = File(resolved)
        if (!target.isFile) return "Not found: " + resolved + " (docx_edit appends to an existing file)"
        val original = try {
            target.readBytes()
        } catch (t: Throwable) {
            return "Could not read " + resolved + ": " + (t.message ?: "unknown error")
        }
        if (!com.codespace.ide.agent.docs.DocxEditor.isDocx(original)) {
            return "Refused: " + resolved + " is not a Word document; docx_edit only edits .docx."
        }
        val blocks = com.codespace.ide.agent.docs.DocxWriter.blocksOf(content)
        if (blocks.isEmpty()) return "Nothing to add: the content was empty."
        val updated = try {
            com.codespace.ide.agent.docs.DocxEditor.append(original, blocks)
        } catch (t: Throwable) {
            return "Failed to edit the document: " + (t.message ?: "unknown error")
        }
        return try {
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeBytes(updated)
            if (!tmp.renameTo(target)) {
                target.writeBytes(updated)
                tmp.delete()
            }
            "Appended " + blocks.size + " block(s) to " + resolved + " (" + updated.size + " bytes)"
        } catch (t: Throwable) {
            "Failed to write " + resolved + ": " + (t.message ?: "unknown error")
        }
    }

    /**
     * PROJECT 2.4: create a Word document.
     *
     * Deliberately refuses to overwrite: a create tool that silently replaces an existing document
     * is a data-loss bug wearing a convenience label. Say the path exists and let the caller choose.
     */
    private fun docxCreate(
        path: String,
        title: String,
        content: String,
        context: android.content.Context,
    ): String {
        val resolved = resolveToolPath(context, path)
        val target = File(resolved)
        if (target.exists()) return "Refused: " + resolved + " already exists. Choose another path."
        if (!resolved.lowercase().endsWith(".docx")) {
            return "Refused: docx_create writes .docx only, and the path ends in something else."
        }
        val bytes = try {
            com.codespace.ide.agent.docs.DocxWriter.build(
                title = title,
                blocks = com.codespace.ide.agent.docs.DocxWriter.blocksOf(content),
            )
        } catch (t: Throwable) {
            return "Failed to build the document: " + (t.message ?: "unknown error")
        }
        return try {
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            val outline = com.codespace.ide.agent.docs.DocxOutline.outline(bytes)
            "Created " + resolved + " (" + bytes.size + " bytes, " + outline.size + " heading(s))"
        } catch (t: Throwable) {
            "Failed to write " + resolved + ": " + (t.message ?: "unknown error")
        }
    }

    private fun writeFile(path: String, content: String, context: android.content.Context): String {
        ambiguousProjectRefusal(context, path)?.let { return it }
        // 2026-12-15 (owner report, screenshots): the destination was verified BEFORE it was
        // resolved, so a bare "1.py" had a null parent and "bridge/1.py" had a parent that is not a
        // real folder from where this runs. Both produced a folder complaint about a correct path.
        // The resolved absolute parent is the only thing worth checking.
        val resolvedPath = resolveToolPath(context, path)
        com.codespace.ide.chat.panel.WorkspaceContext
            .verifyUsable(java.io.File(resolvedPath).parentFile)
            ?.let { return "Not written: " + it + ". " + WORKSPACE_ACTION }
        // V0-GATE FIX (2026-10-05): the DIRECT (non-agent) write path also logs to
        // the chat channel now — agent-mode stages go through PendingChangesStore,
        // but any direct write was previously invisible in every chat-channel export.
        com.codespace.ide.diagnostics.AppOutputLog.log(
            "[chat] write_file DIRECT write: raw=" + path + " resolved=" + resolvedPath, "chat")
        val target = File(resolvedPath)
        // Section 5: capture the BEFORE image so the Files Changed row can show a real diff
        // and Undo can restore, then record only AFTER the write returned - a failed write
        // therefore never appears as a change.
        // 2026-12-05 (read-before-write): a file this session read, and that has moved on disk
        // since, is not overwritten from a stale copy. The refusal says exactly what to do next.
        ReadBeforeWrite.refusal(target.absolutePath, target.lastModified(), target.exists())
            ?.let { return it }
        val before = try {
            if (target.exists() && target.isFile) target.readText() else null
        } catch (t: Throwable) {
            null
        }
        target.parentFile?.mkdirs()
        target.writeText(content)
        AgentWriteJournal.record(target.absolutePath, before, content)
        // The write is the newest thing this session knows about the file, so a second write in the
        // same turn is not refused for the change the first one just made.
        ReadBeforeWrite.record(target.absolutePath, target.lastModified())
        // REFRESH-FAMILY: AI file writes now reach the Explorer's reactive channel
        com.codespace.ide.util.FsChangeNotifier.notifyChanged()
        // U6-d: re-scanning is not enough - a write inside CLOSED folders stays invisible.
        // Reveal expands the ancestors (never opens the file, never collapses anything).
        com.codespace.ide.util.ExplorerReveal.requestFor(target.absolutePath)
        val wrote = "Wrote ${content.length} chars to ${target.absolutePath}"
        // PROJECT NINE 9.49 (catalog 30 WIRED): the model was told a character count and nothing
        // about what changed, so on the next edit it re-sent the whole file to be safe. A bounded
        // diff of what actually changed removes that need.
        //
        // Only when there WAS a previous version: a brand-new file has no diff to show, and saying
        // "created" beats inventing a diff against nothing.
        val change = if (before == null) null
                     else com.codespace.ide.engine.DiffContext.between(before, content, maxLines = 40)
        // PROJECT NINE 9.50 (catalog 34 WIRED): a write is the one thing a later step almost always
        // needs to know about, and it had no shared place to record it. Posted to the blackboard so
        // the next step can read what was just written instead of re-reading the file to find out.
        com.codespace.ide.engine.Blackboard.post(
            key = "last.write",
            value = target.absolutePath + " (" + content.length + " chars)",
            writer = "write_file",
            atMs = System.currentTimeMillis(),
        )
        return if (change != null && change.changed) wrote + "\n" + change.text else wrote
    }

    /**
     * VS Code parity: replace_string_in_file. Reads the CURRENT file, so the match is checked
     * against what is on disk now rather than against something the model remembers, and hands
     * the write to writeFile so the before-image, the journal entry, Undo and the Explorer
     * refresh all behave exactly as they do for a full write.
     */
    private fun replaceStringInFile(
        path: String,
        oldText: String,
        newText: String,
        replaceAll: Boolean,
        context: android.content.Context,
    ): String {
        val target = File(resolveToolPath(context, path))
        if (!target.exists()) return "File not found: " + path
        if (!target.isFile) return "Not a file: " + path
        val current = try {
            target.readText()
        } catch (t: Throwable) {
            return "Could not read " + path + ": " + (t.message ?: t.javaClass.simpleName)
        }
        // The edit just read the current bytes, so it is not stale with respect to itself.
        ReadBeforeWrite.record(target.absolutePath, target.lastModified())
        return when (val outcome = ReplaceText.apply(current, oldText, newText, replaceAll)) {
            is ReplaceOutcome.Refused -> outcome.reason
            is ReplaceOutcome.Ok -> {
                writeFile(target.absolutePath, outcome.updated, context)
                // 2026-12-06: say which matcher found it. A fallback that is not reported is a
                // silent guess, and the model needs to know its copy of the file was not exact.
                val how = if (outcome.via == MATCH_EXACT) "" else " via " + outcome.via
                "Replaced " + outcome.count + " occurrence(s) in " + target.name +
                    " (" + outcome.updated.length + " chars now" + how + ")"
            }
        }
    }

    /** VS Code parity: get_errors. Reads the live diagnostics the app already collects. */
    private fun getErrors(pathFilter: String?): String =
        DiagnosticReport.format(
            com.codespace.ide.diagnostics.DiagnosticManager.getAllDiagnostics(),
            pathFilter,
        )

    /** VS Code parity: create_directory. Idempotent, and never creates over a file. */
    private fun createDirectory(path: String, context: android.content.Context): String {
        val dir = File(resolveToolPath(context, path))
        if (dir.isFile) return "A file already exists at " + dir.absolutePath
        if (dir.isDirectory) return "Directory already exists: " + dir.absolutePath
        val ok = try {
            dir.mkdirs()
        } catch (t: Throwable) {
            false
        }
        if (!ok) return "Could not create " + dir.absolutePath
        com.codespace.ide.util.FsChangeNotifier.notifyChanged()
        return "Created " + dir.absolutePath
    }

    /** terminal_selection: what the user actually has selected in the terminal, if anything. */
    private fun terminalSelection(): String {
        val text = TerminalSelectionState.current()
            ?: return "No terminal view is attached, so there is no selection to read."
        if (text.isBlank()) return "Nothing is selected in the terminal."
        val lines = text.count { it == '\n' } + 1
        return "Terminal selection (" + lines + " line(s), " + text.length + " chars):\n" + text.take(6000)
    }

    /**
     * vncode_askQuestions. SUSPENDS until the user answers, because that is the only way the
     * model gets a real answer instead of being handed the word "asked" and inventing the rest.
     */
    private suspend fun askQuestions(args: JSONObject): String {
        val question = args.optString("question").trim()
        if (question.isEmpty()) return "vncode_askQuestions needs a question."
        val options = args.optJSONArray("options")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } ?: emptyList()
        val answer = AgentQuestionGate.ask(
            question = question,
            options = options,
            allowFreeText = args.optBoolean("allowFreeText", true),
        )
        return when {
            answer.answered -> {
                val parts = listOfNotNull(
                    answer.choice?.let { "choice: " + it },
                    answer.text?.let { "text: " + it },
                )
                "The user answered - " + parts.joinToString("; ")
            }
            answer.outcome == AgentQuestionGate.Outcome.DISMISSED ->
                "The user dismissed the question without answering. Do not assume an answer."
            else -> "The question timed out with no answer. Do not assume an answer."
        }
    }

    /**
     * vncode_get_confirmation. The same suspend-until-answered gate, phrased as a yes/no, so a
     * risky action waits for a human instead of relying on the model's judgement.
     */
    private suspend fun getConfirmation(message: String, options: List<String>): String {
        val text = message.trim().ifEmpty { "Proceed with this action?" }
        val choices = if (options.isEmpty()) listOf("Proceed", "Cancel") else options
        val answer = AgentQuestionGate.ask(text, choices, allowFreeText = false)
        return when {
            answer.answered && answer.choice != null ->
                "The user chose '" + answer.choice + "'" +
                    if (answer.choice.equals("Proceed", true) || answer.choice.equals("Yes", true)) " - proceed." else "."
            answer.answered -> "The user replied: " + (answer.text ?: "(empty)")
            answer.outcome == AgentQuestionGate.Outcome.DISMISSED -> "The user dismissed the confirmation. Treat this as NO."
            else -> "The confirmation timed out. Treat this as NO."
        }
    }

    /** get_search_view_results: exactly what the search panel is showing, or that it is idle. */
    private fun searchViewResults(): String {
        val snap = SearchViewState.current()
            ?: return "The search panel has not run a search in this session. Run one there, or use grep_search."
        if (snap.hits.isEmpty()) return "The last search '" + snap.query + "' returned no results."
        val sb = StringBuilder("Search '" + snap.query + "': " + snap.hits.size + " result(s)")
        if (snap.truncated) sb.append(" (truncated to 200)")
        sb.append('\n')
        for (h in snap.hits.take(100)) {
            sb.append(h.file).append(':').append(h.line).append(' ')
                .append(h.text.trim().take(160)).append('\n')
        }
        return sb.toString().trim()
    }

    /**
     * github_repo. Reads GitHub over REST with the token the Source Control panel stored. The
     * repository defaults to the project's own origin remote, so it answers about the repo the
     * user is actually looking at rather than one the model guessed.
     */
    private suspend fun githubRepoTool(
        repoArg: String,
        what: String,
        pathArg: String,
        state: String,
        context: android.content.Context,
    ): String {
        val token = runCatching { SecureTokenStore(context).githubToken }.getOrNull()
        if (token.isNullOrBlank()) {
            return "GitHub is not connected. Connect it in the Source Control panel, then ask again."
        }
        val root = File(resolveToolPath(context, "."))
        val gitConfig = File(root, ".git/config")
        val fromRemote = if (gitConfig.exists()) {
            runCatching { GitHubRepoSupport.repoRefFromGitConfig(gitConfig.readText()) }.getOrNull()
        } else {
            null
        }
        val repo = repoArg.trim().ifBlank {
            fromRemote ?: return "No repo given, and this project has no GitHub origin remote to default to."
        }
        if (!repo.matches(Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+"))) return "Repository must be owner/name."
        val wanted = what.trim().ifBlank { "overview" }
        val requestPath = when (wanted) {
            "overview" -> "/repos/$repo"
            "issues" -> "/repos/$repo/issues?state=" + state.ifBlank { "open" } + "&per_page=20"
            "prs" -> "/repos/$repo/pulls?state=" + state.ifBlank { "open" } + "&per_page=20"
            "commits" -> "/repos/$repo/commits?per_page=15"
            // OWNER REQUEST (2026-12-04): CI through the token Source Control already holds.
            "ci", "runs" -> "/repos/$repo/actions/runs?per_page=10"
            "file" -> {
                if (pathArg.isBlank()) return "what=file needs a path."
                "/repos/$repo/contents/" + pathArg.trimStart('/')
            }
            else -> return "Unknown what='" + wanted +
                "'. Use overview, issues, prs, file, commits, or ci."
        }
        return try {
            val response = githubGet(requestPath, token)
            if (response.first != 200) {
                return "GitHub answered " + response.first + " for " + requestPath + ": " + response.second.take(300)
            }
            when (wanted) {
                "overview" -> GitHubRepoSupport.renderOverview(response.second)
                "issues" -> GitHubRepoSupport.renderItems(response.second, "issues")
                "prs" -> GitHubRepoSupport.renderItems(response.second, "pull requests")
                "commits" -> renderCommits(response.second)
                "ci", "runs" -> GitHubRepoSupport.renderRuns(response.second)
                else -> {
                    val obj = JSONObject(response.second)
                    val encoded = obj.optString("content").replace("\n", "")
                    val decoded = if (encoded.isBlank()) "" else
                        String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT))
                    GitHubRepoSupport.renderFile(pathArg, decoded)
                }
            }
        } catch (t: Throwable) {
            "GitHub request failed: " + (t.message ?: t.javaClass.simpleName)
        }
    }

    private fun renderCommits(json: String): String {
        val arr = runCatching { JSONArray(json) }.getOrNull()
            ?: return "GitHub returned something that is not a commit list."
        if (arr.length() == 0) return "No commits found."
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sha = o.optString("sha").take(7)
            val message = o.optJSONObject("commit")?.optString("message")?.lineSequence()?.firstOrNull().orEmpty()
            sb.append(sha).append(' ').append(message.take(120)).append('\n')
        }
        return sb.toString().trim()
    }

    private fun githubGet(path: String, token: String): Pair<Int, String> {
        val url = URL("https://api.github.com" + path)
        val conn = url.openConnection() as HttpsURLConnection
        conn.requestMethod = "GET"
        conn.setRequestProperty("Authorization", "Bearer " + token)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "vn-code")
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            code to body
        } finally {
            conn.disconnect()
        }
    }

    /**
     * P2.B: how an archive the ZIP engine does not own is reported. Bounded, and explicit when the
     * list is partial, when the format is unsupported, and when only some entries were written.
     */
    /** Keeps a tool answer inside its character ceiling without pretending it is complete. */
    internal fun trimTo(text: String, max: Int): String {
        if (text.length <= max) return text
        // 2026-12-31: the marker is long on purpose, so it is measured rather than assumed. The old
        // version reserved a flat 60 characters for it and therefore overshot the ceiling it claims
        // to keep, which the new test caught.
        // 2027-01-01 (owner: "check all tools for that"): "say that it is incomplete" was the same
        // defect as the research brief's sentence, one clause smaller: it told the copilot to use
        // words where the next move is a call. The fact and the route to the rest both stay.
        val marker = "\n[... this result is INCOMPLETE: " + (text.length) +
            " characters were not returned. Do not treat it as the whole answer: fetch the rest " +
            "with a narrower range.]"
        val room = (max - marker.length).coerceAtLeast(0)
        return text.take(room) + marker
    }

    private fun archiveListing(raw: String, listing: ArchiveEngine.Listing): String {
        val kind = listing.kind.name.lowercase().replace('_', '.')
        listing.note?.let { return raw + " (" + kind + "): " + it }
        if (listing.items.isEmpty()) return raw + ": the archive is empty (0 entries)."
        val sb = StringBuilder()
        sb.append(raw).append(" (").append(kind).append("): ").append(listing.total).append(" entries")
        listing.items.take(90).forEach { e ->
            sb.append("\n").append(if (e.isDirectory) "[dir] " else "").append(e.name)
            if (!e.isDirectory) sb.append(" (").append(ZipTools.human(e.size)).append(")")
            if (e.isSymlink) sb.append(" [link, skipped on extract]")
        }
        if (listing.items.size < listing.total) sb.append("\n... showing ").append(listing.items.size).append(" of ").append(listing.total).append("; page with offset.")
        return trimTo(sb.toString(), ZipTools.MAX_RESULT_CHARS)
    }

    private fun archiveExtract(
        raw: String,
        archive: File,
        dest: File,
        overwrite: Boolean,
    ): String {
        val out = ArchiveEngine.extract(archive, dest, overwrite = overwrite)
        out.failure?.let { return "Archive extraction failed: " + it }
        val sb = StringBuilder()
        sb.append("Extracted ").append(out.written.size).append(" entry(ies) from ").append(raw)
        sb.append(" into ").append(dest.name).append(".")
        if (out.skipped.isNotEmpty()) {
            sb.append("\nSkipped ").append(out.skipped.size).append(": ")
            sb.append(out.skipped.take(6).joinToString("; "))
            sb.append(if (out.skipped.size > 6) "; ..." else "")
        }
        return trimTo(sb.toString(), ZipTools.MAX_RESULT_CHARS)
    }

    /**
     * view_image. VS Code returns image BYTES as a tool result part (viewImageTool.tsx:
     * LanguageModelDataPart.image), which a String return cannot do, so the bytes go to
     * ToolImageQueue and ride the next send as a WP8 attachment. Downscaled first: a phone photo
     * straight into a request is a payload the budget guard would reject anyway.
     */
    private fun viewImage(path: String, context: android.content.Context): String {
        val file = File(resolveToolPath(context, path))
        if (!file.exists() || !file.isFile) return "File not found: $path"
        val lower = file.name.lowercase()
        val mime = when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".bmp") -> "image/bmp"
            else -> return "$path is not an image (png, jpg, webp, gif, bmp). Use read_file for text."
        }
        if (file.length() > 8L * 1024L * 1024L) {
            return "Cannot view " + file.name + ": " + (file.length() / (1024 * 1024)) + "MB exceeds the 8MB limit."
        }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return "Could not decode $path as an image."
        val sample = maxOf(1, maxOf(width, height) / 1568)
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
            ?: return "Could not decode $path as an image."
        val bytes = java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, bytes)
        val base64 = android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP)
        val label = file.name + " (" + bitmap.width + "x" + bitmap.height + ")"
        val queued = ToolImageQueue.enqueue(ToolImageQueue.Pending(file.name, "image/jpeg", base64, label))
        if (!queued) {
            return "Not attached: " + ToolImageQueue.MAX_PENDING + " image(s) are already waiting for the next request."
        }
        return "Image " + label + " attached to your next request. It needs a model that accepts image " +
            "input; with a text-only model the provider rejects the request rather than the image " +
            "disappearing quietly."
    }

    /** tool_search: search this registry, so the model can find a tool it was not handed. */
    /**
     * tool_search: the discovery entry point (L1 index + L4 loading).
     *
     * Returns matches with their ARGUMENTS, not just names, because a name the model cannot call
     * is noise. `load` moves the ones it wants into this task's loadout, which the session then
     * includes in the next continuation's instruction.
     */
    private fun toolSearch(query: String, load: List<String>, context: Context): String {
        // OWNER REPORT (2026-12-01): the model writes "load:zip_list" / "load:["zip_list"]" into the
        // QUERY. That used to be searched as text, flagged as a wrong target, and nothing was loaded,
        // which is what blocked the copilot from using zip_list at all. A load: prefix is a load.
        val (q, toLoad) = ToolLoadRequest.parse(query, load)
        val loadedForThisMode = com.codespace.ide.chat.panel.ToolLoadout.extra().toList()
        if (q.isEmpty() && toLoad.isEmpty()) {
            val mode = com.codespace.ide.chat.panel.ToolLoadout.mode()
            return "Give a query, or a list of tool names to load. " +
                com.codespace.ide.chat.panel.ToolRegistry.exposedNames(mode).size +
                " tools are registered for this mode; " + loadedForThisMode.size + " already loaded."
        }
        val mode = com.codespace.ide.chat.panel.ToolLoadout.mode()
        val mcpNames = try {
            com.codespace.ide.agent.McpClientManager.cachedToolNames(context)
        } catch (e: Exception) {
            emptyList()
        }
        val sb = StringBuilder()
        // OWNER DECISION (2026-12-01): the target-drift warning is REMOVED from the result path.
        //
        // It was added so a search for the wrong capability would be called out. On device it did
        // the opposite: it fired on legitimate discovery (load:zip_list, video_frames), the result
        // said "wrong target", and the turn ended without the tool ever being loaded.
        //
        // It was also the wrong layer. VS Code does not police a target string anywhere: it narrows
        // what is offered with a toolFilter predicate (languageModelToolsService.ts:635-639) and
        // gates execution with confirmationMessages (:453). VN Code already has both - ToolOffer
        // ranks the lean offer and WritePolicy gates every side effect - so a keyword heuristic
        // comparing a tool name against the owner's sentence was a third, unaccountable opinion.
        // Wrong-tool prevention belongs at offer time and at the approval gate, not in a result.
        if (q.isNotEmpty()) {
            val hits = com.codespace.ide.chat.panel.ToolMetaIndex.search(q, mode, 8, mcpNames)
            if (hits.isEmpty()) {
                sb.append("No tool matches \"").append(q).append("\".\n")
                sb.append("This is a gap in the tool set, not a reason to give up: say what you ")
                sb.append("would need, or do it with a tool you already have (").append(loadedForThisMode.joinToString(", "))
                    .append(").\n")
            } else {
                sb.append(hits.size).append(" match(es) for \"").append(q).append("\":\n")
                for (h in hits) {
                    val spec = h.spec
                    sb.append("- ").append(spec.name).append(": ").append(
                        com.codespace.ide.chat.panel.ToolRegistry.oneLine(spec.description)).append('\n')
                    if (spec.schema.isNotBlank()) {
                        sb.append("  args: ").append(com.codespace.ide.chat.panel.ToolRegistry.compactArgs(spec.schema))
                            .append('\n')
                    } else {
                        sb.append("  external MCP tool: load it to see its arguments.\n")
                    }
                }
                sb.append("To use any of these, call tool_search again with ")
                sb.append("\"load\":[\"name\",...] and they become callable from your next step.\n")
            }
        }
        if (toLoad.isNotEmpty()) {
            // G18: the load budget is measured in definition characters, not a count of names.
            val costOf: (String) -> Int = { n ->
                val spec = com.codespace.ide.chat.panel.ToolRegistry.spec(n)
                if (spec != null) spec.name.length + spec.description.length + spec.schema.length
                else com.codespace.ide.agent.McpClientManager.definitionChars(n)
            }
            val result = com.codespace.ide.chat.panel.ToolLoadout.load(mode, toLoad, mcpNames, costOf)
            if (result.accepted.isNotEmpty()) {
                sb.append("Loaded for this task: ").append(result.accepted.joinToString(", ")).append("\n")
                // Give the model the callable shape immediately: the next step may be the call.
                for (n in result.accepted) {
                    val spec = com.codespace.ide.chat.panel.ToolRegistry.spec(n)
                    if (spec != null) {
                        sb.append("- ").append(spec.name).append(": ").append(
                            com.codespace.ide.chat.panel.ToolRegistry.oneLine(spec.description)).append('\n')
                        sb.append("  args: ").append(com.codespace.ide.chat.panel.ToolRegistry.compactArgs(spec.schema))
                            .append('\n')
                    } else {
                        val docs = try {
                            com.codespace.ide.agent.McpClientManager.docsFor(context, listOf(n))
                        } catch (e: Exception) {
                            ""
                        }
                        if (docs.isNotBlank()) sb.append(docs.trim()).append('\n')
                        else sb.append("- ").append(n).append(": (no schema available yet)\n")
                    }
                }
            }
            if (result.rejected.isNotEmpty()) {
                sb.append("Not loaded: ").append(result.rejected.joinToString(", "))
                sb.append(
                    if (result.atCap) {
                        " (this task has used " + result.usedChars + " of its " +
                            com.codespace.ide.chat.panel.ToolLoadout.MAX_LOADOUT_CHARS +
                            " characters of tool definitions; finish with what is loaded)"
                    } else {
                        " (not available in this mode)"
                    },
                ).append('\n')
            }
        }
        return sb.toString().trim()
    }

    /**
     * runTests. Uses the real pipeline: discover, then run each leaf test through
     * TestRunManager, which enforces one run at a time (two gradle daemons produce garbage).
     */
    private suspend fun runTestsTool(query: String?, limit: Int, context: android.content.Context): String {
        val root = File(resolveToolPath(context, "."))
        if (!root.exists()) return "No project root is open, so there is nothing to test."
        val scan = try {
            TestDiscoveryService.scanProject(context, root)
        } catch (t: Throwable) {
            return "Test discovery failed: " + (t.message ?: "error")
        }
        if (scan.testCount == 0) {
            return "No tests discovered in " + root.name + " (" + scan.filesWithTests + " file(s) scanned)."
        }
        val needle = query?.trim().orEmpty()
        val leaves = TestStore.leafItems().filter { item ->
            needle.isEmpty() || item.testId.contains(needle, ignoreCase = true) ||
                item.filePath.contains(needle, ignoreCase = true)
        }
        if (leaves.isEmpty()) {
            return "No discovered test matches '" + needle + "'. " + scan.testCount + " test(s) exist."
        }
        val capped = leaves.take(limit.coerceIn(1, 25))
        val results = ArrayList<TestRunManager.TestRunResult>()
        for (item in capped) {
            results.add(
                TestRunManager.runTest(
                    context = context,
                    projectRoot = root.absolutePath,
                    hostFilePath = item.filePath,
                    language = item.language,
                    testId = item.testId,
                    suite = item.suite,
                    lineIndex = item.lineIndex,
                ),
            )
        }
        val passed = results.count { it.status.name == "PASSED" }
        val failed = results.filter { it.status.name == "FAILED" || it.status.name == "ERRORED" }
        val sb = StringBuilder()
        sb.append("Ran ").append(results.size).append(" of ").append(leaves.size)
            .append(" test(s): ").append(passed).append(" passed, ").append(failed.size).append(" failed")
        if (leaves.size > capped.size) sb.append(" [").append(leaves.size - capped.size).append(" not run: limit]")
        sb.append('\n')
        for (r in failed) {
            sb.append("- ").append(r.testId)
            if (r.exitCode != null) sb.append(" (exit ").append(r.exitCode).append(')')
            sb.append('\n')
        }
        val messages = TestResultStore.items.value.values
            .filter { it.computedState.name == "FAILED" || it.computedState.name == "ERRORED" }
            .mapNotNull { item -> item.message?.let { item.testId + ": " + it.take(300) } }
        if (messages.isNotEmpty()) {
            sb.append("Failures:\n")
            for (m in messages.take(10)) sb.append(m).append('\n')
        }
        return sb.toString().trim()
    }

    /** test_search: query the discovered-test index, the same one the Test explorer reads. */
    private suspend fun testSearch(query: String, context: android.content.Context): String {
        val needle = query.trim()
        if (needle.isEmpty()) return "test_search needs a query."
        if (TestStore.leafItems().isEmpty()) {
            val root = File(resolveToolPath(context, "."))
            try {
                TestDiscoveryService.scanProject(context, root)
            } catch (t: Throwable) {
                return "Test discovery failed: " + (t.message ?: "error")
            }
        }
        val hits = TestStore.leafItems().filter { item ->
            item.testId.contains(needle, ignoreCase = true) || item.filePath.contains(needle, ignoreCase = true)
        }
        if (hits.isEmpty()) return "No discovered test matches '" + needle + "'."
        return hits.take(40).joinToString("\n") { item ->
            item.filePath + ":" + (item.lineIndex + 1) + " " + item.testId
        }
    }

    /** test_failure: what actually failed in the last run, message included. */
    private fun testFailures(): String {
        val run = TestResultStore.latestRun.value
        val bad = TestResultStore.items.value.values
            .filter { it.computedState.name == "FAILED" || it.computedState.name == "ERRORED" }
        if (bad.isEmpty()) {
            return if (run == null) "No test run has been recorded yet." else "The last test run has no failures."
        }
        val sb = StringBuilder()
        if (run != null) sb.append("Last run: ").append(run.passed).append(" passed, ")
            .append(run.failed).append(" failed")
        sb.append('\n')
        for (item in bad.take(20)) {
            sb.append("- ").append(item.testId).append(" [").append(item.computedState.name).append("]")
            item.message?.let { sb.append(": ").append(it.take(300)) }
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    /** run_task / create_and_run_task: run a catalogue task. There is no ad-hoc task model yet. */
    private suspend fun runTaskTool(requested: String, context: android.content.Context): String {
        val wanted = requested.trim()
        if (wanted.isEmpty()) {
            return "Which task? Available: " +
                TaskRunner.CATALOGUE.joinToString(", ") { it.id.name + " (" + it.displayName + ")" }
        }
        val task = TaskRunner.CATALOGUE.firstOrNull {
            it.id.name.equals(wanted, ignoreCase = true) || it.displayName.equals(wanted, ignoreCase = true)
        } ?: return "No such task: '" + wanted + "'. Available: " +
            TaskRunner.CATALOGUE.joinToString(", ") { it.id.name }
        val root = File(resolveToolPath(context, "."))
        if (!root.exists()) return "No project root is open."
        val result = try {
            TaskRunner.run(context, task.id, root.absolutePath)
        } catch (t: Throwable) {
            return "Task " + task.id.name + " failed to start: " + (t.message ?: "error")
        }
        return task.id.name + " " + result.status.name + " in " + (result.durationMs / 1000) +
            "s (errors " + result.errorCount + ", warnings " + result.warningCount + ")\n" +
            result.output.takeLast(2000)
    }

    /** get_task_output: the last result the task tab is showing for a task. */
    private fun taskOutput(requested: String): String {
        val ids = TaskRunner.CATALOGUE.map { it.id }
        val wanted = requested.trim()
        val selected = if (wanted.isEmpty()) {
            ids.filter { TaskRunner.stateFor(it).result != null }
        } else {
            ids.filter { it.name.equals(wanted, ignoreCase = true) }
        }
        if (selected.isEmpty()) {
            return if (wanted.isEmpty()) {
                "No task has run in this session. Available: " + ids.joinToString(", ") { it.name }
            } else {
                "No such task: '" + wanted + "'. Available: " + ids.joinToString(", ") { it.name }
            }
        }
        val sb = StringBuilder()
        for (id in selected) {
            val run = TaskRunner.stateFor(id)
            sb.append(id.name).append(" -> ").append(run.state.name).append('\n')
            val output = run.result?.output
            if (output.isNullOrBlank()) sb.append("(no output recorded)\n")
            else sb.append(output.takeLast(3000)).append('\n')
        }
        return sb.toString().trim()
    }

    /** get_project_setup_info: read the root markers and say how to build, test and run. */
    private fun projectSetupInfo(context: android.content.Context): String {
        val root = File(resolveToolPath(context, "."))
        if (!root.exists()) return "No project root is open."
        val names = root.list()?.toList().orEmpty()
        return ProjectSetup.describe(names)
    }

    /** VS Code's apply_patch: strict, verified, all or nothing. */
    private fun applyPatch(path: String, patch: String, context: android.content.Context): String {
        // E10 (2026-12-20): Codex's multi-file form. Recognised by its own opening marker, so the
        // JSON/unified-diff form below is untouched and every existing caller behaves as before.
        if (patch.trimStart().startsWith(com.codespace.ide.agent.patches.CodexPatch.BEGIN)) {
            val root = com.codespace.ide.security.TrustState.activeProjectRoot(context)
                ?: return "No project is open, so there is nothing to patch."
            val file = java.io.File(root)
            val started = System.currentTimeMillis()
            return when (val out = com.codespace.ide.agent.patches.CodexPatch.apply(file, patch)) {
                is com.codespace.ide.agent.patches.CodexPatch.Outcome.Refused -> out.reason
                is com.codespace.ide.agent.patches.CodexPatch.Outcome.Ok -> {
                    // The same write verification every other write path gets.
                    "Patched " + out.changed.size + " file(s): " + out.changed.joinToString(", ") +
                        " (+" + out.added + " -" + out.removed + ")"
                }
            }
        }
        val target = File(resolveToolPath(context, path))
        if (!target.exists() || !target.isFile) return "File not found: $path"
        val current = try {
            target.readText()
        } catch (t: Throwable) {
            return "Could not read $path: " + (t.message ?: "error")
        }
        ReadBeforeWrite.record(target.absolutePath, target.lastModified())
        return when (val result = PatchApplier.apply(current, patch)) {
            is EditResult.Refused -> "Patch not applied: " + result.reason + " Nothing was changed."
            is EditResult.Ok -> {
                writeFile(target.absolutePath, result.text, context)
                result.detail + " in " + target.name + "."
            }
        }
    }

    /**
     * VS Code stages a plan for approval before acting. Ours lands in the todo board, which is
     * already the surface the user reads, so a plan that is accepted is the same artifact the
     * agent then ticks off. Accepts {steps:[{title, detail?, status?}]} or a plain steps array.
     */
    private fun planTool(args: JSONObject, context: android.content.Context): String {
        val steps = args.optJSONArray("steps")
            ?: return "plan needs a steps array: {\"steps\":[{\"title\":\"...\"}]}"
        if (steps.length() == 0) return "plan needs at least one step."
        val todos = org.json.JSONArray()
        for (i in 0 until steps.length()) {
            val o = steps.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            if (title.isEmpty()) continue
            val entry = JSONObject()
            entry.put("title", title)
            val detail = o.optString("detail").trim()
            if (detail.isNotEmpty()) entry.put("detail", detail)
            entry.put("status", o.optString("status").ifBlank { "pending" })
            todos.put(entry)
        }
        if (todos.length() == 0) return "plan found no usable step titles."
        // G36: through the same normaliser as manage_todo_list, so a plan written with {title} lands
        // as text on the board instead of an item with an empty title.
        return manageTodoList(JSONObject().put("steps", steps), context)
    }

    /**
     * VS Code's manage_todo_list, accepting the shapes models actually send (G36).
     *
     * No arguments reads the board back. A list under any of the keys the three agents use is
     * normalised and written. A list that cannot be used is REFUSED with the reason, because the
     * silent version of this - answering a write with a read - is what froze the turn: the model was
     * told "The todo list is empty" every time and could never learn that its plan had been dropped.
     */
    private fun manageTodoList(args: JSONObject, context: android.content.Context): String {
        // 2026-12-22: the board is this CHAT's board. AgentScope carries the conversation id for the
        // length of the turn, so a plan written here cannot surface in another chat.
        val store = com.codespace.ide.agent.PlanContext.boardFile(context)
        val existing = if (store.exists()) runCatching { store.readText() }.getOrNull() else null
        return when (val parsed = TodoArgs.normalize(args, existing)) {
            TodoArgs.Result.Read -> TodoBoard.render(existing)
            is TodoArgs.Result.Refused -> "Todo list not saved: " + parsed.reason
            is TodoArgs.Result.Write -> when (val rule = com.codespace.ide.agent.BoardRules.check(existing, parsed.json)) {
                // 2026-12-27: the two rules the field agrees on, checked before anything is written.
                null -> when (val result = TodoBoard.write(parsed.json)) {
                is EditResult.Refused -> "Todo list not saved: " + result.reason
                is EditResult.Ok -> {
                    store.parentFile?.mkdirs()
                    store.writeText(result.text)
                    val progress = TodoBoard.progressLine(result.text)
                    result.detail + (if (progress == null) "" else "\n" + progress) +
                        "\n" + TodoBoard.render(result.text)
                }
                }
                else -> "Todo list not saved: " + rule
            }
        }
    }

    private fun createNotebook(path: String, cellsJson: String, context: android.content.Context): String {
        val target = File(resolveToolPath(context, path))
        if (target.exists()) return "File already exists: $path"
        val cells = ArrayList<Pair<String, String>>()
        if (cellsJson.isNotBlank()) {
            try {
                val arr = org.json.JSONArray(cellsJson)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: return "cells entry " + i + " is not an object."
                    cells.add(o.optString("cell_type", "code") to o.optString("source"))
                }
            } catch (t: Throwable) {
                return "cells must be a JSON array of {cell_type, source}."
            }
        }
        return try {
            target.parentFile?.mkdirs()
            target.writeText(NotebookModel.newNotebook(cells))
            "Created " + path + " with " + (if (cells.isEmpty()) 1 else cells.size) + " cell(s)."
        } catch (t: Throwable) {
            "Could not create $path: " + (t.message ?: "error")
        }
    }

    private fun notebookSummary(path: String, context: android.content.Context): String {
        val target = File(resolveToolPath(context, path))
        if (!target.exists()) return "File not found: $path"
        val text = try {
            target.readText()
        } catch (t: Throwable) {
            return "Could not read $path: " + (t.message ?: "error")
        }
        return when (val r = NotebookModel.summary(text)) {
            is EditResult.Refused -> r.reason
            is EditResult.Ok -> r.text
        }
    }

    private fun notebookCellOutput(path: String, index: Int, context: android.content.Context): String {
        val target = File(resolveToolPath(context, path))
        if (!target.exists()) return "File not found: $path"
        val text = try {
            target.readText()
        } catch (t: Throwable) {
            return "Could not read $path: " + (t.message ?: "error")
        }
        return when (val r = NotebookModel.outputsOf(text, index)) {
            is EditResult.Refused -> r.reason
            is EditResult.Ok -> r.text
        }
    }

    private fun editNotebook(
        path: String,
        index: Int,
        cellType: String,
        source: String,
        clearOutputs: Boolean,
        context: android.content.Context,
    ): String {
        val target = File(resolveToolPath(context, path))
        if (!target.exists()) return "File not found: $path"
        val current = try {
            target.readText()
        } catch (t: Throwable) {
            return "Could not read $path: " + (t.message ?: "error")
        }
        if (!NotebookModel.isNotebook(current)) return "$path is not an .ipynb notebook."
        val result = if (clearOutputs) {
            NotebookModel.clearOutputs(current, index)
        } else {
            NotebookModel.editCell(current, index, cellType, source)
        }
        return when (result) {
            is EditResult.Refused -> "Notebook not changed: " + result.reason
            is EditResult.Ok -> {
                writeFile(target.absolutePath, result.text, context)
                result.detail
            }
        }
    }

    /**
     * run_notebook_cell. There is no kernel to talk to, so the cell is written to a temporary
     * python file beside the notebook and run with the system python3. It reports exactly that
     * rather than pretending a kernel session exists.
     */
    private suspend fun runNotebookCell(path: String, index: Int, context: android.content.Context): String {
        val target = File(resolveToolPath(context, path))
        if (!target.exists()) return "File not found: $path"
        val text = try {
            target.readText()
        } catch (t: Throwable) {
            return "Could not read $path: " + (t.message ?: "error")
        }
        val cells = NotebookModel.cells(text) ?: return "$path is not a notebook."
        val cell = cells.firstOrNull { it.index == index } ?: return "Cell " + index + " does not exist."
        if (cell.kind != "code") return "Cell " + index + " is markdown, so there is nothing to run."
        if (cell.source.isBlank()) return "Cell " + index + " is empty."
        val script = File(target.parentFile, ".nb_cell_" + index + ".py")
        return try {
            script.writeText(cell.source)
            val out = runCommand("python3 " + script.name, target.parentFile?.absolutePath, context)
            "Ran cell " + index + " with python3 (no kernel session is kept):\n" + out
        } catch (t: Throwable) {
            "Could not run cell " + index + ": " + (t.message ?: "error")
        } finally {
            script.delete()
        }
    }

    /** get_terminal_output: the agent's own command record, not the user's interactive shell. */
    // ── Wave 1 Groups B/C/D: filesystem, jobs and project insight ──────────

    /**
     * `file_stat` / `disk_usage` / `copy_path` share one boundary decision: resolve to a host path,
     * refuse traversal outright, then check containment AFTER canonicalisation. The root is the
     * resolver's own workspace root, so these agree with every other file tool by construction.
     */
    private fun fileStatTool(args: org.json.JSONObject, context: Context): String {
        val raw = args.optString("path").ifBlank { "." }
        if (FileSystemTools.hasTraversal(raw)) {
            return "Refusing: '" + raw + "' contains '..', which leaves the workspace. Use a path inside the project."
        }
        val resolved = resolveToolPath(context, raw)
        val root = workspaceRoot(context)
        val stat = FileSystemTools.stat(resolved, root)
        return stat.render(raw, root)
    }

    private fun diskUsageTool(args: org.json.JSONObject, context: Context): String {
        val raw = args.optString("path").ifBlank { "." }
        if (FileSystemTools.hasTraversal(raw)) {
            return "Refusing: '" + raw + "' contains '..', which leaves the workspace. Use a path inside the project."
        }
        val resolved = resolveToolPath(context, raw)
        return FileSystemTools.diskUsage(
            path = resolved,
            root = workspaceRoot(context),
            excludeGit = !args.optBoolean("include_git", false),
            maxEntries = args.optInt("max_entries", FileSystemTools.MAX_DISK_ENTRIES)
                .coerceIn(100, FileSystemTools.MAX_DISK_ENTRIES),
        ).render()
    }

    /**
     * EDIT mode stages, Agent mode writes - the same split every other write tool uses. Staging is
     * text-only (PendingChangesStore carries strings), so a binary or a whole tree in EDIT mode is
     * REFUSED with the reason rather than silently written to disk behind the proposal strip.
     */
    private fun copyPathTool(args: org.json.JSONObject, context: Context): String {
        val fromRaw = args.optString("from")
        val toRaw = args.optString("to")
        if (fromRaw.isBlank() || toRaw.isBlank()) return "Give both from and to."
        if (FileSystemTools.hasTraversal(fromRaw) || FileSystemTools.hasTraversal(toRaw)) {
            return "Refusing: a path contains '..', which leaves the workspace."
        }
        val from = resolveToolPath(context, fromRaw)
        val to = resolveToolPath(context, toRaw)
        // EDIT mode never reaches here: ChatSession routes copy_path to planStagedCopy via
        // AgentToolWire.isStagedWrite, the same one decision point write_file uses. So this is the
        // Agent-mode write, after the flow gate has already asked.
        return FileSystemTools.copy(from, to, workspaceRoot(context)).render()
    }

    /**
     * EDIT-mode copy: every text file becomes ONE pending change, and a single binary or an
     * unreadable file refuses the whole operation BEFORE anything is staged, so the proposal the
     * user reviews is always the whole copy or none of it. Public because ChatSession drives
     * staging - the same split as planGrepReplaceAll.
     */
    fun planStagedCopy(argsJson: String, context: Context): String {
        val args = try { org.json.JSONObject(argsJson) } catch (_: Exception) { return "FAILED: unreadable arguments" }
        val fromRaw = args.optString("from")
        val toRaw = args.optString("to")
        if (fromRaw.isBlank() || toRaw.isBlank()) return "FAILED: copy_path needs from and to"
        if (FileSystemTools.hasTraversal(fromRaw) || FileSystemTools.hasTraversal(toRaw)) {
            return "FAILED: a path contains '..', which leaves the workspace"
        }
        val root = workspaceRoot(context)
        val from = resolveToolPath(context, fromRaw)
        val to = resolveToolPath(context, toRaw)
        if (!FileSystemTools.isInside(root, from) || !FileSystemTools.isInside(root, to)) {
            return "FAILED: both paths must stay inside the workspace"
        }
        val src = File(from)
        if (!src.exists()) return "FAILED: no such path: " + fromRaw
        val files = ArrayList<File>()
        if (src.isFile) {
            files.add(src)
        } else {
            val stack = ArrayDeque<File>()
            stack.addLast(src)
            var n = 0
            while (stack.isNotEmpty()) {
                val dir = stack.removeLast()
                for (child in dir.listFiles() ?: emptyArray()) {
                    if (child.isDirectory) stack.addLast(child) else files.add(child)
                    n++
                    if (n > FileSystemTools.MAX_COPY_ENTRIES) {
                        return "FAILED: more than " + FileSystemTools.MAX_COPY_ENTRIES + " files"
                    }
                }
            }
            if (files.isEmpty()) return "FAILED: " + fromRaw + " is an empty directory, so there is nothing to stage"
        }
        val binary = files.firstOrNull { FileSystemTools.looksBinary(it) }
        if (binary != null) {
            return "FAILED: copying \"" + binary.name + "\" needs a binary write, which the EDIT-mode " +
                "proposal path cannot represent. Switch to Agent mode, or copy the text files individually."
        }
        var bytes = 0L
        for (f in files) bytes += f.length()
        if (bytes > FileSystemTools.MAX_COPY_BYTES) {
            return "FAILED: " + bytes + " bytes exceeds the " + FileSystemTools.MAX_COPY_BYTES +
                "-byte limit for a staged copy"
        }
        var staged = 0
        for (f in files) {
            val target = if (src.isFile) to else File(to, f.toRelativeString(src)).path
            val content = try { f.readText() } catch (e: Exception) {
                return "FAILED: could not read " + f.path + ": " + (e.message ?: e.javaClass.simpleName)
            }
            val outcome = try {
                com.codespace.ide.chat.PendingChangesStore.stage(target, content, context, root)
            } catch (t: Throwable) {
                "FAILED: " + (t.message ?: "could not stage")
            }
            if (!outcome.startsWith("staged:")) return "FAILED: could not stage " + f.path + ": " + outcome
            staged++
        }
        return "staged:" + staged + "|" + toRaw
    }

    /**
     * P3/Item 32: one dispatcher for both service tools.
     *
     * The credential is read here and handed to `ServiceApi.plan` as a resolver, so the token never
     * becomes a local that some later `Log` line could print; `Plan` redacts it by construction.
     * A write asked for through the read tool (or the reverse) is refused by the planner itself.
     */
    private fun serviceApiCall(args: org.json.JSONObject, context: Context, write: Boolean): String {
        val projectId = activeProjectId(context)
        val vars = HashMap<String, String>()
        args.optJSONObject("vars")?.let { obj ->
            for (key in obj.keys()) vars[key] = obj.optString(key)
        }
        val store = com.codespace.ide.data.SecureTokenStore(context)
        val plan = ServiceApi.plan(
            serviceId = args.optString("service"),
            operationId = args.optString("operation"),
            values = vars,
            body = args.optString("body").takeIf { it.isNotBlank() },
            secret = { name ->
                if (projectId == null) null else store.projectSecret(projectId, name)
            },
            wantWrite = write,
        )
        if (plan.refusal != null) {
            return plan.refusal + if (projectId == null) {
                " No project is open, and service credentials are stored per project - ask the user to open one."
            } else ""
        }
        val outcome = ServiceApi.execute(plan)
        val head = if (outcome.ok) "" else "FAILED. "
        return head + outcome.text
    }

    /** The project the user is actually in, or null. The Facts scopes are keyed on this. */
    private fun activeProjectId(context: Context): String? = try {
        com.codespace.ide.data.LocalConnectorStore.activeProjectId(context)
    } catch (_: Throwable) {
        null
    }

    private fun coverageReadTool(args: org.json.JSONObject, context: Context): String {
        val raw = args.optString("path")
        val dir = if (raw.isNotBlank()) File(resolveToolPath(context, raw)) else moduleDir(context)
        return InsightTools.coverage(dir, args.optString("filter").takeIf { it.isNotBlank() })
    }

    /** The Gradle module a coverage report would belong to: the open project, else the app module. */
    private fun moduleDir(context: Context): File {
        val root = workspaceRoot(context)
        val candidate = root?.let { File(it, "android/app") }
        return if (candidate != null && candidate.isDirectory) candidate else File(root ?: ".", "app")
    }

    // ── Wave 1 Group A: data tools ─────────────────────────────────────────

    /**
     * `json_query`: the document arrives either inline or as a path. The parse and the query are
     * DataTools' job so a preview and a real call cannot disagree; this only does the file part and
     * refuses an oversized file BEFORE reading it.
     */
    private fun jsonQueryTool(args: org.json.JSONObject, context: Context): String {
        val expr = args.optString("expr")
        if (expr.isBlank()) return "Give an expression, for example: $.items[*].name"
        val inline = args.optString("json")
        if (inline.isNotBlank()) return DataTools.jsonQuery(inline, expr)
        val path = args.optString("path")
        if (path.isBlank()) return "Give either a path to a JSON file or the JSON itself (json)."
        val file = File(resolveToolPath(context, path))
        if (!file.exists()) return "No such file: " + path
        if (file.isDirectory) return path + " is a directory. Point at a .json file."
        if (file.length() > DataTools.MAX_JSON_CHARS) {
            return "Refusing: " + path + " is " + file.length() + " bytes; the limit for one call is " +
                DataTools.MAX_JSON_CHARS + "."
        }
        return try {
            DataTools.jsonQuery(file.readText(), expr)
        } catch (e: Exception) {
            "Could not read " + path + ": " + (e.message ?: e.javaClass.simpleName)
        }
    }

    /** `csv_parse`: same split - this resolves the input, DataTools parses it. */
    private fun csvParseTool(args: org.json.JSONObject, context: Context): String {
        val inline = args.optString("text")
        val text = if (inline.isNotBlank()) inline else {
            val path = args.optString("path")
            if (path.isBlank()) return "Give either a path to a .csv file or the CSV text (text)."
            val file = File(resolveToolPath(context, path))
            if (!file.exists()) return "No such file: " + path
            if (file.isDirectory) return path + " is a directory. Point at a .csv file."
            if (file.length() > DataTools.MAX_CSV_CHARS) {
                return "Refusing: " + path + " is " + file.length() + " bytes; the limit for one call is " +
                    DataTools.MAX_CSV_CHARS + "."
            }
            try {
                file.readText()
            } catch (e: Exception) {
                return "Could not read " + path + ": " + (e.message ?: e.javaClass.simpleName)
            }
        }
        val delimiter = args.optString("delimiter").ifBlank { "," }.first()
        val columns = args.optString("columns").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return DataTools.csvParse(
            text = text,
            delimiter = delimiter,
            hasHeader = if (args.has("header")) args.optBoolean("header") else true,
            offset = args.optInt("offset", 0),
            limit = args.optInt("limit", 50),
            columns = columns,
        )
    }

    /** `base64_codec`: text first, then a file path, then a clear refusal. */
    private fun base64Tool(args: org.json.JSONObject, context: Context): String {
        val op = args.optString("op")
        if (op.isBlank()) return "Give op=encode or op=decode."
        val inline = args.optString("text")
        val text = if (inline.isNotBlank()) inline else {
            val path = args.optString("path")
            if (path.isBlank()) return "Give either the text (text) or a file (path)."
            val file = File(resolveToolPath(context, path))
            if (!file.exists()) return "No such file: " + path
            if (file.length() > DataTools.MAX_CODEC_CHARS) {
                return "Refusing: " + path + " is " + file.length() + " bytes; the limit for one call is " +
                    DataTools.MAX_CODEC_CHARS + "."
            }
            try {
                file.readText()
            } catch (e: Exception) {
                return "Could not read " + path + ": " + (e.message ?: e.javaClass.simpleName)
            }
        }
        return DataTools.base64Codec(op, text)
    }

    private fun terminalOutput(runs: Int): String {
        val wanted = runs.coerceIn(1, 10)
        val all = AgentTerminalFeed.runs
        if (all.isEmpty()) return "The agent has not run any command in this session."
        val slice = all.takeLast(wanted)
        val sb = StringBuilder("[agent command record, not the interactive terminal]\n")
        for (r in slice) {
            sb.append('$').append(' ').append(r.command).append(" -> ").append(r.status.name)
            if (r.exitCode != null) sb.append(" (exit ").append(r.exitCode).append(')')
            sb.append('\n')
            val out = r.output?.trim()
            if (!out.isNullOrEmpty()) sb.append(out.take(2000)).append('\n')
        }
        return sb.toString().trim()
    }

    /**
     * 2027-01-01 (owner: "I want the copilot to be able to diagnose himself too so we can get to these
     * bugs easier"). The turn above is the argument for it: asked why it stopped, the copilot invented
     * "the workflow simply paused" because it had no record to read. This gives it the record.
     *
     * Read only, bounded, and already redacted by CopilotDiag itself. Newest last, so a reader can
     * follow the order things happened in.
     */
    private fun readDiagnostics(limit: Int): String {
        val n = limit.coerceIn(1, 100)
        val events = com.codespace.ide.agent.CopilotDiag.recent(n)
        if (events.isEmpty()) return "No diagnostics recorded yet in this session."
        val sb = StringBuilder("Diagnostics, newest last (").append(events.size).append(" events):\n")
        for (e in events) {
            sb.append("- ").append(e.kind.name)
            if (e.name.isNotBlank()) sb.append(' ').append(e.name)
            sb.append(if (e.ok) " ok" else " FAILED")
            if (e.detail.isNotBlank()) sb.append(": ").append(e.detail.take(300))
            sb.append('\n')
        }
        return sb.toString().trimEnd()
    }

    /**
     * G40: Codex's get_context_remaining. The measurement already exists for the owner's panel
     * (ContextMeter); this only lets the MODEL ask for it, which is the whole point of the tool.
     */
    private fun contextRemaining(): String {
        val report = com.codespace.ide.engine.ContextMeter.latestAny()
        return com.codespace.ide.agent.ContextRemaining.describe(
            usedTokens = report?.usedTokens,
            windowTokens = report?.windowTokens,
        )
    }

    private fun terminalLastCommand(): String {
        val last = AgentTerminalFeed.runs.lastOrNull()
            ?: return "The agent has not run any command in this session."
        return "Last agent command: " + last.command + " (" + last.status.name +
            (last.exitCode?.let { ", exit " + it } ?: "") + ")"
    }

    /** VS Code's create_file: refuses to clobber, because "create" that overwrites is a trap. */
    private fun createFile(path: String, content: String, context: android.content.Context): String {
        ambiguousProjectRefusal(context, path)?.let { return it }
        val target = File(resolveToolPath(context, path))
        if (target.exists()) return "File already exists: $path. Use write_file to replace it."
        return writeFile(path, content, context)
    }

    /** VS Code's multi_replace_string_in_file: several edits, applied all or nothing. */
    /**
     * Wave 0.1: replace exact text across the workspace.
     *
     * The plan is built by [MultiFileReplace] first, so a dry run and a real run share one code path
     * and a refusal costs nothing. Writes happen here, one file at a time, and a failure is reported
     * as a PARTIAL FAILURE that names the file rather than as a success.
     */
    private fun grepReplaceAll(args: JSONObject, context: android.content.Context): String {
        val dryRun = args.optBoolean("dry_run", false)
        val plan = planGrepReplaceAll(args.toString(), context)
        plan.refused?.let { return "REFUSED: " + it }
        if (plan.changes.isEmpty()) return MultiFileReplace.noMatches(plan, args.optString("paths", ""))
        if (dryRun) return MultiFileReplace.report(plan, dryRun = true)

        val failures = ArrayList<String>()
        var applied = 0
        for (change in plan.changes) {
            val updated = change.updated ?: continue
            try {
                change.file.writeText(updated)
                applied++
            } catch (t: Throwable) {
                failures.add(change.rel + " (" + (t.message ?: "write failed") + ")")
            }
        }
        if (failures.isNotEmpty()) {
            return "PARTIAL FAILURE: wrote " + applied + " of " + plan.changes.size + " file(s). " +
                "Failed: " + failures.joinToString(", ") + "\n" + MultiFileReplace.report(plan, dryRun = false)
        }
        return MultiFileReplace.report(plan, dryRun = false)
    }

    /**
     * The plan behind grep_replace_all, shared with EDIT-mode staging in ChatSession.
     *
     * Internal rather than private so the staging path can reuse it: staging must describe exactly
     * the changes the agent would have made, not a second implementation of the same idea.
     */
    internal fun planGrepReplaceAll(argumentsJson: String, context: android.content.Context): MultiFileReplace.Plan {
        val args = try {
            JSONObject(argumentsJson)
        } catch (t: Throwable) {
            return MultiFileReplace.Plan(emptyList(), emptyList(), 0, 0, "arguments are not valid JSON")
        }
        val root = File(resolveToolPath(context, args.optString("root", ".")))
        return MultiFileReplace.plan(
            root = root,
            search = args.optString("search", ""),
            replace = args.optString("replace", ""),
            filter = args.optString("paths", ""),
            dryRun = true,
        )
    }

    private fun multiReplaceFile(
        path: String,
        replacementsJson: String,
        replaceAll: Boolean,
        context: android.content.Context,
    ): String {
        val target = File(resolveToolPath(context, path))
        if (!target.exists() || !target.isFile) return "File not found: $path"
        val current = try {
            target.readText()
        } catch (t: Throwable) {
            return "Could not read $path: " + (t.message ?: "error")
        }
        val pairs = ArrayList<Pair<String, String>>()
        try {
            val arr = org.json.JSONArray(replacementsJson)
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: return "Replacement " + (i + 1) + " is not an object."
                val o = item.optString("old_string")
                val n = item.optString("new_string")
                if (o.isEmpty()) return "Replacement " + (i + 1) + " has an empty old_string."
                pairs.add(o to n)
            }
        } catch (t: Throwable) {
            return "replacements must be a JSON array of {old_string,new_string} objects."
        }
        return when (val outcome = RepoSearch.replaceMany(current, pairs, replaceAll)) {
            is ReplaceOutcome.Refused -> outcome.reason
            is ReplaceOutcome.Ok -> {
                writeFile(target.absolutePath, outcome.updated, context)
                "Replaced " + outcome.count + " occurrence(s) across " + pairs.size +
                    " edit(s) in " + target.name + "."
            }
        }
    }

    /** Bounded project walk shared by the search-shaped tools. */
    private fun walkTextFiles(
        root: File,
        contentPattern: Regex?,
        nameNeedle: String?,
        context: android.content.Context,
    ): Pair<List<Pair<String, String>>, Int> {
        val files = ArrayList<Pair<String, String>>()
        var skipped = 0
        val base = root.absolutePath
        val walked = root.walkTopDown().onEnter { !isSkippedName(it.name) }.take(RepoSearch.MAX_FILES + 1).toList()
        for (f in walked) {
            if (!f.isFile) continue
            if (files.size >= RepoSearch.MAX_FILES) break
            val name = f.name
            if (nameNeedle != null && !name.lowercase().contains(nameNeedle)) continue
            if (f.length() > 512L * 1024L) {
                skipped++
                continue
            }
            val text = try {
                f.readText()
            } catch (t: Throwable) {
                skipped++
                continue
            }
            if (text.indexOf('\u0000') >= 0) {
                skipped++
                continue
            }
            if (contentPattern != null && !contentPattern.containsMatchIn(text)) continue
            files.add(f.absolutePath.removePrefix(base).trimStart('/') to text)
        }
        return files to skipped
    }

    /** VS Code's file_search: find files whose NAME matches, no content scan. */
    private fun findFiles(query: String, path: String?, context: android.content.Context): String {
        val root = File(resolveToolPath(context, path ?: "."))
        if (!root.exists()) return "Path not found: " + (path ?: ".")
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return "file_search needs a non-empty query."
        val (hits, skipped) = walkTextFiles(root, null, needle, context)
        if (hits.isEmpty()) return "No file names match '" + query + "'" + if (skipped > 0) " (" + skipped + " unreadable files skipped)." else "."
        val shown = hits.take(RepoSearch.MAX_HITS).joinToString("\n") { it.first }
        val cut = if (hits.size > RepoSearch.MAX_HITS) "\n[... " + (hits.size - RepoSearch.MAX_HITS) + " more]" else ""
        return shown + cut
    }

    /**
     * semantic_search. HONEST: this is keyword matching over file text, not an embedding
     * index. VS Code's is a maintained semantic index; ours says what it is so the model
     * does not tell the user we searched by meaning.
     */
    private fun semanticSearch(query: String, path: String?, context: android.content.Context): String {
        val root = File(resolveToolPath(context, path ?: "."))
        if (!root.exists()) return "Path not found: " + (path ?: ".")
        val terms = query.lowercase().split(Regex("[^a-z0-9_]+")).filter { it.length >= 3 }.take(6)
        if (terms.isEmpty()) return "semantic_search needs a query with at least one word of 3+ characters."
        val pattern = try {
            Regex("(?i)" + terms.joinToString("|") { Regex.escape(it) })
        } catch (t: Throwable) {
            return "Could not build a search pattern from that query."
        }
        val (files, skipped) = walkTextFiles(root, pattern, null, context)
        // P3 completion: the term count and the lexical score are fused on one scale here, so an
        // exact identifier or filename can lead a weaker topical match. The count itself is kept,
        // and every file still reaches the caller - fusion reorders, it never filters.
        val raw = files.map { (rel, text) ->
            Triple(rel, terms.count { text.contains(it, ignoreCase = true) }, text)
        }
        val maxHits = raw.maxOfOrNull { it.second } ?: 0
        val fusedIds = com.codespace.ide.agent.RetrievalFusion.merge(
            raw.map { (rel, hits, text) ->
                com.codespace.ide.agent.RetrievalFusion.score(query, rel, text, hits, maxHits, rel)
            },
        ).map { it.id }
        val scored = fusedIds.mapNotNull { id -> raw.firstOrNull { it.first == id } }.take(40)
        runCatching {
            com.codespace.ide.agent.CopilotDiag.record(
                com.codespace.ide.agent.CopilotDiag.Kind.RETRIEVAL, "semantic_search", true,
                "candidates " + raw.size + ", returned " + scored.size,
            )
        }
        if (scored.isEmpty()) return "No files mention any of: " + terms.joinToString(", ") + "."
        val sb = StringBuilder()
        sb.append("[keyword search, not a semantic index] Best matches for '").append(query).append("':\n")
        for ((rel, score, text) in scored) {
            val lineNo = text.lineSequence().indexOfFirst { line ->
                terms.any { line.contains(it, ignoreCase = true) }
            } + 1
            val snippet = text.lineSequence().drop((lineNo - 1).coerceAtLeast(0)).firstOrNull()?.trim()?.take(140).orEmpty()
            sb.append(rel).append(':').append(lineNo).append(" (").append(score).append(" terms) ").append(snippet).append('\n')
        }
        if (skipped > 0) sb.append("[").append(skipped).append(" unreadable or binary files skipped]\n")
        return sb.toString().trim()
    }

    /** VS Code's search_workspace_symbols, text-based, and labelled as such. */
    private fun workspaceSymbols(query: String, path: String?, context: android.content.Context): String {
        val root = File(resolveToolPath(context, path ?: "."))
        if (!root.exists()) return "Path not found: " + (path ?: ".")
        val (files, _) = walkTextFiles(root, null, null, context)
        val hits = RepoSearch.symbols(files, query)
        if (hits.isEmpty()) return "No declarations matching '" + query + "' (text-based symbol scan)."
        return "[text-based symbol scan, not language-server intelligence]\n" + hits.joinToString("\n")
    }

    /** VS Code's read_project_structure, bounded by depth and entry count. */
    private fun projectStructure(path: String?, depth: Int, context: android.content.Context): String {
        val root = File(resolveToolPath(context, path ?: "."))
        if (!root.exists()) return "Path not found: " + (path ?: ".")
        // 2026-12-15 (owner): codebase-memory-mcp exists so an agent stops re-walking the repo on
        // every turn. This is the first step of that: the listing is cached and reused until the
        // tree's fingerprint changes, so a repeat turn costs a directory count, not a full walk.
        return com.codespace.ide.agent.facts.StructureIndex.get(root) {
            val paths = ArrayList<String>()
            for (f in root.walkTopDown().onEnter { !isSkippedName(it.name) }.maxDepth(depth.coerceIn(1, 6)).take(600)) {
                if (f.absolutePath == root.absolutePath) continue
                val rel = f.absolutePath.removePrefix(root.absolutePath).trimStart('/')
                if (rel.isEmpty()) continue
                paths.add(if (f.isDirectory) rel + "/" else rel)
            }
            RepoSearch.structure(paths, depth)
        }
    }

    /**
     * Folders the copilot must never walk, mirroring VS Code's own defaults for files.exclude
     * and search.exclude, plus this app's internal folders.
     *
     * WHY (device report T1/T14, 2026-11-23): the agent listed .git and .ide-trash and read them
     * as if they were project content. A git object store is not source code, and the trash is
     * deleted work. VS Code never searches these: ripgrep skips hidden paths, and .git,
     * node_modules and bower_components are excluded by default settings. One list, used by every
     * walk in this file, so the agent cannot see what the explorer already hides.
     */
    private val SKIP_WALK_NAMES = setOf(
        ".git", ".hg", ".svn", ".DS_Store", ".ide-trash", ".versionhistory", ".autosave",
        "node_modules", "bower_components", "build", ".gradle", ".idea", ".vscode", ".cxx",
        ".kotlin", "__pycache__", ".venv", "venv", "dist", ".next", ".nuxt", "target",
        ".cache", ".expo", ".dart_tool", ".terraform", "coverage", ".nyc_output",
        "rootfs", ".codespace",
    )

    /** True when this path component is internal, generated or deleted work. */
    private fun isSkippedName(name: String): Boolean = name in SKIP_WALK_NAMES

    private fun listFiles(path: String, context: android.content.Context): String {
        val dir = File(resolveToolPath(context, path))
        if (!dir.exists()) return "Directory not found: $path"
        if (!dir.isDirectory) return "Not a directory: $path"
        val files = dir.listFiles()?.filterNot { isSkippedName(it.name) }?.sortedBy { it.name } ?: return "Empty directory"
        return truncMark(files.joinToString("\n") { f ->
            val type = if (f.isDirectory) "[DIR] " else "      "
            "$type${f.name} (${f.length()} bytes)"
        }, 4000)  // CH06 (P4h)
    }

    private fun searchFiles(path: String, pattern: String, context: android.content.Context): String {
        val dir = File(resolveToolPath(context, path))
        if (!dir.exists()) return "Directory not found: $path"
        // PROJECT EIGHT 8.49 (catalog 53 wiring): two ranked lists, fused, instead of one flat
        // pile. A line matching the literal pattern is stronger evidence than one that merely
        // contains every derived term, and ReciprocalRankFusion is how that difference survives
        // into the order the model reads. A line in both lists wins outright.
        val literalHits = LinkedHashSet<String>()
        val widenedHits = LinkedHashSet<String>()
        // PROJECT EIGHT 8.42 (catalog 52 wiring): a literal substring match cannot find a code
        // identifier from prose. "fact retrieval" never matched FactRetrieval, so the tool said
        // "no matches" on files that plainly contained it.
        //
        // Deliberately conservative: the literal pattern still wins outright, and the widened
        // form requires EVERY derived term to appear on the line. Requiring all rather than any
        // keeps precision - "fact" alone would match half the repo - while still bridging prose
        // to identifiers, because QueryRewriter emits the split parts (fact, retrieval) as well.
        val searchTerms = com.codespace.ide.engine.QueryRewriter
            .rewrite(pattern, 12).map { it.trim() }.filter { it.length > 1 }
        fun hit(line: String): Boolean {
            if (line.contains(pattern, ignoreCase = true)) return true
            if (searchTerms.size < 2) return false
            // PROJECT EIGHT 8.56 (catalog 98 wiring): ShadowDecision existed and nothing gated on it.
            // Widening changes what the tool returns, so it is bucketed per project rather than
            // all-or-nothing: a project that gets it keeps getting it, and the percentage can be
            // dialled down without a code change if the extra recall ever costs precision.
            if (!com.codespace.ide.engine.ShadowDecision.inCanary(path, 100)) return false
            val low = line.lowercase()
            return searchTerms.all { low.contains(it.lowercase()) }
        }
        fun record(line: String, display: String) {
            if (line.contains(pattern, ignoreCase = true)) literalHits.add(display)
            else if (hit(line)) widenedHits.add(display)
        }
        // PROJECT EIGHT 8.57 (catalog 47 wiring): ask the index before walking the tree.
        // LexicalIndex knew the SQL and had no handle to run it against; ProjectStore supplies
        // one. SQLite ranks these with bm25, so the order is relevance, not walk order.
        val store = com.codespace.ide.store.ProjectStore.of(context)
        val indexedHits = store.searchFiles(searchTerms, 60)
        if (indexedHits.isNotEmpty()) {
            // PROJECT NINE 9.43 (catalog 55 support WIRED): the index path used a blind
            // take(12000), which cuts whatever line happens to land on the boundary and drops
            // everything after it with no note. A half line is worse than no line: the model reads
            // a truncated match as if that were the whole content. Whole results are kept, and the
            // cap still holds.
            // PROJECT NINE 9.71 (catalog 45 + 46 + 51 WIRED): the indexed hits used to come back in
            // whatever order SQLite ranked them. They are now re-ranked by meaning and fused with
            // the literal list, so a file that describes the thing in different words can surface.
            return com.codespace.ide.engine.SearchRank.rank(
                query = pattern,
                literal = indexedHits,
                widened = emptyList(),
                maxChars = 12000,
            )
        }
        // What the walk reads is indexed on the way past, so the next search for a different
        // pattern is answered by SQLite instead of re-reading the whole tree.
        val indexQueue = ArrayList<Pair<String, String>>()
        // CH06 (P4h): the walk caps are now HONEST — the old take(500) stopped
        // silently (matches looked complete) and large files were skipped with
        // no note. Cap hit + skipped-file count now ride the result.
        val walked = dir.walkTopDown().onEnter { !isSkippedName(it.name) }.take(501).toList()
        val fileCapHit = walked.size > 500
        var skippedLarge = 0
        walked.take(500).forEach { f ->
            if (!f.isFile) return@forEach
            // CH06 (P4h): over-cap files are counted and SKIPPED with an honest
            // note in the result (was: silently invisible).
            if (f.length() >= 100_000) { skippedLarge++; return@forEach }
            try {
                // R6-PENDING-EDITS: staged files search the STAGED content
                val stagedContent = com.codespace.ide.chat.PendingChangesStore.overlayFor(f.absolutePath)
                if (stagedContent != null) {
                    stagedContent.lineSequence().forEachIndexed { i, line ->
                        if (hit(line))
                            record(line, "${f.absolutePath}:${i + 1}: ${line.trim().take(200)}")
                    }
                } else {
                    val text = f.readText()
                    text.lineSequence().forEachIndexed { i, line ->
                        if (hit(line))
                            record(line, "${f.absolutePath}:${i + 1}: ${line.trim().take(200)}")
                    }
                    if (indexQueue.size < 120 && text.length <= 60_000) {
                        indexQueue.add(f.absolutePath to text)
                    }
                }
            } catch (_: Exception) {}
        }
        // Written after the walk, not during it: the search result never waits on indexing.
        indexQueue.forEach { (p, b) -> store.indexFile(p, b) }
        // Fusion last: both lists are complete, so one ordering is produced from the evidence.
        val fused = com.codespace.ide.engine.ReciprocalRankFusion
            .fuse(listOf(literalHits.toList(), widenedHits.toList()))
        val ranked: List<String> = fused.map { it.id }
        // PROJECT EIGHT 8.51 (catalog 54 wiring): MetadataFilter existed and nothing applied it.
        // A query that names a language or a path shape should not return a hit from every
        // other one. The filter can never empty the result: if it would, the unfiltered
        // ranking stands, because a wrong filter must not be indistinguishable from no match.
        val spec = com.codespace.ide.engine.MetadataFilter.specFromQuery(pattern)
        val kept = com.codespace.ide.engine.MetadataFilter
            .apply(
                ranked.map { com.codespace.ide.engine.MetadataFilter.Doc(it, it.substringBefore(':')) },
                spec,
            )
            .map { it.id }
        val results: List<String> = if (kept.isEmpty()) ranked else kept
        if (results.isEmpty()) {
            val notes = buildList {
                if (fileCapHit) add("the 500-file scan cap was hit — results are PARTIAL; narrow the path")
                if (skippedLarge > 0) add("$skippedLarge file(s) over 100KB were skipped")
            }
            return if (notes.isEmpty()) "No matches for '$pattern' in $path"
                   else "No matches for '$pattern' in $path (but: " + notes.joinToString("; ") + ")"
        }
        // P3: order matches so an exact identifier, filename or phrase leads. Nothing is dropped -
        // unmatched lines keep their original order after the ranked ones.
        val uniq = results.distinct()
        val rankedIds = LexicalRanker.rank(
            pattern,
            uniq.map { LexicalRanker.Candidate(it, it, it.substringBefore(':').substringAfterLast('/')) },
            uniq.size,
        ).map { it.id }
        val ordered = rankedIds + uniq.filterNot { rankedIds.contains(it) }
        var joined = ordered.joinToString("\n")
        if (fileCapHit) joined += "\n[NOTE: 500-file scan cap hit — matches may be MISSING beyond it; narrow the path]"
        if (skippedLarge > 0) joined += "\n[NOTE: $skippedLarge file(s) over 100KB were skipped by the search cap]"
        return truncMark(joined, 4000)  // CH06 (P4h)
    }

    // ── Git (full access) ────────────────────────────────────────────────
    // git only exists inside the Ubuntu proot rootfs, never on the bare Android host — must
    // route through ProotInstaller.execOnce, same as runCommand above. repoDir/repo.absolutePath
    // here is expected to be a guest-side path (e.g. "/root/myproject").
    private fun gitRun(vararg args: String, repo: File, context: Context): String {
        // P-SCM-11: Route through GitCommandExecutor for safe.directory + auth + structured errors
        val token = SecureTokenStore(context).githubToken
        val result = com.codespace.ide.scm.GitCommandExecutor.run(
            context = context,
            args = args.toList(),
            workdir = repo.path,
            token = token,
        )
        return when (result) {
            is com.codespace.ide.scm.GitResult.Ok -> result.output
            is com.codespace.ide.scm.GitResult.Err -> result.error.message
        }
    }

    /**
     * D14 (2026-11-01): an omitted repo_dir used to mean /root, so "commit my changes" committed
     * wherever the shell happened to sit and the user's actual project stayed untouched. The open
     * project wins now, then the trust root, then /root as the last resort. The file tools already
     * resolved through ToolPathResolver, so git was the only group operating on a guess.
     */
    private fun getRepoDir(repoDir: String?, context: Context): File {
        if (!repoDir.isNullOrBlank()) return File(repoDir)
        val project = com.codespace.ide.security.TrustState.activeProjectRoot(context)
        return File(project ?: "/root")
    }

    /**
     * PHASE 1 (owner approval 2026-11-14): staging, committing and pushing are three operations with
     * three answers. The old body ran `git add -A`, `git commit` and `git push` behind one approval,
     * so agreeing to a commit also published it.
     *
     * Nothing here is guessed: the paths are resolved and shown, the remote and branch are read back
     * from git, and a push to main or master needs its own second confirmation. Declining a push
     * leaves the commit exactly where it is.
     */
    private suspend fun gitCommitPush(
        message: String,
        paths: List<String>,
        repoDir: String?,
        context: Context,
    ): String {
        val repo = getRepoDir(repoDir, context)
        if (!ProotInstaller.guestToHostPath(context, "${repo.path}/.git").exists()) return "Not a git repository: ${repo.path}"
        if (message.isBlank()) return "A commit needs a message."

        val branch = gitRun("rev-parse", "--abbrev-ref", "HEAD", repo = repo, context = context).trim()
        val status = gitRun("status", "--porcelain", repo = repo, context = context)
        val plan = GitSafety.planStaging(paths, GitSafety.trackedModifiedFromStatus(status))
        if (!plan.ok) return plan.problems.joinToString("\n").ifBlank { "Nothing to stage." }

        val commitAnswer = AgentQuestionGate.ask(
            GitSafety.stageApprovalText(plan, message),
            options = listOf("Commit", "Cancel"),
            allowFreeText = false,
        )
        if (!commitAnswer.answered || commitAnswer.choice != "Commit") {
            return "Declined: nothing was staged or committed."
        }

        val add = gitRun("add", "--", *plan.paths.toTypedArray(), repo = repo, context = context)
        val commit = gitRun("commit", "-m", message, repo = repo, context = context)
        val added = (add + " " + commit).trim()
        if (commit.contains("nothing to commit", ignoreCase = true)) {
            return truncMark("Staged " + plan.paths.size + " path(s). " + added, 2000)
        }

        val remoteList = gitRun("remote", "-v", repo = repo, context = context)
        val target = GitSafety.pushTarget(remoteList, branch)
            ?: return GitSafety.noRemoteText(added)

        val pushAnswer = AgentQuestionGate.ask(
            GitSafety.pushApprovalText(target),
            options = listOf("Push", "Not now"),
            allowFreeText = false,
        )
        if (!pushAnswer.answered || pushAnswer.choice != "Push") {
            return GitSafety.declinedPush(target, added)
        }
        if (GitSafety.isProtectedBranch(target.branch)) {
            val mainAnswer = AgentQuestionGate.ask(
                GitSafety.mainPushApprovalText(target),
                options = listOf("Confirm push to " + target.branch, "Not now"),
                allowFreeText = false,
            )
            if (!mainAnswer.answered || mainAnswer.choice != "Confirm push to " + target.branch) {
                return GitSafety.declinedPush(target, added)
            }
        }

        val push = gitRun("push", target.remote, target.branch, repo = repo, context = context)
        return truncMark(
            "Staged " + plan.paths.size + " path(s) on " + target.branch + "\n" +
                "git add: " + add + "\ngit commit: " + commit + "\ngit push " + target.remote + " " + target.branch + ": " + push,
            4000,
        )
    }

    private fun gitPullRebase(repoDir: String?, context: Context): String {
        val repo = getRepoDir(repoDir, context)
        if (!ProotInstaller.guestToHostPath(context, "${repo.path}/.git").exists()) return "Not a git repository: ${repo.path}"
        return "git pull --rebase: ${gitRun("pull", "--rebase", repo = repo, context = context)}".take(4000)
    }

    private fun gitBranch(action: String, name: String, repoDir: String?, context: Context): String {
        val repo = getRepoDir(repoDir, context)
        if (!ProotInstaller.guestToHostPath(context, "${repo.path}/.git").exists()) return "Not a git repository: ${repo.path}"
        return when (action) {
            "create" -> { gitRun("checkout", "-b", name, repo = repo, context = context); "Created and switched to branch '$name'" }
            "switch" -> { gitRun("checkout", name, repo = repo, context = context); "Switched to branch '$name'" }
            "list" -> gitRun("branch", "-a", repo = repo, context = context).take(4000)
            "merge" -> "Merged '$name': ${gitRun("merge", name, repo = repo, context = context)}".take(4000)
            "delete" -> { gitRun("branch", "-d", name, repo = repo, context = context); "Deleted branch '$name'" }
            else -> "Unknown branch action: $action. Use: create, switch, list, merge, delete"
        }
    }

    /** S1: a guest path joined onto the host filesystem the app can actually read. */
    /**
     * PHASE 5a (2026-11-14): ONE path resolver.
     *
     * This used to be its own heuristic - skip `/root/` and `/data/`, try the literal path,
     * then maybe translate - while `read_file` went through [ToolPathResolver]. Two answers for
     * one path is why checksum could report "No such file" on a file read_file had just read.
     * Every tool now asks the same tested core (resolver/PathResolver -> HostResolution).
     */
    /**
     * 2026-12-27 (owner's device log). The model was handed a phone path for its attachment, so it
     * ran `unzip -l '/storage/emulated/0/My codespace app 1/.vncode/attachments/x.7z'` inside the
     * Ubuntu guest and got exit code 9 on every attempt. The guest only mounts /sdcard and
     * /host-files, and the app already knew the mapping (its own result line printed it) but never
     * applied it to the command text. Codex never has this problem because a path it is given is
     * already the path its tools use.
     *
     * Rewriting the command is the honest fix: the model meant that file, and the file exists under
     * another name in the place commands run. Only known host prefixes are touched, quoted or not,
     * and the result says what was rewritten so the transcript is not a lie about what ran.
     */
    private fun translateHostPathsInCommand(command: String, context: Context): Pair<String, List<String>> {
        val root = runCatching { com.codespace.ide.security.TrustState.activeProjectRoot(context) }.getOrNull()
        if (root.isNullOrBlank()) return command to emptyList()
        val guestRoot = runCatching {
            com.codespace.ide.terminal.ProotInstaller.hostToGuestPath(context, root)
        }.getOrNull()
        if (guestRoot.isNullOrBlank() || guestRoot == root) return command to emptyList()
        if (!command.contains(root)) return command to emptyList()
        return command.replace(root, guestRoot) to listOf(root + " -> " + guestRoot)
    }

    private fun guestPath(path: String, context: Context): String =
        ToolPathResolver.resolve(context, path)

    /** S1: the per-project journal `journal_write` appends to. */
    private fun journalFile(context: Context): java.io.File {
        val root = com.codespace.ide.security.TrustState.activeProjectRoot(context) ?: "/root"
        val name = root.trim('/').replace('/', '_').ifBlank { "root" }
        return java.io.File(context.filesDir, "chat/journal/$name.md")
    }

    private fun diffFiles(pathA: String, pathB: String, contextLines: Int, context: Context): String {
        val a = java.io.File(guestPath(pathA, context))
        val b = java.io.File(guestPath(pathB, context))
        if (!a.exists()) return "No such file: $pathA"
        if (!b.exists()) return "No such file: $pathB"
        if (a.length() > FileInsightTools.MAX_READ || b.length() > FileInsightTools.MAX_READ) {
            return "One of these files is too large to compare in one call (" + a.length() + " / " + b.length() + " bytes)."
        }
        val result = try {
            FileInsightTools.diff(a.readText(), b.readText(), contextLines.coerceIn(0, 20))
        } catch (e: Exception) {
            return "Could not read the files: " + (e.message ?: e.javaClass.simpleName)
        }
        return com.codespace.ide.util.ToolOutputBounds.bound(result.render(pathA, pathB))
    }

    private fun gitStatus(repoDir: String?, context: Context): String {
        val repo = getRepoDir(repoDir, context)
        if (!ProotInstaller.guestToHostPath(context, "${repo.path}/.git").exists()) return "Not a git repository: ${repo.path}"
        return gitRun("status", "--short", repo = repo, context = context).take(4000)
    }

    private fun gitDiff(staged: Boolean, repoDir: String?, context: Context): String {
        val repo = getRepoDir(repoDir, context)
        if (!ProotInstaller.guestToHostPath(context, "${repo.path}/.git").exists()) return "Not a git repository: ${repo.path}"
        val args = if (staged) arrayOf("diff", "--cached") else arrayOf("diff")
        return gitRun(*args, repo = repo, context = context).take(4000)
    }

    private fun saveSecret(key: String, value: String, context: Context): String {
        SecureTokenStore(context).setAiKey(key, value)
        return "Secret '$key' saved securely (encrypted, Keystore-backed)."
    }

    private fun getSecret(key: String, context: Context): String {
        val v = SecureTokenStore(context).aiKey(key)
        return v ?: "No secret found for key '$key'"
    }

    private val SECRET_PATTERNS = listOf(
        Regex("AKIA[0-9A-Z]{16}") to "AWS Access Key",
        Regex("gh[pousr]_[A-Za-z0-9]{36,}") to "GitHub Token",
        Regex("AIza[0-9A-Za-z_\\-]{35}") to "Google API Key",
        // GEMINI-AUTH-KEY (2026-09-11): new AI Studio authorization keys.
        Regex("AQ\\.[0-9A-Za-z_\\-]{25,}") to "Google Gemini Auth Key",
        Regex("ya29\\.[0-9A-Za-z_\\-]+") to "Google OAuth Token",
        Regex("sk-[A-Za-z0-9]{48}") to "OpenAI API Key",
        Regex("sk-ant-[A-Za-z0-9_\\-]{95}") to "Anthropic API Key",
        Regex("xox[baprs]-[A-Za-z0-9-]+") to "Slack Token",
        Regex("(sk|pk|rk)_(live|test)_[A-Za-z0-9]{24,}") to "Stripe Key",
        Regex("(?i)(api[_-]?key|secret[_-]?key|auth[_-]?token)\\s*[=:]\\s*['\"]?[A-Za-z0-9_\\-]{20,}['\"]?") to "Generic API Key",
        Regex("-----BEGIN (RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----") to "Private Key",
        Regex("eyJ[A-Za-z0-9_\\-]+\\.eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+") to "JWT Token",
    )

    private fun detectSecrets(text: String?, path: String?): String {
        val content = when {
            text != null -> text
            path != null -> {
                val f = File(path)
                if (!f.exists()) return "File not found: $path"
                if (f.length() > 500_000) return "File too large, use run_command with grep"
                f.readText()
            }
            else -> return "Provide either 'text' or 'path' argument"
        }
        val findings = mutableListOf<String>()
        for ((pattern, label) in SECRET_PATTERNS) {
            for (match in pattern.findAll(content)) {
                val v = match.value
                val masked = if (v.length > 12) v.take(4) + "..." + v.takeLast(4) else "***"
                findings.add("DETECTED $label: $masked")
            }
        }
        return if (findings.isEmpty()) "No secrets detected."
               else "Found ${findings.size} potential secret(s):\n" + findings.joinToString("\n")
    }

    // ── Web ──────────────────────────────────────────────────────────────
    /**
     * R1-R6 (owner approval 2026-11-11): fetch a page and hand back something readable.
     *
     * The old body returned `"HTTP $code" + raw.take(8000)`: markup, scripts and CSS, cut mid-tag.
     * That is why research ended with "I could not find it". Now: refuse unsafe targets, read a
     * bounded number of bytes with the declared charset, pick a site adapter, extract readable text,
     * fence it as untrusted data, and record it in the source ledger.
     */
    private fun webFetch(url: String, headersJson: String?): String {
        val target = com.codespace.ide.agent.research.Untrusted.checkTarget(url)
        if (target.refused) return target.reason
        return try {
            val page = fetchOnce(url, headersJson)
            // P8: an ignored or dropped header is stated in the result, never silently swallowed.
            val headerNote = page.note?.takeIf { it.isNotBlank() }?.plus("\n\n").orEmpty()
            if (page.code !in 200..299) {
                val hint = when (page.code) {
                    404 -> " The page does not exist at this URL."
                    403, 401 -> " The site refused access; try another source for this claim."
                    429 -> " The site is rate limiting; wait or use another source."
                    else -> ""
                }
                return headerNote + "HTTP ${page.code} for $url" + hint
            }
            val kind = com.codespace.ide.agent.research.SiteAdapters.kindOf(url, page.contentType, page.body)
            val adapted = when (kind) {
                com.codespace.ide.agent.research.SiteAdapters.Kind.YOUTUBE ->
                    com.codespace.ide.agent.research.SiteAdapters.youtube(page.body, url)
                com.codespace.ide.agent.research.SiteAdapters.Kind.REDDIT -> redditThread(url, headersJson)
                com.codespace.ide.agent.research.SiteAdapters.Kind.WIKIPEDIA -> wikipediaSummary(url, page.body)
                com.codespace.ide.agent.research.SiteAdapters.Kind.FEED ->
                    com.codespace.ide.agent.research.SiteAdapters.feed(page.body, url)
                com.codespace.ide.agent.research.SiteAdapters.Kind.GENERIC -> ""
            }
            val rawExtracted = if (adapted.isNotBlank()) adapted else {
                when {
                    page.contentType.contains("json", true) -> prettyJson(page.body, 5000)
                    page.contentType.contains("html", true) || page.body.trimStart().startsWith("<") ->
                        readablePage(page.body, url)
                    else -> page.body.take(5000)
                }
            }
            // PROJECT NINE 9.55 (catalog 25 WIRED): a long page used to be shipped whole, which is
            // most of why a fetch could eat a turn's budget. Past 6,000 characters the page is
            // compressed down to the sentences that matter, against the page's own title.
            val extracted = if (rawExtracted.length > 6000)
                com.codespace.ide.engine.ExtractiveCompressor.compress(rawExtracted, page.title, 12).text
            else rawExtracted
            if (extracted.isBlank()) {
                return "Fetched $url (HTTP ${page.code}, ${page.contentType.ifBlank { "unknown type" }}) " +
                    "but no readable text was found. The page may be script-rendered."
            }
            val src = com.codespace.ide.agent.research.SourceLedger.note(
                url = url,
                title = page.title.ifBlank { com.codespace.ide.agent.research.UrlTools.domain(url) },
                retrievedAt = nowStamp(),
                publishedAt = page.published,
                excerpt = extracted.take(300),
            )
            val fenced = com.codespace.ide.agent.research.Untrusted.fence(url, extracted)
            buildString {
                append(headerNote)
                append("[").append(src.id).append("] ").append(page.contentType.ifBlank { "text" })
                append(" · ").append(page.bytes).append(" bytes read")
                if (page.truncated) append(" · TRUNCATED at the size limit")
                append("\n")
                append(fenced.text)
                append("\n\n").append(com.codespace.ide.agent.research.SourceLedger.render(listOf(src)))
            }
        } catch (e: Exception) {
            "Failed to fetch " + url + ": " + (e.message ?: e.javaClass.simpleName) +
                ". Try another source rather than asking the user for a URL."
        }
    }

    private data class Fetched(
        val code: Int,
        val contentType: String,
        val body: String,
        val bytes: Int,
        val title: String,
        val published: String,
        val truncated: Boolean,
        /** P8: what the caller should know about its headers (ignored, stripped on redirect). */
        val note: String? = null,
    )

    private fun readablePage(html: String, url: String): String {
        val page = com.codespace.ide.agent.research.HtmlExtractor.extract(html, url, 6000)
        val sb = StringBuilder(page.text)
        if (page.links.isNotEmpty()) {
            sb.append("\n\nLinks on this page:\n")
            page.links.take(20).forEach { sb.append("- ").append(it.text.take(80)).append(" \u2014 ").append(it.url).append('\n') }
        }
        if (page.truncated) {
            sb.append("\n\n[... TRUNCATED: showing the first 6000 of ").append(page.text.length)
                .append(" readable chars from ").append(page.originalChars)
                .append(" chars of HTML. Fetch a specific section or another source for the rest.]")
        }
        return sb.toString()
    }

    /**
     * P8 - one fetch, with the caller's headers on a leash and a redirect that cannot carry them
     * somewhere else.
     *
     * `HttpURLConnection` re-sends its request properties on a redirect automatically. That is how a
     * header supplied for `api.example.com` ends up at `evil.example` after a 302. So when the caller
     * supplied headers this function follows redirects ITSELF, drops the custom set the moment the
     * host changes, and reports that it did. Without custom headers it keeps the platform's own
     * redirect handling, which is faster and has nothing to leak.
     */
    private fun fetchOnce(url: String, headersJson: String?, maxBytes: Int = 1_500_000): Fetched {
        val asked = LinkedHashMap<String, String>()
        var note: String? = null
        headersJson?.let { raw ->
            runCatching {
                val h = JSONObject(raw)
                for (k in h.keys()) asked[k] = h.optString(k)
            }.onFailure { note = "Custom headers were not valid JSON; none were sent." }
        }
        val decision = com.codespace.ide.agent.net.HeaderPolicy.apply(asked)
        if (decision.rejected.isNotEmpty()) note = decision.summary()
        var headers: Map<String, String> = decision.accepted
        var current = url
        var hops = 0
        while (true) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 30000
                // Manual following ONLY when the caller brought headers: that is the case with a leak.
                instanceFollowRedirects = headers.isEmpty()
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) VNCode/1.0")
                setRequestProperty("Accept-Language", "en;q=0.9")
                for ((k, v) in headers) setRequestProperty(k, v)
            }
            val code = conn.responseCode
            val location = runCatching { conn.getHeaderField("Location") }.getOrNull()
            if (headers.isNotEmpty() && code in 300..399 && !location.isNullOrBlank()) {
                hops++
                if (hops > MAX_FETCH_REDIRECTS) {
                    conn.disconnect()
                    return Fetched(0, "", "", 0, "", "", false,
                        (note?.plus(" ") ?: "") + "Stopped after " + MAX_FETCH_REDIRECTS +
                            " redirects without reaching content.")
                }
                val next = runCatching { URL(URL(current), location).toString() }.getOrNull()
                conn.disconnect()
                if (next == null) {
                    return Fetched(code, "", "", 0, "", "", false,
                        (note?.plus(" ") ?: "") + "Redirect target could not be read: " + location)
                }
                if (!com.codespace.ide.agent.net.HeaderPolicy.redirectKeepsCustomHeaders(current, next)) {
                    headers = emptyMap()
                    note = (note?.plus(" ") ?: "") +
                        "Custom headers were dropped after a redirect to another host, so they could not leak."
                }
                current = next
                continue
            }
            val contentType = (conn.contentType ?: "").lowercase()
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.use { it.readNBytes(maxBytes) } ?: ByteArray(0)
            val charset = Regex("charset=([A-Za-z0-9_\\-]+)").find(contentType)
                ?.groupValues?.get(1)?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            val body = String(raw, charset)
            val truncated = raw.size >= maxBytes
            val title = if (contentType.contains("html", true))
                com.codespace.ide.agent.research.HtmlExtractor.extract(body, current, 200).title else ""
            val published = Regex("(?is)property=\"article:published_time\"[^>]*content=\"([^\"]+)\"")
                .find(body)?.groupValues?.get(1)
                ?: Regex("(?is)\"datePublished\":\"([^\"]+)\"`").find(body)?.groupValues?.get(1).orEmpty()
            return Fetched(code, contentType, body, raw.size, title, published.take(31), truncated, note)
        }
    }

    /** P8: how many hops a caller-header fetch will follow before giving up. */
    private val MAX_FETCH_REDIRECTS = 4

    private fun prettyJson(body: String, max: Int): String = try {
        val trimmed = body.trim()
        val rendered = when {
            trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
            trimmed.startsWith("[") -> org.json.JSONArray(trimmed).toString(2)
            else -> body
        }
        if (rendered.length <= max) rendered else rendered.take(max) +
            "\n[... TRUNCATED: showing " + max + " of " + rendered.length + " chars of JSON.]"
    } catch (e: Exception) {
        body.take(max)
    }

    /** Reddit's documented public JSON view of a thread. Falls back to the HTML page. */
    private fun redditThread(url: String, headersJson: String?): String {
        val jsonUrl = url.substringBefore('?').trimEnd('/') + ".json?raw_json=1"
        val attempt = runCatching { fetchOnce(jsonUrl, headersJson, 800_000) }.getOrNull()
        if (attempt != null && attempt.code in 200..299) {
            val thread = com.codespace.ide.agent.research.SiteAdapters.reddit(attempt.body)
            if (thread.isNotBlank()) return thread
        }
        return ""
    }

    /** Wikipedia's documented REST summary endpoint; falls back to HTML extraction. */
    private fun wikipediaSummary(url: String, html: String): String {
        val title = url.substringAfter("/wiki/", "").substringBefore('#').substringBefore('?')
        if (title.isBlank()) return ""
        val lang = com.codespace.ide.agent.research.UrlTools.domain(url).substringBefore('.')
        val rest = "https://" + lang + ".wikipedia.org/api/rest_v1/page/summary/" + title
        val attempt = runCatching { fetchOnce(rest, null, 300_000) }.getOrNull()
        if (attempt != null && attempt.code in 200..299) {
            val summary = com.codespace.ide.agent.research.SiteAdapters.wikipedia(attempt.body, url)
            if (summary.isNotBlank()) return summary
        }
        return ""
    }

    private fun nowStamp(): String =
        java.time.Instant.ofEpochMilli(System.currentTimeMillis()).toString().replace("T", " ").take(16)

    /**
     * R2-R3: search that returns something to reason about, from more than one place.
     */
    private fun webSearch(query: String, context: Context): String {
        val fetcher = object : com.codespace.ide.agent.research.SearchRecovery.Fetcher {
            override fun get(url: String): Pair<Int, String> {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) VNCode/1.0")
                conn.setRequestProperty("Accept-Language", "en;q=0.9")
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.use { String(it.readNBytes(400_000), Charsets.UTF_8) } ?: ""
                return code to body
            }
        }
        // Project 1.7: a follow-up continues the research it is a follow-up to. Sources already
        // read come back from disk, so they are citable without being fetched a second time.
        val history = com.codespace.ide.agent.research.ResearchHistory.get(context, com.codespace.ide.agent.MemoryScopeState.activeSessionId)
        val continued = history.continuationFor(query)
        val reused = ArrayList<com.codespace.ide.agent.research.SourceLedger.Source>()
        continued?.sources?.forEach { s ->
            reused.add(com.codespace.ide.agent.research.SourceLedger.note(
                url = s.url, title = s.title, retrievedAt = s.retrievedAt,
                publishedAt = s.publishedAt, excerpt = s.excerpt,
            ))
        }
        // Project 1.10: say what the round is doing while it does it, so a thin search that
        // escalates to more asks does not look like a hang.
        runCatching {
            com.codespace.ide.agent.research.ResearchProgress.begin("Searching", 1)
        }
        val parent = com.codespace.ide.agent.research.SearchRecovery.run(query, fetcher)
        // Project 1.6: a compound question is searched as the asks it contains, but only when the
        // first search came back thin and never more than twice - each request is mobile data.
        val asks = com.codespace.ide.agent.research.ResearchPlanner.decompose(query)
        val extraQueries = com.codespace.ide.agent.research.ResearchPlanner.followUpSearches(
            parent.results.size, asks)
        val round = com.codespace.ide.agent.research.ResearchCancel.generation()
        runCatching {
            if (extraQueries.isNotEmpty()) {
                com.codespace.ide.agent.research.ResearchProgress.step(1, "Searching the question")
            }
        }
        val extraReports = extraQueries.mapIndexedNotNull { i, ask ->
            // Project 1.9: Stop has to stop the spending - a queued subquestion is a request.
            if (!com.codespace.ide.agent.research.ResearchCancel.stillWanted(round)) null
            else {
                runCatching {
                    com.codespace.ide.agent.research.ResearchProgress.step(i + 2, "Searching part " + (i + 2))
                }
                com.codespace.ide.agent.research.SearchRecovery.run(ask, fetcher)
            }
        }
        val allResults = (parent.results + extraReports.flatMap { it.results }).distinctBy { it.url }
        val attempts = parent.attempts + extraReports.flatMap { it.attempts }
        val report = com.codespace.ide.agent.research.SearchRecovery.Report(allResults, attempts)
        val labels = report.attempts.map { it.label() }
        // Project 1.1: the same page reached twice, or a mirror of one already cited, is ONE
        // source. The planner decides which hits are distinct and keeps no host over two slots,
        // then the ledger refuses anything it has already recorded for this task.
        val seenUrls = com.codespace.ide.agent.research.SourceLedger.all().map { it.url }.toSet()
        val candidates = report.results.mapIndexed { i, r ->
            com.codespace.ide.agent.research.ResearchPlanner.Candidate(r.url, r.title, r.snippet, i)
        }
        val quality = HashMap<String, com.codespace.ide.agent.research.SourceQuality.Assessment>()
        candidates.forEach { c ->
            quality[c.url] = com.codespace.ide.agent.research.SourceQuality.assess(
                c.url, c.title, query,
                publishedAt = report.results.firstOrNull { it.url == c.url }?.date.orEmpty(),
            )
        }
        val picked = com.codespace.ide.agent.research.ResearchPlanner.select(
            candidates,
            seenUrls = seenUrls,
            limit = 5,
            // 1.2: a source's KIND outranks where an engine happened to place it.
            priority = { c -> quality[c.url]?.score ?: 0 },
        )
        val noted = ArrayList<com.codespace.ide.agent.research.SourceLedger.Source>()
        if (picked.isNotEmpty() && query.isNotBlank()) {
            picked.forEach { c ->
                noted.add(com.codespace.ide.agent.research.SourceLedger.note(
                    url = c.url, title = c.title, retrievedAt = nowStamp(), excerpt = c.snippet,
                ))
            }
        }
        if (noted.isNotEmpty() || reused.isNotEmpty()) {
            runCatching {
                history.remember(query, System.currentTimeMillis(), (noted + reused).distinctBy { it.url })
            }
        }
        val pickedUrls = picked.map { it.url }.toHashSet()
        val kept = report.results.filter { it.url in pickedUrls }
        val dropped = report.results.size - kept.size
        val body = com.codespace.ide.agent.research.ResultQuality.render(kept, labels)
        val notes = StringBuilder()
        if (extraReports.size < extraQueries.size) {
            notes.append("\n\nStopped after ").append(extraReports.size + 1)
                .append(" of ").append(extraQueries.size + 1)
                .append(" searches because the turn was cancelled; the rest were not run.")
        }
        if (continued != null) {
            notes.append("\n\nThis continues earlier research (\"").append(continued.question)
                .append("\"), so ").append(reused.size)
                .append(" source(s) already read were reused instead of fetched again.")
        }
        if (extraQueries.isNotEmpty()) {
            notes.append("\n\nThe question had ").append(extraQueries.size + 1)
                .append(" parts and the first search was thin, so each part was searched: ")
                .append(extraQueries.joinToString(" | "))
        }
        if (picked.isNotEmpty()) {
            notes.append("\n\nSource quality (kind of source, not search rank): ")
            notes.append(picked.take(5).joinToString("; ") { c ->
                val a = quality[c.url]
                c.url.take(60) + " \u2014 " + (a?.authority?.label ?: "unclassified") +
                    (if (a?.stale == true) ", out of date for this question" else "")
            })
        }
        // 1.3 / 1.4: one brief over what this task has read. It carries the disputes with both
        // sides, claim-level citations, what is unresolved, and whether stopping was honest.
        val ledger = com.codespace.ide.agent.research.SourceLedger.all()
        val brief = com.codespace.ide.agent.research.ResearchSynthesis.build(
            question = query,
            evidence = ledger.map {
                com.codespace.ide.agent.research.ResearchSynthesis.Evidence(
                    it.id, it.url, it.title, it.excerpt, it.publishedAt,
                )
            },
            recovery = if (report.results.isEmpty()) {
                listOf(
                    com.codespace.ide.agent.research.ResearchSynthesis.RecoveryNote(
                        com.codespace.ide.agent.research.ResearchSynthesis.RecoveryKind.NO_RESULTS,
                        labels.joinToString(", ").ifBlank { "all phrasings" },
                        retriable = false,
                    ),
                )
            } else {
                emptyList()
            },
            budget = com.codespace.ide.agent.research.ResearchSynthesis.Budget(
                round = 0, searchesUsed = 1, searchBudget = 6,
            ),
        )
        // Project 1.11: keep the brief as typed data, so another project can consume the bucketed
        // claims instead of scraping the rendered prose.
        runCatching {
            com.codespace.ide.agent.research.ResearchResults.get(context)
                .save(query, System.currentTimeMillis(), brief)
        }
        // 2027-01-01 (owner): a round that ended with evidence missing is WORK LEFT, and the loop has
        // to act on it. It is recorded as state here and read by the turn's gate, so the model is
        // never asked to obey a sentence about stopping and the follow-up searches actually run.
        runCatching {
            if (brief.stop != com.codespace.ide.agent.research.ResearchSynthesis.StopReason.SUFFICIENT) {
                com.codespace.ide.agent.research.ResearchOutcome.record(
                    followUps = brief.followUps,
                    missing = brief.unresolved,
                    conversationId = com.codespace.ide.agent.MemoryScopeState.activeSessionId,
                )
            }
        }
        if (ledger.isNotEmpty() || report.results.isEmpty()) notes.append("\n\n").append(brief.render)
        val notesText = notes.toString()
        // Project 1.10: the progress line must disappear on EVERY exit path, so the panel never
        // shows "Searching 12s" over an answer that already arrived.
        runCatching { com.codespace.ide.agent.research.ResearchProgress.finish() }
        return if (dropped > 0) {
            body + "\n\n" + dropped + " further result(s) were the same page or a duplicate of a " +
                "source already retrieved, so they were not listed twice." + notesText
        } else if (notesText.isNotBlank()) {
            body + notesText
        } else {
            body
        }
    }

    // ── Media ────────────────────────────────────────────────────────────
    private fun uploadFile(path: String, url: String): String {
        return try {
            val f = File(path)
            if (!f.exists()) return "File not found: $path"
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/octet-stream")
            f.inputStream().use { i -> conn.outputStream.use { o -> i.copyTo(o) } }
            val code = conn.responseCode
            "Upload HTTP $code"
        } catch (e: Exception) { "Upload failed: ${e.message}" }
    }

    // ── Package management ───────────────────────────────────────────────
    // fix(#13 hard-bucket, 2026-07-08): npm/pip3/apt binaries only exist inside the
    // Ubuntu proot rootfs — they are NOT on the bare Android host PATH. This tool was
    // the one remaining spot still calling a raw host ProcessBuilder for npm/pip (same
    // root cause runCommand()/git tools elsewhere in this file already fixed — see their
    // comments), so every AI-driven "install this package" request was silently failing
    // (ProcessBuilder throws "No such file or directory", uncaught here) for npm/pip, and
    // for apt didn't even attempt it — it just told the AI to ask a human to type it into
    // a terminal manually, defeating the entire point of an AI package-install tool. Now
    // routes all three through ProotInstaller.execOnce, the same bridge already proven
    // correct for run_command/git — so the SAME 31 tools genuinely work identically for
    // both the in-app chat panel and any terminal-launched AI (Claude Code, Ollama CLI).
    private fun installPackage(manager: String, pkg: String, projectDir: String?, context: Context): String {
        val command = when (manager) {
            "npm" -> "npm install $pkg"
            "pip" -> "pip3 install --break-system-packages $pkg"
            "apt" -> "apt-get install -y $pkg"
            else -> return "Unknown manager: $manager. Use: npm, pip, apt"
        }
        return truncFor("proot_install", ProotInstaller.execOnce(context, command, projectDir))
    }

    // ── ZIP helpers (2026-11-12) ─────────────────────────────────────────────

    /** The workspace a zip path must stay inside. Falls back to /root, the app's working root. */
    private fun zipRoot(context: Context): java.io.File =
        java.io.File(com.codespace.ide.security.TrustState.activeProjectRoot(context) ?: "/root")

    /** `sources` accepts a JSON array, a single string, or a comma-separated list. */
    private fun zipStrings(args: org.json.JSONObject, key: String): List<String> {
        val arr = args.optJSONArray(key)
        if (arr != null) {
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
            return out
        }
        val single = args.optString(key)
        if (single.isBlank()) return emptyList()
        return single.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * 2026-12-25 (owner: "Codex's shape implement it"). Codex's update_goal, on its own door so the
     * execution-boundary scan sees one name per dispatch arm. complete, paused and blocked only: a
     * pause the model chose is refused, and a blocked claim waits for the audit threshold.
     */
    private fun goalUpdate(context: android.content.Context, args: JSONObject): String {
        val dir = context.filesDir
        val conversationId = com.codespace.ide.agent.MemoryScopeState.activeSessionId
        val g = com.codespace.ide.agent.GoalContext.load(dir, conversationId)
            ?: return "No goal is set for this conversation, so there is nothing to update."
        val asked = args.optString("status", "").trim()
        val (next, refusal) = com.codespace.ide.agent.goal.ThreadGoal.update(
            g,
            asked,
            userAskedToPause = args.optBoolean("owner_requested", false),
        )
        if (refusal != null) return refusal
        com.codespace.ide.agent.GoalContext.save(dir, conversationId, next)
        return "Goal status: " + next.status + "."
    }
}
