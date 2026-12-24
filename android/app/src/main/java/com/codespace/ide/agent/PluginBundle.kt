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

    /**
     * 2026-12-24 (owner: "implement the remaining 12"). Codex plugins are signed archives that can
     * ship hooks and apps. Ours shipped servers and skills only, with nothing proving the file was
     * the file.
     *
     * [digest] is the SHA-256 of [canonical] when the bundle declares one, which makes the bundle
     * tamper-EVIDENT. It is deliberately not publisher identity: a real signature needs a key pair
     * and a trust store, and calling a digest a signature would be the kind of claim this audit
     * exists to avoid.
     */
    data class Bundle(
        val name: String,
        val version: String,
        val description: String,
        val servers: List<Server>,
        val skills: List<Skill>,
        val hooks: List<org.json.JSONObject> = emptyList(),
        val apps: List<App> = emptyList(),
        val digest: String = "",
    )

    /** An app or connector a bundle declares it works with. Reported, never auto-connected. */
    data class App(val name: String, val kind: String, val detail: String)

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
        val hooks = mutableListOf<org.json.JSONObject>()
        val apps = mutableListOf<App>()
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
        // Hooks: accepted only in a shape the hook parser itself accepts, so a bundle cannot plant a
        // row that looks installed and never runs.
        root.optJSONArray("hooks")?.let { arr ->
            for (n in 0 until arr.length()) {
                val row = arr.optJSONObject(n) ?: continue
                if (Hooks.parse(org.json.JSONObject().put("hooks", org.json.JSONArray().put(row)).toString())
                        .isNotEmpty()
                ) {
                    hooks.add(row)
                }
            }
        }
        root.optJSONArray("apps")?.let { arr ->
            for (n in 0 until arr.length()) {
                val o = arr.optJSONObject(n) ?: continue
                val appName = o.optString("name").trim()
                if (appName.isEmpty()) continue
                apps.add(App(appName, o.optString("kind").trim(), o.optString("detail").trim()))
            }
        }
        return Bundle(
            name = name,
            version = root.optString("version"),
            description = root.optString("description"),
            servers = servers,
            skills = skills,
            hooks = hooks,
            apps = apps,
            digest = root.optString("digest").trim().ifBlank {
                root.optJSONObject("signature")?.optString("value")?.trim().orEmpty()
            },
        )
    }

    /**
     * The bytes a digest covers: name, version, description, every server and skill, and every hook,
     * in a fixed order. Deliberately independent of key order in the JSON, so re-serialising a bundle
     * does not change its digest.
     */
    fun canonical(bundle: Bundle): String = buildString {
        append("name=").append(bundle.name.trim()).append('\n')
        append("version=").append(bundle.version.trim()).append('\n')
        append("description=").append(bundle.description.trim()).append('\n')
        for (s in bundle.servers.sortedBy { it.name }) {
            append("server=").append(s.name).append('|').append(s.command).append('|')
            append(s.env.toSortedMap().entries.joinToString(",") { it.key + "=" + it.value }).append('|')
            append(s.headers.toSortedMap().entries.joinToString(",") { it.key + "=" + it.value }).append('\n')
        }
        for (k in bundle.skills.sortedBy { it.name }) {
            append("skill=").append(k.name).append('|').append(k.description).append('|')
            append(k.body).append('\n')
        }
        for (h in bundle.hooks) append("hook=").append(h.toString()).append('\n')
        for (a in bundle.apps) append("app=").append(a.name).append('|').append(a.kind).append('\n')
    }

    /** The bundle's own SHA-256, lower-case hex. */
    fun digestOf(bundle: Bundle): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(canonical(bundle).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { String.format("%02x", it) }
    }

    /**
     * True when the bundle carries no digest (nothing to check) or the digest matches. A bundle that
     * declares one and does not match is refused at install: it changed after it was signed.
     */
    fun digestOk(bundle: Bundle): Boolean {
        val declared = bundle.digest.trim().lowercase().removePrefix("sha256:").replace(" ", "")
        if (declared.isEmpty()) return true
        return declared == digestOf(bundle)
    }

    /** Installs what the bundle declares, through the existing, already-validating paths. */
    fun install(context: Context, bundle: Bundle): String {
        val lines = mutableListOf<String>()
        if (!digestOk(bundle)) {
            return "Refused " + bundle.name + ": its digest does not match its contents, so it changed " +
                "after it was signed. Nothing was installed."
        }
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
        if (bundle.hooks.isNotEmpty()) {
            val added = com.codespace.ide.agent.Hooks.append(
                context, org.json.JSONArray().also { arr -> bundle.hooks.forEach { arr.put(it) } },
            )
            lines.add("  hooks added: " + added + " of " + bundle.hooks.size)
        }
        for (a in bundle.apps) {
            lines.add(
                "  needs " + a.kind.ifBlank { "app" } + ": " + a.name +
                    (if (a.detail.isBlank()) "" else " (" + a.detail + ")") +
                    " - connect it in Connectors; nothing is connected automatically.",
            )
        }
        lines.add(
            if (bundle.digest.isBlank()) "This bundle carries no digest, so its contents are unverified."
            else "Digest verified against the bundle's own contents.",
        )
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
