package com.codespace.ide.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.codespace.ide.editor.CursorBlinkStyle
import com.codespace.ide.editor.CursorMode
import com.codespace.ide.editor.FormatterConfig
import com.codespace.ide.domain.Language
import com.codespace.ide.editor.DiagnosticsSource
import com.codespace.ide.editor.FeatureToggleStore
import com.codespace.ide.editor.FlowMode
import com.codespace.ide.ui.panes.KeybindingSettingsPanel
import com.codespace.ide.ui.panes.DEFAULT_IMAGE_MODEL
import com.codespace.ide.editor.ProjectSettingsStore
import com.codespace.ide.editor.TypeScriptVersion
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import com.codespace.ide.lsp.LspManager
import com.codespace.ide.lsp.LspState
import com.codespace.ide.agent.image.ImageModels

/**
 * In-Project Settings — VS Code-style settings dialog with search bar,
 * categorized sidebar, and multiple sections:
 *
 *   - AI Agent Flow (Flow Mode, Verbose Tool Output)
 *   - Editor Features (11 FeatureToggleStore toggles)
 *   - Notifications (Task completion threshold, Terminal notifications, Verbose download)
 *   - Text Editor (Cursor blinking style)
 *   - Python / LSP (Diagnostics source, Pyright version, Node arguments)
 */
@Composable
fun InProjectSettingsDialog(
    onDismiss: () -> Unit,
    // Item3: opens the Connectors Hub sheet (Settings is the primary entry point now)
    onOpenConnectors: (() -> Unit)? = null,
) {
    val bg       = Color(0xFF1E1E1E)
    val sidebarBg = Color(0xFF252526)
    val surface  = Color(0xFF2D2D2D)
    val textPri  = Color(0xFFE0E0E0)
    val textSec  = Color(0xFF888888)
    val accent   = Color(0xFF4FC3F7)
    val divider  = Color(0xFF333333)
    val activeCatBg = Color(0xFF37373D)

    // PHASE 6b: the skills manager, nested inside Settings so no new callback is threaded
    // through the shell.
    var showSkills by remember { mutableStateOf(false) }
    // PHASE 8a: the catalogue, so the payload budget is explained rather than asserted.
    var showCatalogue by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeCategory by remember { mutableStateOf(SettingsCategory.AI_AGENT) }

    val categories = SettingsCategory.entries.toList()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = bg, tonalElevation = 0.dp) {
            Column(Modifier.fillMaxSize()) {
                // ── Title bar with search ──────────────────────────────
                Row(
                    Modifier.fillMaxWidth().background(sidebarBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Settings (App-wide)",  // SK07: honest — global scope, not per-project
                        color = textPri, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.width(16.dp))

                    // Search bar
                    Box(
                        Modifier.weight(1f)
                            .background(Color(0xFF3C3C3C), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Search, null, tint = textSec,
                                modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = textPri, fontSize = 13.sp),
                                cursorBrush = SolidColor(accent),
                                modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner ->
                                    if (searchQuery.isEmpty()) {
                                        Text("Search settings...",
                                            color = textSec, fontSize = 13.sp)
                                    }
                                    inner()
                                }
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    // P54-CONNECTORS: header chip removed — Connectors Hub is now a
                    // normal list row under its own CONNECTORS category (see renderer).
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, null, tint = textSec,
                            modifier = Modifier.size(18.dp))
                    }
                }
                HorizontalDivider(color = divider)

                // ── Body: responsive layout ─────────────────────────────
                // P-SETTINGS-PORTRAIT: In portrait (width < 600dp), use horizontal
                // scrolling category tabs on top + content below. In landscape,
                // keep the VS Code-style sidebar + content side-by-side.
                val isPortrait = LocalConfiguration.current.screenWidthDp < 600
                val allRowsForSearch = remember { buildAllSettingsRows() }
                val categoryCounts = remember(searchQuery, allRowsForSearch) {
                    if (searchQuery.isEmpty()) emptyMap()
                    else {
                        val q = searchQuery.lowercase()
                        allRowsForSearch.filter {
                            it.label.lowercase().contains(q) ||
                            it.description.lowercase().contains(q) ||
                            it.category.label.lowercase().contains(q)
                        }.groupBy { it.category }.mapValues { it.value.size }
                    }
                }

                if (isPortrait) {
                    // ── Portrait: horizontal tab strip + content below ──
                    Column(Modifier.fillMaxSize()) {
                        // Category tab strip
                        Row(
                            Modifier.fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .background(sidebarBg),
                        ) {
                            categories.forEach { category ->
                                val isActive = activeCategory == category && searchQuery.isEmpty()
                                val matchCount = categoryCounts[category]
                                val dimmed = searchQuery.isNotEmpty() && (matchCount == null || matchCount == 0)
                                Row(
                                    Modifier
                                        .background(if (isActive) activeCatBg else Color.Transparent)
                                        .clickable(enabled = !dimmed) {
                                            activeCategory = category; searchQuery = ""
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(category.label,
                                        color = when {
                                            dimmed -> textSec.copy(alpha = 0.4f)
                                            isActive -> accent
                                            else -> textPri
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal)
                                    if (searchQuery.isNotEmpty() && matchCount != null && matchCount > 0) {
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            matchCount.toString(),
                                            color = accent.copy(alpha = 0.7f),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.background(
                                                accent.copy(alpha = 0.15f), RoundedCornerShape(8.dp)
                                            ).padding(horizontal = 4.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = divider)

                        // Content (portrait)
                        if (activeCategory == SettingsCategory.KEYBINDINGS && searchQuery.isEmpty()) {
                            KeybindingSettingsPanel(
                                bgColor = bg,
                                surfaceColor = surface,
                                textPrimary = textPri,
                                textSecondary = textSec,
                                accentColor = accent,
                                dividerColor = divider,
                            )
                        } else {
                        val allRows = remember { buildAllSettingsRows() }
                        val filteredRows = if (searchQuery.isNotEmpty()) {
                            val q = searchQuery.lowercase()
                            allRows.filter {
                                it.label.lowercase().contains(q) ||
                                it.description.lowercase().contains(q) ||
                                it.category.label.lowercase().contains(q)
                            }
                        } else if (activeCategory == SettingsCategory.COMMONLY_USED) {
                            // OWNER REPORT (2026-11-23): "the commonly used row shows all of the
                            // 'ai agent flow' row even though I didn't use them". The list was
                            // built as used + unused, so with no usage recorded it fell back to
                            // EVERY setting grouped by category - the opposite of the tab's name.
                            // Only rows actually touched appear now; the empty-state line above
                            // already explains the tab when nothing has been used yet.
                            SettingsUsageTracker.rankedIds()
                                .mapNotNull { id -> allRows.firstOrNull { it.id == id } }
                                .sortedByDescending { SettingsUsageTracker.count(it.id) }
                        } else {
                            allRows.filter { it.category == activeCategory }
                        }

                        if (searchQuery.isNotEmpty() && filteredRows.isNotEmpty()) {
                            Text(
                                "${filteredRows.size} Setting${if (filteredRows.size > 1) "s" else ""} Found",
                                color = textSec, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            )
                        }
                        if (searchQuery.isEmpty() && activeCategory == SettingsCategory.COMMONLY_USED && filteredRows.isEmpty()) {
                            Text(
                                "Settings you interact with most will appear here. Tap a setting to start tracking usage.",
                                color = textSec, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            )
                        }

                        LazyColumn(
                            Modifier.weight(1f).fillMaxHeight(),
                            contentPadding = PaddingValues(vertical = 8.dp),
                        ) {
                            if (filteredRows.isEmpty() && searchQuery.isNotEmpty()) {
                                item {
                                    Text("No settings found",
                                        color = textSec, fontSize = 14.sp,
                                        modifier = Modifier.padding(24.dp))
                                }
                            } else {
                                var lastCategory: SettingsCategory? = null
                                for (row in filteredRows) {
                                    val showHeader = (searchQuery.isNotEmpty() || activeCategory == SettingsCategory.COMMONLY_USED) && row.category != lastCategory
                                    if (showHeader) {
                                        item(key = "header_p_${row.category}_${row.id}") {
                                            SectionHeader(row.category.label, textPri)
                                        }
                                        lastCategory = row.category
                                    }
                                    item(key = "p_${row.id}") {
                                        SettingsRowRenderer(row, accent, textPri, textSec, surface, divider, onOpenConnectors, { showSkills = true }, { showCatalogue = true })
                                    }
                                }
                            }
                        }
                        }
                    } // end portrait Column
                } else {
                    // ── Landscape: sidebar + content side-by-side ──
                    Row(Modifier.fillMaxSize()) {
                        LazyColumn(
                            Modifier.width(200.dp).background(sidebarBg).fillMaxHeight(),
                            contentPadding = PaddingValues(vertical = 8.dp),
                        ) {
                            items(categories) { category ->
                                val isActive = activeCategory == category && searchQuery.isEmpty()
                                val matchCount = categoryCounts[category]
                                val dimmed = searchQuery.isNotEmpty() && (matchCount == null || matchCount == 0)
                                Row(
                                    Modifier.fillMaxWidth()
                                        .background(if (isActive) activeCatBg else Color.Transparent)
                                        .clickable(enabled = !dimmed) {
                                            activeCategory = category; searchQuery = ""
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(category.label,
                                        color = when {
                                            dimmed -> textSec.copy(alpha = 0.4f)
                                            isActive -> accent
                                            else -> textPri
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal)
                                    if (searchQuery.isNotEmpty() && matchCount != null && matchCount > 0) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            matchCount.toString(),
                                            color = accent.copy(alpha = 0.7f),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.background(
                                                accent.copy(alpha = 0.15f), RoundedCornerShape(8.dp)
                                            ).padding(horizontal = 5.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                        }

                        VerticalDivider(color = divider, modifier = Modifier.fillMaxHeight())

                        if (activeCategory == SettingsCategory.KEYBINDINGS && searchQuery.isEmpty()) {
                            KeybindingSettingsPanel(
                                bgColor = bg,
                                surfaceColor = surface,
                                textPrimary = textPri,
                                textSecondary = textSec,
                                accentColor = accent,
                                dividerColor = divider,
                            )
                        } else {
                        val allRows = remember { buildAllSettingsRows() }
                        val filteredRows = if (searchQuery.isNotEmpty()) {
                            val q = searchQuery.lowercase()
                            allRows.filter {
                                it.label.lowercase().contains(q) ||
                                it.description.lowercase().contains(q) ||
                                it.category.label.lowercase().contains(q)
                            }
                        } else if (activeCategory == SettingsCategory.COMMONLY_USED) {
                            val ranked = SettingsUsageTracker.rankedIds()
                            val used = allRows.filter { it.id in ranked }
                                .sortedByDescending { SettingsUsageTracker.count(it.id) }
                            val unused = allRows.filter { it.id !in ranked }
                            used + unused
                        } else {
                            allRows.filter { it.category == activeCategory }
                        }

                        if (searchQuery.isNotEmpty() && filteredRows.isNotEmpty()) {
                            Text(
                                "${filteredRows.size} Setting${if (filteredRows.size > 1) "s" else ""} Found",
                                color = textSec, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            )
                        }
                        if (searchQuery.isEmpty() && activeCategory == SettingsCategory.COMMONLY_USED && filteredRows.isEmpty()) {
                            Text(
                                "Settings you interact with most will appear here. Tap a setting to start tracking usage.",
                                color = textSec, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            )
                        }

                        LazyColumn(
                            Modifier.weight(1f).fillMaxHeight(),
                            contentPadding = PaddingValues(vertical = 8.dp),
                        ) {
                            if (filteredRows.isEmpty() && searchQuery.isNotEmpty()) {
                                item {
                                    Text("No settings found",
                                        color = textSec, fontSize = 14.sp,
                                        modifier = Modifier.padding(24.dp))
                                }
                            } else {
                                var lastCategory: SettingsCategory? = null
                                for (row in filteredRows) {
                                    val showHeader = (searchQuery.isNotEmpty() || activeCategory == SettingsCategory.COMMONLY_USED) && row.category != lastCategory
                                    if (showHeader) {
                                        item(key = "header_l_${row.category}_${row.id}") {
                                            SectionHeader(row.category.label, textPri)
                                        }
                                        lastCategory = row.category
                                    }
                                    item(key = "l_${row.id}") {
                                        SettingsRowRenderer(row, accent, textPri, textSec, surface, divider, onOpenConnectors, { showSkills = true }, { showCatalogue = true })
                                    }
                                }
                            }
                        }
                        }
                    } // end landscape Row
                }
            }
        }
    
    // PHASE 6b: the skills manager, nested inside Settings.
    if (showSkills) {
        SkillsSettingsSheet(onDismiss = { showSkills = false })
    }
    // PHASE 8a: the model catalogue.
    if (showCatalogue) {
        ModelCatalogueSheet(onDismiss = { showCatalogue = false })
    }
}
}

// ── Data model for settings rows ─────────────────────────────────────

enum class SettingsCategory(val label: String) {
    COMMONLY_USED("Commonly Used"),
    AI_AGENT("AI Agent Flow"),
    CONNECTORS("Connectors"),
    SKILLS("Skills"),
    EDITOR("Editor Features"),
    NOTIFICATIONS("Notifications"),
    TEXT_EDITOR("Text Editor"),
    FORMATTING("Formatting"),
    PYTHON_LSP("Python / LSP"),
    LSP_SERVERS("LSP Servers"),
    ACCESSIBILITY("Accessibility"),
    SECURITY("Security & Trust"),
    TS_JS_FORMAT("JS / TS Format"),
    TS_JS_TSSERVER("JS / TS Tsserver"),
    TS_JS_INLAY_HINTS("JS / TS Inlay Hints"),
    TS_JS_WORKSPACE_SYMBOLS("JS / TS Workspace Symbols"),
    WINDOW("Window"),
    TERMINAL("Terminal"),
    KEYBINDINGS("Keybindings"),
    EXTENSIONS("Extensions"),
    TASK("Task"),
}

data class SettingsRow(
    val id: String,
    val category: SettingsCategory,
    val label: String,
    val description: String,
    val type: RowType,
)

enum class RowType {
    FLOW_MODE_DROPDOWN,
    VERBOSE_TOOL_CHECKBOX,
    FEATURE_TOGGLE,           // index into FeatureToggleStore.toggles
    TASK_NOTIFY_THRESHOLD,
    TERMINAL_NOTIFY_CHECKBOX,
    VERBOSE_DOWNLOAD_CHECKBOX,
    EXTRA_KEYS_CHECKBOX,
    CURSOR_BLINK_DROPDOWN,
    ZEN_MODE_EXIT_CHECKBOX,
    FORMAT_ON_SAVE_CHECKBOX,
    FORMATTER_CHOICE,
    TEXTMATE_HIGHLIGHT_CHECKBOX,
    DIAGNOSTICS_SOURCE_DROPDOWN,
    PYRIGHT_VERSION_INPUT,
    GEMINI_IMAGE_MODEL_INPUT,
    VOICE_SOURCE_CHOICE,
    PYRIGHT_NODE_ARGS_INPUT,
    LSP_SERVER_LIST,
    LSP_ENABLED_CHECKBOX,
    SMART_COMPLETION_CHECKBOX,
    TS_VERSION_DROPDOWN,
    LSP_IDLE_TIMEOUT_DROPDOWN,
    CUSTOM_CURSOR_CHECKBOX,
    CURSOR_MODE_DROPDOWN,
    // ── Item 4: TS/JS + Accessibility row types ──
    ACC_SIGNAL_POSITION_WARNING_CHECKBOX,
    ACC_SIGNAL_PROGRESS_CHECKBOX,
    TS_FORMAT_ENABLED_CHECKBOX,
    TS_FORMAT_INDENT_SWITCH_CASE_CHECKBOX,
    TS_FORMAT_SPACE_AFTER_COMMA_CHECKBOX,
    TS_FORMAT_SPACE_AFTER_CONSTRUCTOR_CHECKBOX,
    TS_FORMAT_SPACE_AFTER_FUNCTION_KEYWORD_CHECKBOX,
    TS_FORMAT_SPACE_AFTER_CONTROL_FLOW_CHECKBOX,
    TS_SERVER_LOG_CHECKBOX,
    TS_USE_SYNTAX_SERVER_CHECKBOX,
    TS_INLAY_HINT_SUPPRESS_MATCH_NAME_CHECKBOX,
    TS_INLAY_HINT_PARAM_TYPES_CHECKBOX,
    TS_WS_SYMBOLS_EXCLUDE_LIB_CHECKBOX,
    TS_WS_SYMBOLS_SCOPE_DROPDOWN,
    WINDOW_TITLE_INPUT,
    TERMINAL_INTEGRATED_NOTIFICATIONS_CHECKBOX,
    TERMINAL_COMMANDS_TO_SKIP_SHELL_INPUT,
    EXTENSIONS_IGNORE_RECOMMENDATIONS_CHECKBOX,
    // ── P54-CONNECTORS: Connectors category rows ──
    CONNECTORS_HUB,            // opens the Connectors Hub sheet
    SKILLS_MANAGER,            // PHASE 6b: opens the local skills sheet
    MODEL_CATALOGUE,           // PHASE 8a: opens the model catalogue
    // ── B (2026-10-02): trust gate opt-in (option 2: default-trusted) ──
    MCP_TOOLS_SECTION,         // MCP / Agent Tools servers section (relocated from Extensions panel)
    TASK_NOTIFY_WINDOW_ON_COMPLETION_CHECKBOX,
    MCP_INDICATOR_CHECKBOX,
    // FACTS (2026-11-11): the memory manager.
    FACTS_MANAGER,
}

// ── Usage tracking for "Commonly Used" ranking ───────────────────────
// P-SETTINGS-RESTRUCTURE (Item 1): Tracks how many times each setting row is
// interacted with (toggle changed, dropdown opened, text field edited). The
// count persists across sessions via SharedPreferences so the "Commonly Used"
// tab surfaces the settings the user actually changes the most — mirroring
// vscode.dev's usage-based ranking.
internal object SettingsUsageTracker {
    private const val PREFS_NAME = "settings_usage"
    private const val KEY_PREFIX = "usage_"
    private var prefs: android.content.SharedPreferences? = null
    private val cache = mutableMapOf<String, Int>()

    fun init(context: android.content.Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        prefs?.all?.forEach { (k, v) ->
            if (k.startsWith(KEY_PREFIX)) {
                cache[k.removePrefix(KEY_PREFIX)] = (v as? Int) ?: 0
            }
        }
    }

    fun record(rowId: String) {
        val count = (cache[rowId] ?: 0) + 1
        cache[rowId] = count
        prefs?.edit()?.putInt(KEY_PREFIX + rowId, count)?.apply()
    }

    fun count(rowId: String): Int = cache[rowId] ?: 0

    /**
     * OWNER REPORT (2026-11-24): rows used to record themselves when they were COMPOSED, so the
     * tab listed settings nobody had touched. The counts written that way are worthless, so they
     * are wiped once on upgrade and rebuilt from real taps only.
     */
    fun reset() {
        cache.clear()
        prefs?.edit()?.clear()?.apply()
    }

    /** Returns row IDs sorted by usage count descending (most-used first). */
    fun rankedIds(): List<String> =
        cache.entries.sortedByDescending { it.value }.map { it.key }
}

private fun buildAllSettingsRows(): List<SettingsRow> = buildList {
    add(SettingsRow("flow_mode", SettingsCategory.AI_AGENT, "Flow Mode",
        "Auto = tool calls execute immediately, Manual = approve each step",
        RowType.FLOW_MODE_DROPDOWN))
    add(SettingsRow("verbose_tool", SettingsCategory.AI_AGENT, "Verbose Tool Output",
        "Show full JSON args/results in agent chat",
        RowType.VERBOSE_TOOL_CHECKBOX))
    add(SettingsRow("mcp_indicator", SettingsCategory.AI_AGENT, "Show MCP Agent Indicator",
        "Show the MCP status dot + label in the status bar — only appears while an AI agent is actively connected and running",
        RowType.MCP_INDICATOR_CHECKBOX))
    // IM03 (2026-09-27): the AI image-generation model id is finally a setting —
    // was a hardcoded constant with a bump-this comment.
    // FACTS (2026-11-11): the memory the agent keeps, inspectable and editable. It sits in the AI
    // Agent category because it is agent state, not an editor preference.
    add(SettingsRow("facts_manager", SettingsCategory.AI_AGENT, "Facts & Memory",
        "Review, edit and delete what Copilot remembers. User facts follow you across projects; " +
            "project facts stay in the project they were learned in",
        RowType.FACTS_MANAGER))
    // 2026-12-22 (owner): "in the agent part a place to select which audio stuff to use ... so
    // offline, online, phone voice". One row, in the agent category, that names the three sources.
    add(SettingsRow("voice_source", SettingsCategory.AI_AGENT, "Voice for spoken replies",
        "This phone's voice, an offline downloaded model, or your provider's speech model",
        RowType.VOICE_SOURCE_CHOICE))

    add(SettingsRow("gemini_image_model", SettingsCategory.AI_AGENT, "Gemini Image Model",
        "Model id used by Generate Image with AI (empty = gemini-2.5-flash-image)",
        RowType.GEMINI_IMAGE_MODEL_INPUT))

    // ── P54-CONNECTORS: Connectors category (Hub relocated from header chip,
    // MCP/Agent Tools relocated from the Extensions panel) ──
    add(SettingsRow("model_catalogue", SettingsCategory.AI_AGENT, "Model Catalogue",
        "Context window, images, pdf, tools and reasoning for each known model",
        RowType.MODEL_CATALOGUE))
    add(SettingsRow("skills_manager", SettingsCategory.SKILLS, "Local Skills",
        "Create, import, enable or delete a skill. Stored with the project.",
        RowType.SKILLS_MANAGER))
    add(SettingsRow("connectors_hub", SettingsCategory.CONNECTORS, "Connectors Hub",
        "Manage GitHub, GitLab, Notion, Jira, Discord, Canva and other service connections",
        RowType.CONNECTORS_HUB))
    add(SettingsRow("mcp_agent_tools", SettingsCategory.CONNECTORS, "MCP / Agent Tools",
        "External stdio MCP servers: add servers, toggle individual tools, refresh",
        RowType.MCP_TOOLS_SECTION))

    FeatureToggleStore.toggles.forEachIndexed { idx, toggle ->
        add(SettingsRow("toggle_$idx", SettingsCategory.EDITOR,
            toggle.label, toggle.description,
            RowType.FEATURE_TOGGLE))
    }

    add(SettingsRow("task_notify_threshold", SettingsCategory.NOTIFICATIONS,
        "Task: Notify On Task Completion",
        "Show notification when a long-running task finishes (ms, -1 = never, 0 = always)",
        RowType.TASK_NOTIFY_THRESHOLD))
    add(SettingsRow("terminal_notify", SettingsCategory.NOTIFICATIONS,
        "Terminal: Enable Notifications",
        "Show foreground-service notification while terminal is running",
        RowType.TERMINAL_NOTIFY_CHECKBOX))
    add(SettingsRow("verbose_download", SettingsCategory.NOTIFICATIONS,
        "LSP: Verbose Download Notification",
        "Show detailed progress for LSP server downloads and installs",
        RowType.VERBOSE_DOWNLOAD_CHECKBOX))

    add(SettingsRow("extra_keys", SettingsCategory.TEXT_EDITOR,
        "Extra Coding Keys",
        "Show the toolbar with Tab, Esc, brackets and symbols above the keyboard",
        RowType.EXTRA_KEYS_CHECKBOX))

    add(SettingsRow("cursor_mode", SettingsCategory.TEXT_EDITOR,
        "Cursor Type",
        "In-App: custom touch-friendly overlay cursor. System: phone's built-in native cursor.",
        RowType.CURSOR_MODE_DROPDOWN))
    add(SettingsRow("cursor_blink", SettingsCategory.TEXT_EDITOR,
        "Cursor Blinking",
        "Controls cursor animation style",
        RowType.CURSOR_BLINK_DROPDOWN))
    add(SettingsRow("custom_cursor", SettingsCategory.TEXT_EDITOR,
        "Custom Cursor Overlay",
        "A draggable, touch-friendly cursor overlay that summons the keyboard on tap. Replaces the thin default text cursor.",
        RowType.CUSTOM_CURSOR_CHECKBOX))

    add(SettingsRow("textmate_highlight", SettingsCategory.TEXT_EDITOR,
        "TextMate Highlighting",
        "Use TextMate grammar-based syntax highlighting for richer colors. Falls back to built-in highlighter when no grammar is available.",
        RowType.TEXTMATE_HIGHLIGHT_CHECKBOX))

    add(SettingsRow("zen_mode_exit", SettingsCategory.TEXT_EDITOR,
        "Zen Mode Exit Button",
        "Show a draggable floating button to exit Zen Mode (disable to use menu only)",
        RowType.ZEN_MODE_EXIT_CHECKBOX))

    // Phase R: Formatting settings
    add(SettingsRow("format_on_save", SettingsCategory.FORMATTING,
        "Format on Save",
        "Run the language formatter before saving files",
        RowType.FORMAT_ON_SAVE_CHECKBOX))

    add(SettingsRow("formatter_choice", SettingsCategory.FORMATTING,
        "Formatter per Language",
        "Which formatter runs for each language (Format on Save uses this choice)",
        RowType.FORMATTER_CHOICE))

    // The formatter CHOICE lives here, next to the switch that runs it (owner request
    // 2026-11-01). It was in Settings > Formatter Selection, which meant choosing a formatter
    // and enabling Format on Save happened on two different pages, in two different dialogs,
    // reading one store.

    add(SettingsRow("diag_source", SettingsCategory.PYTHON_LSP,
        "Diagnostics Source",
        "Which language server provides Python completions and diagnostics",
        RowType.DIAGNOSTICS_SOURCE_DROPDOWN))
    add(SettingsRow("pyright_version", SettingsCategory.PYTHON_LSP,
        "Pyright Version",
        "Version string or path to local pyright-langserver.js (empty = auto-install latest)",
        RowType.PYRIGHT_VERSION_INPUT))
    add(SettingsRow("pyright_node_args", SettingsCategory.PYTHON_LSP,
        "Node Arguments",
        "CLI arguments passed to Node.js when running Pyright (e.g. --max-old-space-size=8192)",
        RowType.PYRIGHT_NODE_ARGS_INPUT))

    // LSP Servers — master toggle + server list
    add(SettingsRow("lsp_enabled", SettingsCategory.LSP_SERVERS,
        "Enable LSP Servers",
        "Master switch for all language servers. When off, only fallback completions are used.",
        RowType.LSP_ENABLED_CHECKBOX))
    add(SettingsRow("smart_completion", SettingsCategory.LSP_SERVERS,
        "Smart Completion Priority",
        "LSP first, regex fallback after 5s. Auto-disables local completions when LSP is active.",
        RowType.SMART_COMPLETION_CHECKBOX))
    add(SettingsRow("lsp_server_list", SettingsCategory.LSP_SERVERS,
        "Available Language Servers",
        "These servers auto-install when you open a file of the matching language",
        RowType.LSP_SERVER_LIST))
    add(SettingsRow("ts_version", SettingsCategory.LSP_SERVERS,
        "TypeScript Version",
        "TypeScript 7 uses native LSP (tsc --lsp --stdio). Older versions use typescript-language-server.",
        RowType.TS_VERSION_DROPDOWN))
    add(SettingsRow("lsp_idle_timeout", SettingsCategory.LSP_SERVERS,
        "LSP Idle Auto-Close",
        "Shut down idle language servers after N seconds. Never = keep running until tab close.",
        RowType.LSP_IDLE_TIMEOUT_DROPDOWN))

    // ── Item 4: Accessibility settings ──────────────────────────────────
    add(SettingsRow("acc_signal_position_warning", SettingsCategory.ACCESSIBILITY,
        "Position Has Warning",
        "Play a sound/announcement when the cursor moves to a line with a warning",
        RowType.ACC_SIGNAL_POSITION_WARNING_CHECKBOX))
    add(SettingsRow("acc_signal_progress", SettingsCategory.ACCESSIBILITY,
        "Progress",
        "Play a sound/announcement for long-running task progress",
        RowType.ACC_SIGNAL_PROGRESS_CHECKBOX))

    // ── Item 4: JS/TS Format settings ──────────────────────────────────
    add(SettingsRow("ts_format_enabled", SettingsCategory.TS_JS_FORMAT,
        "Enabled",
        "Enable JavaScript and TypeScript formatting",
        RowType.TS_FORMAT_ENABLED_CHECKBOX))
    add(SettingsRow("ts_format_indent_switch_case", SettingsCategory.TS_JS_FORMAT,
        "Indent Switch Case",
        "Indent case statements inside switch blocks",
        RowType.TS_FORMAT_INDENT_SWITCH_CASE_CHECKBOX))
    add(SettingsRow("ts_format_space_after_comma", SettingsCategory.TS_JS_FORMAT,
        "Insert Space After Comma",
        "Insert a space after commas in JS/TS code",
        RowType.TS_FORMAT_SPACE_AFTER_COMMA_CHECKBOX))
    add(SettingsRow("ts_format_space_after_constructor", SettingsCategory.TS_JS_FORMAT,
        "Insert Space After Constructor Keyword",
        "Insert a space after the constructor keyword",
        RowType.TS_FORMAT_SPACE_AFTER_CONSTRUCTOR_CHECKBOX))
    add(SettingsRow("ts_format_space_after_function_keyword", SettingsCategory.TS_JS_FORMAT,
        "Insert Space After Function Keyword",
        "Insert a space after the function keyword for anonymous functions",
        RowType.TS_FORMAT_SPACE_AFTER_FUNCTION_KEYWORD_CHECKBOX))
    add(SettingsRow("ts_format_space_after_control_flow", SettingsCategory.TS_JS_FORMAT,
        "Insert Space After Control Flow Keywords",
        "Insert a space after if, for, while, switch, catch keywords",
        RowType.TS_FORMAT_SPACE_AFTER_CONTROL_FLOW_CHECKBOX))

    // ── Item 4: JS/TS Tsserver settings ────────────────────────────────
    add(SettingsRow("ts_server_log", SettingsCategory.TS_JS_TSSERVER,
        "Log",
        "Enable tsserver log output for debugging TypeScript server issues",
        RowType.TS_SERVER_LOG_CHECKBOX))
    add(SettingsRow("ts_use_syntax_server", SettingsCategory.TS_JS_TSSERVER,
        "Use Syntax Server",
        "Use a lightweight syntax-only server for faster initial loading (full server starts in background)",
        RowType.TS_USE_SYNTAX_SERVER_CHECKBOX))

    // ── Item 4: JS/TS Inlay Hints settings ─────────────────────────────
    add(SettingsRow("ts_inlay_hint_suppress_match_name", SettingsCategory.TS_JS_INLAY_HINTS,
        "Suppress When Argument/Type Matches Name",
        "Hide inlay hints when the parameter name matches the argument text",
        RowType.TS_INLAY_HINT_SUPPRESS_MATCH_NAME_CHECKBOX))
    add(SettingsRow("ts_inlay_hint_param_types", SettingsCategory.TS_JS_INLAY_HINTS,
        "Parameter Types Enabled",
        "Show parameter type inlay hints in TypeScript files",
        RowType.TS_INLAY_HINT_PARAM_TYPES_CHECKBOX))

    // ── Item 4: JS/TS Workspace Symbols settings ───────────────────────
    add(SettingsRow("ts_ws_symbols_exclude_lib", SettingsCategory.TS_JS_WORKSPACE_SYMBOLS,
        "Exclude Library Symbols",
        "Exclude symbols from node_modules and external libraries from workspace symbol search",
        RowType.TS_WS_SYMBOLS_EXCLUDE_LIB_CHECKBOX))
    add(SettingsRow("ts_ws_symbols_scope", SettingsCategory.TS_JS_WORKSPACE_SYMBOLS,
        "Scope",
        "allOpenProjects = search all open projects, currentProject = search only the current project",
        RowType.TS_WS_SYMBOLS_SCOPE_DROPDOWN))

    // ── Item 4: Window settings ───────────────────────────────────────
    add(SettingsRow("window_title", SettingsCategory.WINDOW,
        "Window Title",
        "Template for the window/app title. Variables: \${activeEditorShort}, \${rootName}, \${separator}",
        RowType.WINDOW_TITLE_INPUT))

    // ── Item 4: Terminal settings ──────────────────────────────────────
    add(SettingsRow("terminal_integrated_notifications", SettingsCategory.TERMINAL,
        "Enable Notifications",
        "Show notifications for terminal events (process exit, output triggers)",
        RowType.TERMINAL_INTEGRATED_NOTIFICATIONS_CHECKBOX))
    add(SettingsRow("terminal_commands_to_skip_shell", SettingsCategory.TERMINAL,
        "Commands To Skip Shell",
        "Comma-separated list of commands that run in the terminal instead of being sent to the shell",
        RowType.TERMINAL_COMMANDS_TO_SKIP_SHELL_INPUT))

    // ── Item 4: Extensions settings ────────────────────────────────────
    add(SettingsRow("extensions_ignore_recommendations", SettingsCategory.EXTENSIONS,
        "Ignore Recommendations",
        "Suppress extension recommendation notifications",
        RowType.EXTENSIONS_IGNORE_RECOMMENDATIONS_CHECKBOX))

    // ── Item 4: Task settings ──────────────────────────────────────────
    add(SettingsRow("task_notify_window_on_completion", SettingsCategory.TASK,
        "Notify Window On Task Completion",
        "Show a window notification when a long-running task finishes",
        RowType.TASK_NOTIFY_WINDOW_ON_COMPLETION_CHECKBOX))
}

// ── Row renderer ─────────────────────────────────────────────────────

@Composable
private fun SettingsRowRenderer(
    row: SettingsRow,
    accent: Color,
    textPri: Color,
    textSec: Color,
    surface: Color,
    divider: Color,
    onOpenConnectors: (() -> Unit)? = null,
    onOpenSkills: (() -> Unit)? = null,
    onOpenCatalogue: (() -> Unit)? = null,
) {
    // OWNER REPORT (2026-11-24): "the fixed row still shows up in commonly used even though I
    // didn't use it". Recording on COMPOSITION meant every row that merely scrolled past counted
    // as used, so the tab filled with settings nobody touched. Usage is now recorded only where a
    // setting is actually opened or changed.
    when (row.type) {
        RowType.FLOW_MODE_DROPDOWN -> FlowModeRow(accent, textPri, textSec, divider)
        RowType.VERBOSE_TOOL_CHECKBOX -> VerboseToolOutputRow(textPri, textSec, divider)
        RowType.FEATURE_TOGGLE -> {
            val idx = row.id.removePrefix("toggle_").toInt()
            val toggle = FeatureToggleStore.toggles[idx]
            val state = remember(toggle.key) { FeatureToggleStore.state(toggle.key) }
            ToggleRow(toggle.label, toggle.description, state.value,
                {
                    state.value = it
                    FeatureToggleStore.set(toggle.key, it)
                    SettingsUsageTracker.record(row.id)
                },
                textPri, textSec, divider)
        }
        RowType.TASK_NOTIFY_THRESHOLD -> TaskNotifyThresholdRow(textPri, textSec, divider)
        RowType.TERMINAL_NOTIFY_CHECKBOX -> TerminalNotifyRow(textPri, textSec, divider)
        RowType.VERBOSE_DOWNLOAD_CHECKBOX -> VerboseDownloadRow(textPri, textSec, divider)
        RowType.EXTRA_KEYS_CHECKBOX -> ExtraKeysRow(textPri, textSec, divider)
        RowType.CURSOR_BLINK_DROPDOWN -> CursorBlinkRow(accent, textPri, textSec, divider)
        RowType.ZEN_MODE_EXIT_CHECKBOX -> ZenModeExitRow(textPri, textSec, divider)
        // Trust row removed (2026-10-31): the gate it controlled no longer exists.
        RowType.MCP_INDICATOR_CHECKBOX -> McpIndicatorRow(textPri, textSec, divider)
        RowType.FORMAT_ON_SAVE_CHECKBOX -> FormatOnSaveRow(textPri, textSec, divider)
        RowType.FORMATTER_CHOICE ->
            FormatterSelectionRows(androidx.compose.ui.platform.LocalContext.current)
        RowType.TEXTMATE_HIGHLIGHT_CHECKBOX -> TextMateHighlightRow(textPri, textSec, divider)
        RowType.DIAGNOSTICS_SOURCE_DROPDOWN -> DiagnosticsSourceRow(accent, textPri, textSec, divider)
        RowType.PYRIGHT_VERSION_INPUT -> PyrightVersionRow(textPri, textSec, surface, divider)
        RowType.GEMINI_IMAGE_MODEL_INPUT -> GeminiImageModelRow(textPri, textSec, surface, divider)
        RowType.VOICE_SOURCE_CHOICE -> VoiceSourceRow(accent, textPri, textSec, divider)
        RowType.PYRIGHT_NODE_ARGS_INPUT -> PyrightNodeArgsRow(textPri, textSec, surface, divider)
        RowType.LSP_SERVER_LIST -> LspServerListRow(accent, textPri, textSec, surface, divider)
        RowType.LSP_ENABLED_CHECKBOX -> LspEnabledRow(textPri, textSec, divider)
        RowType.SMART_COMPLETION_CHECKBOX -> SmartCompletionRow(textPri, textSec, divider)
        RowType.TS_VERSION_DROPDOWN -> TypeScriptVersionRow(accent, textPri, textSec, divider)
        RowType.LSP_IDLE_TIMEOUT_DROPDOWN -> LspIdleTimeoutRow(accent, textPri, textSec, divider)
        RowType.CUSTOM_CURSOR_CHECKBOX -> CustomCursorOverlayRow(textPri, textSec, divider)
        RowType.CURSOR_MODE_DROPDOWN -> CursorModeRow(accent, textPri, textSec, divider)
        // ── Item 4 renderers ──
        RowType.ACC_SIGNAL_POSITION_WARNING_CHECKBOX -> SimpleCheckboxRow("Position Has Warning",
            "Play a sound/announcement when the cursor moves to a line with a warning",
            ProjectSettingsStore.accSignalPositionWarning, { ProjectSettingsStore.setAccSignalPositionWarning(it) },
            textPri, textSec, divider)
        RowType.ACC_SIGNAL_PROGRESS_CHECKBOX -> SimpleCheckboxRow("Progress",
            "Play a sound/announcement for long-running task progress",
            ProjectSettingsStore.accSignalProgress, { ProjectSettingsStore.setAccSignalProgress(it) },
            textPri, textSec, divider)
        RowType.TS_FORMAT_ENABLED_CHECKBOX -> SimpleCheckboxRow("Enabled",
            "Enable JavaScript and TypeScript formatting",
            ProjectSettingsStore.tsFormatEnabled, { ProjectSettingsStore.setTsFormatEnabled(it) },
            textPri, textSec, divider)
        RowType.TS_FORMAT_INDENT_SWITCH_CASE_CHECKBOX -> SimpleCheckboxRow("Indent Switch Case",
            "Indent case statements inside switch blocks",
            ProjectSettingsStore.tsFormatIndentSwitchCase, { ProjectSettingsStore.setTsFormatIndentSwitchCase(it) },
            textPri, textSec, divider)
        RowType.TS_FORMAT_SPACE_AFTER_COMMA_CHECKBOX -> SimpleCheckboxRow("Insert Space After Comma",
            "Insert a space after commas in JS/TS code",
            ProjectSettingsStore.tsFormatSpaceAfterComma, { ProjectSettingsStore.setTsFormatSpaceAfterComma(it) },
            textPri, textSec, divider)
        RowType.TS_FORMAT_SPACE_AFTER_CONSTRUCTOR_CHECKBOX -> SimpleCheckboxRow("Insert Space After Constructor Keyword",
            "Insert a space after the constructor keyword",
            ProjectSettingsStore.tsFormatSpaceAfterConstructor, { ProjectSettingsStore.setTsFormatSpaceAfterConstructor(it) },
            textPri, textSec, divider)
        RowType.TS_FORMAT_SPACE_AFTER_FUNCTION_KEYWORD_CHECKBOX -> SimpleCheckboxRow("Insert Space After Function Keyword",
            "Insert a space after the function keyword for anonymous functions",
            ProjectSettingsStore.tsFormatSpaceAfterFunctionKeyword, { ProjectSettingsStore.setTsFormatSpaceAfterFunctionKeyword(it) },
            textPri, textSec, divider)
        RowType.TS_FORMAT_SPACE_AFTER_CONTROL_FLOW_CHECKBOX -> SimpleCheckboxRow("Insert Space After Control Flow Keywords",
            "Insert a space after if, for, while, switch, catch keywords",
            ProjectSettingsStore.tsFormatSpaceAfterControlFlow, { ProjectSettingsStore.setTsFormatSpaceAfterControlFlow(it) },
            textPri, textSec, divider)
        RowType.TS_SERVER_LOG_CHECKBOX -> SimpleCheckboxRow("Log",
            "Enable tsserver log output for debugging TypeScript server issues",
            ProjectSettingsStore.tsServerLog, { ProjectSettingsStore.setTsServerLog(it) },
            textPri, textSec, divider)
        RowType.TS_USE_SYNTAX_SERVER_CHECKBOX -> SimpleCheckboxRow("Use Syntax Server",
            "Use a lightweight syntax-only server for faster initial loading",
            ProjectSettingsStore.tsUseSyntaxServer, { ProjectSettingsStore.setTsUseSyntaxServer(it) },
            textPri, textSec, divider)
        RowType.TS_INLAY_HINT_SUPPRESS_MATCH_NAME_CHECKBOX -> SimpleCheckboxRow("Suppress When Argument/Type Matches Name",
            "Hide inlay hints when the parameter name matches the argument text",
            ProjectSettingsStore.tsInlayHintSuppressMatchName, { ProjectSettingsStore.setTsInlayHintSuppressMatchName(it) },
            textPri, textSec, divider)
        RowType.TS_INLAY_HINT_PARAM_TYPES_CHECKBOX -> SimpleCheckboxRow("Parameter Types Enabled",
            "Show parameter type inlay hints in TypeScript files",
            ProjectSettingsStore.tsInlayHintParamTypes, { ProjectSettingsStore.setTsInlayHintParamTypes(it) },
            textPri, textSec, divider)
        RowType.TS_WS_SYMBOLS_EXCLUDE_LIB_CHECKBOX -> SimpleCheckboxRow("Exclude Library Symbols",
            "Exclude symbols from node_modules and external libraries from workspace symbol search",
            ProjectSettingsStore.tsWsSymbolsExcludeLib, { ProjectSettingsStore.setTsWsSymbolsExcludeLib(it) },
            textPri, textSec, divider)
        RowType.TS_WS_SYMBOLS_SCOPE_DROPDOWN -> WsSymbolsScopeRow(accent, textPri, textSec, divider)
        RowType.WINDOW_TITLE_INPUT -> WindowTitleRow(textPri, textSec, divider)
        RowType.TERMINAL_INTEGRATED_NOTIFICATIONS_CHECKBOX -> SimpleCheckboxRow("Enable Notifications",
            "Show notifications for terminal events (process exit, output triggers)",
            ProjectSettingsStore.terminalIntegratedNotifications, { ProjectSettingsStore.setTerminalIntegratedNotifications(it) },
            textPri, textSec, divider)
        RowType.TERMINAL_COMMANDS_TO_SKIP_SHELL_INPUT -> CommandsToSkipShellRow(textPri, textSec, divider)
        RowType.EXTENSIONS_IGNORE_RECOMMENDATIONS_CHECKBOX -> SimpleCheckboxRow("Ignore Recommendations",
            "Suppress extension recommendation notifications",
            ProjectSettingsStore.extensionsIgnoreRecommendations, { ProjectSettingsStore.setExtensionsIgnoreRecommendations(it) },
            textPri, textSec, divider)
        RowType.TASK_NOTIFY_WINDOW_ON_COMPLETION_CHECKBOX -> SimpleCheckboxRow("Notify Window On Task Completion",
            "Show a window notification when a long-running task finishes",
            ProjectSettingsStore.taskNotifyWindowOnCompletion, { ProjectSettingsStore.setTaskNotifyWindowOnCompletion(it) },
            textPri, textSec, divider)
        // ── P54-CONNECTORS renderers ──
        // OWNER REPORT (2026-11-24): "3 placeholders share one name (connectors hub) only one is
        // the real one". The title and detail had defaults, so all three rows inherited the
        // Connectors Hub wording. They are now required, so a fourth row cannot repeat the mistake.
        RowType.CONNECTORS_HUB -> ConnectorsHubRow(
            onOpenConnectors, accent, textPri, textSec, row.id,
            "Connectors Hub",
            "Manage GitHub, GitLab, Notion, Jira, Discord, Canva and other service connections",
        )
        RowType.SKILLS_MANAGER -> ConnectorsHubRow(
            onOpenSkills, accent, textPri, textSec, row.id,
            "Local Skills",
            "Create, import, enable or delete a skill. Stored with the project.",
        )
        RowType.MODEL_CATALOGUE -> ConnectorsHubRow(
            onOpenCatalogue, accent, textPri, textSec, row.id,
            "Model Catalogue",
            "Context window, images, pdf, tools and reasoning for each known model",
        )
        RowType.MCP_TOOLS_SECTION -> McpToolsSectionRow()
        RowType.FACTS_MANAGER -> FactsManagerRow(accent, textPri, textSec, divider)
    }
}

// ── P54-CONNECTORS: Connectors Hub action row ────────────────────────────────────
@Composable
private fun ConnectorsHubRow(
    onOpenConnectors: (() -> Unit)?,
    accent: Color,
    textPri: Color,
    textSec: Color,
    rowId: String,
    // OWNER REPORT (2026-11-23): "in ai agent flow row it shows a connectors hub tappable button and
    // when I tapped it it was the model catalog ... there are 2 connectors buttons, the other one is
    // the real road to the connectors panel". The label and detail were HARDCODED, so three different
    // rows (Connectors Hub, Local Skills, Model Catalogue) all introduced themselves as the Connectors
    // Hub while opening their own panel. One row is now told what it is.
    title: String,
    detail: String,
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable {
                SettingsUsageTracker.record(rowId)
                onOpenConnectors?.invoke()
            }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = textPri, fontSize = 13.sp)
            Text(detail, color = textSec, fontSize = 11.sp)
        }
        Spacer(Modifier.width(12.dp))
        Text("Open", color = accent, fontSize = 12.sp)
    }
}

// ── P54-CONNECTORS: MCP / Agent Tools section row (relocated from Extensions panel).
// McpServersSection is self-contained (no params) and pure-Column based, so it embeds
// directly as one list item. ─────────────────────────────────────────────────────
@Composable
private fun McpToolsSectionRow() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        com.codespace.ide.ui.panes.McpServersSection()
    }
}

@Composable
private fun ZenModeExitRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.zenModeExitButtonEnabled
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Zen Mode Exit Button", color = textPri, fontSize = 13.sp)
            Text("Show a draggable floating button to exit Zen Mode (disable to use menu only)",
                color = textSec, fontSize = 11.sp)
        }
        Switch(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setZenModeExitButtonEnabled(it) },
        )
    }
    HorizontalDivider(color = divider, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun McpIndicatorRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.mcpIndicatorEnabled
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Show MCP Agent Indicator", color = textPri, fontSize = 13.sp)
            Text("Show the MCP status dot + label in the status bar — only appears while an AI agent is actively connected and running",
                color = textSec, fontSize = 11.sp)
        }
        Switch(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setMcpIndicatorEnabled(it) },
        )
    }
    HorizontalDivider(color = divider, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun TypeScriptVersionRow(accent: Color, textPri: Color, textSec: Color, divider: Color) {
    var expanded by remember { mutableStateOf(false) }
    val current = ProjectSettingsStore.typescriptVersion.value

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = true }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("TypeScript Version", color = textPri, fontSize = 13.sp)
                Text(current.displayName, color = accent, fontSize = 11.sp)
            }
            Icon(Icons.Default.ArrowDropDown, contentDescription = "Select", tint = textSec, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            TypeScriptVersion.entries.forEach { version ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(version.displayName, fontSize = 13.sp)
                            Text("LSP: ${version.lspServer}", fontSize = 10.sp, color = textSec)
                        }
                    },
                    onClick = {
                        ProjectSettingsStore.setTypeScriptVersion(version)
                        expanded = false
                    },
                )
            }
        }
        HorizontalDivider(Modifier.padding(top = 4.dp), thickness = 0.5.dp, color = divider)
    }
}

/**
 * Phase V-I: LSP Idle Auto-Close timeout dropdown.
 * Options: 30s, 1m, 5m, 10m, 30m, Never.
 */
@Composable
fun LspIdleTimeoutRow(accent: Color, textPri: Color, textSec: Color, divider: Color) {
    // BATCH9-P1b: the row now drives the BACKGROUND idle policy — servers stay
    // alive unconditionally while the app is foreground; the clock counts only
    // background time. Never / 10 / 30 (default) / 60 minutes.
    val options = listOf(0L to "Never", 10L to "10m", 30L to "30m", 60L to "1h")
    val current = ProjectSettingsStore.lspBackgroundIdleMinutes.value
    val currentLabel = options.firstOrNull { it.first == current }?.second ?: "30m"
    var expanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("LSP Background Idle Stop", color = textPri, fontSize = 14.sp)
            Text("Stop background servers after $currentLabel", color = textSec, fontSize = 12.sp)
        }
        Box {
            Text(currentLabel, color = accent, fontSize = 14.sp, modifier = Modifier.clickable { expanded = true })
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (value, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            ProjectSettingsStore.setLspBackgroundIdleMinutes(value)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun LspEnabledRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.lspEnabled
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Enable LSP Servers", color = textPri, fontSize = 13.sp)
            Text("Master switch for all language servers. When off, only fallback completions are used.",
                color = textSec, fontSize = 11.sp)
        }
        Switch(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setLspEnabled(it) },
        )
    }
    HorizontalDivider(color = divider, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun SmartCompletionRow(textPri: Color, textSec: Color, divider: Color) {
    val smartEnabled = ProjectSettingsStore.smartCompletionEnabled
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Smart Completion Priority", color = textPri, fontSize = 13.sp)
            Text("LSP first, regex fallback after 5s. Auto-disables local completions when LSP is active.",
                color = textSec, fontSize = 11.sp)
        }
        Switch(
            checked = smartEnabled.value,
            onCheckedChange = { ProjectSettingsStore.setSmartCompletionEnabled(it) },
        )
    }
    HorizontalDivider(color = divider, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun CursorModeRow(accent: Color, textPri: Color, textSec: Color, divider: Color) {
    val cursorMode = ProjectSettingsStore.cursorMode
    var expanded by remember { mutableStateOf(false) }
    val options = CursorMode.entries.toList()
    val labels = mapOf(
        CursorMode.IN_APP to "In-App (Custom Overlay)",
        CursorMode.SYSTEM to "System (Phone Built-in)",
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Cursor Type", color = textPri, fontSize = 13.sp)
            Text("In-App: custom touch-friendly overlay. System: phone's built-in cursor.",
                color = textSec, fontSize = 11.sp)
        }
        Box {
            TextButton(onClick = { expanded = true }) {
                Text(labels[cursorMode.value] ?: cursorMode.value.name,
                    color = accent, fontSize = 12.sp)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(labels[mode] ?: mode.name, fontSize = 12.sp) },
                        onClick = {
                            ProjectSettingsStore.setCursorMode(mode)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
    HorizontalDivider(color = divider, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun CustomCursorOverlayRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.customCursorOverlayEnabled
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Custom Cursor Overlay", color = textPri, fontSize = 13.sp)
            Text("A draggable, touch-friendly cursor overlay that summons the keyboard on tap",
                color = textSec, fontSize = 11.sp)
        }
        Switch(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setCustomCursorOverlayEnabled(it) },
        )
    }
    HorizontalDivider(color = divider, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun FormatOnSaveRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.formatOnSaveEnabled
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Format on Save", color = textPri, fontSize = 13.sp)
            Text("Run the language formatter before saving files",
                color = textSec, fontSize = 11.sp)
        }
        Switch(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setFormatOnSaveEnabled(it) },
        )
    }
    HorizontalDivider(color = divider, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun TextMateHighlightRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.textMateHighlightingEnabled
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("TextMate Highlighting", color = textPri, fontSize = 13.sp)
            Text("Use TextMate grammar-based syntax highlighting for richer colors. Falls back to built-in highlighter when no grammar is available.",
                color = textSec, fontSize = 11.sp)
        }
        Switch(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setTextMateHighlightingEnabled(it) },
        )
    }
    HorizontalDivider(color = divider, modifier = Modifier.padding(top = 6.dp))
}


@Composable
private fun SectionHeader(text: String, color: Color) {
    Text(text,
        color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
        modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp))
}

@Composable
/**
 * ROUND 5 (2026-09-12): Flow Mode upgraded from the MANUAL/AUTO binary to
 * VS Code-style permission levels, backed by ChatPermissionStore (with
 * migration from the old FlowMode pref). Below the level control, chips show
 * tools the user opted into via "Always Allow" on the approval card — tap a
 * chip to revoke.
 */
private fun FlowModeRow(accent: Color, textPri: Color, textSec: Color, divider: Color) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(com.codespace.ide.agent.ChatPermissionStore.level(context)) }
    var autoTools by remember { mutableStateOf(com.codespace.ide.agent.ChatPermissionStore.autoApprovedTools(context)) }
    val levelLabel = when (level) {
        com.codespace.ide.agent.ChatFlowLevel.AUTO_ALL -> "Auto"
        com.codespace.ide.agent.ChatFlowLevel.AUTO_SAFE -> "Safe"
        com.codespace.ide.agent.ChatFlowLevel.MANUAL -> "Manual"
    }
    val levelDesc = when (level) {
        // G39: the default moved to Safe, so the label follows it. Saying "(default)" on Auto while a
        // fresh install starts at Safe was the same lie in a smaller place.
        com.codespace.ide.agent.ChatFlowLevel.AUTO_ALL -> "Tool calls execute immediately"
        com.codespace.ide.agent.ChatFlowLevel.AUTO_SAFE ->
            "Read-only tools run; changes need approval (default)"
        com.codespace.ide.agent.ChatFlowLevel.MANUAL -> "Each tool call pauses for your approval"
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Agent Permission Level", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(levelDesc, color = textSec, fontSize = 11.sp)
            }
            Box {
                OutlinedButton(onClick = { expanded = true }) {
                    Text(levelLabel, fontSize = 12.sp, color = accent)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Auto — execute everything") },
                        onClick = {
                            com.codespace.ide.agent.ChatPermissionStore.setLevel(context, com.codespace.ide.agent.ChatFlowLevel.AUTO_ALL)
                            level = com.codespace.ide.agent.ChatFlowLevel.AUTO_ALL; expanded = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Safe — reads auto, writes ask") },
                        onClick = {
                            com.codespace.ide.agent.ChatPermissionStore.setLevel(context, com.codespace.ide.agent.ChatFlowLevel.AUTO_SAFE)
                            level = com.codespace.ide.agent.ChatFlowLevel.AUTO_SAFE; expanded = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Manual — approve each step") },
                        onClick = {
                            com.codespace.ide.agent.ChatPermissionStore.setLevel(context, com.codespace.ide.agent.ChatFlowLevel.MANUAL)
                            level = com.codespace.ide.agent.ChatFlowLevel.MANUAL; expanded = false
                        },
                    )
                }
            }
        }
        // Always-allow list: tap a chip to revoke. Empty in Auto level is normal.
        if (autoTools.isNotEmpty()) {
            Text("Always-allowed tools (tap to revoke):",
                color = textSec, fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 20.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
            ) {
                autoTools.sorted().take(4).forEach { t ->
                    Text(
                        t,
                        fontSize = 10.sp, color = accent,
                        modifier = Modifier
                            .background(accent.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .clickable {
                                com.codespace.ide.agent.ChatPermissionStore.disallowTool(context, t)
                                autoTools = com.codespace.ide.agent.ChatPermissionStore.autoApprovedTools(context)
                            },
                    )
                }
                if (autoTools.size > 4) {
                    Text("+" + (autoTools.size - 4), fontSize = 10.sp, color = textSec,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp))
                }
            }
        }
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun VerboseToolOutputRow(textPri: Color, textSec: Color, divider: Color) {
    val verbose = ProjectSettingsStore.verboseToolOutput
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Verbose Tool Output", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Show full JSON args/results in agent chat", color = textSec, fontSize = 11.sp)
        }
        Checkbox(
            checked = verbose.value,
            onCheckedChange = { ProjectSettingsStore.setVerboseToolOutput(it) },
            colors = CheckboxDefaults.colors(checkedColor = Color(0xFF4FC3F7)),
        )
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun ToggleRow(
    label: String, description: String,
    checked: Boolean, onCheckedChange: (Boolean) -> Unit,
    textPri: Color, textSec: Color, divider: Color,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(description, color = textSec, fontSize = 11.sp)
        }
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(checkedColor = Color(0xFF4FC3F7)),
        )
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun TaskNotifyThresholdRow(textPri: Color, textSec: Color, divider: Color) {
    val threshold = ProjectSettingsStore.taskNotifyThresholdMs.value
    var textValue by remember(threshold) { mutableStateOf(threshold.toString()) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Task: Notify On Task Completion", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Show notification when a long-running task finishes (ms, -1 = never, 0 = always)", color = textSec, fontSize = 11.sp)
        }
        OutlinedTextField(
            value = textValue,
            onValueChange = { newText ->
                textValue = newText.filter { it.isDigit() || it == '-' }
                textValue.toIntOrNull()?.let { ProjectSettingsStore.setTaskNotifyThresholdMs(it) }
            },
            modifier = Modifier.width(100.dp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = TextStyle(color = textPri, fontSize = 12.sp),
        )
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun TerminalNotifyRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.terminalNotifications
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Terminal: Enable Notifications", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Show foreground-service notification while terminal is running", color = textSec, fontSize = 11.sp)
        }
        Checkbox(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setTerminalNotifications(it) },
            colors = CheckboxDefaults.colors(checkedColor = Color(0xFF4FC3F7)),
        )
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun VerboseDownloadRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.verboseDownloadNotify
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("LSP: Verbose Download Notification", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Show detailed progress for LSP server downloads and installs", color = textSec, fontSize = 11.sp)
        }
        Checkbox(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setVerboseDownloadNotify(it) },
            colors = CheckboxDefaults.colors(checkedColor = Color(0xFF4FC3F7)),
        )
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun ExtraKeysRow(textPri: Color, textSec: Color, divider: Color) {
    val enabled = ProjectSettingsStore.extraKeysEnabled
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Extra Coding Keys", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Show the toolbar with Tab, Esc, brackets and symbols above the keyboard", color = textSec, fontSize = 11.sp)
        }
        Checkbox(
            checked = enabled.value,
            onCheckedChange = { ProjectSettingsStore.setExtraKeysEnabled(it) },
            colors = CheckboxDefaults.colors(checkedColor = Color(0xFF4FC3F7)),
        )
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun CursorBlinkRow(accent: Color, textPri: Color, textSec: Color, divider: Color) {
    var expanded by remember { mutableStateOf(false) }
    val current = ProjectSettingsStore.cursorBlinkStyle.value
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Cursor Blinking", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Controls cursor animation style", color = textSec, fontSize = 11.sp)
        }
        Box {
            OutlinedButton(onClick = { expanded = true }) {
                Text(current.name.lowercase().replaceFirstChar { it.titlecase() },
                    fontSize = 12.sp, color = accent)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                CursorBlinkStyle.entries.forEach { style ->
                    DropdownMenuItem(
                        text = { Text(style.name.lowercase().replaceFirstChar { it.titlecase() }) },
                        onClick = {
                            ProjectSettingsStore.setCursorBlinkStyle(style)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun DiagnosticsSourceRow(accent: Color, textPri: Color, textSec: Color, divider: Color) {
    var expanded by remember { mutableStateOf(false) }
    val current = ProjectSettingsStore.diagnosticsSource.value
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Diagnostics Source", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Which language server provides Python completions and diagnostics", color = textSec, fontSize = 11.sp)
        }
        Box {
            OutlinedButton(onClick = { expanded = true }) {
                Text(when (current) {
                    DiagnosticsSource.PYLSP -> "Pylsp (Jedi)"
                    DiagnosticsSource.PYRIGHT -> "Pyright"
                }, fontSize = 12.sp, color = accent)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text("Pylsp (Jedi) — default") },
                    onClick = { ProjectSettingsStore.setDiagnosticsSource(DiagnosticsSource.PYLSP); expanded = false },
                )
                DropdownMenuItem(
                    text = { Text("Pyright — Microsoft") },
                    onClick = { ProjectSettingsStore.setDiagnosticsSource(DiagnosticsSource.PYRIGHT); expanded = false },
                )
            }
        }
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun PyrightVersionRow(textPri: Color, textSec: Color, surface: Color, divider: Color) {
    var text by remember { mutableStateOf(ProjectSettingsStore.pyrightVersion.value) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Pyright Version", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Version string or path to local pyright-langserver.js (empty = auto-install)", color = textSec, fontSize = 11.sp)
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; ProjectSettingsStore.setPyrightVersion(it) },
            modifier = Modifier.width(180.dp),
            singleLine = true,
            textStyle = TextStyle(color = textPri, fontSize = 12.sp),
            placeholder = { Text("auto", color = textSec, fontSize = 12.sp) },
        )
    }
    HorizontalDivider(color = divider)
}

// IM03 (2026-09-27): model-override input — same shape as PyrightVersionRow.
/**
 * 2026-12-22 (owner): the three-way voice choice, plus the offline models that were downloaded.
 *
 * The list is read from disk on every open and on Refresh, because the owner's next move is to copy
 * a model folder in with a file manager - a cached list would tell him it is still missing.
 */
@Composable
private fun VoiceSourceRow(accent: Color, textPri: Color, textSec: Color, divider: Color) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val store = remember { com.codespace.ide.agent.voice.VoiceSettingsStore(ctx) }
    var chosen by remember { mutableStateOf(store.source) }
    var modelId by remember { mutableStateOf(store.offlineModelId) }
    var models by remember { mutableStateOf(com.codespace.ide.agent.voice.OfflineVoice.list(ctx)) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text("Voice for spoken replies", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        com.codespace.ide.agent.voice.VoiceSettings.Source.entries.forEach { src ->
            Row(
                Modifier.fillMaxWidth().clickable {
                    chosen = src
                    store.source = src
                }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (src == chosen) "\u25C9" else "\u25CB", color = accent, fontSize = 13.sp)
                Spacer(Modifier.width(8.dp))
                Text(src.label, color = textPri, fontSize = 12.sp)
            }
        }
        // 2026-12-22: the online option needs the audio slot filled, so it says so here instead of
        // failing silently on the next spoken reply.
        if (chosen == com.codespace.ide.agent.voice.VoiceSettings.Source.ONLINE) {
            Text(
                "Speaks with the audio model set in the model picker (Audio model). " +
                    "Needs a provider that serves speech.",
                color = textSec,
                fontSize = 10.sp,
            )
        }
        if (chosen == com.codespace.ide.agent.voice.VoiceSettings.Source.OFFLINE) {
            Text(
                com.codespace.ide.agent.voice.OfflineVoice.root(ctx).absolutePath,
                color = textSec,
                fontSize = 10.sp,
            )
            if (models.isEmpty()) {
                Text(
                    "No model yet. A model is a folder with model.onnx and tokens.txt.",
                    color = textSec,
                    fontSize = 10.sp,
                )
            }
            models.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        modelId = m.id
                        store.offlineModelId = m.id
                    }.padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (m.id == modelId) "\u25C9" else "\u25CB", color = accent, fontSize = 12.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        m.id + (if (m.usable) "  " + m.sizeMb + "MB" else "  missing " + m.missing),
                        color = if (m.usable) textPri else textSec,
                        fontSize = 11.sp,
                    )
                }
            }
            Text(
                "Refresh",
                color = accent,
                fontSize = 11.sp,
                modifier = Modifier.clickable {
                    models = com.codespace.ide.agent.voice.OfflineVoice.list(ctx)
                }.padding(top = 4.dp),
            )
        }
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun GeminiImageModelRow(textPri: Color, textSec: Color, surface: Color, divider: Color) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // OWNER REPORT (2026-11-23): this was a free-text model id, on the wrong page. It is now a
        // read-only pointer: the choice lives in Settings > Providers and Models, where it is picked
        // from models that can actually generate, and there is nothing left to mistype here.
        Column(Modifier.weight(1f)) {
            Text("Image generation model", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                "Set in Settings \u203a Providers and Models",
                color = textSec,
                fontSize = 11.sp,
            )
        }
        Text(
            ImageModels.labelFor(ProjectSettingsStore.geminiImageModel.value),
            color = textPri,
            fontSize = 12.sp,
        )
    }
    HorizontalDivider(color = divider)
}

@Composable
private fun PyrightNodeArgsRow(textPri: Color, textSec: Color, surface: Color, divider: Color) {
    var text by remember { mutableStateOf(ProjectSettingsStore.pyrightNodeArgs.value) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Node Arguments", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("CLI arguments passed to Node.js when running Pyright", color = textSec, fontSize = 11.sp)
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; ProjectSettingsStore.setPyrightNodeArgs(it) },
            modifier = Modifier.width(180.dp),
            singleLine = true,
            textStyle = TextStyle(color = textPri, fontSize = 12.sp),
            placeholder = { Text("--max-old-space-size=8192", color = textSec, fontSize = 12.sp) },
        )
    }
    HorizontalDivider(color = divider)
}

// ── LSP Server List Row ──────────────────────────────────────────────

private data class LspServerInfo(
    val language: String,
    val serverName: String,
    val installMethod: String,
    val languageEnum: Language?,
)

private val lspServerList = listOf(
    LspServerInfo("TypeScript", "typescript-language-server", "npm", Language.TYPESCRIPT),
    LspServerInfo("JavaScript", "typescript-language-server", "npm", Language.JAVASCRIPT),
    LspServerInfo("Python", "pylsp (default) / pyright", "pip3 / npm", Language.PYTHON),
    LspServerInfo("Kotlin", "kotlin-language-server", "GitHub release", Language.KOTLIN),
    LspServerInfo("Go", "gopls", "go install", Language.GO),
    LspServerInfo("Java", "jdtls (eclipse.jdt.ls)", "curl + tar", Language.JAVA),
    LspServerInfo("C", "clangd", "apt", Language.C),
    LspServerInfo("C++", "clangd", "apt", Language.CPP),
    LspServerInfo("Rust", "rust-analyzer", "rustup", Language.RUST),
    LspServerInfo("PHP", "intelephense", "npm", Language.PHP),
    LspServerInfo("HTML", "vscode-html-language-server", "npm", Language.HTML),
    LspServerInfo("CSS", "vscode-css-language-server", "npm", Language.CSS),
    LspServerInfo("JSON", "vscode-json-language-server", "npm", Language.JSON),
    LspServerInfo("Ruby", "solargraph", "gem", Language.RUBY),
    LspServerInfo("C#", "OmniSharp", "curl + tar", Language.CSHARP),
    LspServerInfo("Lua", "lua-language-server", "curl + tar", Language.LUA),
    LspServerInfo("Dart", "dart language-server", "curl + unzip", Language.DART),
    LspServerInfo("SQL", "sql-language-server", "npm", Language.SQL),
    LspServerInfo("PowerShell", "PowerShellEditorServices", "curl + tar", Language.POWERSHELL),
    LspServerInfo("Scala", "metals", "curl", Language.SCALA),
    LspServerInfo("R", "languageserver", "apt + R", Language.R),
    LspServerInfo("Swift", "sourcekit-lsp", "curl + tar", Language.SWIFT),
    LspServerInfo("Universal", "ctags-lsp (fallback)", "go install", null),
)

@Composable
private fun LspServerListRow(accent: Color, textPri: Color, textSec: Color, surface: Color, divider: Color) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text("Available Language Servers", color = textPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text("Auto-install when you open a matching file type", color = textSec, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        lspServerList.forEach { server ->
            LspServerStatusRow(server, accent, textPri, textSec)
        }
    }
    HorizontalDivider(color = divider)
}

/**
 * Per-server row with live status indicator:
 * - Running states (STARTING, INITIALIZING, READY, RESTARTING): green dot inside { } brackets
 * - Stopped/error (STOPPED, UNHEALTHY): red X, row shakes for 3s on transition to error
 */
@Composable
private fun LspServerStatusRow(
    server: LspServerInfo,
    accent: Color,
    textPri: Color,
    textSec: Color,
) {
    // Poll LspManager for live server state (every 2s)
    var serverState by remember { mutableStateOf<LspState?>(null) }
    LaunchedEffect(server.languageEnum) {
        if (server.languageEnum != null) {
            while (true) {
                serverState = LspManager.getServerState(server.languageEnum)
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    val isRunning = serverState != null && serverState !in setOf(
        LspState.STOPPED, LspState.UNHEALTHY, LspState.STOPPING, LspState.IDLE_CLOSE
    )
    val isError = serverState == LspState.UNHEALTHY
    val isStopped = serverState == LspState.STOPPED || serverState == null

    // Shake animation: triggers for 3s when server transitions to STOPPED or UNHEALTHY
    val shakeOffset = remember { Animatable(0f) }
    var wasRunning by remember { mutableStateOf(false) }
    LaunchedEffect(serverState) {
        val justFailed = wasRunning && (serverState == LspState.STOPPED || serverState == LspState.UNHEALTHY)
        if (justFailed) {
            // Shake for 3 seconds (6 oscillations, 500ms each)
            repeat(6) {
                shakeOffset.animateTo(
                    targetValue = if (it % 2 == 0) 6f else -6f,
                    animationSpec = tween(250),
                )
            }
            shakeOffset.animateTo(0f, animationSpec = tween(100))
        }
        wasRunning = isRunning
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .offset(x = shakeOffset.value.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Status bracket icon — { } with colored dot, or { } with red X
        when {
            isRunning -> {
                Text("{ }", fontSize = 11.sp, color = Color(0xFF4CAF50), fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(2.dp))
                Box(Modifier.size(6.dp).background(Color(0xFF4CAF50), RoundedCornerShape(3.dp)))
            }
            isError -> {
                Text("{ }", fontSize = 11.sp, color = Color(0xFFEF4444), fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(2.dp))
                Text("✕", fontSize = 10.sp, color = Color(0xFFEF4444), fontWeight = FontWeight.Bold)
            }
            isStopped -> {
                Text("{ }", fontSize = 11.sp, color = textSec.copy(alpha = 0.4f), fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(2.dp))
                Text("✕", fontSize = 10.sp, color = textSec.copy(alpha = 0.4f), fontWeight = FontWeight.Bold)
            }
            else -> {
                Text("{ }", fontSize = 11.sp, color = textSec.copy(alpha = 0.4f), fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(server.language, color = textPri, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.width(80.dp))
        Text(server.serverName, color = textSec, fontSize = 11.sp,
            modifier = Modifier.weight(1f))
        Text(server.installMethod, color = accent, fontSize = 10.sp)
    }
}

// ── Item 4: Reusable checkbox row for simple boolean settings ─────────────────
@Composable
private fun SimpleCheckboxRow(
    label: String,
    description: String,
    state: androidx.compose.runtime.MutableState<Boolean>,
    onCheckedChange: (Boolean) -> Unit,
    textPri: Color,
    textSec: Color,
    divider: Color,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = textPri, fontSize = 13.sp)
            Text(description, color = textSec, fontSize = 11.sp)
        }
        Spacer(Modifier.width(12.dp))
        Checkbox(
            checked = state.value,
            onCheckedChange = onCheckedChange,
            colors = androidx.compose.material3.CheckboxDefaults.colors(
                checkedColor = divider,
                uncheckedColor = textSec.copy(alpha = 0.5f),
            ),
        )
    }
}

// ── Item 4: Workspace Symbols Scope dropdown ───────────────────────────────────
@Composable
private fun WsSymbolsScopeRow(accent: Color, textPri: Color, textSec: Color, divider: Color) {
    var expanded by remember { mutableStateOf(false) }
    val current = ProjectSettingsStore.tsWsSymbolsScope.value
    val options = listOf("allOpenProjects", "currentProject")

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text("Scope", color = textPri, fontSize = 13.sp)
        Text("allOpenProjects = search all open projects, currentProject = current only",
            color = textSec, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        Box {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = true }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(current, color = accent, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(if (expanded) "▲" else "▼", color = textSec, fontSize = 10.sp)
            }
            androidx.compose.material3.DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                options.forEach { opt ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(opt, fontSize = 12.sp) },
                        onClick = {
                            ProjectSettingsStore.setTsWsSymbolsScope(opt)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

// ── Item 4: Window Title text input ───────────────────────────────────────────
@Composable
private fun WindowTitleRow(textPri: Color, textSec: Color, divider: Color) {
    var text by remember { mutableStateOf(ProjectSettingsStore.windowTitle.value) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text("Window Title", color = textPri, fontSize = 13.sp)
        Text("Template for the window/app title. Variables: \${activeEditorShort}, \${rootName}, \${separator}",
            color = textSec, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        androidx.compose.material3.OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                ProjectSettingsStore.setWindowTitle(it)
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = textPri),
        )
    }
}

// ── Item 4: Commands To Skip Shell text input ─────────────────────────────────
@Composable
private fun CommandsToSkipShellRow(textPri: Color, textSec: Color, divider: Color) {
    var text by remember { mutableStateOf(ProjectSettingsStore.terminalCommandsToSkipShell.value) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text("Commands To Skip Shell", color = textPri, fontSize = 13.sp)
        Text("Comma-separated list of commands that run in the terminal instead of being sent to the shell",
            color = textSec, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        androidx.compose.material3.OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                ProjectSettingsStore.setTerminalCommandsToSkipShell(it)
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = textPri),
        )
    }
}

// ── FACTS (2026-11-11): the "Facts & Memory" row and the screen it opens ─────────
/**
 * The row carries the live count, because "how much does it remember about me?" is the question
 * this row exists to answer. It opens full-screen: a facts list inside a settings dialog inside a
 * dialog would be three levels of chrome on a phone.
 */
@Composable
private fun FactsManagerRow(
    accent: Color,
    textPri: Color,
    textSec: Color,
    divider: Color,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var open by remember { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    val projectId = remember(revision, open) {
        try { com.codespace.ide.data.LocalConnectorStore.activeProjectId(context) }
        catch (_: Throwable) { null }
    }
    val summary = remember(revision, open) {
        try {
            com.codespace.ide.agent.facts.FactRetrieval.summary(
                com.codespace.ide.agent.facts.FactsStore.load(context), projectId,
            )
        } catch (_: Throwable) { "unavailable" }
    }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Facts & Memory", color = textPri, fontSize = 13.sp)
                Text(summary, color = textSec, fontSize = 11.sp)
            }
            Text("Manage", color = accent, fontSize = 11.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(divider))
    }
    if (open) {
        Dialog(
            onDismissRequest = { open = false; revision++ },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            androidx.compose.material3.Surface(
                modifier = Modifier.fillMaxSize(), color = Color(0xFF1E1E1E),
            ) {
                FactsScreen(projectId = projectId, onDismiss = { open = false; revision++ })
            }
        }
    }
}
