package com.codespace.ide.agent

import android.content.Context
import com.codespace.ide.data.SkillStore
import com.codespace.ide.security.TrustState
import org.json.JSONObject

/**
 * G24 (2026-12-21, owner: "want the bundle format without the marketplace, meaning a plugin.json
 * you can hand-import to install a set of MCP servers and skills at once").
 *
 * Verified in source: Codex ships plugins as a bundle, `PluginManifest { name, version,
 * description, keywords, paths { skills, onboarding_skill, mcp_servers, apps, hooks }, interface
 * { .. } }` in codex-rs/plugin/src/manifest.rs, and a marketplace that serves them. Antigravity does
 * the same with `plugin.json` plus a marketplace. Neither of those needs to be copied wholesale: a
 * marketplace needs hosting this app does not have, and the owner asked for the bundle only.
 *
 * So this is the bundle half, hand-imported: one `plugin.json` that names a set of MCP servers and
 * skills, installed through the paths that already exist and already validate - `addServerChecked`
 * for a server (which keeps every secret out of the config file and still asks for trust) and
 * `SkillStore.save` for a skill. Nothing here writes a config file directly.
 *
 * Deliberate divergences from Codex's manifest, stated rather than hidden: the definitions are
 * INLINE instead of paths to a directory of files, because a hand-imported bundle is one file the
 * owner pastes; `apps` (connector declarations) and `hooks` are not installable here, because our
 * connectors are server-side OAuth entries the app cannot create from a file; and the `interface`
 * block (logo, screenshots, brand colour) is not carried, because there is no store to render it.
 */
internal object PluginBundle {

    data class Server(
        val name: String,
        val command: String,
        val env: Map<String, String> = emptyMap(),
        val headers: Map<String, String> = emptyMap(),
    )

    data class Skill(val name: String, val description: String, val body: String)

    data class Bundle(
        val name: String,
        val version: String,
        val description: String,
        val servers: List<Server>,
        val skills: List<Skill>,
    )

    class Invalid(message: String) : Exception(message)

    /**
     * Pure parse. Anything it cannot use is refused with the reason, never silently skipped: a
     * bundle that half-installs and says nothing is worse than one that refuses and explains.
     */
    fun parse(json: String): Bundle {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            throw Invalid("that is not a JSON object")
        }
        val name = root.optString("name").trim()
        if (name.isEmpty()) throw Invalid("a bundle needs a name")
        val servers = mutableListOf<Server>()
        root.optJSONObject("mcpServers")?.let { o ->
            for (key in o.keys()) {
                val s = o.optJSONObject(key) ?: throw Invalid("mcpServers.$key is not an object")
                // Codex's shape allows either a spawnable command or a hosted URL; ours takes the
                // same two, because addServerChecked already tells them apart by scheme.
                val command = s.optString("command").trim().ifEmpty {
                    s.optString("url").trim()
                }
                if (command.isEmpty()) throw Invalid("mcpServers.$key needs a command or a url")
                val env = s.optJSONObject("env").toStringMap()
                val headers = s.optJSONObject("headers").toStringMap()
                servers.add(Server(key.trim(), command, env, headers))
            }
        }
        val skills = mutableListOf<Skill>()
        root.optJSONArray("skills")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: throw Invalid("skills[$i] is not an object")
                val skillName = o.optString("name").trim()
                if (skillName.isEmpty()) throw Invalid("skills[$i] needs a name")
                val body = o.optString("body").ifBlank { o.optString("content") }
                if (body.isBlank()) throw Invalid("skills[$i] needs a body")
                skills.add(Skill(skillName, o.optString("description").trim(), body))
            }
        }
        if (servers.isEmpty() && skills.isEmpty()) {
            throw Invalid("a bundle needs at least one MCP server or skill")
        }
        return Bundle(
            name = name,
            version = root.optString("version"),
            description = root.optString("description"),
            servers = servers,
            skills = skills,
        )
    }

    /** Installs what the bundle declares, through the existing, already-validating paths. */
    fun install(context: Context, bundle: Bundle): String {
        val lines = mutableListOf<String>()
        lines.add(
            "Installing " + bundle.name + (if (bundle.version.isBlank()) "" else " " + bundle.version) +
                " (" + bundle.servers.size + " MCP server(s), " + bundle.skills.size + " skill(s)).",
        )
        for (s in bundle.servers) {
            val refusal = McpClientManager.addServerChecked(context, s.name, s.command, s.env, s.headers)
            lines.add(if (refusal == null) "  MCP server added: " + s.name else "  refused " + s.name + ": " + refusal)
        }
        val root = TrustState.activeProjectRoot(context)
        for (sk in bundle.skills) {
            val saved = runCatching {
                SkillStore.save(context, root, sk.name, sk.description, sk.body)
            }
            lines.add(
                saved.fold(
                    onSuccess = { "  skill added: " + sk.name },
                    onFailure = { "  could not save " + sk.name + ": " + it.message },
                ),
            )
        }
        lines.add("Server trust is still asked for per server, and secrets stay encrypted.")
        return lines.joinToString("\n")
    }

    private fun JSONObject?.toStringMap(): Map<String, String> {
        if (this == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (k in keys()) out[k] = optString(k)
        return out
    }
}
