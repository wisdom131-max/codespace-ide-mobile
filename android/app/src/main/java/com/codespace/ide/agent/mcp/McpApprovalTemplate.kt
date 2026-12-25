package com.codespace.ide.agent.mcp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 2026-12-25 (older gap: MCP approval templates).
 *
 * Codex lets an approval be remembered as a TEMPLATE: approve once, and the same tool (or the whole
 * server) stops asking. Ours could approve a tool for the session only, or flip the global level, so
 * a server used all day meant the same card all day, and the only way out was a blunt global switch.
 *
 * A template is deliberately narrow and never outranks a forced rule: it names one tool on one
 * server, or every tool on one server, and the gate still refuses to honour it when a tool is forced
 * to ask. Nothing here can widen the sandbox, the protected paths or the exec policy; those are
 * guards, not approvals, and a template cannot touch them.
 */
object McpApprovalTemplate {

    private const val FILE = "mcp-approval-templates.json"

    /** "tool" remembers one tool; "server" remembers every tool on that server. */
    const val SCOPE_TOOL = "tool"
    const val SCOPE_SERVER = "server"

    data class Template(val server: String, val tool: String, val scope: String, val at: Long)

    private fun file(context: Context): File = File(context.filesDir, FILE)

    fun list(context: Context): List<Template> = runCatching {
        val f = file(context)
        if (!f.isFile) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val server = o.optString("server").trim()
            if (server.isEmpty()) return@mapNotNull null
            Template(
                server = server,
                tool = o.optString("tool").trim(),
                scope = o.optString("scope", SCOPE_TOOL).let {
                    if (it == SCOPE_SERVER) SCOPE_SERVER else SCOPE_TOOL
                },
                at = o.optLong("at"),
            )
        }
    }.getOrDefault(emptyList())

    private fun save(context: Context, templates: List<Template>): Boolean = runCatching {
        val arr = JSONArray()
        for (t in templates) {
            arr.put(
                JSONObject().put("server", t.server).put("tool", t.tool)
                    .put("scope", t.scope).put("at", t.at),
            )
        }
        file(context).writeText(arr.toString())
        true
    }.getOrDefault(false)

    /** Remember one tool, or every tool on the server. Replaces an existing row for the same pair. */
    fun remember(
        context: Context,
        server: String,
        tool: String,
        scope: String = SCOPE_TOOL,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val s = server.trim()
        if (s.isEmpty()) return false
        val t = if (scope == SCOPE_SERVER) "" else tool.trim()
        if (scope != SCOPE_SERVER && t.isEmpty()) return false
        val kept = list(context).filterNot { it.server == s && it.tool == t }
        return save(context, kept + Template(s, t, scope, now))
    }

    fun forget(context: Context, server: String, tool: String? = null): Boolean {
        val s = server.trim()
        if (s.isEmpty()) return false
        val before = list(context)
        val kept = before.filterNot {
            it.server == s && (tool == null || it.tool == tool.trim())
        }
        return if (kept.size == before.size) false else save(context, kept)
    }

    /** The pure rule: does a template cover this call? */
    fun covers(templates: List<Template>, server: String, tool: String): Boolean {
        // A blank server or tool on either side matches NOTHING. A template with an empty name
        // would otherwise cover every tool there is, which is the one way this could go wrong.
        if (server.isBlank() || tool.isBlank()) return false
        return templates.any { t ->
            t.server.isNotBlank() && t.server == server &&
                (t.scope == SCOPE_SERVER || t.tool == tool)
        }
    }

    /**
     * Does a template cover this TOOL NAME? Names arrive in Codex's shape mcp__server__tool, and a
     * name that is not an MCP tool is never covered: a template must not approve run_command.
     */
    fun isAllowed(context: Context, fullName: String): Boolean {
        val (server, tool) = split(fullName) ?: return false
        return covers(list(context), server, tool)
    }

    /** mcp__server__tool -> (server, tool). Null for anything else. */
    fun split(fullName: String): Pair<String, String>? {
        if (!fullName.startsWith("mcp__")) return null
        val rest = fullName.removePrefix("mcp__")
        val at = rest.indexOf("__")
        if (at <= 0 || at >= rest.length - 2) return null
        return rest.substring(0, at) to rest.substring(at + 2)
    }

    fun describe(context: Context): String {
        val rows = list(context)
        if (rows.isEmpty()) return "No remembered MCP approvals. Every MCP tool asks."
        return "Remembered MCP approvals (" + rows.size + "):\n" + rows.sortedBy { it.server }
            .joinToString("\n") { t ->
                if (t.scope == SCOPE_SERVER) "  " + t.server + ": every tool"
                else "  " + t.server + ": " + t.tool
            }
    }
}
