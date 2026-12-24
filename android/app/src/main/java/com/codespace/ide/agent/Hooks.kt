package com.codespace.ide.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 2026-12-22 (owner): "Fix the hooks". The app had none, and Antigravity IDE ships five events
 * (PreToolUse, PostToolUse, PreInvocation, PostInvocation, Stop), matched by tool name or regular
 * expression - verified in its shipped JS. This is the same five, read from a file the owner can
 * edit rather than from a UI, because a hook is a command, and a command is easier to write in a
 * file than to type into five boxes.
 *
 * THE FILE. filesDir/hooks.json:
 *
 *   { "hooks": [
 *       { "event": "PreToolUse",  "matcher": "write_file|create_file",
 *         "command": "test -f .allow-writes", "timeout_ms": 5000 },
 *       { "event": "PostToolUse", "matcher": "", "command": "logger -t vncode" },
 *       { "event": "Stop",        "command": "notify-send done" }
 *   ] }
 *
 * WHAT A HOOK MAY DO. Exactly one thing beyond observing: a PreToolUse hook that exits non-zero
 * REFUSES the call, and its output becomes the refusal the model reads. Every other event is
 * observation only - a hook that fails there is reported and never blocks work, because a broken
 * hook must not be able to stop the owner's own copilot.
 *
 * NOTHING IS RUN FROM A STRING. The command goes to `sh -c` as one argument, the payload goes in on
 * stdin as JSON, and the process is bounded by timeout_ms so a hung hook cannot hang a turn.
 */
object Hooks {

    const val PRE_TOOL = "PreToolUse"
    const val POST_TOOL = "PostToolUse"
    const val PRE_INVOCATION = "PreInvocation"
    const val POST_INVOCATION = "PostInvocation"
    const val STOP = "Stop"

    /**
     * 2026-12-24: Codex fires five events and two of them are not ours: session_start and
     * user_prompt_submit. A hook file written for Codex could not run here and ours could not run
     * there. Both names are now accepted and fired, so one config works on both.
     */
    const val SESSION_START = "session_start"
    const val USER_PROMPT_SUBMIT = "user_prompt_submit"
    val EVENTS = listOf(
        PRE_TOOL, POST_TOOL, PRE_INVOCATION, POST_INVOCATION, STOP, SESSION_START, USER_PROMPT_SUBMIT,
    )

    const val MAX_TIMEOUT_MS = 30_000L
    const val DEFAULT_TIMEOUT_MS = 5_000L

    data class Hook(
        val event: String,
        val matcher: String,
        val command: String,
        val timeoutMs: Long,
    )

    data class Outcome(
        val refused: Boolean,
        val output: String,
        val ran: Int,
    )

    fun file(context: Context): File = File(context.filesDir, "hooks.json")

    /**
     * 2026-12-22 (owner): "the hooks file sits in the app's private folder so I cannot create it".
     * The project's own hooks.json is read as well, from the workspace root the app already tracks,
     * so a hook lives beside the code it belongs to and is edited with the editor he already has.
     * Both files are merged, the app's own first; a malformed file is skipped whole rather than
     * half-read, because a hook is either understood or it is not.
     */
    fun projectFile(context: Context): File? {
        val root = runCatching { com.codespace.ide.security.TrustState.activeProjectRoot(context) }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return File(root, "hooks.json")
    }

    /** Every hook file this build reads, in order. */
    fun files(context: Context): List<File> =
        listOfNotNull(file(context).takeIf { it.isFile }, projectFile(context)?.takeIf { it.isFile })

    /** Parse the file's text. Unknown events and blank commands are dropped, never guessed at. */
    fun parse(json: String): List<Hook> {
        val arr = runCatching { JSONObject(json).optJSONArray("hooks") }.getOrNull() ?: return emptyList()
        return parseArray(arr)
    }

    private fun parseArray(arr: JSONArray): List<Hook> {
        val out = ArrayList<Hook>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val event = o.optString("event").trim()
            if (event !in EVENTS) continue
            val command = o.optString("command").trim()
            if (command.isEmpty()) continue
            out.add(
                Hook(
                    event = event,
                    matcher = o.optString("matcher").trim(),
                    command = command,
                    timeoutMs = o.optLong("timeout_ms", DEFAULT_TIMEOUT_MS)
                        .coerceIn(200L, MAX_TIMEOUT_MS),
                ),
            )
        }
        return out
    }

    /** Every hook configured for this event that matches [toolName]. A blank matcher matches all. */
    fun forEvent(context: Context, event: String, toolName: String? = null): List<Hook> =
        files(context)
            .flatMap { f -> runCatching { parse(f.readText()) }.getOrDefault(emptyList()) }
            .filter { it.event == event && matches(it.matcher, toolName) }

    /**
     * Antigravity matches a tool by name or by regular expression. A matcher that is not a valid
     * regex is compared as a plain name, because a typo in a hook file must not silently match
     * every tool.
     */
    fun matches(matcher: String, toolName: String?): Boolean {
        if (matcher.isBlank()) return true
        if (toolName == null) return false
        val asRegex = runCatching { Regex(matcher) }.getOrNull()
        return if (asRegex != null) asRegex.containsMatchIn(toolName) else matcher == toolName
    }

    /**
     * Run one event. Returns the combined outcome; [Outcome.refused] is true only when a PreToolUse
     * hook exits non-zero.
     */
    fun fire(
        context: Context,
        event: String,
        payload: JSONObject,
        toolName: String? = null,
    ): Outcome {
        val hooks = forEvent(context, event, toolName)
        if (hooks.isEmpty()) return Outcome(refused = false, output = "", ran = 0)
        val body = payload.toString()
        val outputs = ArrayList<String>()
        var refused = false
        var ran = 0
        for (h in hooks) {
            ran++
            val result = runOne(h, body)
            if (result.isNotBlank()) outputs.add(result.trim())
            if (event == PRE_TOOL && result.startsWith(FAIL_PREFIX)) refused = true
        }
        return Outcome(refused = refused, output = outputs.joinToString("\n"), ran = ran)
    }

    private const val FAIL_PREFIX = "HOOK_FAILED:"

    private fun runOne(hook: Hook, payload: String): String {
        val proc = runCatching {
            ProcessBuilder("sh", "-c", hook.command)
                .redirectErrorStream(true)
                .start()
        }.getOrElse { t ->
            return FAIL_PREFIX + " could not start (" + (t.message ?: "unknown") + ")"
        }
        return runCatching {
            proc.outputStream.use { it.write(payload.toByteArray()) }
            val text = StringBuilder()
            val reader = proc.inputStream.bufferedReader()
            val deadline = System.currentTimeMillis() + hook.timeoutMs
            val readerThread = Thread {
                runCatching {
                    reader.forEachLine { line -> synchronized(text) { text.append(line).append('\n') } }
                }
            }
            readerThread.isDaemon = true
            readerThread.start()
            val finished = proc.waitFor(hook.timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                runCatching { proc.destroyForcibly() }
                return FAIL_PREFIX + " timed out after " + hook.timeoutMs + "ms"
            }
            readerThread.join(500)
            val code = proc.exitValue()
            val body = synchronized(text) { text.toString().trim() }
            when {
                code == 0 -> body
                else -> FAIL_PREFIX + " exit " + code + (if (body.isBlank()) "" else ": " + body)
            }
        }.getOrElse { t ->
            FAIL_PREFIX + " " + (t.message ?: "unknown")
        }
    }

    /** The refusal a PreToolUse hook produces, or null when the call may proceed. */
    fun refusal(context: Context, toolName: String, arguments: JSONObject): String? {
        val outcome = fire(
            context,
            PRE_TOOL,
            JSONObject().put("event", PRE_TOOL).put("tool", toolName).put("arguments", arguments),
            toolName,
        )
        if (!outcome.refused) return null
        return "Refused by a hook for " + toolName + ": " +
            outcome.output.ifBlank { "the hook did not say why" } +
            "\nNothing was run. Change the hook in " + file(context).absolutePath + " or ask the owner."
    }

    /** PostToolUse: observation only, never blocks. */
    fun afterTool(context: Context, toolName: String, arguments: JSONObject, result: String) {
        runCatching {
            fire(
                context,
                POST_TOOL,
                JSONObject()
                    .put("event", POST_TOOL)
                    .put("tool", toolName)
                    .put("arguments", arguments)
                    .put("result", result.take(4000)),
                toolName,
            )
        }
    }

    /** PreInvocation / PostInvocation / Stop: one payload, no tool name. */
    fun turn(context: Context, event: String, extra: JSONObject = JSONObject()) {
        runCatching {
            fire(context, event, JSONObject().put("event", event).put("turn", extra))
        }
    }
}
