package com.codespace.ide.agent

import android.content.Context
import com.codespace.ide.diagnostics.AppOutputLog
import org.json.JSONObject
import java.io.File

/**
 * G22 (2026-12-21): the managed policy layer, the last Codex divergence on approval.
 *
 * Codex resolves a tool's approval through a chain whose first link is the MANAGED one
 * (connectors/src/app_tool_policy.rs: `managed_app_tool_approval`, then
 * `app_tool_policy_from_apps_config`):
 *
 *   managed requirement -> per-tool approval_mode -> link default -> app default -> global default -> Auto
 *
 * G20 and G21 gave this app the middle of that chain (per server, per connector) but the head was
 * missing, so the owner's tap was always the last word. A policy file, when present, wins outright:
 * it is not combined with the owner's setting, because a policy a tap can override is not a policy.
 *
 * The file is `managed_policy.json` in the app's private files directory:
 *
 *   { "locked": true, "defaultApprovalMode": "review",
 *     "mcp": { "github": { "approvalMode": "review",
 *                          "tools": { "create_issue": { "approvalMode": "auto" } } } },
 *     "connectors": { "slack": { "approvalMode": "review" } } }
 *
 * Codex's own words are accepted too (prompt, writes, approve, auto): prompt and writes mean REVIEW,
 * auto and approve mean AUTO, so a policy written for Codex is not silently ignored here. A file that
 * cannot be parsed reads as NO policy and is logged, never as a permissive one.
 */
internal object ManagedPolicy {

    const val FILE = "managed_policy.json"

    data class Policy(
        val defaultMode: String? = null,
        /** server -> mode */
        val mcp: Map<String, String> = emptyMap(),
        /** "server/tool" -> mode */
        val mcpTools: Map<String, String> = emptyMap(),
        /** connector id -> mode */
        val connectors: Map<String, String> = emptyMap(),
        val locked: Boolean = false,
    )

    @Volatile private var current: Policy = Policy()
    @Volatile private var loaded = false

    /** Codex's vocabulary mapped onto ours. Unknown words fall to REVIEW, never AUTO. */
    fun normalize(mode: String?): String = when (mode?.trim()?.lowercase()) {
        "auto", "approve" -> McpApproval.AUTO
        // G29: Codex's third word, now that the mode exists here too. Before this it fell to
        // REVIEW, which was safe but made a policy written for Codex narrower than it says.
        "read-only", "readonly", "read_only", "read" -> McpApproval.READ_ONLY
        else -> McpApproval.REVIEW
    }

    /** Pure: the whole file, or a failure the caller turns into "no policy". */
    fun parse(json: String): Policy {
        val o = JSONObject(json)
        val mcp = LinkedHashMap<String, String>()
        val tools = LinkedHashMap<String, String>()
        val connectors = LinkedHashMap<String, String>()
        o.optJSONObject("mcp")?.let { servers ->
            for (name in servers.keys()) {
                val s = servers.optJSONObject(name) ?: continue
                s.optString("approvalMode").takeIf { it.isNotBlank() }?.let { mcp[name] = normalize(it) }
                s.optJSONObject("tools")?.let { ts ->
                    for (tool in ts.keys()) {
                        val t = ts.optJSONObject(tool) ?: continue
                        t.optString("approvalMode").takeIf { it.isNotBlank() }
                            ?.let { tools[name + "/" + tool] = normalize(it) }
                    }
                }
            }
        }
        o.optJSONObject("connectors")?.let { cs ->
            for (id in cs.keys()) {
                val c = cs.optJSONObject(id) ?: continue
                c.optString("approvalMode").takeIf { it.isNotBlank() }
                    ?.let { connectors[id.lowercase()] = normalize(it) }
            }
        }
        return Policy(
            defaultMode = o.optString("defaultApprovalMode").takeIf { it.isNotBlank() }?.let { normalize(it) },
            mcp = mcp,
            mcpTools = tools,
            connectors = connectors,
            locked = o.optBoolean("locked", false),
        )
    }

    fun policy(): Policy = current

    /** Reads the file once. Missing = no policy; unreadable = no policy, said out loud. */
    fun load(context: Context) {
        val f = File(context.filesDir, FILE)
        current = try {
            if (!f.isFile) Policy() else parse(f.readText())
        } catch (e: Exception) {
            AppOutputLog.log("managed policy ignored (" + (e.message ?: "unreadable") + ")", "mcp")
            Policy()
        }
        loaded = true
    }

    fun isLoaded(): Boolean = loaded

    fun mcpMode(server: String): String? = current.mcp[server] ?: current.defaultMode

    fun mcpToolMode(server: String, tool: String): String? =
        current.mcpTools[server + "/" + tool] ?: current.mcp[server] ?: current.defaultMode

    fun connectorMode(id: String): String? =
        current.connectors[id.trim().lowercase()] ?: current.defaultMode

    /** A locked policy is what the panel shows as locked, so a tap is never a silent no-op. */
    fun locks(kind: Kind, id: String): Boolean {
        if (!current.locked) return false
        return when (kind) {
            Kind.MCP_SERVER -> current.mcp.containsKey(id)
            Kind.MCP_TOOL -> current.mcpTools.containsKey(id)
            Kind.CONNECTOR -> current.connectors.containsKey(id.trim().lowercase())
            Kind.DEFAULT -> current.defaultMode != null
        }
    }

    enum class Kind { MCP_SERVER, MCP_TOOL, CONNECTOR, DEFAULT }

    /** Test seams: the gate has no Context, so tests install a policy directly. */
    internal fun primeForTest(p: Policy) { current = p; loaded = true }

    internal fun resetForTest() { current = Policy(); loaded = false }
}
