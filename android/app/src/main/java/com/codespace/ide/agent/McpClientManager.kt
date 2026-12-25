package com.codespace.ide.agent

import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import android.content.Context
import com.codespace.ide.data.SecureTokenStore
import com.codespace.ide.diagnostics.AppOutputLog
import com.codespace.ide.terminal.ProotInstaller
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.PrintWriter
import java.util.concurrent.ConcurrentHashMap
import java.io.File

/**
 * McpClientManager — real external MCP server support (stdio transport).
 *
 * DESIGN (confirmed with Wisdom 2026-09-07):
 * - Servers run INSIDE the existing Ubuntu proot session (npx/uvx-style
 *   commands work there). Spawn reuses ProotInstaller.launchArgs() — same
 *   machinery as AgentTools/PackageManagerPane commands, but keeps the
 *   process ALIVE with clean stdin/stdout pipes (no fd-1/2 binds, no merged
 *   streams) so JSON-RPC messages flow uncorrupted.
 * - LAZY lifecycle: nothing spawns at app launch. First chat message (docs
 *   discovery) or first mcp_ tool call starts a server. Stop via UI button.
 * - Env vars (may contain API keys) go through SecureTokenStore — same
 *   encrypted Keystore-backed storage as the AI provider keys. The config
 *   file only stores the VAR NAME -> secret KEY mapping, never the value.
 * - Tool names: mcp_<server>_<tool>. Bridged into AgentTools.executeTool's
 *   existing dispatch, so the SAME AgentFlowGate AUTO/MANUAL approval flow
 *   gates external tools — zero new approval mechanism.
 * - 60s per tools/call timeout. Missing Node/Python runtimes are DETECTED
 *   and reported (never silent-failed); install goes through the existing
 *   package-manager flow (ProotInstaller.execOnce with Output-tab logging).
 *
 * Protocol: MCP stdio = newline-delimited JSON-RPC 2.0 (spec 2024-11-05).
 * initialize -> notifications/initialized -> tools/list -> tools/call.
 */
object McpClientManager {

    data class McpServerConfig(
        val name: String,
        var command: String,
        var enabled: Boolean = true,
        val disabledTools: MutableList<String> = mutableListOf(),
        /**
         * G16 (2026-12-20): Codex's `enabled_tools` allow-list. Verified in source
         * (codex-rs/config/src/mcp_types.rs): "When set, only these tools will be registered", and
         * `disabled_tools` is applied AFTER it. This app only had the deny-list, so a server with
         * 288 tools could not be narrowed to the four the owner actually uses.
         */
        val enabledTools: MutableList<String> = mutableListOf(),
        /**
         * G22 (2026-12-21): Codex's per-tool `McpServerToolConfig { approval_mode, .. }`
         * (codex-rs/config/src/mcp_types.rs:84). A server can ask in general and still run one
         * read-only tool without asking, which the server-wide mode could not express.
         */
        val toolApprovals: MutableMap<String, String> = mutableMapOf(),
        /**
         * G16: Codex's `startup_timeout_sec` and `tool_timeout_sec`, per server, verified in the
         * same file. This app had one 30s init and one 60s call for EVERY server, so a heavy server
         * could not be given longer and a fast one could not fail faster. null means "use the
         * default", which is the old behaviour.
         */
        var startupTimeoutSec: Int? = null,
        var toolTimeoutSec: Int? = null,
        /**
         * G20: per-server approval. [McpApproval.REVIEW] (the default) keeps the old rule that an
         * MCP call always asks; [McpApproval.AUTO] is chosen by the owner in the panel and lets this
         * server's tools run without a card. An unreadable value reads as REVIEW.
         */
        var approvalMode: String = McpApproval.REVIEW,
        val envKeys: MutableMap<String, String> = mutableMapOf(),
        // 2026-12-19 (owner, "fill up all the gaps"): a remote server usually wants an API key or
        // an Authorization header. Names live in the config, values live in SecureTokenStore, so
        // the config file never holds a secret.
        val headers: MutableMap<String, String> = mutableMapOf(),
        /**
         * 2026-12-19 (owner): VS Code keeps TWO sampling permissions per server and so do we.
         * null means never asked; true and false are answers the owner gave and we must not
         * re-ask. A No is as durable as a Yes.
         */
        var samplingDuringChat: Boolean? = null,
        var samplingOutsideChat: Boolean? = null,
        val samplingModels: MutableList<String> = mutableListOf(),
    )

    data class ExternalTool(
        val server: String,
        val name: String,
        val description: String,
        val inputSchema: JSONObject,
        /** G20: the owning server's approval mode, cached so the gate needs no Context. */
        val approvalMode: String = McpApproval.REVIEW,
        /**
         * G29: MCP's annotations.readOnlyHint, as the SERVER declared it. null means it declared
         * nothing, which READ_ONLY mode treats as "may change something" rather than as a promise.
         */
        val readOnlyHint: Boolean? = null,
    )

    // R9-C — MCP prompts capability (surfaced as read-only chat skills).
    // Prompts are OPTIONAL in the MCP spec: absence of the capability is
    // normal, never an error (caught + cached-empty below).
    data class ExternalPrompt(
        val server: String,
        val name: String,
        val description: String,
        val firstArgName: String?,  // single optional text arg (mobile-simple)
    )

    private val promptsCache = ConcurrentHashMap<String, List<ExternalPrompt>>()

    // GAP (2026-12-05): the third MCP primitive. `tools` and `prompts` were implemented; `resources`
    // appeared ZERO times in this file, so a server exposing its data by URI (a file, a schema, a
    // document) had no way to be read. Resources are read-only by definition, which is why they need
    // no approval card beyond the MCP rule the gate already forces.
    data class ExternalResource(
        val server: String,
        val uri: String,
        val name: String,
        val description: String,
        val mimeType: String,
    )

    private val resourcesCache = ConcurrentHashMap<String, List<ExternalResource>>()

    private const val PROTOCOL_VERSION = "2024-11-05"
    const val CALL_TIMEOUT_MS = 60_000L
    private const val INIT_TIMEOUT_MS = 30_000L

    /** G16: the per-server startup timeout in milliseconds. Codex calls this startup_timeout_sec. */
    fun startupTimeoutMs(cfg: McpServerConfig): Long =
        ((cfg.startupTimeoutSec ?: 30).coerceIn(1, 600)) * 1000L

    /** G16: the per-server tool-call timeout in milliseconds. Codex calls this tool_timeout_sec. */
    fun toolTimeoutMs(cfg: McpServerConfig): Long =
        ((cfg.toolTimeoutSec ?: 60).coerceIn(1, 3_600)) * 1000L
    private const val CHANNEL = "mcp"

    private val sessions = ConcurrentHashMap<String, McpTransport>()
    private val toolsCache = ConcurrentHashMap<String, ExternalTool>() // "mcp__<server>__<tool>" -> tool
    @Volatile private var discoveryStarted = false

    // ── Config (mcp_servers.json in filesDir) ───────────────────────────────

    fun configFile(context: Context): File = File(context.filesDir, "mcp_servers.json")

    /**
     * G17 (2026-12-20): Codex's cached tool catalog, verified in source
     * (codex-mcp/src/connection_manager/tool_catalog.rs, and McpStartupReadiness::Catalog in
     * config/src/mcp_types.rs: "Allow a valid cached tool catalog while the live connection starts.
     * Tool execution still requires the current connection.").
     *
     * Why this app needed it: discovery awaited every server one after another, so a cold start
     * with slow servers paid their timeouts ADDED TOGETHER before the first message could go, and a
     * server that was merely slow looked like a server with no tools at all.
     */
    fun catalogFile(context: Context): File = File(context.filesDir, "mcp_tool_catalog.json")

    /** Servers mid-handshake: their cached tools must not be pruned as "dead" while they connect. */
    private val connecting: MutableSet<String> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    @Synchronized
    fun saveCatalog(context: Context) {
        try {
            val body = McpCatalog.encode(toolsCache.values)
            if (!com.codespace.ide.util.AtomicJson.write(catalogFile(context), body)) {
                AppOutputLog.log("mcp catalog save FAILED (write refused or disk full)", CHANNEL)
            }
        } catch (e: Exception) {
            AppOutputLog.log("mcp catalog save failed: ${e.message}", CHANNEL)
        }
    }

    /**
     * Load the cached catalog for every ENABLED server whose tools are not already in memory. A
     * server that has since been disabled or removed contributes nothing: McpCatalog.decode drops
     * those rows, so the catalog can never resurrect a server the owner deleted.
     */
    @Synchronized
    fun loadCatalogIntoCache(context: Context) {
        val f = catalogFile(context)
        if (!f.exists()) return
        val enabled = loadConfig(context).filter { it.enabled }.map { it.name }.toSet()
        try {
            for (tool in McpCatalog.decode(f.readText(), enabled)) {
                val key = McpCatalog.key(tool.server, tool.name)
                if (!toolsCache.containsKey(key)) toolsCache[key] = tool
            }
        } catch (e: Exception) {
            // A corrupt catalog is a reason to rebuild it, not a reason to fail discovery.
            AppOutputLog.log("mcp catalog unreadable, rebuilding: ${e.message}", CHANNEL)
        }
    }

    /**
     * LIFECYCLE (2026-11-12): a corrupt config used to parse to an EMPTY list, which looks exactly
     * like "you have no servers" and invites the user to re-add them by hand. The file is now moved
     * aside (never deleted) so the servers can be recovered by hand, and the failure is logged.
     */
    private fun quarantineConfig(f: File, reason: String) {
        try {
            val dest = File(f.parentFile, f.name + ".corrupt-" + System.currentTimeMillis())
            if (f.renameTo(dest)) {
                AppOutputLog.log("mcp config unreadable ($reason); moved to ${dest.name}", CHANNEL)
            } else {
                AppOutputLog.log("mcp config unreadable ($reason); could not move it aside", CHANNEL)
            }
        } catch (e: Exception) {
            AppOutputLog.log("mcp config quarantine failed: ${e.message}", CHANNEL)
        }
    }

    /** 2026-12-24: the configured server names, for anything that must know what exists. */
    fun configuredServerNames(context: Context): List<String> =
        runCatching { loadConfig(context).map { it.name } }.getOrDefault(emptyList())

    fun loadConfig(context: Context): MutableList<McpServerConfig> {
        val parsed = readConfig(context)
        refreshToolOverrides(parsed)
        return parsed
    }

    private fun readConfig(context: Context): MutableList<McpServerConfig> {
        val f = configFile(context)
        if (!f.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(f.readText())
            val list = mutableListOf<McpServerConfig>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val cfg = McpServerConfig(
                    o.getString("name"),
                    o.getString("command"),
                    o.optBoolean("enabled", true),
                )
                val dt = o.optJSONArray("disabledTools")
                if (dt != null) for (j in 0 until dt.length()) cfg.disabledTools.add(dt.getString(j))
                val et = o.optJSONArray("enabledTools")
                if (et != null) for (j in 0 until et.length()) cfg.enabledTools.add(et.getString(j))
                if (o.has("startupTimeoutSec") && !o.isNull("startupTimeoutSec")) {
                    cfg.startupTimeoutSec = o.optInt("startupTimeoutSec")
                }
                if (o.has("toolTimeoutSec") && !o.isNull("toolTimeoutSec")) {
                    cfg.toolTimeoutSec = o.optInt("toolTimeoutSec")
                }
                val ek = o.optJSONObject("envKeys")
                if (ek != null) for (k in ek.keys()) cfg.envKeys[k] = ek.getString(k)
                val hd = o.optJSONObject("headers")
                if (hd != null) for (k in hd.keys()) cfg.headers[k] = hd.getString(k)
                if (o.has("samplingDuringChat") && !o.isNull("samplingDuringChat")) {
                    cfg.samplingDuringChat = o.getBoolean("samplingDuringChat")
                }
                if (o.has("samplingOutsideChat") && !o.isNull("samplingOutsideChat")) {
                    cfg.samplingOutsideChat = o.getBoolean("samplingOutsideChat")
                }
                o.optJSONArray("samplingModels")?.let { arr ->
                    for (i in 0 until arr.length()) cfg.samplingModels.add(arr.optString(i))
                }
                list.add(cfg)
            }
            list
        } catch (e: Exception) {
            quarantineConfig(f, e.message ?: "parse error")
            mutableListOf()
        }
    }

    fun saveConfig(context: Context, list: List<McpServerConfig>) {
        try {
            val arr = JSONArray()
            for (c in list) {
                val o = JSONObject()
                    .put("name", c.name)
                    .put("command", c.command)
                    .put("enabled", c.enabled)
                o.put("disabledTools", JSONArray(c.disabledTools))
                o.put("enabledTools", JSONArray(c.enabledTools))
                c.startupTimeoutSec?.let { o.put("startupTimeoutSec", it) }
                c.toolTimeoutSec?.let { o.put("toolTimeoutSec", it) }
                val ek = JSONObject()
                c.envKeys.forEach { (k, v) -> ek.put(k, v) }
                o.put("envKeys", ek)
                val hd = JSONObject()
                c.headers.forEach { (k, v) -> hd.put(k, v) }
                o.put("headers", hd)
                c.samplingDuringChat?.let { o.put("samplingDuringChat", it) }
                c.samplingOutsideChat?.let { o.put("samplingOutsideChat", it) }
                val sm = JSONArray()
                c.samplingModels.forEach { sm.put(it) }
                o.put("samplingModels", sm)
                arr.put(o)
            }
            // LIFECYCLE: the config was the last non-atomic JSON write in this family. A truncated
            // write loses every server's command and env mapping, so it goes through AtomicJson.
            if (!com.codespace.ide.util.AtomicJson.write(configFile(context), arr.toString(2))) {
                AppOutputLog.log("mcp config save FAILED (write refused or disk full)", CHANNEL)
            }
        } catch (e: Exception) {
            AppOutputLog.log("mcp config save failed: ${e.message}", CHANNEL)
        }
        // Config changed — next chat re-discovers docs.
        // CH10 (P4h note): this latch reset already covered add/remove/toggle at the
        // saveConfig choke point; the NEW CH10 pieces are invalidateTools (stale
        // tools die with the server) + lastDiscoveryErrors (failures render in the
        // MCP panel rows, not Output-only).
        discoveryStarted = false
    }

    /**
     * CH10 (P4h): wipe a server's cached tools (delete/disable). Stale tools must
     * not stay callable after the config change removed them.
     */
    private fun invalidateTools(name: String) {
        val prefix = "mcp__${name}__"
        val it = toolsCache.entries.iterator()
        while (it.hasNext()) { if (it.next().key.startsWith(prefix)) it.remove() }
    }

    fun serverNameRaw(name: String): String =
        name.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_")

    fun addServer(context: Context, name: String, command: String): Boolean =
        addServerChecked(context, name, command) == null

    /**
     * LIFECYCLE: the add path with the reason it refused. The old Boolean gave the UI one sentence
     * ("name blank or duplicate") for five different mistakes; every refusal now names the rule that
     * failed so the user can fix it without guessing.
     */
    fun addServerChecked(
        context: Context,
        name: String,
        command: String,
        env: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): String? {
        val list = loadConfig(context)
        McpLifecycle.validateNewServer(name, command, list.map { it.name })?.let { return it }
        val clean = name.trim()
        val store = SecureTokenStore(context)
        val envKeys = mutableMapOf<String, String>()
        for ((varName, value) in env) {
            if (value.isBlank()) continue
            val slot = "mcp_" + clean.lowercase().replace(' ', '_') + "_env_" + varName
            store.setAiKey(slot, value)
            envKeys[varName] = slot
        }
        val headerKeys = mutableMapOf<String, String>()
        for ((headerName, value) in headers) {
            if (value.isBlank()) continue
            val slot = "mcp_" + clean.lowercase().replace(' ', '_') + "_hdr_" + headerName.lowercase()
            store.setAiKey(slot, value)
            headerKeys[headerName] = slot
        }
        list.add(McpServerConfig(clean, command.trim(), envKeys = envKeys, headers = headerKeys))
        saveConfig(context, list)
        AppOutputLog.log("mcp server added: $clean", CHANNEL)
        return null
    }

    fun removeServer(context: Context, name: String) {
        val list = loadConfig(context)
        val cfg = list.find { it.name == name } ?: return
        // Wipe env secrets (SecureTokenStore) — config only held the mapping.
        for (secretKey in cfg.envKeys.values) {
            try { SecureTokenStore(context).setAiKey(secretKey, null) } catch (_: Exception) {}
        }
        invalidateTools(name)  // CH10 (P4h): stale tools die with the server
        stopServer(name)
        // G19: the OAuth token dies with the server, so re-adding it starts from no login.
        McpOAuthFlow.clearTokens(context, name)
        needsLogin.value = needsLogin.value - name
        saveConfig(context, list.filter { it.name != name })
        AppOutputLog.log("mcp server removed: $name", CHANNEL)
    }

    fun setEnabled(context: Context, name: String, enabled: Boolean) {
        val list = loadConfig(context)
        val cfg = list.find { it.name == name } ?: return
        cfg.enabled = enabled
        if (!enabled) { stopServer(name); invalidateTools(name) }  // CH10 (P4h)
        if (enabled) {
            // D2: turning a server back on is the owner asking for another attempt. The old failure
            // stayed on the record, so the panel kept the error and discovery kept skipping it.
            lastDiscoveryErrors.value = lastDiscoveryErrors.value - name
            discoveryErrorAt.remove(name)
            ioScope.launch { runCatching { refreshServerTools(context, cfg) } }
        }
        saveConfig(context, list)
    }

    fun setToolDisabled(context: Context, server: String, tool: String, disabled: Boolean) {
        val list = loadConfig(context)
        val cfg = list.find { it.name == server } ?: return
        if (disabled) {
            if (!cfg.disabledTools.contains(tool)) cfg.disabledTools.add(tool)
        } else {
            cfg.disabledTools.remove(tool)
        }
        saveConfig(context, list)
    }

    fun setCommand(context: Context, name: String, command: String): String? {
        McpLifecycle.validateCommand(command)?.let { return it }
        val list = loadConfig(context)
        val cfg = list.find { it.name == name } ?: return "No server named $name"
        cfg.command = command.trim()
        stopServer(name) // restart required for a changed command
        saveConfig(context, list)
        return null
    }

    // ── Env vars via SecureTokenStore (encrypted, Keystore-backed) ─────────

    fun envSecretKey(server: String, varName: String): String =
        "mcp_env_${serverNameRaw(server)}_${varName.trim().uppercase()}"

    fun setEnvVar(context: Context, server: String, varName: String, value: String) {
        val varClean = varName.trim()
        if (varClean.isEmpty()) return
        val secretKey = envSecretKey(server, varClean)
        SecureTokenStore(context).setAiKey(secretKey, value)
        val list = loadConfig(context)
        val cfg = list.find { it.name == serverNameRaw(server) } ?: return
        cfg.envKeys[varClean] = secretKey
        saveConfig(context, list)
        stopServer(serverNameRaw(server)) // restart required to pick up env
        AppOutputLog.log("mcp env var set for '$server': $varClean (stored encrypted)", CHANNEL)
    }

    fun getEnvVar(context: Context, server: String, varName: String): String? =
        SecureTokenStore(context).aiKey(envSecretKey(server, varName))

    // ── Runtime prerequisite detection (never fail silently) ────────────────

    /** "node" | "uv" | "python3" | null when the command has no known requirement. */
    /**
     * 2026-12-21: the oldest Node this app will treat as present. rea needs 22, and every other
     * server this build ships works on 22, so 22 is the floor rather than a preference.
     */
    const val MIN_NODE_MAJOR: Int = 22

    fun requiredRuntime(command: String): String? {
        val head = command.trim().split(Regex("\\s+")).firstOrNull()?.lowercase() ?: return null
        return when (head) {
            "npx", "npm", "node" -> "node"
            "uvx", "uv" -> "uv"
            "python", "python3" -> "python3"
            else -> null
        }
    }

    /** True when the required runtime binary exists inside the proot rootfs. */
    fun runtimePresent(context: Context, runtime: String): Boolean {
        // 2026-12-21 (owner): "raising my node is a good idea for you to do just make sure to make
        // everything work so users don't stress themselves". Every npx-based MCP server inherits
        // this runtime, and rea-agents 6.4.0 refuses anything below 22 with "REA requires ...; this
        // process runs Node.js v20". The old probe asked only "does npx exist", so a Node 20
        // reported healthy and nothing ever upgraded it.
        val probe = when (runtime) {
            "node" -> "node -v 2>/dev/null | sed 's/^v//' | cut -d. -f1"
            "uv" -> "command -v uvx || command -v uv"
            else -> "command -v python3"
        }
        val out = ProotInstaller.execOnce(context, probe, timeoutSeconds = 20)
        if (out.isBlank() || out.startsWith("Error") || out.contains("Exit code")) return false
        if (runtime == "node") {
            val major = out.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }
                ?.toIntOrNull()
            return major != null && major >= MIN_NODE_MAJOR
        }
        return out.contains("/")
    }

    /** Install a missing runtime through the existing package-manager flow. */
    fun installRuntime(context: Context, runtime: String): String {
        val cmd = when (runtime) {
            // NodeSource 22 rather than the distro package: Ubuntu 25.04 ships 20, and an
            // upgrade is only needed when the probe above found something older.
            "node" -> "( command -v node >/dev/null 2>&1 && node -v | grep -qE '^v(2[2-9]|[3-9][0-9])\\.' ) || " +
                "( apt-get remove --purge nodejs npm -y 2>/dev/null; " +
                "curl -fsSL https://deb.nodesource.com/setup_22.x | bash - && " +
                "apt-get install -y -qq nodejs )"
            "uv" -> "pip3 install -q uv || pip3 install -q uv --break-system-packages"
            else -> "apt-get update -qq && apt-get install -y -qq python3 python3-pip"
        }
        return ProotInstaller.execOnce(context, cmd, timeoutSeconds = 900, logToOutput = true)
    }

    // ── Session lifecycle (lazy) ────────────────────────────────────────────

    fun isRunning(name: String): Boolean = sessions[name]?.alive == true

    private fun session(context: Context, cfg: McpServerConfig): McpTransport {
        sessions[cfg.name]?.let { if (it.alive) return it }
        synchronized(this) {
            var s = sessions[cfg.name]
            if (s != null && s.alive) return s
            val env = mutableMapOf<String, String>()
            for ((varName, secretKey) in cfg.envKeys) {
                val v = try { SecureTokenStore(context).aiKey(secretKey) } catch (_: Exception) { null }
                if (!v.isNullOrBlank()) env[varName] = v
            }
            // 2026-12-19 (owner): a command that is a URL is a remote server, so it gets the HTTP
            // or SSE transport instead of a process. Nothing about the local path changes.
            val target = cfg.command.trim()
            s = if (target.startsWith("http://") || target.startsWith("https://")) {
                val hdrs = mutableMapOf<String, String>()
                for ((headerName, secretKey) in cfg.headers) {
                    val v = try { SecureTokenStore(context).aiKey(secretKey) } catch (_: Exception) { null }
                    if (!v.isNullOrBlank()) hdrs[headerName] = v
                }
                McpHttpTransport(
                    cfg.name, target, hdrs,
                    // G19: read fresh every request, so a refresh lands without a reconnect.
                    bearer = { McpOAuthFlow.storedTokens(context, cfg.name)?.accessToken },
                    onUnauthorized = { challenge -> handleUnauthorized(context, cfg, challenge) },
                )
            } else {
                McpServerSession(cfg.name, cfg.command, env)
            }
            s.start(context)
            sessions[cfg.name] = s
            return s
        }
    }

    /** First-chat lazy discovery: spawn each enabled server once, tools/list, cache docs. */
    @Volatile private var warmStarted = false
    private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** D2: one-off work that must outlive the call that started it (a retry after enabling). */
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * OWNER REPORT (2026-11-24): "you told me you were going to add pinging to the connectors
     * backend you didn't so the server times out". A connector server is started on first use, and
     * that cold start costs more than the tool call's own timeout allows on a mobile network. This
     * keeps every enabled server warm: opened once at app start and re-pinged on a timer, so a tool
     * call never pays for a process start.
     */
    fun startKeepWarm(context: Context) {
        if (warmStarted) return
        warmStarted = true
        val app = context.applicationContext
        warmScope.launch {
            while (isActive) {
                runCatching { keepWarmOnce(app) }
                delay(KEEP_WARM_INTERVAL_MS)
            }
        }
    }

    /** Opens the session if it is closed, then makes one cheap request so the process stays alive. */
    private suspend fun keepWarmOnce(context: Context) {
        val enabled = loadConfig(context).filter { it.enabled }
        if (enabled.isEmpty()) return
        for (cfg in enabled) {
            runCatching {
                session(context, cfg)
                refreshTools(context)
            }
        }
    }

    suspend fun ensureDiscovered(context: Context) {
        // LIFECYCLE (2026-11-12): the latch alone made a fresh session depend on the cache being
        // warm. Discovery is skipped only when EVERY enabled server already has tools (or has a
        // recorded failure) - so a new process, or a cache that was pruned after a server died,
        // re-discovers instead of reporting "no MCP tools" to a user who just connected one.
        val enabled = loadConfig(context).filter { it.enabled }
        if (enabled.isEmpty()) return
        if (discoveryStarted && enabled.all { cfg ->
                cachedToolsFor(cfg.name).isNotEmpty() ||
                    (lastDiscoveryErrors.value.containsKey(cfg.name) && failureIsFresh(cfg.name))
            }) return
        // P2c: do NOT latch discoveryStarted up front — refreshServerTools sets it
        // only after a server actually handshakes. A REFUSED trust prompt leaves
        // it unset, so the next chat retries discovery once trust is granted.
        refreshTools(context)
    }

    /**
     * CH10 (P4h): last per-server discovery failures — the MCP panel rows render
     * them inline, so a broken server no longer looks like "no tools" with the
     * only trace buried in the Output channel. Cleared at the start of each
     * refresh; empty map = no failures this pass.
     */
    val lastDiscoveryErrors = androidx.compose.runtime.mutableStateOf(mapOf<String, String>())

    /**
     * G19 (2026-12-21): servers that answered 401 and are waiting for the owner to sign in, with
     * the reason. A separate signal from a discovery error, because "sign in" is an action the owner
     * can take and "the server is broken" is not.
     */
    val needsLogin = androidx.compose.runtime.mutableStateOf(mapOf<String, String>())

    /**
     * D2 (2026-12-19, owner: "the mcp that the copilot installed doesn't work but is installed
     * because I could see it in the mcp panel").
     *
     * A recorded failure was PERMANENT. ensureDiscovered treated "this server has an error" as
     * "never try again", so fixing the cause (installing the package, fixing the command, adding a
     * key) changed nothing until the app was restarted, and the panel kept showing a failure for a
     * server that would now work. A failure is remembered for a short while so one broken server
     * cannot be retried on every single message, and then it is retried.
     */
    private val discoveryErrorAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val discoveryRetryAfterMs = 60_000L

    private fun failureIsFresh(name: String): Boolean {
        val at = discoveryErrorAt[name] ?: return false
        return System.currentTimeMillis() - at < discoveryRetryAfterMs
    }

    /** Force re-discovery (UI Refresh button). Also re-runs the MCP handshake. */
    /**
     * 2026-12-19 (owner, "fill up all the gaps"): register the elicitation handler once, before any
     * server initialises, so the capability is declared honestly. Sampling stays unregistered until
     * a completion path exists, which is why it is still not declared.
     */
    private fun registerServerRequestHandlers(context: Context) {
        if (McpServerRequests.elicitation == null) {
            McpServerRequests.elicitation = { server, message, _ ->
                McpElicitation.ask(server, message)
            }
        }
        // 2026-12-19 (owner): sampling, answered the way VS Code answers it. The stored answer is
        // read fresh on every request so "Always" and "Never" take effect without a reconnect.
        if (McpServerRequests.sampling == null) {
            McpSampling.persist = { server, duringChat, allowed ->
                val list = loadConfig(context)
                val cfg = list.firstOrNull { it.name == server }
                if (cfg != null) {
                    if (duringChat) cfg.samplingDuringChat = allowed else cfg.samplingOutsideChat = allowed
                    saveConfig(context, list)
                }
            }
            McpServerRequests.sampling = { server, params ->
                val cfg = loadConfig(context).firstOrNull { it.name == server }
                val stored = if (McpSampling.inChatTurn) {
                    cfg?.samplingDuringChat
                } else {
                    cfg?.samplingOutsideChat
                }
                McpSampling.run(server, params, stored)
            }
        }
    }

    suspend fun refreshTools(context: Context) {
        registerServerRequestHandlers(context)
        // PG10 (2026-09-27): discovery is process-once but its duration was never
        // reported — startup attribution ended at "MCP: ?". Timed here so the
        // first-chat discovery cost shows up as its own [perf] phase.
        val t0 = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            // G17: the catalog is read FIRST, so the tools are offered even when every server is
            // slow. A server already represented in it does not hold the turn up: it warms in the
            // background and its live list replaces the cached slice when it arrives.
            loadCatalogIntoCache(context)
            val errs = java.util.concurrent.ConcurrentHashMap<String, String>()
            val cfgs = loadConfig(context).filter { it.enabled }
            val (warm, cold) = cfgs.partition { cachedToolsFor(it.name).isNotEmpty() }
            for (cfg in warm) {
                warmScope.launch {
                    try {
                        refreshServerTools(context, cfg)
                        saveCatalog(context)
                    } catch (e: Exception) {
                        errs[cfg.name] = e.message ?: "unknown error"
                        discoveryErrorAt[cfg.name] = System.currentTimeMillis()
                        AppOutputLog.log("mcp server '${cfg.name}' warm failed: ${e.message}", CHANNEL)
                        lastDiscoveryErrors.value = errs.toMap()
                    }
                }
            }
            // Nothing cached for these (first ever run, or a brand new server): connect now, in
            // PARALLEL, so the wait is the slowest server rather than the sum of all of them.
            kotlinx.coroutines.coroutineScope {
                cold.map { cfg ->
                    async {
                        try {
                            refreshServerTools(context, cfg)
                        } catch (e: Exception) {
                            errs[cfg.name] = e.message ?: "unknown error"
                            discoveryErrorAt[cfg.name] = System.currentTimeMillis()
                            AppOutputLog.log("mcp server '${cfg.name}' discovery failed: ${e.message}", CHANNEL)
                        }
                    }
                }.forEach { it.await() }
            }
            saveCatalog(context)
            lastDiscoveryErrors.value = errs.toMap()
        }
        // PG10: report the discovery chain's duration (per-phase startup attribution).
        com.codespace.ide.diagnostics.AppOutputLog.log(
            "[perf] mcp: discovery pass took ${System.currentTimeMillis() - t0}ms", "perf")
    }

    /**
     * G15 (2026-12-20): a server changed its tool list at runtime.
     *
     * Codex and Antigravity both act on `notifications/tools/list_changed`; this app only logged it,
     * so a server that adds or removes tools mid-session (the spec's own mechanism, used by servers
     * that expose tools lazily) kept offering the old catalog until the app restarted. The listing is
     * already in hand when this is called, so this only swaps the cache.
     */
    @Synchronized
    internal fun replaceToolsFor(server: String, tools: org.json.JSONArray) {
        val prefix = "mcp__${server}__"
        toolsCache.keys.removeAll { it.startsWith(prefix) }
        for (i in 0 until tools.length()) {
            val t = runCatching { tools.getJSONObject(i) }.getOrNull() ?: continue
            val toolName = t.optString("name")
            if (toolName.isBlank() || toolName.startsWith("mcp_")) continue
            toolsCache[prefix + toolName] = ExternalTool(
                server,
                toolName,
                t.optString("description"),
                McpLifecycle.modelSchema(t.optJSONObject("inputSchema")),
                approvalModeFor(server),
            )
        }
        AppOutputLog.log(
            "mcp server '$server' changed its tool list: ${tools.length()} tools now", CHANNEL)
    }

    private suspend fun refreshServerTools(context: Context, cfg: McpServerConfig) {
        connecting.add(cfg.name)
        try {
            refreshServerToolsInner(context, cfg)
        } finally {
            connecting.remove(cfg.name)
        }
    }

    private suspend fun refreshServerToolsInner(context: Context, cfg: McpServerConfig) {
        // P2c: spawning an MCP server process is a gated action — prompt once via
        // the global trust dialog (interactive: the chat path calls this). Refused
        // → this server's tools are simply absent; discovery is NOT marked done
        // (refreshTools can retry once the project is trusted).
        if (!com.codespace.ide.security.TrustState.awaitTrusted(
                context, com.codespace.ide.security.TrustState.activeProjectRoot(context))) {
            return
        }
        val s = session(context, cfg)
        if (!s.initialized) s.initialize()
        val result = s.request(
            "tools/list", JSONObject(), startupTimeoutMs(cfg),
        ).optJSONObject("result") ?: return
        val tools = result.optJSONArray("tools") ?: return
        val prefix = "mcp__${cfg.name}__"
        val cacheIter = toolsCache.entries.iterator()
        while (cacheIter.hasNext()) { if (cacheIter.next().key.startsWith(prefix)) cacheIter.remove() }
        for (i in 0 until tools.length()) {
            val t = tools.getJSONObject(i)
            val toolName = t.getString("name")
            if (toolName.startsWith("mcp_")) continue // avoid mangling on namespaced tools
            toolsCache[prefix + toolName] = ExternalTool(
                cfg.name,
                toolName,
                t.optString("description"),
                // LIFECYCLE: an external schema is arbitrary JSON; normalise it so the definition
                // line never claims arguments that do not exist.
                McpLifecycle.modelSchema(t.optJSONObject("inputSchema")),
                cfg.approvalMode,
                // G29: the spec's own read-only declaration, read where the tool is discovered.
                t.optJSONObject("annotations")?.let { a ->
                    if (a.has("readOnlyHint")) a.optBoolean("readOnlyHint") else null
                },
            )
        }
        discoveryStarted = true
        AppOutputLog.log("mcp server '${cfg.name}': ${tools.length()} tools discovered", CHANNEL)
        // R9-C: best-effort prompts/list — capability is optional in the spec
        try {
            val pr = s.request("prompts/list", JSONObject(), INIT_TIMEOUT_MS)
                .optJSONObject("result")?.optJSONArray("prompts")
            if (pr != null && pr.length() > 0) {
                val list = (0 until pr.length()).mapNotNull { i ->
                    val o = pr.getJSONObject(i)
                    val argArr = o.optJSONArray("arguments")
                    val firstArg = try {
                        if (argArr != null && argArr.length() > 0)
                            argArr.getJSONObject(0).optString("name").ifBlank { null } else null
                    } catch (_: Exception) { null }
                    ExternalPrompt(
                        cfg.name,
                        o.optString("name").ifBlank { return@mapNotNull null },
                        o.optString("description"),
                        firstArg,
                    )
                }
                if (list.isNotEmpty()) promptsCache[cfg.name] = list
                AppOutputLog.log("mcp server '${cfg.name}': ${list.size} prompts discovered", CHANNEL)
            }
        } catch (_: Exception) {
            // optional capability: absence is normal, never an error
        }
        // resources/list — optional in the spec, and best effort for the same reason as prompts.
        try {
            val rr = s.request("resources/list", JSONObject(), INIT_TIMEOUT_MS)
                .optJSONObject("result")?.optJSONArray("resources")
            if (rr != null && rr.length() > 0) {
                val list = (0 until rr.length()).mapNotNull { i ->
                    val o = rr.getJSONObject(i)
                    ExternalResource(
                        cfg.name,
                        o.optString("uri").ifBlank { return@mapNotNull null },
                        o.optString("name").ifBlank { o.optString("uri") },
                        o.optString("description"),
                        o.optString("mimeType"),
                    )
                }
                if (list.isNotEmpty()) resourcesCache[cfg.name] = list
                AppOutputLog.log("mcp server '${cfg.name}': ${list.size} resources discovered", CHANNEL)
            }
        } catch (_: Exception) {
            // No prompts capability (or errored) — normal, keep cache empty.
        }
    }

    /**
     * LIFECYCLE (2026-11-12): an explicit connect, so the panel can start a server and report the
     * outcome instead of waiting for a chat to happen to touch it. Returns null on success, else the
     * reason (runtime missing, trust refused, handshake failure).
     */
    suspend fun connect(context: Context, name: String): String? = withContext(Dispatchers.IO) {
        val cfg = loadConfig(context).find { it.name == name }
            ?: return@withContext "No server named $name"
        if (!cfg.enabled) return@withContext "Server '$name' is disabled - enable it first."
        val runtime = requiredRuntime(cfg.command)
        if (runtime != null && !runtimePresent(context, runtime)) {
            return@withContext "Needs $runtime inside the Ubuntu session."
        }
        if (!com.codespace.ide.security.TrustState.awaitTrusted(
                context, com.codespace.ide.security.TrustState.activeProjectRoot(context))) {
            return@withContext "The project is not trusted yet, so the server was not started."
        }
        try {
            val s = session(context, cfg)
            if (!s.initialized) s.initialize()
            refreshServerTools(context, cfg)
            if (!s.alive) return@withContext "The server exited during the handshake."
            null
        } catch (e: Exception) {
            "Connection failed: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    /** LIFECYCLE: disconnect = stop the process AND drop the tools it was offering. */
    fun disconnect(name: String) {
        stopServer(name)
        AppOutputLog.log("mcp server disconnected: $name", "mcp")
    }

    /**
     * LIFECYCLE: the state the panel renders. "Configured but never started" is its own state - it
     * looks the same as "disconnected" on screen, but the row says which, because "why is this
     * server not running" is the question users actually have.
     */
    enum class ServerState { DISABLED, STOPPED, RUNNING, FAILED }

    fun stateOf(context: Context, cfg: McpServerConfig): ServerState {
        if (!cfg.enabled) return ServerState.DISABLED
        val s = sessions[cfg.name]
        if (s == null) return if (lastDiscoveryErrors.value.containsKey(cfg.name)) ServerState.FAILED
                          else ServerState.STOPPED
        if (s.alive) return ServerState.RUNNING
        return ServerState.FAILED
    }

    fun stopServer(name: String) {
        sessions.remove(name)?.stop()
        val prefix = "mcp__${name}__"
        val cacheIter = toolsCache.entries.iterator()
        while (cacheIter.hasNext()) { if (cacheIter.next().key.startsWith(prefix)) cacheIter.remove() }
        promptsCache.remove(name)
        resourcesCache.remove(name)
    }

    // ── R9-C — MCP prompts as skills ───────────────────────────────────────

    /** R10-A: names of ENABLED servers from the config (for the status sheet). */
    fun enabledServerNames(context: Context): List<String> =
        try {
            loadConfig(context).filter { it.enabled }.map { it.name }
        } catch (_: Exception) { emptyList() }

    /** Cached prompts from ALREADY-CONNECTED servers (empty until first chat spawns them). */
    fun cachedPrompts(): List<ExternalPrompt> =
        promptsCache.values.flatten().sortedBy { it.server + "/" + it.name }

    /**
     * The listing a model can act on: one line per resource, server-qualified. Reads the discovery
     * cache only, so it never guesses what a server holds and never makes a network call.
     */
    fun listResources(server: String = ""): String {
        val all = cachedResources().filter { server.isBlank() || it.server == server }
        if (all.isEmpty()) return "No MCP resources are cached yet. Connect a server in the MCP hub, " +
            "then ask again: resources are listed when a server is discovered."
        return all.joinToString("\n") { r ->
            "- " + r.server + " :: " + r.uri +
                (if (r.name.isNotBlank() && r.name != r.uri) " (" + r.name + ")" else "") +
                (if (r.mimeType.isNotBlank()) " [" + r.mimeType + "]" else "")
        }
    }

    /**
     * 2026-12-24 (owner: "the resource lister returns the manager's text, not a structured list"):
     * the tool now answers with JSON - server, uri, name, mimeType per row - so the model can read a
     * field instead of parsing a sentence. The text form above stays for the hub's own display.
     */
    fun resourcesJson(server: String = ""): String {
        val all = cachedResources().filter { server.isBlank() || it.server == server }
        val arr = org.json.JSONArray()
        all.forEach { r ->
            arr.put(
                org.json.JSONObject()
                    .put("server", r.server)
                    .put("uri", r.uri)
                    .put("name", r.name)
                    .put("mimeType", r.mimeType)
            )
        }
        return org.json.JSONObject()
            .put("count", all.size)
            .put("resources", arr)
            .toString()
    }

    /** Cached resources from ALREADY-CONNECTED servers (empty until first chat spawns them). */
    fun cachedResources(): List<ExternalResource> =
        resourcesCache.values.flatten().sortedBy { it.server + "/" + it.name }

    /**
     * resources/read — the text of one resource, joined from its content items.
     *
     * Read-only by construction: this issues `resources/read` and nothing else. Binary content is
     * reported by type and size rather than decoded, because a chat turn cannot use a blob and
     * persisting one would break the no-raw-payload rule.
     */
    suspend fun readResource(context: Context, server: String, uri: String): String {
        // A blank uri is the listing request: the model cannot know a URI it was never shown, and
        // nothing else in the prompt carries resources (the docs block describes loaded mcp_ TOOLS).
        // Listing inside the same approved call keeps discovery from needing a second consent.
        if (uri.isBlank()) return listResources(server)
        return withContext(Dispatchers.IO) {
            val cfg = loadConfig(context).find { it.name == server }
                ?: throw IllegalStateException("MCP server '$server' is not configured")
            if (!cfg.enabled) throw IllegalStateException("MCP server '$server' is disabled")
            val s = session(context, cfg)
            if (!s.initialized) s.initialize()
            val result = s.request("resources/read", JSONObject().put("uri", uri), CALL_TIMEOUT_MS)
                .optJSONObject("result")
                ?: throw IllegalStateException("MCP error: unexpected response shape")
            val contents = result.optJSONArray("contents")
                ?: throw IllegalStateException("MCP error: no contents in resource")
            val sb = StringBuilder()
            for (i in 0 until contents.length()) {
                val c = contents.getJSONObject(i)
                val text = c.optString("text")
                if (text.isNotBlank()) {
                    sb.append(text).append("\n\n")
                } else {
                    val blob = c.optString("blob")
                    val mime = c.optString("mimeType").ifBlank { "unknown" }
                    if (blob.isNotBlank()) {
                        sb.append("(binary resource, ").append(mime).append(", ")
                            .append(blob.length).append(" base64 chars — not shown)\n")
                    }
                }
            }
            sb.toString().trim().ifBlank { "(empty resource)" }
        }
    }

    /**
     * prompts/get — returns the rendered prompt text (user-message content joined).
     * Throws on failure; caller surfaces the error. argValue maps to the prompt's
     * FIRST declared argument (single-optional-text-field, R9-C mobile-simple).
     */
    suspend fun getPrompt(context: Context, server: String, promptName: String, argValue: String?): String {
        return withContext(Dispatchers.IO) {
            val cfg = loadConfig(context).find { it.name == server }
                ?: throw IllegalStateException("MCP server '$server' is not configured")
            if (!cfg.enabled) throw IllegalStateException("MCP server '$server' is disabled")
            val s = session(context, cfg)
            if (!s.initialized) s.initialize()
            val params = JSONObject().put("name", promptName)
            val firstArg = promptsCache[server]?.find { it.name == promptName }?.firstArgName
            if (firstArg != null && !argValue.isNullOrBlank()) {
                params.put("arguments", JSONObject().put(firstArg, argValue))
            }
            val result = s.request("prompts/get", params, CALL_TIMEOUT_MS)
                .optJSONObject("result")
                ?: throw IllegalStateException("MCP error: unexpected response shape")
            val messages = result.optJSONArray("messages")
                ?: throw IllegalStateException("MCP error: no messages in prompt")
            val sb = StringBuilder()
            for (i in 0 until messages.length()) {
                val m = messages.getJSONObject(i)
                when (val content = m.opt("content")) {
                    is String -> sb.append(content).append("\n\n")
                    is JSONObject -> if (content.optString("type") == "text") {
                        sb.append(content.optString("text")).append("\n\n")
                    }
                }
            }
            sb.toString().trim().ifBlank { "(empty prompt)" }
        }
    }

    // ── Docs exposed to the model (appended to the system prompt) ──────────

    private fun disabledToolsFor(context: Context, server: String): Set<String> =
        loadConfig(context).find { it.name == server }?.disabledTools?.toSet() ?: emptySet()

    fun cachedToolNames(context: Context): List<String> {
        val cfgs = loadConfig(context)
        // LIFECYCLE: a session that DIED (crash, kill, OOM) leaves its tools in the cache, so the
        // model keeps being offered tools nobody is listening for. Prune those before answering -
        // but only servers whose session we actually saw die, never servers that have not started.
        val dead = sessions.filterValues { !it.alive }.keys.filter { it !in connecting }.toSet()
        if (dead.isNotEmpty()) {
            val stale = McpLifecycle.pruneStale(toolsCache.mapValues { it.value.server }, dead)
            for (key in stale) {
                toolsCache.remove(key)
                AppOutputLog.log("mcp: dropped stale tool $key (server not running)", CHANNEL)
            }
        }
        // G16/G17: the pure rule - enabled server, then allow-list, then deny-list.
        return McpCatalog.visible(toolsCache, cfgs)
    }

    fun nativeToolDefinitions(context: Context): List<JSONObject> = cachedToolNames(context).mapNotNull { name ->
        val tool = toolsCache[name] ?: return@mapNotNull null
        JSONObject().put("type", "function").put("function", JSONObject().put("name", name)
            .put("description", tool.description).put("parameters", tool.inputSchema))
    }

    /**
     * G20: the approval mode of the server that owns [toolName], or null when the name is not a
     * cached MCP tool. The gate uses this; it reads memory only, so it is safe on any thread.
     */
    /**
     * G22: the whole chain, in Codex's order (connectors/src/app_tool_policy.rs): managed policy
     * first, then the per-tool setting, then the server default. The managed link wins outright.
     */
    fun approvalModeOf(toolName: String): String? {
        val tool = toolsCache[toolName] ?: return null
        ManagedPolicy.mcpToolMode(tool.server, tool.name)?.let { return it }
        return toolModeOverrides[tool.server + "/" + tool.name] ?: tool.approvalMode
    }

    /**
     * G22: the per-tool overrides, mirrored from the config file so the gate can answer without a
     * Context on the hot path. Refreshed on every loadConfig, which every entry point already calls.
     */
    private val toolModeOverrides = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun refreshToolOverrides(list: List<McpServerConfig>) {
        toolModeOverrides.clear()
        for (cfg in list) for ((tool, mode) in cfg.toolApprovals) {
            toolModeOverrides[cfg.name + "/" + tool] = McpApproval.normalize(mode)
        }
    }

    /** G22: change one tool's approval on one server, leaving the rest of that server alone. */
    fun setToolApprovalMode(context: Context, server: String, tool: String, mode: String) {
        val list = loadConfig(context)
        val cfg = list.firstOrNull { it.name == server } ?: return
        val clean = McpApproval.normalize(mode)
        cfg.toolApprovals[tool] = clean
        saveConfig(context, list)
        toolModeOverrides[server + "/" + tool] = clean
        AppOutputLog.log("mcp tool '$server/$tool' approval: " + McpApproval.label(clean), CHANNEL)
    }

    /** G22: what the panel shows for one tool, including a policy lock. */
    fun toolApprovalMode(context: Context, server: String, tool: String): String =
        McpApproval.normalize(
            ManagedPolicy.mcpToolMode(server, tool)
                ?: loadConfig(context).firstOrNull { it.name == server }?.toolApprovals?.get(tool)
                ?: loadConfig(context).firstOrNull { it.name == server }?.approvalMode
        )

    /** The mode for a server name, from the in-memory copy the discovery pass already loaded. */
    private fun approvalModeFor(server: String): String =
        cachedToolsFor(server).firstOrNull()?.approvalMode ?: McpApproval.REVIEW

    /** G20: change one server's approval mode and refresh what the gate will see. */
    fun setApprovalMode(context: Context, name: String, mode: String) {
        val list = loadConfig(context)
        val cfg = list.firstOrNull { it.name == name } ?: return
        cfg.approvalMode = McpApproval.normalize(mode)
        saveConfig(context, list)
        // Update the cached copies in place, so the gate changes behaviour immediately instead of
        // waiting for a reconnect, and no Context is needed at call time.
        for ((key, tool) in toolsCache.entries.toList()) {
            if (tool.server == name) toolsCache[key] = tool.copy(approvalMode = cfg.approvalMode)
        }
        AppOutputLog.log("mcp server '$name' approval: ${McpApproval.label(cfg.approvalMode)}", CHANNEL)
    }

    /** G29: what the owning server declared about this tool being read-only, or null. */
    fun readOnlyHintOf(toolName: String): Boolean? =
        toolsCache[toolName]?.readOnlyHint

    /** G18: characters of definition text one MCP tool costs, for the load budget. */
    fun definitionChars(name: String): Int {
        val t = toolsCache[name] ?: return 0
        return t.name.length + t.description.length + t.inputSchema.toString().length
    }

    /**
     * G19: the server refused our token. Try the refresh token we hold ONCE; if that also fails, or
     * there is nothing to refresh with, record that this server needs a sign-in. Never silent: the
     * panel offers the button and the Output tab says what happened.
     */
    private fun handleUnauthorized(context: Context, cfg: McpServerConfig, challenge: String?) {
        val tokens = McpOAuthFlow.storedTokens(context, cfg.name)
        if (tokens?.refreshToken != null) {
            warmScope.launch {
                val why = McpOAuthFlow.refresh(context, cfg.name)
                if (why == null) {
                    AppOutputLog.log("mcp server '${cfg.name}' token refreshed", CHANNEL)
                    // Drop the session so the next call reconnects with the new token.
                    stopServer(cfg.name)
                } else {
                    AppOutputLog.log("mcp server '${cfg.name}' needs sign-in: refresh failed ($why)", CHANNEL)
                    needsLogin.value = needsLogin.value + (cfg.name to "Sign-in expired")
                }
            }
        } else {
            AppOutputLog.log("mcp server '${cfg.name}' needs sign-in (HTTP 401)", CHANNEL)
            needsLogin.value = needsLogin.value + (cfg.name to "Sign-in required")
        }
    }

    /**
     * G19: run the whole sign-in for one remote server and re-discover it on success. [launch] opens
     * the authorization URL; the caller decides whether that is the in-app browser or the system one.
     */
    suspend fun signIn(context: Context, name: String, launch: (String) -> Unit): String {
        val cfg = loadConfig(context).firstOrNull { it.name == name }
            ?: return "No MCP server named '$name'."
        val target = cfg.command.trim()
        if (!target.startsWith("http://") && !target.startsWith("https://")) {
            return "'$name' is a local server, so it has no sign-in."
        }
        val outcome = McpOAuthFlow.signIn(context, name, target, launch)
        if (outcome.ok) {
            needsLogin.value = needsLogin.value - name
            stopServer(name)
            invalidateTools(name)
            discoveryStarted = false
            AppOutputLog.log("mcp server '$name' signed in", CHANNEL)
            ensureDiscovered(context)
        } else {
            AppOutputLog.log("mcp server '$name' sign-in failed: ${outcome.message}", CHANNEL)
        }
        return outcome.message
    }

    /** Forget this server's token and client registration. */
    fun signOut(context: Context, name: String) {
        McpOAuthFlow.clearTokens(context, name)
        needsLogin.value = needsLogin.value - name
        stopServer(name)
        invalidateTools(name)
        discoveryStarted = false
        AppOutputLog.log("mcp server '$name' signed out", CHANNEL)
    }

    fun cachedToolsFor(server: String): List<ExternalTool> =
        toolsCache.values.filter { it.server == server }.sortedBy { it.name }

    /**
     * P6 (owner approval 2026-11-11): the docs for a SPECIFIC subset of tools.
     *
     * Discovery asks for one MCP tool at a time, so the chat can learn its arguments without the
     * whole server's schema landing in the prompt. Enabled servers and per-tool disables are still
     * enforced by [cachedToolNames], so this can never describe a tool that cannot run.
     */
    /**
     * LIFECYCLE: [context] is nullable because the prompt is also composed on paths that have no
     * Activity (a headless continuation). Those paths used to get EMPTY docs - a tool the model had
     * just discovered rendered as "not available". The last enabled set is remembered whenever a
     * real context is available, so the null case answers from that snapshot instead of lying.
     */
    private val lastEnabled = java.util.concurrent.atomic.AtomicReference<Set<String>>(emptySet())

    /**
     * P4.5 - ONE HONEST LINE ABOUT A TOOL THAT WOULD FIT.
     *
     * The loadout is chosen before the message is read, so a request that needs, say, a GitHub tool
     * has no MCP definition in the prompt at all. Loading it automatically would widen what the
     * model can call without the owner asking - so this only NAMES the fitting tool, says it needs
     * approval, and leaves the decision where it belongs. Returns null when nothing fits, when the
     * tool is already loaded (nothing to add), or when the request is too vague to rank.
     */
    fun suggestFor(context: Context?, request: String, alreadyLoaded: Collection<String> = emptyList()): String? {
        if (request.isBlank()) return null
        val names = if (context != null) cachedToolNames(context) else lastEnabled.get().toList()
        if (names.isEmpty()) return null
        val candidates = names.filter { it !in alreadyLoaded }.map { full ->
            val t = toolsCache[full]
            McpToolPicker.Candidate(
                server = t?.server ?: "mcp",
                tool = full,
                description = t?.description?.take(200) ?: "",
                connected = t != null,
            )
        }
        val pick = McpToolPicker.choose(request, candidates) ?: return null
        return "MCP tool that fits this request: " + pick.candidate.tool + " (server " + pick.candidate.server +
            "). Loading it needs the owner's approval, so ask before relying on it; do not assume it is callable."
    }

    fun docsFor(context: Context?, names: List<String>): String {
        val enabled = if (context != null) {
            cachedToolNames(context).toSet().also { lastEnabled.set(it) }
        } else lastEnabled.get()
        val wanted = names.filter { it in enabled }
        if (wanted.isEmpty()) {
            val disabled = names.filter { it.startsWith("mcp_") }
            return if (disabled.isEmpty()) ""
            else "Not available: " + disabled.joinToString(", ") +
                " (the server is disabled, the tool is disabled, or it has not been discovered yet)"
        }
        val sb = StringBuilder()
        for (fullName in wanted) {
            val t = toolsCache[fullName] ?: continue
            sb.append("\n### ").append(fullName).append("\n")
            val desc = t.description.trim()
            sb.append(if (desc.length > 300) desc.take(300) + "..." else desc.ifBlank { "(no description)" }).append("\n")
            val props = t.inputSchema.optJSONObject("properties")
            if (props != null && props.length() > 0) {
                sb.append("Arguments (JSON object): ")
                for (k in props.keys()) {
                    val type = props.optJSONObject(k)?.optString("type") ?: "any"
                    sb.append(k).append(": ").append(type).append("; ")
                }
                sb.append("\n")
            }
        }
        return sb.toString()
    }

    fun toolDocs(context: Context): String {
        val names = cachedToolNames(context)
        if (names.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("\n\n## EXTERNAL MCP TOOLS (external MCP servers via stdio)\n")
        sb.append("Tools prefixed mcp_ come from external MCP servers running inside the Ubuntu session. Call them with the SAME <TOOLS> JSON mechanism as built-in tools.\n")
        for (fullName in names) {
            val t = toolsCache[fullName] ?: continue
            sb.append("\n### ").append(fullName).append("\n")
            val desc = t.description.trim()
            sb.append(if (desc.length > 300) desc.take(300) + "..." else desc.ifBlank { "(no description)" }).append("\n")
            val props = t.inputSchema.optJSONObject("properties")
            if (props != null && props.length() > 0) {
                sb.append("Arguments (JSON object): ")
                for (k in props.keys()) {
                    val type = props.optJSONObject(k)?.optString("type") ?: "any"
                    sb.append(k).append(": ").append(type).append("; ")
                }
                sb.append("\n")
            }
        }
        return sb.toString()
    }

    // ── Tool dispatch (bridged from AgentTools.executeTool) ─────────────────

    suspend fun callTool(fullName: String, args: JSONObject, context: Context): String {
        // 2026-12-24 (older gap: per-call MCP telemetry). Codex instruments every tool call; ours had
        // none, so "which server is slow" was unanswerable. Named per server and tool, and the
        // duration is measured here rather than inferred from a turn.
        val startedAt = System.currentTimeMillis()
        try {
            return callToolInner(fullName, args, context)
        } finally {
            val ms = (System.currentTimeMillis() - startedAt).toDouble()
            val server = fullName.removePrefix("mcp_").substringBefore('_').ifBlank { "unknown" }
            com.codespace.ide.diagnostics.Otel.counter(
                "codex.mcp_tool.call", mapOf("server" to server),
            )
            com.codespace.ide.diagnostics.Otel.histogram(
                "codex.mcp_tool.call.duration_ms", ms, mapOf("server" to server),
            )
        }
    }

    /**
     * 2026-12-24 (older gap: conversation history for MCP tools). Codex passes thread context to a
     * server that asks for it. A tool declares the need in its own schema by naming a `context`
     * string property; only then is the excerpt added, so no server receives conversation it did
     * not ask for.
     */
    private fun withConversationContext(fullName: String, args: JSONObject): JSONObject {
        val tool = toolsCache[fullName] ?: return args
        val props = tool.inputSchema.optJSONObject("properties") ?: return args
        if (!props.has("context")) return args
        if (args.has("context") && args.optString("context").isNotBlank()) return args
        val excerpt = McpContextBridge.excerpt?.invoke()?.takeIf { it.isNotBlank() } ?: return args
        return JSONObject(args.toString()).put("context", excerpt)
    }

    private suspend fun callToolInner(fullName: String, args: JSONObject, context: Context): String {
        return withContext(Dispatchers.IO) {
            val outgoing = withConversationContext(fullName, args)
            val cfgs = loadConfig(context)
            // LIFECYCLE: the server is taken from the cache entry that OWNS this tool, and only
            // falls back to a longest-name match. Prefix-first-match routes incorrectly as soon as
            // one server's name is a prefix of another's.
            val route = McpLifecycle.resolve(
                fullName,
                cfgs.map { it.name },
                toolsCache[fullName]?.server,
            )
            if (route == null) {
                return@withContext "Unknown MCP tool: $fullName (no matching configured server)"
            }
            val cfg = cfgs.firstOrNull { it.name == route.server }
                ?: return@withContext "Unknown MCP server: ${route.server} (configured tools are stale)"
            val tool = route.tool
            if (!cfg.enabled) return@withContext "MCP server '${cfg.name}' is disabled."
            if (cfg.disabledTools.contains(tool)) {
                return@withContext "Tool '$tool' is disabled on MCP server '${cfg.name}'."
            }
            if (!McpCatalog.allowed(cfg, tool)) {
                return@withContext "Tool '$tool' is not on MCP server '${cfg.name}'" +
                    "'s allowed list (${cfg.enabledTools.joinToString(", ")})."
            }
            // Runtime prerequisite — detect and REPORT, never fail silently.
            val runtime = requiredRuntime(cfg.command)
            if (runtime != null && !runtimePresent(context, runtime)) {
                AppOutputLog.log("mcp server '${cfg.name}' blocked: $runtime missing in Ubuntu session", CHANNEL)
                return@withContext "MCP server '${cfg.name}' needs $runtime inside the Ubuntu session, but it is not installed. Open Packages > MCP, tap Install $runtime, then retry."
            }
            // P2c headless-safe gate (defense in depth: the chat path already
            // prompted at the tool loop, and the AgentApiServer route checks the
            // active project's trust before dispatching any tool). Fail closed
            // with a typed message — never spawn a server process untrusted.
            if (!com.codespace.ide.security.TrustState.isTrusted(
                    context, com.codespace.ide.security.TrustState.activeProjectRoot(context))) {
                return@withContext "Project not trusted yet - trust it at the prompt in the chat panel, then retry."
            }
            try {
                val s = session(context, cfg)
                if (!s.initialized) {
                    // Lazy startup: full MCP handshake on first tool call.
                    s.initialize()
                    try {
                        val result = s.request("tools/list", JSONObject(), startupTimeoutMs(cfg))
                            .optJSONObject("result")?.optJSONArray("tools")
                        if (result != null) {
                            val prefix = "mcp__${cfg.name}__"
                            for (i in 0 until result.length()) {
                                val t = result.getJSONObject(i)
                                val toolName = t.getString("name")
                                if (toolName.startsWith("mcp_")) continue
                                toolsCache[prefix + toolName] = ExternalTool(
                                    cfg.name, toolName, t.optString("description"),
                                    McpLifecycle.modelSchema(t.optJSONObject("inputSchema")),
                                    cfg.approvalMode,
                                )
                            }
                        }
                    } catch (_: Exception) { /* docs cache optional for calling */ }
                }
                val params = JSONObject().put("name", tool).put("arguments", outgoing)
                val resp = s.request("tools/call", params, toolTimeoutMs(cfg))
                val result = resp.optJSONObject("result")
                    ?: return@withContext "MCP error: unexpected response shape"
                val content = result.optJSONArray("content")
                val sb = StringBuilder()
                if (content != null) {
                    for (i in 0 until content.length()) {
                        val item = content.getJSONObject(i)
                        if (item.optString("type") == "text") sb.append(item.getString("text")).append("\n")
                    }
                }
                val text = sb.toString().trim()
                // LIFECYCLE: the server's own words are untrusted DATA. They are wrapped in a
                // boundary so the model can tell server output from its instructions, and capped so
                // one runaway response cannot eat the context window.
                if (result.optBoolean("isError", false)) {
                    McpLifecycle.wrapResult(cfg.name, tool,
                        "ERROR: " + text.ifBlank { "(empty error body)" })
                } else {
                    McpLifecycle.wrapResult(cfg.name, tool, text.ifBlank { "(no output)" })
                }
            } catch (e: Exception) {
                McpLifecycle.describeFailure(cfg.name, tool, e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

/**
 * One persistent stdio MCP server session: proot-spawned process with clean
 * pipes, newline-delimited JSON-RPC 2.0, id-matched pending deferreds.
 */
class McpServerSession(
    val name: String,
    private val command: String,
    private val env: Map<String, String>,
) : McpTransport {
    @Volatile override var alive = false
    @Volatile override var initialized = false

    /** G15: one tools/list refresh at a time per session. */
    private val relisting = java.util.concurrent.atomic.AtomicBoolean(false)

    /** G15: how long a re-list may take before it is abandoned; the old catalog then stands. */
    private val RELIST_TIMEOUT_MS = 30_000L
    @Volatile private var nextId = 1
    private var process: Process? = null
    private var writer: PrintWriter? = null
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()

    /**
     * D1 (2026-12-19, owner: "it always got blocked ... it just marks them as failed").
     *
     * Why a server died was thrown away. The reader thread's `finally` invented the sentence "MCP
     * server '<name>' closed the connection" without ever asking the process how it ended or reading
     * a word of what it printed. VS Code does the opposite: every stderr line is published as
     * "[server stderr]" and a dead server is reported as "Process exited with code N".
     *
     * These are the last lines the process produced, stdout noise and stderr together, so the
     * message the model and the owner see can name a real cause instead of a shrug.
     */
    private val lastOutput = java.util.Collections.synchronizedList(ArrayList<String>())
    private val maxOutputLines = 20

    private fun noteOutput(prefix: String, line: String) {
        if (line.isBlank()) return
        AppOutputLog.log("[$name] $prefix$line", "mcp")
        synchronized(lastOutput) {
            // 2026-12-25 (Part 24): this buffer is handed to the MODEL, so it must be as clean as
            // the Output tab; a server that prints a token in its stderr was passing it on.
            lastOutput.add(com.codespace.ide.agent.CopilotDiag.redact(prefix + line))
            while (lastOutput.size > maxOutputLines) lastOutput.removeAt(0)
        }
    }

    override fun start(context: Context) {
        // MCP-FIX (2026-12-21): refuse early with a sentence the owner can act on when the Ubuntu
        // runtime is not installed, instead of spawning proot and reading its $PATH complaint back.
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val missing = ProotInstaller.missingRuntimePieces(
            prootPath = "$nativeDir/libproot.so",
            loaderPath = "$nativeDir/libproot-loader.so",
            bashPath = File(ProotInstaller.rootfsDir(context), "usr/bin/bash").absolutePath,
        )
        if (missing.isNotEmpty()) {
            noteOutput("[server stderr] ", "Cannot start this server: the Ubuntu runtime is not installed (missing: " +
                missing.joinToString(", ") + "). Open the Terminal tab once so it installs, then reconnect.")
            alive = false
            return
        }
        // Same proot spawn pattern as ProotInstaller.execOnceWithProcess, but
        // long-lived: keep stdin/stdout pipes clean and stderr separate.
        val (proot, baseArgs, envVars) = ProotInstaller.launchArgs(context)
        val filtered = baseArgs.filter {
            it != "--bind=/proc/self/fd/1:/dev/stdout" &&
            it != "--bind=/proc/self/fd/2:/dev/stderr"
        }
        val headArgs = filtered.dropLast(2).toTypedArray()
        val shellCommand = "source /etc/profile >/dev/null 2>&1; source ~/.bashrc >/dev/null 2>&1; exec $command"
        val fullCommand = arrayOf(*headArgs, "/bin/bash", "-c", shellCommand)
        // MCP-FIX (2026-12-21): THE BUG. fullCommand[0] is the argv[0] NAME "proot" that
        // buildProotArgs puts there for the terminal's execvp path. ProcessBuilder supplies the
        // executable itself, so passing it made proot take "proot" as the program to run and every
        // flag as its arguments: "'proot' not found (root = /, ...)". ProotInstaller.processArgv is
        // the one shaper now, so this cannot drift again.
        val pb = ProcessBuilder(proot, *ProotInstaller.processArgv(proot, fullCommand))
        val envMap = pb.environment()
        envVars.forEach { kv ->
            val idx = kv.indexOf('=')
            if (idx > 0) envMap[kv.substring(0, idx)] = kv.substring(idx + 1)
        }
        env.forEach { (k, v) -> envMap[k] = v }
        val p = try {
            pb.start()
        } catch (e: Exception) {
            // Codex returns the io::Error from spawn itself; a launcher that cannot start is a spawn
            // failure, not a server that went quiet.
            noteOutput("[server stderr] ", "Could not start this server: " + (e.message ?: e.javaClass.simpleName))
            alive = false
            return
        }
        process = p
        writer = PrintWriter(java.io.OutputStreamWriter(p.outputStream, Charsets.UTF_8), true)
        alive = true
        // D1: stderr had no reader at all. A server that logs to stderr (most do) filled the pipe
        // and then BLOCKED on its own logging, which looks exactly like a hang. It is read now, and
        // every line is published the way VS Code publishes it.
        Thread {
            runCatching {
                p.errorStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    noteOutput("[server stderr] ", line)
                }
            }
        }.apply { isDaemon = true; name = "mcp-stderr-$name"; start() }

        Thread {
            try {
                p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line -> handleLine(line) }
            } catch (_: Exception) {
            } finally {
                alive = false
                initialized = false
                // D1: ask the process how it ended before describing it. A non-zero code with the
                // last stderr line is a diagnosis; "closed the connection" is a rumour.
                val code = runCatching {
                    if (p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.exitValue() else null
                }.getOrNull()
                val tail = synchronized(lastOutput) { lastOutput.lastOrNull { it.isNotBlank() } }
                val err = java.util.concurrent.TimeoutException(McpExitReport.reason(name, code, tail))
                pending.values.forEach { it.completeExceptionally(err) }
                pending.clear()
                AppOutputLog.log(McpExitReport.logLine(name, code, tail), "mcp")
            }
        }.apply { isDaemon = true; name = "mcp-$name-out"; start() }

        Thread {
            try {
                p.errorStream.bufferedReader(Charsets.UTF_8).forEachLine { l ->
                    AppOutputLog.log("[$name] $l", "mcp")
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; name = "mcp-$name-err"; start() }

        AppOutputLog.log("mcp server '$name' spawned: $command", "mcp")
    }

    private fun handleLine(line: String) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return
        // D4: a banner, a warning or a stack trace printed on stdout used to be dropped in
        // silence, which is how a failed handshake ended up with no cause attached to it. It is
        // kept as evidence now and published to the Output channel; it is still never parsed.
        val obj = try { JSONObject(trimmed) } catch (_: Exception) {
            noteOutput("", trimmed)
            return
        }
        val method = obj.optString("method")
        // 2026-12-18 (owner, "mcp to the fullest"): a server-initiated REQUEST carries BOTH an id
        // and a method. This used to fall into the reply branch because of the id, find nothing in
        // pending, and vanish, leaving the server waiting for an answer that never came. Requests
        // are now answered in the protocol's own words.
        if (method.isNotEmpty() && obj.has("id")) {
            answerServerRequest(obj.opt("id"), method, obj.optJSONObject("params"))
            return
        }
        val id = obj.opt("id")
        if (id is Number) {
            pending.remove(id.toInt())?.complete(obj)
        } else if (method == "notifications/tools/list_changed") {
            // G15: re-list this server's tools instead of only writing a log line. Guarded against
            // re-entrancy, and failures are silent by design: a server that announces a change and
            // then cannot answer is its own problem, not a reason to break the reader.
            if (relisting.compareAndSet(false, true)) {
                // The reader is a plain thread, so the refresh gets its own daemon thread rather
                // than borrowing a scope: a slow server must not stall the reader that is waiting
                // to deliver the reply to some other call.
                Thread {
                    try {
                        val listed = runCatching {
                            kotlinx.coroutines.runBlocking {
                                request("tools/list", JSONObject(), RELIST_TIMEOUT_MS)
                            }
                        }.getOrNull()?.optJSONObject("result")?.optJSONArray("tools")
                        if (listed != null) McpClientManager.replaceToolsFor(name, listed)
                    } finally {
                        relisting.set(false)
                    }
                }.apply { isDaemon = true; name = "mcp-relist" }.start()
            }
        } else if (method.startsWith("notifications/")) {
            AppOutputLog.log("[$name] $method", "mcp")
        }
    }

    /**
     * Answer what a server asks of the CLIENT. Two are served and the rest are refused explicitly:
     * a silent drop hangs the server, and an invented answer is worse. roots/list returns no roots
     * because this app has not published a workspace root to MCP yet; that is a real answer, and a
     * server that needs one can say so rather than guess at a path.
     */
    private fun answerServerRequest(id: Any?, method: String, params: JSONObject?) {
        // 2026-12-19: roots and ping answer here, sampling and elicitation go to their registered
        // handlers, and anything else is refused by name so a server is never left waiting.
        McpServerRequests.answer(name, id, method, params) { reply ->
            runCatching { writeLine(reply) }
        }
    }

    private fun writeLine(json: String) {
        val w = writer ?: throw IllegalStateException("MCP session '$name' is not running")
        synchronized(this) {
            w.println(json)
            w.flush()
        }
    }

    override suspend fun request(method: String, params: JSONObject, timeoutMs: Long): JSONObject {
        val id = nextId++
        val deferred = CompletableDeferred<JSONObject>()
        pending[id] = deferred
        writeLine(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("method", method)
                .put("params", params)
                .toString(),
        )
        val resp = withTimeoutOrNull(timeoutMs) { deferred.await() }
        pending.remove(id)
        if (resp == null) {
            throw java.util.concurrent.TimeoutException(
                "MCP request '$method' timed out after ${timeoutMs / 1000}s (server '$name')",
            )
        }
        if (resp.has("error")) {
            throw IllegalStateException(
                resp.optJSONObject("error")?.optString("message") ?: "MCP protocol error",
            )
        }
        return resp
    }

    override fun notify(method: String, params: JSONObject) {
        writeLine(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("method", method)
                .put("params", params)
                .toString(),
        )
    }

    override suspend fun initialize() {
        val params = JSONObject()
            .put("protocolVersion", "2024-11-05")
            // 2026-12-18: roots is declared because this client ANSWERS roots/list. Sampling and
            // elicitation are deliberately NOT declared: claiming a capability we cannot serve is
            // worse than a server knowing it is unavailable.
            // 2026-12-19: sampling and elicitation are declared because handlers are registered
            // for them. Declaring what we cannot serve is worse than a server knowing.
            .put(
                "capabilities",
                JSONObject()
                    .put("roots", JSONObject().put("listChanged", false))
                    .apply {
                        // Declared only when a handler is registered. Claiming a capability we
                        // would then refuse is worse than a server knowing we cannot serve it.
                        if (McpServerRequests.sampling != null) put("sampling", JSONObject())
                        if (McpServerRequests.elicitation != null) put("elicitation", JSONObject())
                    },
            )
            .put("clientInfo", JSONObject().put("name", "codespace-ide").put("version", "1.0"))
        request("initialize", params, 30_000L)
        notify("notifications/initialized", JSONObject())
        initialized = true
    }

    override fun stop() {
        alive = false
        initialized = false
        val dying = process
        val input = writer
        process = null
        writer = null
        // T5 (2026-12-19): VS Code's shutdown order - close the transport's input, wait, SIGTERM,
        // wait, SIGKILL. This used to call destroyForcibly() first and only, so a server never got
        // to flush or release a lock. Off the calling thread, because stop() is called from the UI.
        if (dying != null) {
            com.codespace.ide.terminal.ProcessShutdown.gentlyAsync(dying, closeInput = { input?.close() })
        }
        AppOutputLog.log("mcp server '$name' stopped", "mcp")
    }
}

/** How often a warm connector server is pinged. Short enough to beat a 30s idle kill. */
private const val KEEP_WARM_INTERVAL_MS = 180_000L
