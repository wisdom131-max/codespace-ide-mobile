package com.codespace.ide.ui.panes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codespace.ide.agent.McpClientManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Same palette as PackageManagerPane (its colors are file-private there).
private val McpSurface = Color(0xFF252526)
private val McpBorder = Color(0xFF3C3C3C)
private val McpMuted = Color(0xFF858585)
private val McpAccent = Color(0xFF007ACC)
private val McpGreen = Color(0xFF4EC994)
private val McpRed = Color(0xFFF44747)

/**
 * McpServersSection — config UI for EXTERNAL stdio MCP servers.
 * Called as a single line from McpPanel (64KB rule). Everything here drives
 * McpClientManager: add/remove servers, enable/disable, per-tool toggles,
 * env vars (SecureTokenStore), runtime-missing install prompt, Refresh.
 *
 * UI rules: rounded 8-12dp, padding 12dp horizontal / 10dp vertical minimum.
 */
@Composable
internal fun McpServersSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var servers by remember { mutableStateOf(listOf<McpClientManager.McpServerConfig>()) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var removeTarget by remember { mutableStateOf<String?>(null) }  // CH14 (P4h)
    var showAddDialog by remember { mutableStateOf(false) }
    var addName by remember { mutableStateOf("") }
    var addCommand by remember { mutableStateOf("") }
    var envDialogServer by remember { mutableStateOf<String?>(null) }
    var envVarName by remember { mutableStateOf("") }
    var envVarValue by remember { mutableStateOf("") }
    var missingRuntime by remember { mutableStateOf<String?>(null) }
    var runtimeInstalling by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusLine by remember { mutableStateOf("") }
    /** G19: which server is mid sign-in, so the button cannot be tapped twice. */
    var signingIn by remember { mutableStateOf<String?>(null) }

    suspend fun reload() = withContext(Dispatchers.IO) {
        servers = McpClientManager.loadConfig(context)
    }

    suspend fun checkRuntimes() = withContext(Dispatchers.IO) {
        missingRuntime = servers
            .filter { it.enabled }
            .firstNotNullOfOrNull { cfg ->
                val rt = McpClientManager.requiredRuntime(cfg.command)
                if (rt != null && !McpClientManager.runtimePresent(context, rt)) rt else null
            }
    }

    // Initial load + runtime check; light polling only refreshes running state.
    LaunchedEffect(Unit) {
        reload()
        checkRuntimes()
        while (true) {
            delay(4000)
            // Touch state so running dots refresh without re-probing runtimes.
            servers = McpClientManager.loadConfig(context)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(McpSurface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "EXTERNAL MCP SERVERS",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.sp,
                color = McpMuted,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    busy = true
                    scope.launch {
                        McpClientManager.refreshTools(context)
                        reload()
                        checkRuntimes()
                        busy = false
                        statusLine = "Refreshed"
                    }
                },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) { Text(if (busy) "..." else "Refresh", fontSize = 11.sp, color = McpAccent) }
            TextButton(
                onClick = { showAddDialog = true },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) { Text("Add", fontSize = 11.sp, color = McpAccent) }
            // OWNER REQUEST (2026-12-03): a preset so a working server does not require knowing the
            // npm package and the flag order. The command is built from the open project root, and a
            // failure is reported in the status line rather than swallowed.
            TextButton(
                onClick = {
                    val preset = com.codespace.ide.agent.McpPresets.FILESYSTEM
                    val root = runCatching {
                        com.codespace.ide.security.TrustState.activeProjectRoot(context)
                    }.getOrNull()
                    val error = McpClientManager.addServerChecked(
                        context, preset.name, preset.command(root),
                    )
                    statusLine = if (error == null) {
                        "Added " + preset.name + " (needs " + preset.runtime + ")"
                    } else {
                        "Could not add " + preset.name + ": " + error
                    }
                    scope.launch {
                        reload()
                        checkRuntimes()
                    }
                },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) { Text("Filesystem", fontSize = 11.sp, color = McpAccent) }
        }

        if (statusLine.isNotEmpty()) {
            Text(statusLine, fontSize = 9.sp, color = McpMuted)
        }

        // 2026-12-21 (owner): the plugin marketplace, the last of the two gaps against Codex and
        // Antigravity. Both browse a remote catalogue (Codex's own backend, Antigravity's
        // marketplace.corp.google.com); this build has no server to sign bundles, so the catalogue
        // ships in the app and every entry installs through the same MCP path as Add - visible
        // command, same approval, nothing downloaded at install time.
        PluginMarketplaceBlock(
            onInstalled = { msg ->
                statusLine = msg
                scope.launch {
                    reload()
                    checkRuntimes()
                }
            },
        )

        // Missing-runtime banner — install through the existing package-manager flow.
        val runtime = missingRuntime
        if (runtime != null) {
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0x33F44747), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "$runtime is missing in the Ubuntu session",
                        fontSize = 11.sp, color = Color(0xFFF44747),
                    )
                    Text(
                        "An enabled MCP server needs it to start.",
                        fontSize = 9.sp, color = McpMuted,
                    )
                }
                if (runtimeInstalling) {
                    Text("Installing...", fontSize = 10.sp, color = McpMuted)
                } else {
                    TextButton(
                        onClick = {
                            runtimeInstalling = true
                            scope.launch(Dispatchers.IO) {
                                val result = McpClientManager.installRuntime(context, runtime)
                                runtimeInstalling = false
                                statusLine = result.lineSequence().firstOrNull()?.take(120) ?: "Install finished"
                                checkRuntimes()
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) { Text("Install", fontSize = 11.sp, color = McpAccent) }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = McpBorder, thickness = 0.5.dp)
        Spacer(Modifier.height(6.dp))

        if (servers.isEmpty()) {
            Text(
                "No external MCP servers configured. Tap Add to add one (e.g. npx -y @modelcontextprotocol/server-filesystem /root).",
                fontSize = 10.sp,
                color = McpMuted,
                lineHeight = 14.sp,
            )
        }

        for (cfg in servers) {
            // CH10 (P4h): per-server discovery failures render INLINE — a broken
            // server no longer just looks like "no tools".
            McpClientManager.lastDiscoveryErrors.value[cfg.name]?.let { dErr ->
                Text(
                    "Discovery failed: $dErr",
                    fontSize = 10.sp, color = McpMuted,
                    modifier = Modifier.padding(start = 56.dp, bottom = 4.dp),
                )
            }
            // G19 (2026-12-21): this server answered 401, so it needs a sign-in, not a repair.
            // The browser is the app's own: the authorization URL opens in the system browser and
            // the redirect comes back to a loopback listener the flow starts first.
            McpClientManager.needsLogin.value[cfg.name]?.let { why ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 56.dp, end = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "$why for ${cfg.name}",
                        fontSize = 10.sp, color = Color(0xFFE3B341),
                        modifier = Modifier.weight(1f),
                    )
                    if (signingIn == cfg.name) {
                        Text("Waiting for the browser...", fontSize = 9.sp, color = McpMuted)
                    } else {
                        TextButton(
                            onClick = {
                                signingIn = cfg.name
                                scope.launch {
                                    val msg = McpClientManager.signIn(context, cfg.name) { url ->
                                        runCatching {
                                            context.startActivity(
                                                android.content.Intent(
                                                    android.content.Intent.ACTION_VIEW,
                                                    android.net.Uri.parse(url),
                                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }.onFailure {
                                            com.codespace.ide.diagnostics.AppOutputLog.log(
                                                "could not open the sign-in page: ${it.message}", "lsp",
                                            )
                                        }
                                    }
                                    signingIn = null
                                    statusLine = msg
                                    reload()
                                    checkRuntimes()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) { Text("Sign in", fontSize = 11.sp, color = McpAccent) }
                    }
                }
            }
            McpServerRow(
                cfg = cfg,
                expanded = expanded == cfg.name,
                running = McpClientManager.isRunning(cfg.name),
                state = McpClientManager.stateOf(context, cfg),
                toolCount = McpClientManager.cachedToolsFor(cfg.name).size,
                // LIFECYCLE: connect is explicit, so "nothing happened" is never the answer.
                onConnect = {
                    busy = true
                    scope.launch(Dispatchers.IO) {
                        val err = McpClientManager.connect(context, cfg.name)
                        reload()
                        checkRuntimes()
                        busy = false
                        statusLine = err ?: ("Connected to " + cfg.name)
                    }
                },
                onDisconnect = {
                    McpClientManager.disconnect(cfg.name)
                    statusLine = "Disconnected from " + cfg.name
                    scope.launch(Dispatchers.IO) { reload() }
                },
                onToggleEnabled = { enabled ->
                    scope.launch(Dispatchers.IO) {
                        McpClientManager.setEnabled(context, cfg.name, enabled)
                        reload()
                        checkRuntimes()
                    }
                },
                onExpand = {
                    // MCP-ROW-DIAG (2026-09-10): row reported unresponsive after Add on-device.
                    // Log every tap so the next test tells us whether onExpand is even firing —
                    // if this line never appears in Output/lsp after a tap, the touch event
                    // isn't reaching this handler at all (layout/overlay issue upstream);
                    // if it DOES appear but the tool list still doesn't show, the bug is in
                    // the expanded-content render or cachedToolsFor(cfg.name) below.
                    android.util.Log.d("McpServersSection", "onExpand tapped for '${cfg.name}', current expanded='$expanded'")
                    com.codespace.ide.diagnostics.AppOutputLog.log("[MCP-ROW-DIAG] tap fired for '" + cfg.name + "', expanded was '" + expanded + "' -> now '" + (if (expanded == cfg.name) null else cfg.name) + "'", "lsp")
                    expanded = if (expanded == cfg.name) null else cfg.name
                },
                onRemove = { removeTarget = cfg.name },  // CH14 (P4h): confirm first — was a silent kill
                onAddEnv = { envDialogServer = cfg.name },
                onToolApprovalCycled = { toolName ->
                    scope.launch(Dispatchers.IO) {
                        val current = com.codespace.ide.agent.McpApproval.normalize(
                            cfg.toolApprovals[toolName] ?: cfg.approvalMode
                        )
                        // G29: three states now, so one tap walks asks -> reads-run -> never asks.
                        val next = com.codespace.ide.agent.McpApproval.next(current)
                        McpClientManager.setToolApprovalMode(context, cfg.name, toolName, next)
                        statusLine = cfg.name + " / " + toolName + ": " + com.codespace.ide.agent.McpApproval.label(next)
                        reload()
                    }
                },
                onCycleApproval = {
                    scope.launch(Dispatchers.IO) {
                        val next = com.codespace.ide.agent.McpApproval.next(cfg.approvalMode)
                        McpClientManager.setApprovalMode(context, cfg.name, next)
                        statusLine = cfg.name + ": " + com.codespace.ide.agent.McpApproval.label(next)
                        reload()
                    }
                },
                onToolToggled = { tool, disabled ->
                    scope.launch(Dispatchers.IO) {
                        McpClientManager.setToolDisabled(context, cfg.name, tool, disabled)
                        reload()
                    }
                },
            )
        }
    }

    // ── CH14 (P4h): delete confirm — MCP server DELETE was the ONLY destructive
    // settings action without one, and it silently killed a live session.
    removeTarget?.let { name ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Delete MCP server '$name'?") },
            shape = RoundedCornerShape(12.dp),
            containerColor = McpSurface,
            text = {
                Text(
                    "Its live session is stopped and its stored env secrets are wiped. This cannot be undone.",
                    fontSize = 11.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    removeTarget = null
                    scope.launch(Dispatchers.IO) {
                        McpClientManager.removeServer(context, name)
                        reload()
                        statusLine = "Removed $name"
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("Cancel") }
            },
        )
    }

    // ── Add-server dialog ────────────────────────────────────────────────
    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add MCP server") },
            shape = RoundedCornerShape(12.dp),
            containerColor = McpSurface,
            text = {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    OutlinedTextField(
                        value = addName,
                        onValueChange = { addName = it },
                        label = { Text("Name (e.g. filesystem)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = addCommand,
                        onValueChange = { addCommand = it },
                        label = { Text("Command (runs inside Ubuntu)") },
                        placeholder = { Text("npx -y @modelcontextprotocol/server-filesystem /root", fontSize = 10.sp) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Runs via the proot Ubuntu session. Env vars can be added after creation (stored encrypted).",
                        fontSize = 9.sp, color = McpMuted,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            // LIFECYCLE: the refusal now names the rule that failed
                            // ("names cannot start with mcp_", "already exists", ...) instead of
                            // one sentence that covered five different mistakes.
                            val err = McpClientManager.addServerChecked(context, addName, addCommand)
                            reload()
                            checkRuntimes()
                            if (err == null) {
                                showAddDialog = false
                                addName = ""; addCommand = ""
                                statusLine = "Server added"
                            } else {
                                statusLine = err
                            }
                        }
                    },
                ) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Cancel") } },
        )
    }

    // ── Add-env-var dialog (value -> SecureTokenStore, never plain config) ─
    val envServer = envDialogServer
    if (envServer != null) {
        AlertDialog(
            onDismissRequest = { envDialogServer = null },
            title = { Text("Add env var: $envServer") },
            shape = RoundedCornerShape(12.dp),
            containerColor = McpSurface,
            text = {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    OutlinedTextField(
                        value = envVarName,
                        onValueChange = { envVarName = it },
                        label = { Text("Variable name (e.g. API_KEY)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = envVarValue,
                        onValueChange = { envVarValue = it },
                        label = { Text("Value (stored encrypted)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            McpClientManager.setEnvVar(context, envServer, envVarName, envVarValue)
                            reload()
                            envDialogServer = null
                            envVarName = ""; envVarValue = ""
                            statusLine = "Env var saved (encrypted)"
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { envDialogServer = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun McpServerRow(
    cfg: McpClientManager.McpServerConfig,
    expanded: Boolean,
    running: Boolean,
    state: McpClientManager.ServerState,
    toolCount: Int,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onExpand: () -> Unit,
    onRemove: () -> Unit,
    onAddEnv: () -> Unit,
    onToolToggled: (String, Boolean) -> Unit,
    /** G20: cycles this server between asking every time and running without asking. */
    onCycleApproval: () -> Unit,
    /** G22: cycles one tool's own approval, which outranks the server's. */
    onToolApprovalCycled: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { onExpand() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(8.dp).background(
                    if (running) McpGreen else McpMuted,
                    RoundedCornerShape(4.dp),
                ),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(cfg.name, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = Color.White)
                Text(
                    "${cfg.command.take(60)}${if (cfg.command.length > 60) "..." else ""}" +
                        " | tools: $toolCount" +
                        if (cfg.envKeys.isNotEmpty()) " | env: ${cfg.envKeys.size}" else "",
                    fontSize = 9.sp, color = McpMuted, fontFamily = FontFamily.Monospace,
                )
            }
            Switch(
                checked = cfg.enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.height(24.dp),
            )
        }
        // LIFECYCLE: the state is spelled out. "Configured but not started" and "died" look
        // identical as a grey dot, and they need different actions.
        Text(
            when (state) {
                McpClientManager.ServerState.DISABLED -> "Disabled - turned off, tools withheld"
                McpClientManager.ServerState.STOPPED -> "Not connected - starts on Connect"
                McpClientManager.ServerState.RUNNING -> "Connected - " + toolCount + " tool(s) available"
                McpClientManager.ServerState.FAILED -> "Connection failed - see the error above"
            },
            fontSize = 9.sp,
            color = if (running) McpGreen else McpMuted,
        )

        if (expanded) {
            Spacer(Modifier.height(6.dp))
            Row {
                if (state == McpClientManager.ServerState.RUNNING) {
                    TextButton(onClick = onDisconnect, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                        Text("Disconnect", fontSize = 10.sp, color = McpRed)
                    }
                } else {
                    TextButton(onClick = onConnect, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                        Text("Connect", fontSize = 10.sp, color = McpGreen)
                    }
                }
                TextButton(onClick = onAddEnv, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                    Text("Add env var", fontSize = 10.sp, color = McpAccent)
                }
                TextButton(onClick = onRemove, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                    Text("Remove", fontSize = 10.sp, color = McpRed)
                }
            }
            // G20: per-server approval, the way Codex and Antigravity carry it. Asking every time
            // stays the default; this is the only way it ever changes, and it is one tap per server.
            Text(
                "Approval: " + com.codespace.ide.agent.McpApproval.label(cfg.approvalMode) + " (tap to change)",
                fontSize = 9.sp,
                color = if (com.codespace.ide.agent.McpApproval.normalize(cfg.approvalMode) ==
                    com.codespace.ide.agent.McpApproval.AUTO
                ) McpGreen else McpMuted,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onCycleApproval() }
                    .padding(vertical = 6.dp),
            )
            val tools = McpClientManager.cachedToolsFor(cfg.name)
            if (tools.isEmpty()) {
                Text(
                    "No tools yet — server starts on first use or Refresh.",
                    fontSize = 9.sp, color = McpMuted,
                )
            } else {
                for (tool in tools) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(tool.name, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color.White)
                            Text(
                                tool.description.trim().take(80) + if (tool.description.trim().length > 80) "..." else "",
                                fontSize = 8.sp, color = McpMuted,
                            )
                            // G22: this one tool's own approval, above the server's. A policy lock
                            // says so, so a tap is never a silent no-op.
                            val locked = com.codespace.ide.agent.ManagedPolicy.locks(
                                com.codespace.ide.agent.ManagedPolicy.Kind.MCP_TOOL,
                                cfg.name + "/" + tool.name,
                            )
                            val toolMode = com.codespace.ide.agent.McpApproval.normalize(
                                com.codespace.ide.agent.ManagedPolicy.mcpToolMode(cfg.name, tool.name)
                                    ?: cfg.toolApprovals[tool.name] ?: cfg.approvalMode
                            )
                            Text(
                                (if (toolMode == com.codespace.ide.agent.McpApproval.AUTO) "auto" else "asks")
                                    + if (locked) " (locked by policy)" else " (tap to change)",
                                fontSize = 8.sp,
                                color = if (toolMode == com.codespace.ide.agent.McpApproval.AUTO) McpGreen else McpMuted,
                                modifier = Modifier
                                    .clickable(enabled = !locked) { onToolApprovalCycled(tool.name) }
                                    .padding(vertical = 1.dp),
                            )
                        }
                        Switch(
                            checked = !cfg.disabledTools.contains(tool.name),
                            onCheckedChange = { enabled -> onToolToggled(tool.name, !enabled) },
                            modifier = Modifier.height(22.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = McpBorder, thickness = 0.5.dp)
        }
    }
}

/**
 * 2026-12-21 (owner): "fill the 2 gaps completely". Browse and install, one tap per plugin, with
 * the installed state read from the real config so a plugin added by hand is never offered twice.
 */
@Composable
private fun PluginMarketplaceBlock(onInstalled: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var entries by remember {
        mutableStateOf(emptyList<com.codespace.ide.agent.PluginMarketplace.Entry>())
    }
    var busyId by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }

    suspend fun load() {
        entries = withContext(Dispatchers.IO) {
            val catalog = com.codespace.ide.agent.PluginMarketplace.load(context)
            val installed = McpClientManager.loadConfig(context).map { it.command }
            com.codespace.ide.agent.PluginMarketplace.merge(catalog, installed)
        }
    }

    LaunchedEffect(Unit) { load() }

    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "PLUGIN MARKETPLACE",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp,
            color = McpMuted,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = { open = !open },
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        ) {
            Text(
                if (open) "Hide" else "Browse (" + entries.count { !it.installed } + ")",
                fontSize = 11.sp,
                color = McpAccent,
            )
        }
    }
    if (!open) return
    entries.forEach { e ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    e.plugin.name + (if (e.installed) "  (installed)" else ""),
                    fontSize = 11.sp,
                    color = Color(0xFFCCCCCC),
                )
                Text(
                    e.plugin.category + " · " + e.plugin.description,
                    fontSize = 9.sp,
                    color = McpMuted,
                )
                Text(e.plugin.command, fontSize = 9.sp, color = McpMuted, fontFamily = FontFamily.Monospace)
                if (e.plugin.needsKey) {
                    Text(e.plugin.notes, fontSize = 9.sp, color = Color(0xFFD7BA7D))
                }
            }
            if (!e.installed) {
                TextButton(
                    onClick = {
                        busyId = e.plugin.id
                        scope.launch {
                            val (err, present) = withContext(Dispatchers.IO) {
                                val e1 = McpClientManager.addServerChecked(
                                    context, e.plugin.id, e.plugin.command, emptyMap(), emptyMap(),
                                )
                                // 2026-12-22 (owner): "I installed the rest package from there and it
                                // didn't automatically add to mcp". The add goes through the same
                                // path as Add, so the only way to tell a silent no-op from a real
                                // install is to READ BACK the stored config and say which it was.
                                val present = McpClientManager.loadConfig(context).any {
                                    it.name == e.plugin.id || it.command == e.plugin.command
                                }
                                e1 to present
                            }
                            busyId = ""
                            load()
                            onInstalled(
                                when {
                                    err != null -> "Could not install " + e.plugin.name + ": " + err
                                    !present -> "Install of " + e.plugin.name +
                                        " did not stick: it is not in the MCP server list. Nothing was added."
                                    else -> "Installed " + e.plugin.name +
                                        " - it is in the MCP server list now."
                                }
                            )
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) {
                    Text(if (busyId == e.plugin.id) "..." else "Install", fontSize = 11.sp, color = McpAccent)
                }
            }
        }
    }
    if (note.isNotEmpty()) Text(note, fontSize = 9.sp, color = McpMuted)
}
