package com.codespace.ide.ui.panes

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codespace.ide.domain.EditorTab
import com.codespace.ide.domain.Language
import com.codespace.ide.editor.EditorFeatureToggles
import com.codespace.ide.editor.CodeEditor
import org.json.JSONArray
import com.codespace.ide.editor.PeekDefResult
import com.codespace.ide.editor.FileCache
import com.codespace.ide.editor.MergeConflictParser
import com.codespace.ide.editor.resolveActiveTab
import com.codespace.ide.editor.ConflictHunk
import com.codespace.ide.editor.ConflictResolution
import com.codespace.ide.editor.DocumentFormatter
import com.codespace.ide.editor.ProjectSettingsStore
import com.codespace.ide.diagnostics.AppOutputLog
import com.codespace.ide.data.NotificationStore
import com.codespace.ide.diagnostics.DiagnosticPublisher
import com.codespace.ide.lsp.LspManager
import com.codespace.ide.lsp.DocumentSymbolCache
import com.codespace.ide.lsp.parseHoverContent
import com.codespace.ide.lsp.parseLspCompletions
import com.codespace.ide.lsp.parseImportEdits
import com.codespace.ide.lsp.parseWorkspaceSymbols
import com.codespace.ide.lsp.lspDiagnosticsToLintErrors
import com.codespace.ide.lsp.SemanticTokensApplier
import com.codespace.ide.lsp.parseCodeActions
import com.codespace.ide.lsp.LspCodeAction
import com.codespace.ide.editor.SignatureInfo
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import java.io.File
import com.codespace.ide.R
import com.codespace.ide.data.SessionStateStore
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.input.pointer.pointerInput

// Legacy global session prefs removed — workspace memory now handled by SessionStateStore.
// Kept only for migration: read once then clear.
private fun migrateLegacySession(context: Context): Pair<List<String>, String?> {
    val prefs = context.getSharedPreferences("editor_session", Context.MODE_PRIVATE)
    val paths = prefs.getString("open_paths", "")?.split("|")?.filter { it.isNotBlank() } ?: emptyList()
    val active = prefs.getString("active_path", null)
    prefs.edit().clear().apply()   // one-time migration — delete legacy data
    return Pair(paths, active)
}


private val TabBarBg = Color(0xFFECECEC)
private val TabActiveBg = Color(0xFFFFFFFF)
private val TabInactiveBg = Color(0xFFECECEC)
private val TabActiveIndicator = Color(0xFF007ACC)
private val TabText = Color(0xFF333333)
private val TabTextInactive = Color(0xFF717171)
private val DividerColor = Color(0xFFE0E0E0)

fun detectLanguage(name: String): Language = when {
    name.endsWith(".kt") || name.endsWith(".kts") -> Language.KOTLIN
    name.endsWith(".py") -> Language.PYTHON
    name.endsWith(".ts") || name.endsWith(".tsx") -> Language.TYPESCRIPT
    name.endsWith(".js") || name.endsWith(".jsx") -> Language.JAVASCRIPT
    name.endsWith(".java") -> Language.JAVA
    name.endsWith(".json") -> Language.JSON
    name.endsWith(".md") -> Language.MARKDOWN
    name.endsWith(".html") || name.endsWith(".htm") -> Language.HTML
    name.endsWith(".css") -> Language.CSS
    name.endsWith(".xml") -> Language.XML
    name.endsWith(".sh") -> Language.SHELL
    name.endsWith(".c") || name.endsWith(".h") -> Language.C
    name.endsWith(".cpp") || name.endsWith(".cc") -> Language.CPP
    name.endsWith(".rs") -> Language.RUST
    name.endsWith(".go") -> Language.GO
    else -> Language.PLAINTEXT
}

fun loadFileContent(path: String): String = try {
    FileCache.get(path).content
} catch (e: Exception) {
    "// Could not read file: ${e.message}"
}

/**
 * Multi-tab editor. Tabs are opened by the Explorer passing a full file path.
 * Actual file content is read from disk and displayed in [CodeEditor].
 * Saving writes back to disk.
 */
// TEST-60-FIX: Recursively find a file by name in a directory tree (max depth 10)
fun findFileByName(root: java.io.File, name: String, maxDepth: Int = 10): java.io.File? {
    if (!root.isDirectory) return null
    val stack = ArrayDeque<Pair<java.io.File, Int>>()
    stack.addLast(root to 0)
    while (stack.isNotEmpty()) {
        val (dir, depth) = stack.removeLast()
        if (depth > maxDepth) continue
        val children = dir.listFiles() ?: continue
        for (child in children) {
            if (child.name == name) return child
            if (child.isDirectory && !child.name.startsWith(".") && child.name != "node_modules" && child.name != "__pycache__") {
                stack.addLast(child to depth + 1)
            }
        }
    }
    return null
}


/** TAB-RESURRECTION (2026-10-03): the workspace-restore block may run once
 *  per project per process — see the claim at the restore LaunchedEffect. */
private val editorRestoredProjects = mutableSetOf<String>()

private fun claimEditorSessionRestore(projectId: String?): Boolean {
    if (projectId.isNullOrBlank()) return true  // legacy-migration path guards itself
    synchronized(editorRestoredProjects) {
        if (projectId in editorRestoredProjects) return false
        editorRestoredProjects.add(projectId)
        return true
    }
}

@Composable
@kotlin.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun EditorPane(
    openFilePath: String? = null,
    onFileOpened: (() -> Unit)? = null,
    onInsertRequest: com.codespace.ide.editor.KeyInsertDispatcher? = null,
    fontSize: Int = 13,
    onCursorChange: ((Int, Int) -> Unit)? = null,
    wordWrap: Boolean = false,
    /** BATCH4-P1c: Command Palette chord (Ctrl+Shift+P) — threaded from the shell. */
    onOpenCommandPalette: (() -> Unit)? = null,
    showInlayHints: Boolean = true,  // P2-11
    toggles: EditorFeatureToggles = EditorFeatureToggles(),
    externalJump: com.codespace.ide.editor.PendingEditorJump? = null,
    onExternalJumpConsumed: (com.codespace.ide.editor.PendingEditorJump) -> Unit = {},
    projectId: String? = null,
    sessionStateStore: SessionStateStore? = null,
    udm: com.codespace.ide.debug.UniversalDebugManager? = null,
    /** C3 (2026-09-21): 0-BASED line; -1 = open without scrolling. The PSS wrapper owns the single 0->1 conversion. */
    onOpenFileAtLine: ((String, Int) -> Unit)? = null,
    onAiFixRequest: ((String) -> Unit)? = null,
    /** P41-E: AI ghost text request — returns multi-line code continuation or null */
    onAiGhostTextRequest: ((contextBefore: String, contextAfter: String, language: String) -> String?)? = null,
    /** P41-O2: Format on Save trigger — increments when user clicks Save. EditorPane formats then saves. */
    formatOnSaveTrigger: Int = 0,
    /** Pinch-to-zoom: propagated to CodeEditor for font size adjustment. */
    onFontSizeChange: ((Int) -> Unit)? = null,
    /** PAD-1: nav-history state for the relocated nav back/forward strip buttons. */
    navCanGoBack: Boolean = false,
    navCanGoForward: Boolean = false,
    onNavBack: (() -> Unit)? = null,
    onNavForward: (() -> Unit)? = null,
    /** External find query from the top white find bar in ProjectShellScreen. */
    externalFindQuery: String? = null,
    /** When true, the top find bar is open — drive CodeEditor's find highlighting. */
    externalFindBarOpen: Boolean = false,
    externalCaseSensitive: Boolean? = null,
    externalWholeWord: Boolean? = null,
    externalUseRegex: Boolean? = null,
    /** External match index from top find bar next/prev. -1 = don't override. */
    externalFindMatchIndex: Int = -1,
    /** Increment to force reload of active tab's file content (used by external replace). */
    reloadTrigger: Int = 0,
    /** Fix Test 45: notifies the caller (ProjectShellScreen) when the find bar's open
     * state changes locally (e.g. user tapped the X to close it), so the outer
     * showFindBar state (driven by Edit menu / toolbar icons) stays in sync with the
     * ACTUAL working find bar rendered inside CodeEditor. Without this, closing via X
     * would leave outer state stuck "open", breaking the next Edit>Find tap. */
    onFindBarOpenChanged: ((Boolean) -> Unit)? = null,
    /** MULTI-ROOT (Part B): set to a root path by ProjectShellScreen when the user
     * removes that root from the workspace — EditorPane closes every open tab
     * under that root via the SHARED closeEditorTabInternal path (same code as the
     * tab X button: didClose first, then tab removal and activeId fixup). */
    closeRootRequest: String? = null,
    /** MULTI-ROOT (Part B): invoked after closeRootRequest has been handled so the
     * shell can clear its request state. */
    onCloseRootHandled: (() -> Unit)? = null,
    /** TB06 (P4d): (oldPath, newPath) set by the shell when the Explorer renames
     * an open file — rekeys the authoritative tab, split views, per-path maps,
     * undo/PerFile state stores and breakpoints. Cleared via onRenameFileHandled. */
    renameFileRequest: Pair<String, String>? = null,
    onRenameFileHandled: (() -> Unit)? = null,
    /** TB07 (P4d): path set by the shell when OPEN EDITORS closes a tab — closed
     * through the SAME shared path as the strip X (was a shell-mirror edit the
     * reactive sync resurrected). Cleared via onCloseTabHandled. */
    closeTabRequest: String? = null,
    onCloseTabHandled: (() -> Unit)? = null,
    /** B1 REACTIVE-SYNC (2026-09-06): EditorPane is the AUTHORITATIVE owner of the
     * open-tab list — this callback reports (openPaths, activePath) on EVERY tab
     * open/close/switch, including internal opens the shell never saw before
     * (go-to-definition, peek, split views). The shell derives its editorTabs +
     * activeEditorTab mirror from this stream, so the Problems badge, Open Editors
     * list, and root-removal tab-close branch always see LIVE data — same
     * reactive-binding principle as WorkspaceRootsStore (no manual refresh). */
    onTabsChanged: ((openPaths: List<String>, activePath: String?) -> Unit)? = null,
    /** TAB-STRIP CONSOLIDATION: theme colors passed by the shell so the surviving
     *  strip matches the removed shell strip's themed active-tab highlight. */
    tabColors: EditorTabColors = EditorTabColors(),
) {
    val context = LocalContext.current
    val orientation = LocalConfiguration.current.orientation
    // P18-C: project root for cross-file rename
    val projectRootPath = com.codespace.ide.util.ProjectPathResolver.resolveProjectRoot(context, projectId)
    val tabs = remember { mutableStateListOf<EditorTab>() }
    val activeIdState = remember { mutableStateOf<String?>(null) }
    var activeId by activeIdState
    // G01 (P1): paths whose last disk write FAILED — keeps the failure visible
    // (dirty stays true, one notification per path) without spamming
    // NotificationStore on every keystroke of a broken write.
    val diskWriteFailedPaths = remember { mutableStateOf(setOf<String>()) }
    // External reload trigger — re-reads the active file from disk (used by external replace)
    LaunchedEffect(reloadTrigger) {
        if (reloadTrigger > 0) {
            val activeTab = resolveActiveTab(activeId, tabs)
            if (activeTab != null && activeTab.path.startsWith("/")) {
                try {
                    val fileContent = java.io.File(activeTab.path).readText()
                    val idx = tabs.indexOf(activeTab)
                    if (idx >= 0) tabs[idx] = activeTab.copy(content = fileContent, isDirty = false)
                } catch (_: Exception) {}
            }
        }
    }

    // R6-PENDING-EDITS: after a user-initiated chat Apply (or checkpoint restore),
    // refresh EVERY open tab whose file was written to disk. The active tab's
    // content change flows into CodeEditor's content param and replaces text via
    // the existing cursor-mapped externalContentSync path; the undo gate inside
    // CodeEditor pushes exactly ONE undo snapshot per apply (decision #2).
    LaunchedEffect(com.codespace.ide.chat.PendingChangesStore.appliedTick.value) {
        if (com.codespace.ide.chat.PendingChangesStore.appliedTick.value > 0) {
            val appliedPaths = com.codespace.ide.chat.PendingChangesStore.lastAppliedPaths()
            if (appliedPaths.isNotEmpty()) {
                tabs.indices.forEach { i ->
                    val t = tabs[i]
                    if (t.path.startsWith("/") && appliedPaths.any {
                            com.codespace.ide.util.CanonicalPaths.canonicalKey(it) == com.codespace.ide.util.CanonicalPaths.canonicalKey(t.path)
                        }) {
                        try {
                            val refreshed = java.io.File(t.path).readText()
                            tabs[i] = t.copy(content = refreshed, isDirty = false)
                        } catch (_: Exception) { }
                    }
                }
            }
        }
    }
    // G02 (P4b): RESTORED paths refresh — undoLastApply() (checkpoint restore) and
    // bumpExternalRestore() (.versionhistory snapshot restore from TimelinePanel or
    // the Explorer history dialog) both ticked appliedTick WITHOUT recording the
    // restored file in lastAppliedPaths(), so this loop's filter never matched and
    // the open tab kept a stale buffer over restored disk content. Restored paths
    // now arrive on their own channel; the refresh semantics are identical.
    LaunchedEffect(com.codespace.ide.chat.PendingChangesStore.restoredTick.value) {
        if (com.codespace.ide.chat.PendingChangesStore.restoredTick.value > 0) {
            val restoredPaths = com.codespace.ide.chat.PendingChangesStore.restoredPaths.value
            if (restoredPaths.isNotEmpty()) {
                tabs.indices.forEach { i ->
                    val t = tabs[i]
                    if (t.path.startsWith("/") && restoredPaths.any {
                            com.codespace.ide.util.CanonicalPaths.canonicalKey(it) == com.codespace.ide.util.CanonicalPaths.canonicalKey(t.path)
                        }) {
                        try {
                            val refreshed = java.io.File(t.path).readText()
                            tabs[i] = t.copy(content = refreshed, isDirty = false)
                        } catch (_: Exception) { }
                    }
                }
            }
        }
    }
    // P20-A: Git Blame
    var showBlame by remember { mutableStateOf(false) }
    var blameData by remember { mutableStateOf<Map<Int, com.codespace.ide.editor.BlameLine>?>(null) }
    // P22-D: Merge conflict detection
    var conflictHunks by remember { mutableStateOf<List<ConflictHunk>?>(null) }
    // P22-E: Format Document
    var formatting by remember { mutableStateOf(false) }
    // BATCH4-P1b: Format Document — ONE function shared by the toolbar button
    // AND the Ctrl+Shift+I chord (CodeEditor's onFormatDocument param calls it):
    // same function, no separate code path. Body is the button's verbatim logic.
    /**
     * Save the ACTIVE tab exactly the way Ctrl+S does when format-on-save is off: typed write,
     * clean flag only after the disk write is verified. Extracted so the command dispatcher and the
     * key handler share one implementation instead of two that can drift.
     */
    fun saveActiveTabNow(): Boolean {
        val current = resolveActiveTab(activeId, tabs) ?: return false
        if (!writeTabToDisk(current.path, current.content)) {
            if (current.path !in diskWriteFailedPaths.value) diskWriteFailedPaths.value += current.path
            return false
        }
        if (current.path in diskWriteFailedPaths.value) diskWriteFailedPaths.value -= current.path
        val idx = tabs.indexOfFirst { it.id == current.id }
        if (idx >= 0) tabs[idx] = current.copy(isDirty = false)
        FileCache.invalidate(current.path)
        return true
    }

    fun runFormatDocument() {
        val activeTab = resolveActiveTab(activeId, tabs)
        if (activeTab != null && !formatting) {
            formatting = true
            kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
                val result = DocumentFormatter.format(context, activeTab.path, activeTab.language)
                if (result.success && result.formattedContent != null) {
                    val idx2 = tabs.indexOfFirst { it.id == activeTab.id }
                    if (idx2 >= 0) {
                        if (activeTab.path.startsWith("/") && writeTabToDisk(activeTab.path, result.formattedContent)) {
                            // G09 (P4b): typed write — verified persistence, buffer matches disk.
                            tabs[idx2] = activeTab.copy(content = result.formattedContent, isDirty = false)
                            FileCache.invalidate(activeTab.path)
                            if (activeTab.path in diskWriteFailedPaths.value) diskWriteFailedPaths.value -= activeTab.path
                // P-C: the preview pane reloads itself on a verified save (was manual-only).
                com.codespace.ide.preview.PreviewReloadBus.notifySaved(activeTab.path)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                NotificationStore.add("Formatted", "Formatted & saved ✓ (${activeTab.language.displayName} formatter)", NotificationStore.Severity.SUCCESS, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.LOW)
                            }
                        } else {
                            // G09: write FAILED — keep the formatted buffer dirty and say so honestly.
                            tabs[idx2] = activeTab.copy(content = result.formattedContent, isDirty = true)
                            if (activeTab.path !in diskWriteFailedPaths.value) diskWriteFailedPaths.value += activeTab.path
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                NotificationStore.add("Format saved?", "Formatted but the DISK WRITE FAILED for ${activeTab.name} — changes kept in editor (dirty)", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.NORMAL)
                            }
                        }
                    }
                } else {
                    // P37-TEST4-FIX: surface the failure/no-op reason instead of silently doing nothing
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        NotificationStore.add("Format result", "Format: ${result.message}", NotificationStore.Severity.WARNING, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.NORMAL)
                    }
                    AppOutputLog.log("[Format] regex-button result: ${result.message}", "format")
                }
                formatting = false
            }
        }
    }
    // BATCH4-P1d: tab chords. CLOSE_TAB routes through the SAME EditorPaneTabRequests
    // close-request channel the shell uses (unsaved-changes guard included — no
    // separate close path); NEXT/PREV_TAB set activeId exactly like the tab click.
    var chordCloseRequest by remember { mutableStateOf<String?>(null) }
    fun cycleTab(delta: Int) {
        if (tabs.isEmpty()) return
        val cur = tabs.indexOfFirst { it.id == activeId }
        val next = ((cur + delta) % tabs.size + tabs.size) % tabs.size
        activeId = tabs[next].id
    }
    // Phase R: Format Selection trigger
    var formatSelectionTrigger by remember { mutableStateOf(0) }
    // G10 (P4b): internal companion to formatOnSaveTrigger. When format-on-save is
    // ENABLED, Ctrl+S bumps THIS instead of writing directly — so File>Save and
    // Ctrl+S take the IDENTICAL format-then-save route (they used to be two
    // different callbacks: menu Save could change the text, Ctrl+S could not).
    var formatOnSaveRoute by remember { mutableStateOf(0) }
    // P41-O2 + G09 + G10: Format-on-Save / Save route — THE single save semantics:
    // format (when enabled), then a TYPED writeTabToDisk. Dirty clears ONLY on
    // verified persistence (G01 rule); write failures are ANNOUNCED, never
    // swallowed; LSP didSave fires only after a verified write.
    LaunchedEffect(formatOnSaveTrigger, formatOnSaveRoute) {
        if (formatOnSaveTrigger == 0 && formatOnSaveRoute == 0) return@LaunchedEffect
        val activeTab = resolveActiveTab(activeId, tabs)
        if (activeTab != null && activeTab.path.startsWith("/")) {
            if (ProjectSettingsStore.formatOnSaveEnabled.value) {
                formatting = true
                var textToSave = activeTab.content
                try {
                    val result = DocumentFormatter.format(context, activeTab.path, activeTab.language)
                    if (result.success && result.formattedContent != null) textToSave = result.formattedContent
                } catch (_: Exception) { /* format failed — save the unformatted buffer */ }
                formatting = false
                if (textToSave != activeTab.content) {
                    val idx = tabs.indexOfFirst { it.id == activeTab.id }
                    if (idx >= 0) tabs[idx] = activeTab.copy(content = textToSave, isDirty = true)
                }
                // Re-resolve: the content may have changed above.
                val current = resolveActiveTab(activeId, tabs)
                if (current != null) {
                    if (writeTabToDisk(current.path, current.content)) {
                        if (current.path in diskWriteFailedPaths.value) diskWriteFailedPaths.value -= current.path
                        val idx = tabs.indexOfFirst { it.id == current.id }
                        if (idx >= 0) tabs[idx] = current.copy(isDirty = false)
                        FileCache.invalidate(current.path)
                        try {
                            val saveUri = LspManager.fileUriFromHostPath(context, current.path)
                            if (saveUri != null && LspManager.isServerRunning(current.language)) {
                                LspManager.didSave(current.language, saveUri, current.content)
                            }
                        } catch (_: Exception) {}
                    } else {
                        if (current.path !in diskWriteFailedPaths.value) diskWriteFailedPaths.value += current.path
                        NotificationStore.add("Save failed", "Disk write failed for ${current.name} — changes kept in editor", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.LOW)
                    }
                }
            } else {
                // Format on Save disabled — typed write, identical semantics to Ctrl+S.
                if (writeTabToDisk(activeTab.path, activeTab.content)) {
                    if (activeTab.path in diskWriteFailedPaths.value) diskWriteFailedPaths.value -= activeTab.path
                    val idx = tabs.indexOfFirst { it.id == activeTab.id }
                    if (idx >= 0) tabs[idx] = activeTab.copy(isDirty = false)
                    FileCache.invalidate(activeTab.path)
                    try {
                        val saveUri = LspManager.fileUriFromHostPath(context, activeTab.path)
                        if (saveUri != null && LspManager.isServerRunning(activeTab.language)) {
                            LspManager.didSave(activeTab.language, saveUri, activeTab.content)
                        }
                    } catch (_: Exception) {}
                } else {
                    if (activeTab.path !in diskWriteFailedPaths.value) diskWriteFailedPaths.value += activeTab.path
                    NotificationStore.add("Save failed", "Disk write failed for ${activeTab.name} — changes kept in editor", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.LOW)
                }
            }
        }
    }
    // R3-A: Save current file — called by Ctrl+S from CodeEditor
    val saveCurrentFile: () -> Unit = {
        val activeTab = resolveActiveTab(activeId, tabs)
        if (activeTab != null && activeTab.path.startsWith("/")) {
            // G10 (P4b): format-on-save is ON → Ctrl+S takes the SAME format-then-save
            // route as File>Save (formatOnSaveRoute++ above); the divergence where menu
            // Save could change the text but Ctrl+S could not is closed.
            if (ProjectSettingsStore.formatOnSaveEnabled.value) {
                formatOnSaveRoute++
            } else if (writeTabToDisk(activeTab.path, activeTab.content)) {
                // G01 (P1): typed save — dirty clears ONLY on verified persistence; a failed
                // write keeps the tab dirty, marks the path failed, and never tells LSP "saved".
                if (activeTab.path in diskWriteFailedPaths.value) diskWriteFailedPaths.value -= activeTab.path
                val idx = tabs.indexOfFirst { it.id == activeTab.id }
                if (idx >= 0) tabs[idx] = activeTab.copy(isDirty = false)
                // Notify LSP that the file was saved — only after verified persistence
                try {
                    val saveUri = LspManager.fileUriFromHostPath(context, activeTab.path)
                    if (saveUri != null && LspManager.isServerRunning(activeTab.language)) {
                        LspManager.didSave(activeTab.language, saveUri, activeTab.content)
                    }
                } catch (_: Exception) {}
            } else {
                if (activeTab.path !in diskWriteFailedPaths.value) diskWriteFailedPaths.value += activeTab.path
                NotificationStore.add("Save failed", "Disk write failed for ${activeTab.name} — changes kept in editor", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.LOW)
            }
        }
    }
    // P22-G: LSP diagnostics + hover
    val lspOpenedFiles = remember { mutableStateMapOf<String, Boolean>() }
    // VERSION-DIAG: Track last version sent by Effect B per URI to detect
    // version ordering issues vs the force-sync didChange in the completion provider.
    val lspLastEffectBVersion = remember { mutableStateMapOf<String, Int>() }
    val lspLastEffectBContentLen = remember { mutableStateMapOf<String, Int>() }
    // FIX-A (dot-completion bug): last-seen server generation per language. The poll
    // below compares this against LspManager.getServerGeneration() to detect
    // in-place server restarts and re-send didOpen for open files of that language.
    val lspSeenServerGen = remember { mutableStateMapOf<com.codespace.ide.domain.Language, Int>() }
    // LS03 (P4b): per-language on-demand restart throttle (epoch ms of last attempt).
    val lspRestartLastAttempt = remember { java.util.concurrent.ConcurrentHashMap<com.codespace.ide.domain.Language, Long>() }

    // BATCH9-P1a (advisor ruling 2026-10-18, owner watchdog evidence): the pane-
    // switch teardown hook is DELETED. Root cause of the multi-minute freezes:
    // every EditorPane dispose (a PANE SWITCH — not an app exit) ran
    // LspManager.stopAll() ON THE MAIN THREAD: JsonRpcClient.request("shutdown")
    // blocks on CompletableFuture.get (up to 5s per server) and Process.waitFor
    // adds more — the owner's watchdog caught 77.6s, 45.2s and 146.0s stalls, and
    // every return trip re-started jdtls (8-30s init + full RAM). No editor in the
    // surveyed sample (VS Code, Zed, IntelliJ LSP4IJ, Neovim, eglot, Helix) stops
    // servers on a view switch. Servers are owned by LspManager, project-scoped;
    // they now stop ONLY on: master toggle off, diagnosticsSource/TS-version change
    // (restart), project switch (stop-before-start), repair, the background idle
    // policy (P1b), or app process death. Pane leaves of composition only stop
    // MIRROR state (lspOpenedFiles), never the servers.

    // Phase V-D / FIX-A / FIX-C / LS11 (P4b): the 2s GEN-WATCH + POLL-CLEANUP loop is
    // DELETED — it ran forever in EVERY editor instance (multiplying per split view)
    // on a battery-constrained device. Two event-driven StateFlow collects replace it:
    //   1. recoverySignal (PG02, P3c) — bumped on every non-READY→READY transition —
    //      re-sends didOpen for open tabs whose GENERATION changed (FIX-A: a restarted-
    //      in-place server has NO documents open though lspOpenedFiles claims they are).
    //   2. serverStateSignal (LS11) — bumped on every real state transition — runs the
    //      old cleanup ONCE per event: clear lspOpenedFiles when a language's server is
    //      truly gone (STOPPED/UNHEALTHY/IDLE_CLOSE) while its tabs remain, so didOpen
    //      re-sends when the server returns (FIX-C).
    // Both StateFlows replay the current value on subscribe, so a fresh pane still runs
    // one pass on mount — the old poll's first-pass behavior, preserved.
    LaunchedEffect(Unit) {
        LspManager.recoverySignal.collect {
            for (lang in com.codespace.ide.domain.Language.entries) {
                if (!LspManager.isSupported(lang)) continue
                if (!LspManager.isServerRunning(lang)) continue
                val gen = LspManager.getServerGeneration(lang)
                val lastGen = lspSeenServerGen[lang]
                if (lastGen != null && lastGen != gen) {
                    val langTabs = tabs.filter { it.language == lang }
                    if (langTabs.isNotEmpty()) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("[LSP] GEN-WATCH: " + lang.displayName + " generation " + lastGen + " -> " + gen + " — re-sending didOpen for " + langTabs.size + " open file(s)", "lsp")
                        for (tab in langTabs) {
                            val openUri = LspManager.fileUriFromHostPath(context, tab.path) ?: continue
                            val openVersion = LspManager.nextDocumentVersion(openUri)
                            withContext(Dispatchers.IO) {
                                try {
                                    // LS02: honor didOpen's Boolean — a rejected send
                                    // must NOT leave lspOpenedFiles claiming it is open.
                                    val accepted = LspManager.didOpen(lang, openUri, LspManager.languageId(lang), tab.content, openVersion, previewTab = tab.readOnly)
                                    if (accepted) lspOpenedFiles[tab.path] = true else lspOpenedFiles.remove(tab.path)
                                } catch (_: Exception) {}
                            }
                        }
                    }
                }
                lspSeenServerGen[lang] = gen
            }
        }
    }
    LaunchedEffect(Unit) {
        LspManager.serverStateSignal.collect {
            for (lang in com.codespace.ide.domain.Language.entries) {
                if (!LspManager.isSupported(lang)) continue
                if (LspManager.isServerRunning(lang)) continue
                if (!lspOpenedFiles.values.any { it }) continue
                val state = LspManager.getServerState(lang)
                if (state == com.codespace.ide.lsp.LspState.STOPPED || state == com.codespace.ide.lsp.LspState.UNHEALTHY || state == com.codespace.ide.lsp.LspState.IDLE_CLOSE) {
                    val hasTabsForLang = tabs.any { it.language == lang }
                    if (hasTabsForLang) {
                        // FIX-C: STOPPED (idle-grace stop, OOM kill, restart cycle) now
                        // clears the same way UNHEALTHY always did.
                        lspOpenedFiles.entries.removeAll { e ->
                            tabs.any { it.language == lang && it.path == e.key }
                        }
                        com.codespace.ide.diagnostics.AppOutputLog.log("[LSP] STATE-CLEANUP: cleared stale lspOpenedFiles for " + lang.displayName + " (state=" + state + ") — didOpen will be re-sent when the server returns", "lsp")
                    }
                }
            }
        }
    }
    var lspCursorLine by remember { mutableStateOf(0) }
    var lspCursorCol by remember { mutableStateOf(0) }
    // P35: Guards to prevent redundant LSP requests when cursor position hasn't changed.
    // TextFieldValue changes (IME events, scroll, auto-save) can re-fire LaunchedEffects
    // even when the actual cursor line/col are the same. These track the last position
    // that was actually queried so we can skip duplicate requests.
    var lastHoverLine by remember { mutableStateOf(-1) }
        var hoverRequestGen by remember { mutableStateOf(0L) }  // Phase X-8: stale-response protection
    var lastHoverCol by remember { mutableStateOf(-1) }
    var lastHighlightLine by remember { mutableStateOf(-1) }
    var lastHighlightCol by remember { mutableStateOf(-1) }
    var showLspHover by remember { mutableStateOf(true) }  // P33: auto-hover enabled by default
    var lspHoverContent by remember { mutableStateOf<String?>(null) }
    // P2: hover-evaluate — "expr = value" from the paused debug session
    var debugHoverValue by remember { mutableStateOf<String?>(null) }
    // P24-1: LSP diagnostic squiggles — updated by setDiagnosticsHandler callback
    // Diagnostics are selected from the active canonical file directly at render time.

    // P24: visible banner shown when LSP server fails to start (not just logcat)
    var lspStatusMessage by remember { mutableStateOf<String?>(null) }
    // P44-2: Reactive LSP health check — polls every 5s to detect OOM-killed servers.
    // Without this, the UI badge stays green after the process dies silently.
    var lspLastKnownAlive by remember { mutableStateOf<Map<Language, Boolean>>(emptyMap()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(5000)
            val active = resolveActiveTab(activeId, tabs)
            if (active != null && LspManager.isSupported(active.language)) {
                val alive = LspManager.isServerRunning(active.language)
                val wasAlive = lspLastKnownAlive[active.language] ?: false
                if (wasAlive && !alive) {
                    // Phase V-FIX: Check if this was an intentional idle-close, not OOM.
                    val serverState = LspManager.getServerState(active.language)
                    if (serverState == com.codespace.ide.lsp.LspState.IDLE_CLOSE) {
                        // Server was intentionally closed after idle timeout — not an OOM kill
                        AppOutputLog.log("[LSP] ${active.language.displayName} server idle-closed (normal) — not OOM", "lsp")
                    } else {
                        // Server died unexpectedly — likely OOM-kill
                        lspStatusMessage = "${active.language.displayName} language server was terminated (possibly out of memory). Save and reopen the file to restart it."
                        AppOutputLog.log("[LSP] ${active.language.displayName} server died (OOM-kill suspected) — was alive, now dead (state=$serverState)", "lsp")
                    }
                }
                if (alive && !wasAlive) {
                    // Server came back (e.g., after restart)
                    lspStatusMessage = null
                }
                lspLastKnownAlive = lspLastKnownAlive + (active.language to alive)
            }
        }
    }

    // MULTI-ROOT (Part B): when the user removes a workspace root in the Explorer,
    // ProjectShellScreen sets closeRootRequest. Close every open tab under that root
    // by REUSING the shared closeEditorTabInternal path (the same one the tab X
    // button calls) — didClose is sent per file BEFORE the shell notifies servers
    // via didChangeWorkspaceFolders "removed". Content is never lost: CodeEditor
    // writes to disk on every keystroke.
    LaunchedEffect(closeRootRequest) {
        val root = closeRootRequest
        if (root != null) {
            // BATCH5-P2: shared PURE PathUnder decision (advisor-approved):
            // alias (/sdcard <-> /storage/emulated/0) + relative-tab resolution
            // against the project root, NO suffix fallback; a tab that is also
            // under a REMAINING root is NOT closed. Same function as Gate 1 so
            // the two gates can never disagree.
            val gateProjectRoot = if (!projectId.isNullOrBlank())
                com.codespace.ide.util.ProjectPathResolver.resolveProjectRoot(context, projectId) else null
            val gateRemainingRoots = if (!projectId.isNullOrBlank())
                com.codespace.ide.util.WorkspaceRootsStore.observeRoots(context, projectId)
                    .filter { it != root } else emptyList()
            val decision = com.codespace.ide.util.PathUnder.decideRemoveRoot(
                tabs.map { it.path }, root, gateRemainingRoots, gateProjectRoot)
            val toClose = tabs.toList().filter { tab -> tab.path in decision.toCloseTabs }
            if (toClose.isNotEmpty()) {
                com.codespace.ide.diagnostics.AppOutputLog.log("[LSP] MULTI-ROOT: closing " + toClose.size + " tab(s) under removed root " + root + " (shared close path, didClose first; " + decision.matchedTabs.size + " matched, " + (decision.matchedTabs.size - decision.toCloseTabs.size) + " kept under remaining roots)", "lsp")
            }
            // TB03 (P1): this close previously relied on the FALSE comment claim that
            // every keystroke persists (G01 proved writes can fail silently). Policy for
            // root removal: save dirty tabs FIRST (typed) — tabs whose save FAILS stay
            // open with an error instead of discarding the only live buffer.
            val (savedCount, failedCount) = saveAllDirtyTabs(tabs, onlyPaths = toClose.map { it.path }.toSet())
            if (failedCount > 0) {
                NotificationStore.add("Save failed", "$failedCount file(s) under removed root failed to save — tabs kept open", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.HIGH)
            }
            toClose.forEach { tab ->
                val now = tabs.firstOrNull { it.id == tab.id }
                if (now == null || !now.isDirty) {
                    closeEditorTabInternal(context, tab, tabs, activeIdState, lspOpenedFiles)
                }
            }
            onCloseRootHandled?.invoke()
        }
    }
    // P2-9 Bookmarks + P8-1 Breakpoints — PLAN A (P3b): both now live in ONE
    // canonical-path-keyed source of truth. Bookmarks persist in PerFileStateStore
    // (surviving pane recreation and raw-spelling aliases); this map is only a
    // composition mirror, synced from the store on tab change and written through
    // on change. Breakpoints read DIRECTLY from UDM (DG08 — the old per-instance
    // fileBreakpoints map was a SECOND writer that diverged from the Explorer
    // list: a gutter tap where only UDM had the breakpoint toggled UDM OFF while
    // the local map turned it back ON).
    val fileBookmarks = remember { mutableStateMapOf<String, Set<Int>>() }
    // Pending reveals capture the canonical file at creation. Empty/mismatched files render no reveal.
    val ownedJump = remember {
        com.codespace.ide.editor.FileOwnedJumpState {
            (resolveActiveTab(activeIdState.value, tabs) ?: tabs.firstOrNull())?.path
        }
    }
    var scrollToLine by ownedJump
    com.codespace.ide.editor.OwnedEditorJumpEffect(ownedJump, externalJump,
        (resolveActiveTab(activeId, tabs) ?: tabs.firstOrNull())?.path, onExternalJumpConsumed)
    // P54: Track current debug line for gutter indicator
    var debugCurrentLine by remember { mutableStateOf(0) }
    LaunchedEffect(udm) {
        udm?.addOnPausedListener { stack, _ ->
            val activeFrame = stack.firstOrNull { it.active }
            // DEBUG-CRASH FIX (2026-09-10): previously ANY paused event set
            // debugCurrentLine even when the paused frame was in a DIFFERENT file
            // (or an empty editor was open) — the CodeEditor band then rendered with
            // an out-of-range/empty layout and crashed the whole app via
            // getLineTop(-1). Now: only show the band when the paused frame's file
            // matches the file in THIS editor; otherwise hide it (0).
            val frameFile = activeFrame?.file ?: stack.firstOrNull()?.file ?: ""
            val frameLine = activeFrame?.line ?: stack.firstOrNull()?.line ?: -1
            val activeTab = resolveActiveTab(activeId, tabs)
            // DG11 (P3b, PLAN A): the old BASENAME compare painted the paused band
            // on a same-named file in a DIFFERENT folder. Frames arrive in guest
            // dialect (e.g. /root/...) — canonicalize via canonicalHostKey (host
            // file wins, else guest->host translation) and compare identity.
            // BATCH6-P2c (advisor 2c): the normalize rules now live in ONE shared
            // place at the DAP-to-UI boundary — UniversalDebugManager.normalizeFrameFile —
            // used by every language adapter's frames (absolute passthrough; bare/relative
            // resolved against the debuggee's own context; ambiguity = NO band). The band
            // here only translates the result to a HOST key and decides the match.
            val normalized = com.codespace.ide.debug.UniversalDebugManager
                .normalizeFrameFile(frameFile) { path -> java.io.File(path).exists() }
            val frameKey = if (normalized != null)
                com.codespace.ide.util.CanonicalPaths.canonicalHostKey(context, normalized) else null
            val matches = frameKey != null && activeTab != null &&
                com.codespace.ide.util.CanonicalPaths.sameFileIdentity(frameKey, activeTab.path)
            debugCurrentLine = if (matches) frameLine + 1 else 0
            // [BAND-DIAG]: full off-by-one evidence chain — the tapped gutter line,
            // the DAP frame line (0-based, already converted by parseFrame), the
            // resulting debugCurrentLine, and the file-match decision. One paused
            // event now shows exactly which hop is off if the band mis-renders.
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "[BAND-DIAG] paused: frameFile=" + frameFile.takeLast(60) +
                " frameLine0=" + frameLine + " debugCurrentLine=" + debugCurrentLine +
                " frameKey=" + frameKey + " tabPath=" + activeTab?.path + " match=" + matches, "lsp")
        }
    }
    // P26-1: LSP Document Highlight — auto-highlight all occurrences of symbol under cursor
    var lspHighlightLines by remember { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    // P26-1: LSP Completion Resolve — richer completion info
    var lspResolvedDetail by remember { mutableStateOf<String?>(null) }
    // P26-1: LSP Document Symbol — outline structure (classes, functions, etc.)
    var lspDocumentSymbols by remember { mutableStateOf<JSONArray?>(null) }
    // P26-1: LSP Folding Range — LSP-based code folding
    var lspFoldingRanges by remember { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    // P26-1: LSP Code Lens — inline annotations (ref count, run/test)
    var lspCodeLenses by remember { mutableStateOf<JSONArray?>(null) }
    // F3 (TG03): test results for the gutter — collected here so the store's
    // updates recompose the editor; the active-file projection happens at the
    // CodeEditor call site where the active tab is in scope.
    val testResultItems by com.codespace.ide.testing.TestResultStore.items.collectAsState()
    var lspDocumentColors by remember { mutableStateOf<JSONArray?>(null) } // P41-K: Color swatches
    // P26-1: LSP Inlay Hints — inline type/parameter hints
    var lspInlayHints by remember { mutableStateOf<JSONArray?>(null) }
    // P26-1: LSP Document Links — clickable links in comments
    var lspDocumentLinks by remember { mutableStateOf<JSONArray?>(null) }
    // P41-W: LSP Semantic Tokens — server-provided syntax highlighting
    var lspSemanticRanges by remember { mutableStateOf<List<com.codespace.ide.lsp.SemanticTokensApplier.SemanticRange>>(emptyList()) }
    // P26-1: LSP Type Definition — Go to Type Definition result
    var lspTypeDefResult by remember { mutableStateOf<PeekDefResult?>(null) }
    // P26-1: LSP Implementation — Find Implementations result
    var lspImplResults by remember { mutableStateOf<List<Triple<String, Int, String>>>(emptyList()) }
    // STALE-LSP-CLEAR (2026-09-19, audit F1): previous active path, used by the
    // per-file LSP feature clear guard effect below.
    var lastFeatureFilePath by remember { mutableStateOf<String?>(null) }
    // P26-1: LSP Workspace Symbol search results
    var showBookmarkPanel by remember { mutableStateOf(false) }
    var findReplaceOpen by remember { mutableStateOf(false) }
    // Fix Test 45: Edit menu Find/Replace and the top toolbar Search/Replace icons used to
    // open a SEPARATE, buggy find UI in ProjectShellScreen (read stale content from disk,
    // Next/Previous didn't highlight). That UI has been removed — externalFindBarOpen now
    // just drives THIS SAME findReplaceOpen state, which renders CodeEditor's own working
    // find bar (the one that already highlighted matches and worked correctly). Two-way so
    // toggling the outer icon closed also closes this bar, and vice versa.
    LaunchedEffect(externalFindBarOpen) {
        if (externalFindBarOpen != findReplaceOpen) {
            findReplaceOpen = externalFindBarOpen
        }
    }
    var goToLineOpen by remember { mutableStateOf(false) }

    // VN CODE COMMANDS (owner request 2026-11-11): the mounted pane serves the allowlisted
    // dispatcher. Each branch calls the SAME action the toolbar and keyboard use; nothing is
    // re-implemented, and the answer names the file so the model can report it truthfully.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.codespace.ide.editor.EditorCommandBus.serve { req ->
            when (req.command) {
                com.codespace.ide.editor.VnCommand.SAVE -> {
                    val name = resolveActiveTab(activeId, tabs)?.name
                    if (name == null) {
                        com.codespace.ide.editor.CommandOutcome.failed("No file is open to save.")
                    } else if (saveActiveTabNow()) {
                        com.codespace.ide.editor.CommandOutcome.ok("Saved " + name + ".")
                    } else {
                        com.codespace.ide.editor.CommandOutcome.failed("Could not write " + name + " to disk.")
                    }
                }
                com.codespace.ide.editor.VnCommand.SAVE_ALL -> {
                    val (saved, failed) = saveAllDirtyTabs(tabs)
                    if (saved == 0 && failed == 0) {
                        com.codespace.ide.editor.CommandOutcome.ok("Nothing to save: no modified files.")
                    } else if (failed == 0) {
                        com.codespace.ide.editor.CommandOutcome.ok("Saved " + saved + " file(s).")
                    } else {
                        com.codespace.ide.editor.CommandOutcome.failed(
                            "Saved " + saved + " file(s); " + failed + " failed to write.",
                        )
                    }
                }
                com.codespace.ide.editor.VnCommand.FORMAT -> {
                    val name = resolveActiveTab(activeId, tabs)?.name
                    if (name == null) {
                        com.codespace.ide.editor.CommandOutcome.failed("No file is open to format.")
                    } else {
                        runFormatDocument()
                        com.codespace.ide.editor.CommandOutcome.ok("Formatting " + name + ".")
                    }
                }
                com.codespace.ide.editor.VnCommand.FIND -> {
                    findReplaceOpen = true
                    onFindBarOpenChanged?.invoke(true)
                    val q = req.query
                    if (q == null) {
                        com.codespace.ide.editor.CommandOutcome.ok("Find opened.")
                    } else {
                        com.codespace.ide.editor.CommandOutcome.ok("Find opened for '" + q + "'.")
                    }
                }
                com.codespace.ide.editor.VnCommand.GO_TO_LINE -> {
                    goToLineOpen = true
                    val l = req.line
                    if (l == null) {
                        com.codespace.ide.editor.CommandOutcome.ok("Go to Line opened.")
                    } else {
                        com.codespace.ide.editor.CommandOutcome.ok("Go to Line opened at line " + l + ".")
                    }
                }
            }
        }
    }

    // CW3: long-pressed gutter line -> breakpoint condition editor (null = closed)
    var condBpLine by remember { mutableStateOf<Int?>(null) }
    // REFRESH-FAMILY (2026-10-03): UDM's breakpoint store is a plain singleton —
    // nothing subscribed this composition to its changes, so gutter dots only
    // appeared when an unrelated edit recomposed the pane. This bridge bumps a
    // state read by the breakpointLines/conditionalBreakpointLines keys below.
    var bpVersion by remember { mutableStateOf(0) }
    DisposableEffect(udm) {
        // K2-CI-FIX: untyped lambda infers () -> Int; passing it where () -> Unit is
        // expected trips the experimental "unit conversions on arbitrary expressions"
        // feature. Explicit () -> Unit type keeps the return coercion on the
        // long-supported lambda path (same class as #2724: verify inferred types).
        val listener: () -> Unit = { bpVersion++ }
        udm?.addOnBreakpointsChangedListener(listener)
        onDispose { udm?.removeOnBreakpointsChangedListener(listener) }
    }
    // Pinned tab paths set
    val pinnedPaths = remember { mutableStateListOf<String>() }
    // Per-file scroll line memory (path → first visible line)
    val tabScrollLines = remember { mutableStateMapOf<String, Int>() }
    // Per-file cursor offset memory (view id → char offset) — PERSIST-A: live-captured
    val tabCursorOffsets = remember { mutableStateMapOf<String, Int>() }
    // PERSIST-A: folding state per FILE path (0-based fold start lines). Folds are
    // model state (all views of a file share them), like VS Code.
    val tabFoldedRanges = remember { mutableStateMapOf<String, Set<Int>>() }
    // PERSIST-A: suppress split auto-focus once, right after disk-restore (the
    // views.size effect must not yank the restored active view to the newest split).
    var suppressSplitFocus by remember { mutableStateOf(false) }

    // ── Workspace memory restore ──────────────────────────────────────────
    // Files the restore guard refused to reopen. Shown as one line with a Reopen action; the
    // project and every other tab still come back. Declared before the restore effect that fills it.
    var restoreSkippedFiles by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(Unit) {
        // TAB-RESURRECTION (2026-10-03): restore is a SESSION-START behavior
        // (VS Code restores a workspace once per window), NOT an empty-state
        // reflex. This pane leaves composition whenever the last tab closes
        // (PSS composes it only while activeEditorTab != null) and re-enters
        // on the next file open — an unguarded restore there re-read whatever
        // the store still held and resurrected just-closed tabs. Claim once
        // per project per process; a fresh app launch is a new process and
        // restores again.
        if (tabs.isEmpty() && claimEditorSessionRestore(projectId)) {
            val store = sessionStateStore
            val pid = projectId
            if (pid.isNullOrBlank()) {
                com.codespace.ide.diagnostics.AppOutputLog.log("[EDITOR] Session restore skipped — projectId is null/blank, cannot restore project context", "lsp")
                com.codespace.ide.util.ProjectContextLogger.logContextLost(
                    context,
                    "Session restore: projectId is null/blank",
                    projectId,
                )
                return@LaunchedEffect
            }
            // Try per-project restore first, fall back to legacy migration
            val restoredPaths: List<String>
            val restoredActive: String?
            val restoredPinned: List<String>
            var restoredSplits: com.codespace.ide.data.SessionStateStore.SplitViewsMemory? = null
            if (store != null) {
                val state = store.loadShellState(pid)
                restoredPaths  = state?.openFilePaths ?: emptyList()
                restoredActive = state?.activeFilePath
                restoredPinned = state?.pinnedFilePaths ?: emptyList()
                // Restore per-file scroll and cursor positions
                store.loadScrollPositions(pid).forEach { (p, line) -> tabScrollLines[p] = line }
                store.loadCursors(pid).forEach { (p, off) -> tabCursorOffsets[p] = off }
                // PERSIST-A: per-view scroll locks — clear stale keys, then restore
                // this project's saved lock flags.
                com.codespace.ide.editor.ViewScrollLockStore.clear()
                store.loadLocks(pid).forEach { (k, locked) ->
                    com.codespace.ide.editor.ViewScrollLockStore.setLocked(k, locked)
                }
                // PERSIST-A: folding state per file
                store.loadFolds(pid).forEach { (path, lines) -> tabFoldedRanges[path] = lines.toSet() }
                // PERSIST-A: blame toggle
                showBlame = store.loadBlameEnabled(pid)
                // PERSIST-A: split views saved for this project
                restoredSplits = store.loadSplitViews(pid)
            } else {
                // One-time legacy migration
                val (legacy, legacyActive) = migrateLegacySession(context)
                restoredPaths  = legacy
                restoredActive = legacyActive
                restoredPinned = emptyList()
            }
            // RESTORE CRASH-LOOP GUARD (owner report 2026-11-06): a file that crashed the app was
            // reopened on the next launch, so every start crashed again and the only way back was
            // deleting the file from the phone. The marker below is written BEFORE restoring and
            // cleared after the first successful frame, which is how a crash DURING restore is
            // detected even when it happens inside layout.
            val guardStore = com.codespace.ide.data.RestoreGuardStore(context)
            // Read the marker BEFORE writing it: after beginRestore() it is always true.
            val guardDiedDuringRestore = guardStore.restoreWasInProgress()
            val guardCrashedLastLaunch = guardStore.crashedSinceLastCleanStart(context.filesDir)
            // EXIT-REASON GUARD (owner/advisor order 2026-11-08, item 1): a death after the first
            // successful frame leaves NO crash log if the system killed the app (ANR, low memory,
            // native crash). The platform still remembers the reason, so the guard reads it once,
            // here, and treats those as "do not reopen". Force-stop and a normal swipe-away are
            // deliberately NOT crashes.
            val guardExitKind = com.codespace.ide.data.ExitReasonReader(context).lastExitKind()
            val guardExitWasBad = guardExitKind?.let {
                com.codespace.ide.data.ExitReasonClassifier.isBad(it)
            } ?: false
            if (guardExitWasBad && guardExitKind != null) {
                com.codespace.ide.diagnostics.AppOutputLog.log(
                    "[restore] previous exit: " + guardExitKind +
                        " (" + com.codespace.ide.data.ExitReasonClassifier.describe(guardExitKind) +
                        ") - files that were open will not be reopened",
                    "warn",
                )
            }
            val guardPreviousExitBad = guardDiedDuringRestore || guardCrashedLastLaunch || guardExitWasBad
            val guardBadStarts = guardStore.consecutiveBadStarts()
            guardStore.beginRestore()
            val skippedByGuard = ArrayList<String>()

            restoredPaths.forEach { path ->
                val file = File(path)
                val decision = com.codespace.ide.data.RestoreGuard.decide(
                    path = path,
                    fileExists = file.exists(),
                    previousExitBad = guardPreviousExitBad,
                    crashDuringRestore = guardDiedDuringRestore,
                    consecutiveBadStarts = guardBadStarts,
                )
                if (!decision.restore) {
                    decision.note?.let { note ->
                        skippedByGuard.add(path)
                        com.codespace.ide.diagnostics.AppOutputLog.log("[restore] " + note, "warn")
                    }
                    return@forEach
                }
                // A file that cannot fit one Compose text field must never be restored INTO it:
                // the restore path runs through the same height guard as an explicit open.
                val content = loadFileContent(path)
                val guarded = openDecision(context, content, fontSize, wrap = false)
                val tab = EditorTab(
                    id = path,
                    path = path,
                    name = file.name,
                    content = guarded?.content ?: content,
                    language = detectLanguage(file.name),
                    isDirty = false,
                    cursorOffset = tabCursorOffsets[path] ?: 0,
                    readOnly = guarded != null,
                    previewNote = guarded?.note,
                    previewPageLines = guarded?.shownLines ?: 0,
                    previewTotalLines = guarded?.totalLines ?: 0,
                )
                tabs.add(tab)
            }
            restoreSkippedFiles = skippedByGuard
            // TB08 (P4d): identity match — restored spellings from an older
            // session can differ from the freshly-opened tab spellings.
            pinnedPaths.addAll(restoredPinned.filter { p ->
                tabs.any { com.codespace.ide.util.CanonicalPaths.sameFileIdentity(it.path, p) }
            })
            activeId = tabs.firstOrNull {
                com.codespace.ide.util.CanonicalPaths.sameFileIdentity(it.path, restoredActive ?: "")
            }?.id ?: tabs.firstOrNull()?.id
            // PERSIST-A: restore split views — only ids whose file is actually open.
            // TB05 (P4d): restore runs even when the saved list is EMPTY — an empty
            // saved list is the project saying "no splits", and the store is
            // process-global, so previous-project views must be pruned on entry
            // (the old nonempty-list gate left them alive).
            val splitsMem = restoredSplits
            if (splitsMem != null) {
                com.codespace.ide.editor.SplitViewStore.restore(
                    splitsMem.viewIds, tabs.map { it.path }.toSet())
                if (splitsMem.viewIds.isNotEmpty()) {
                    suppressSplitFocus = true
                    val av = splitsMem.activeViewId
                    if (av != null && com.codespace.ide.editor.SplitViewStore.views.any { it.id == av }) {
                        activeId = av
                    }
                }
            }
        }
    }

    // TB06/TB07 (P4d): shell-driven tab requests (rename rekey + OPEN-EDITORS
    // close) — extracted file per the 64KB rule, called once with the locals.
    EditorPaneTabRequests(
        renameFileRequest = renameFileRequest,
        onRenameFileHandled = onRenameFileHandled,
        // BATCH4-P1d: shell requests first; the chord's request rides the SAME channel.
        closeTabRequest = closeTabRequest ?: chordCloseRequest,
        onCloseTabHandled = {
            onCloseTabHandled?.invoke()
            chordCloseRequest = null
        },
        tabs = tabs,
        activeIdState = activeIdState,
        lspOpenedFiles = lspOpenedFiles,
        pinnedPaths = pinnedPaths,
        tabScrollLines = tabScrollLines,
        tabCursorOffsets = tabCursorOffsets,
        tabFoldedRanges = tabFoldedRanges,
        fileBookmarks = fileBookmarks,
        udm = udm,
    )

    // Unsaved changes warning
    var showUnsavedDialog by remember { mutableStateOf(false) }
    val hasDirtyTabs = tabs.any { it.isDirty }

    BackHandler(enabled = hasDirtyTabs) {
        showUnsavedDialog = true
    }

    if (showUnsavedDialog) {
        key(orientation) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { androidx.compose.material3.Text("Unsaved Changes") },
            text = { androidx.compose.material3.Text("You have unsaved changes. Save before leaving?") },
            confirmButton = {
                androidx.compose.material3.Button(onClick = {
                    // G01 (P1): typed save-all — only verified writes go clean; failures
                    // stay dirty (and honestly re-trigger this warning on next Back).
                    val (savedCount, failedCount) = saveAllDirtyTabs(tabs)
                    showUnsavedDialog = false
                    if (failedCount > 0) {
                        NotificationStore.add("Save failed", "$failedCount of ${savedCount + failedCount} file(s) failed to save — still dirty, kept open", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.HIGH)
                    } else {
                        NotificationStore.add("File saved", "Saved ✓", NotificationStore.Severity.SUCCESS, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.LOW)
                    }
                }) { androidx.compose.material3.Text("Yes, Save") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    showUnsavedDialog = false
                }) { androidx.compose.material3.Text("No") }
            },
        )
        }
    }

    // TB03 (P1): the strip X and context Close/Others/All previously bypassed the
    // ONLY dirty warning (Android BackHandler). One gate now: dirty tabs route
    // through DirtyCloseDialog; clean tabs close directly. closeEditorTabInternal
    // stays the ONE shared close path — the gate wraps it, never replaces it.
    var pendingCloseTabs by remember { mutableStateOf<List<EditorTab>>(emptyList()) }
    var showDirtyCloseDialog by remember { mutableStateOf(false) }
    fun requestCloseTabs(toClose: List<EditorTab>) {
        if (toClose.none { it.isDirty }) {
            toClose.forEach { closeEditorTabInternal(context, it, tabs, activeIdState, lspOpenedFiles) }
        } else {
            pendingCloseTabs = toClose
            showDirtyCloseDialog = true
        }
    }
    if (showDirtyCloseDialog && pendingCloseTabs.isNotEmpty()) {
        DirtyCloseDialog(
            dirtyNames = pendingCloseTabs.filter { it.isDirty }.map { it.name },
            onSaveAndClose = {
                // G01-typed: save only the pending set; failed saves keep their tabs OPEN.
                val (savedCount, failedCount) = saveAllDirtyTabs(tabs, onlyPaths = pendingCloseTabs.map { it.path }.toSet())
                pendingCloseTabs.filter { tab -> tabs.firstOrNull { it.id == tab.id }?.isDirty == false }
                    .forEach { closeEditorTabInternal(context, it, tabs, activeIdState, lspOpenedFiles) }
                if (failedCount > 0) {
                    NotificationStore.add("Save failed", "$failedCount file(s) failed to save — tabs kept open", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.HIGH)
                }
                pendingCloseTabs = emptyList()
                showDirtyCloseDialog = false
            },
            onDiscardAndClose = {
                pendingCloseTabs.forEach { closeEditorTabInternal(context, it, tabs, activeIdState, lspOpenedFiles) }
                pendingCloseTabs = emptyList()
                showDirtyCloseDialog = false
            },
            onCancel = {
                pendingCloseTabs = emptyList()
                showDirtyCloseDialog = false
            },
        )
    }

    // Keyboard toolbar insert is now handled by CodeEditor via onInsertHandler.
    // The old code here appended text to END of file; CodeEditor inserts at cursor.

    // Open a new tab when the explorer requests a file

    // NAVIGATION INTO A PREVIEW (owner order 2026-11-07, item e): one conversion for every route.
    val jumpPreviewTarget = run {
        val tab = tabs.firstOrNull { it.id == activeId } ?: return@run null
        if (!tab.readOnly || tab.previewPageLines <= 0) return@run null
        com.codespace.ide.editor.PreviewJump.plan(
            requestedLine = ownedJump.lineFor(tab.path),
            pageLines = tab.previewPageLines,
            isPreview = true,
            currentPageStart = tab.previewStartLine,
        )
    }

    // PREVIEW ISOLATION: the tab list is the single source of truth for which paths are previews.
    // Recomputing the whole set on every tab change means a closed or promoted tab clears itself.
    androidx.compose.runtime.LaunchedEffect(tabs) {
        com.codespace.ide.editor.PreviewRegistry.replaceWith(
            tabs.filter { it.readOnly }.associate { it.path to it.content },
        )
    }

    // Captured OUTSIDE the effect: LocalContext.current is a composable read and cannot be used
    // from inside LaunchedEffect. The guard needs it to read density and font scale.
    val guardContext = androidx.compose.ui.platform.LocalContext.current
    // The restore survived its first frame: clear the in-progress marker and reset the bad-start
    // counter. This is what makes the guard self-healing after one clean launch.
    androidx.compose.runtime.LaunchedEffect(projectId) {
        androidx.compose.runtime.withFrameNanos { }
        com.codespace.ide.data.RestoreGuardStore(guardContext).endRestore(cleanStart = true)
    }

    // Preview "Go to line": which tab is asking, and what line the user typed. Null = closed.
    var previewGoToTarget by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var previewGoToLine by remember { androidx.compose.runtime.mutableStateOf("") }
    // Finds across the WHOLE file, not just the page the preview holds.
    var previewFindSummary by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    // Every match, so the reader can pick one instead of only ever reaching the first.
    var previewFindHits by remember {
        androidx.compose.runtime.mutableStateOf<List<com.codespace.ide.editor.PreviewSearch.Hit>>(emptyList())
    }
    var previewFindPath by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val previewFindScope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(openFilePath) {
        if (openFilePath != null) {
            // TB08 (P4d): identity match, not raw equality — one physical file
            // reached through a different spelling used to open a DUPLICATE tab.
            val existing = tabs.firstOrNull {
                com.codespace.ide.util.CanonicalPaths.sameFileIdentity(it.path, openFilePath)
            }
            if (existing != null) {
                // SPLIT-VIEW GUARD: the shell's activeEditorTab mirror sync round-trips
                // back through this effect. When a split view of the SAME file is the
                // active view, that round-trip must NOT yank the user back to the
                // primary tab — the report already resolved the path, so this is a
                // no-op unless the user actually switched files.
                val activeIsSplitOfPath = com.codespace.ide.editor.SplitViewStore.isSplitId(activeId) &&
                    com.codespace.ide.editor.SplitViewStore.pathOf(activeId)?.let {
                        com.codespace.ide.util.CanonicalPaths.sameFileIdentity(it, openFilePath)
                    } == true
                if (!activeIsSplitOfPath) {
                    activeId = existing.id
                }
            } else {
                val name = File(openFilePath).name
                val content = loadFileContent(openFilePath)
                // Too tall for one Compose text field? Open what fits, read-only, and say so.
                val decision = openDecision(guardContext, content, fontSize, wrap = false, fileName = name)
                val openText = decision?.content ?: content
                if (decision != null) {
                    com.codespace.ide.diagnostics.AppOutputLog.log(
                        "[perf] guard " + name + ": " + decision.totalLines + " lines, preview of first " +
                            decision.shownLines + " lines (read-only) | " + decision.metricsText, "warn",
                    )
                }
                val tab = EditorTab(
                    id = openFilePath,
                    path = openFilePath,
                    name = name,
                    content = openText,
                    language = detectLanguage(name),
                    readOnly = decision != null,
                    previewNote = decision?.note,
                    previewStartLine = 0,
                    previewPageLines = decision?.shownLines ?: 0,
                    previewTotalLines = decision?.totalLines ?: 0,
                )
                tabs.add(tab)
                activeId = tab.id
                // Phase P: Publish initial lint diagnostics for newly opened file
                // A read-only preview holds only the first lines, so its diagnostics would
                // describe a file that does not exist.
                if (decision == null) DiagnosticPublisher.publishLintDiagnostics(openFilePath, openText)
            }
            onFileOpened?.invoke()
        }
    }

    /**
     * Moves a read-only preview to another page and reports where it now is.
     *
     * Owner rule 2026-11-07: every line of a too-tall file must stay reachable until the viewer
     * tier ships. This is the only place a preview page is swapped, so the slice, the start line
     * and the note cannot disagree.
     */
    fun showPreviewPage(tabId: String, startLine: Int) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val tab = tabs[idx]
        if (!tab.readOnly || tab.previewPageLines <= 0) return
        val total = tab.previewTotalLines.coerceAtLeast(1)
        val lastStart = ((total - 1) / tab.previewPageLines) * tab.previewPageLines
        val start = startLine.coerceIn(0, lastStart.coerceAtLeast(0))
        val full = try {
            java.io.File(tab.path).readText()
        } catch (_: Throwable) {
            return
        }
        val slice = com.codespace.ide.editor.EditorLayoutLimits.previewSlice(full, start, tab.previewPageLines)
        val endLine = (start + tab.previewPageLines).coerceAtMost(total)
        tabs[idx] = tab.copy(
            content = slice,
            previewStartLine = start,
            previewNote = com.codespace.ide.editor.EditorLayoutLimits.pageNote(
                start + 1, endLine, total,
            ),
            isDirty = false,
        )
    }

    androidx.compose.runtime.LaunchedEffect(activeId, jumpPreviewTarget?.pageStart) {
        val target = jumpPreviewTarget ?: return@LaunchedEffect
        val id = activeId ?: return@LaunchedEffect
        if (target.needsPageSwap) showPreviewPage(id, target.pageStart)
    }

    // STALE PREVIEW (owner order 2026-11-07, item d): a preview shows a slice read at open time, so
    // the file changing underneath it must be noticed. Scoped to the active PREVIEW tab only - it
    // does no work at all when no preview is open, and never runs at Application startup.
    androidx.compose.runtime.LaunchedEffect(activeId, tabs.count { it.readOnly }) {
        val previewTab = tabs.firstOrNull { it.id == activeId && it.readOnly } ?: return@LaunchedEffect
        val path = previewTab.path
        var shown = com.codespace.ide.editor.PreviewStaleness.Stamp(
            lastModified = java.io.File(path).lastModified(),
            length = java.io.File(path).length(),
        )
        while (true) {
            kotlinx.coroutines.delay(3_000L)
            val file = java.io.File(path)
            if (!file.exists()) continue
            val now = com.codespace.ide.editor.PreviewStaleness.Stamp(file.lastModified(), file.length())
            val current = tabs.firstOrNull { it.id == previewTab.id } ?: break
            val onDiskLines = com.codespace.ide.editor.EditorLayoutLimits.lineCount(
                try { file.readText() } catch (_: Throwable) { return@LaunchedEffect },
            )
            when (com.codespace.ide.editor.PreviewStaleness.decide(
                shownStamp = shown, currentStamp = now,
                pageStartLine = current.previewStartLine, currentLineCount = onDiskLines,
            )) {
                com.codespace.ide.editor.PreviewStaleness.Action.RELOAD -> {
                    shown = now
                    showPreviewPage(previewTab.id, current.previewStartLine)
                }
                com.codespace.ide.editor.PreviewStaleness.Action.NOTIFY -> {
                    shown = now
                    val idx = tabs.indexOfFirst { it.id == previewTab.id }
                    if (idx >= 0) {
                        tabs[idx] = tabs[idx].copy(
                            previewNote = com.codespace.ide.editor.PreviewStaleness
                                .staleMessage(java.io.File(path).name),
                        )
                    }
                }
                com.codespace.ide.editor.PreviewStaleness.Action.NOTHING -> Unit
            }
        }
    }

    // THE HIT LIST (owner order 2026-11-08): a find that could only reach its first match made the
    // reader page through a 13,000-line file by hand. Every hit is one tap from here.
    if (previewFindHits.isNotEmpty()) {
        val hitsList = previewFindHits
        val hitsPath = previewFindPath
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { previewFindHits = emptyList(); previewFindPath = null },
            title = {
                androidx.compose.material3.Text(
                    previewFindSummary ?: (hitsList.size.toString() + " matches"),
                    fontSize = 13.sp,
                )
            },
            text = {
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                ) {
                    items(hitsList.size) { i ->
                        val hit = hitsList[i]
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val tab = tabs.firstOrNull { it.path == hitsPath }
                                    if (tab != null) {
                                        val per = tab.previewPageLines.coerceAtLeast(1)
                                        val plan = com.codespace.ide.editor.PreviewJump.plan(
                                            requestedLine = hit.line, pageLines = per,
                                            isPreview = true, currentPageStart = tab.previewStartLine,
                                        )
                                        showPreviewPage(tab.id, plan.pageStart)
                                        ownedJump.request(tab.path, plan.pageLine)
                                    }
                                    previewFindHits = emptyList()
                                    previewFindPath = null
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.Text(
                                hit.line.toString(),
                                color = androidx.compose.ui.graphics.Color(0xFF7FB2E5),
                                fontSize = 11.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                modifier = Modifier.width(56.dp),
                            )
                            androidx.compose.material3.Text(
                                hit.text,
                                color = androidx.compose.ui.graphics.Color(0xFFCFCFCF),
                                fontSize = 11.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    previewFindHits = emptyList(); previewFindPath = null
                }) { androidx.compose.material3.Text("Close") }
            },
        )
    }

    // Preview "Go to line": picks the PAGE that holds the wanted line, because a preview only ever
    // holds one page. Kept next to the state so the two cannot drift.
    previewGoToTarget?.let { targetId ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { previewGoToTarget = null; previewGoToLine = "" },
            title = { androidx.compose.material3.Text("Go to line or find") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = previewGoToLine,
                    // A number means "go to line"; anything else means "find this in the whole file".
                    onValueChange = { typed -> previewGoToLine = typed },
                    singleLine = true,
                    label = { androidx.compose.material3.Text("Line number") },
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val typed = previewGoToLine.trim()
                    val wanted = typed.toIntOrNull()
                    val idx = tabs.indexOfFirst { it.id == targetId }
                    if (wanted == null && typed.isNotEmpty() && idx >= 0) {
                        // FIND ACROSS THE WHOLE FILE. The editor's own Find only sees the page the
                        // preview holds, so a 13,000-line file was searched 5,280 lines deep.
                        val path = tabs[idx].path
                        val per = tabs[idx].previewPageLines.coerceAtLeast(1)
                        previewGoToTarget = null
                        previewGoToLine = ""
                        previewFindScope.launch {
                            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val whole = try { java.io.File(path).readText() } catch (_: Throwable) { null }
                                if (whole == null) null
                                else com.codespace.ide.editor.PreviewSearch.find(whole, typed)
                            }
                            if (result == null) {
                                previewFindSummary = "Could not read the file to search it."
                                return@launch
                            }
                            previewFindSummary = com.codespace.ide.editor.PreviewSearch.summary(result)
                            previewFindHits = result.hits
                            previewFindPath = path
                            val first = result.hits.firstOrNull()
                            if (first != null) {
                                val plan = com.codespace.ide.editor.PreviewJump.plan(
                                    requestedLine = first.line,
                                    pageLines = per,
                                    isPreview = true,
                                    currentPageStart = tabs.getOrNull(idx)?.previewStartLine ?: 0,
                                )
                                showPreviewPage(targetId, plan.pageStart)
                                ownedJump.request(path, plan.pageLine)
                            }
                        }
                        return@TextButton
                    }
                    if (wanted != null && idx >= 0) {
                        val per = tabs[idx].previewPageLines.coerceAtLeast(1)
                        // One conversion, shared with every other navigation route: the page is
                        // chosen by PreviewJump and the reader is then SCROLLED to the line inside
                        // it. Before this, "go to line 9000" opened the right page and left the
                        // reader at the top of it.
                        val plan = com.codespace.ide.editor.PreviewJump.plan(
                            requestedLine = wanted,
                            pageLines = per,
                            isPreview = true,
                            currentPageStart = tabs[idx].previewStartLine,
                        )
                        showPreviewPage(targetId, plan.pageStart)
                        ownedJump.request(tabs[idx].path, plan.pageLine)
                    }
                    previewGoToTarget = null
                    previewGoToLine = ""
                }) { androidx.compose.material3.Text("Go") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    previewGoToTarget = null
                    previewGoToLine = ""
                }) { androidx.compose.material3.Text("Cancel") }
            },
        )
    }

    // B1 REACTIVE-SYNC: single observation point reporting the authoritative tab
    // list + active tab to the shell. snapshotFlow fires on ANY mutation of tabs
    // or activeId (open, close, switch, split, root-removal cleanup) — no per-site
    // wiring needed, and it cannot miss a path the way ad-hoc callbacks did.
    // NOTE: declared AFTER the openFilePath effect below so the FIRST emission
    // already reflects the shell-requested file — otherwise the initial
    // (empty, null) report would clear the shell's activeEditorTab and unmount
    // this pane before the open ever happens.
    androidx.compose.runtime.LaunchedEffect(onTabsChanged) {
        val callback = onTabsChanged ?: return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { tabs.map { it.path } to activeId }
            .collect { state ->
                val (paths, activeIdNow) = state
                // SPLIT-VIEW: a split id resolves to its primary tab's path, so the
                // shell mirror (breadcrumb, problems badge, open editors) keeps
                // pointing at the real file while a split view is active.
                callback(paths, resolveActiveTab(activeIdNow, tabs)?.path)
            }
    }

    // ── Workspace memory: persist on every state change ─────────────────
    val currentTabList = tabs.toList()
    LaunchedEffect(
        currentTabList, activeId, pinnedPaths.toList(),
        com.codespace.ide.editor.SplitViewStore.views.toList(),
        showBlame, tabFoldedRanges.toMap(),
        com.codespace.ide.editor.ViewScrollLockStore.snapshot(),
    ) {
        // R6-PENDING-EDITS: publish open-tab buffers so chat staging stages
        // against the live buffer (decision #3) — String references, no copies.
        com.codespace.ide.editor.EditorBufferStore.sync(
            tabs.map { it.path }, tabs.map { it.content })
        val store = sessionStateStore
        val pid = projectId
        if (store != null && pid != null) {
            // TB02 (2026-09-27): the pane persists ONLY the fields it OWNS (tabs/
            // pins). The old whole-blob write default-filled activePanel/bottomTab/
            // showBottomPanel — erasing the shell screen's saved fields whenever a
            // tab changed after a panel change.
            store.saveShellEditorState(
                pid,
                resolveActiveTab(activeId, tabs)?.path,
                tabs.map { it.path },
                pinnedPaths.toList(),
            )
            // PAD-2/PERSIST-A: persist cursor offsets from the LIVE per-view map
            // (was: tabs.associate { it.cursorOffset } — a field written ONCE at
            // restore and never updated, so saved positions were always stale).
            // Keys are VIEW ids: primary tabs use their path; split views use their
            // split id, so each view remembers its own spot.
            store.saveCursors(pid, tabCursorOffsets.toMap())
            // Persist scroll lines (same live per-view map)
            store.saveScrollPositions(pid, tabScrollLines.toMap())
            // PERSIST-A: split views (+ which view was active), locks, folds, blame
            store.saveSplitViews(
                pid,
                com.codespace.ide.editor.SplitViewStore.views.map { it.id },
                if (com.codespace.ide.editor.SplitViewStore.isSplitId(activeId)) activeId else null,
            )
            store.saveLocks(pid, com.codespace.ide.editor.ViewScrollLockStore.snapshot())
            // PREVIEW ISOLATION: a preview's fold ranges are PAGE lines. Persisting them would
            // fold the wrong lines of the real file on the next open.
            store.saveFolds(
                pid,
                tabFoldedRanges
                    .filterKeys { path -> tabs.none { it.path == path && it.readOnly } }
                    .mapValues { it.value.toList() },
            )
            store.saveBlameEnabled(pid, showBlame)
        }
    }

    // TAB-RESURRECTION (2026-10-03): the pane leaves composition the SAME
    // frame the last tab closes (PSS composes EditorPane only while a tab is
    // active), which CANCELS the persist LaunchedEffect above before its
    // pending body ran — the EMPTY tab list never reached the store, and the
    // stale paths resurrected on the next open or at next launch. onDispose
    // runs synchronously at disposal: this final write guarantees the true
    // final state (including EMPTY) lands. All reads happen at dispose time
    // from the live containers, so they reflect the post-close state.
    DisposableEffect(projectId, sessionStateStore) {
        onDispose {
            val store = sessionStateStore
            val pid = projectId
            if (store != null && pid != null) {
                store.saveShellEditorState(
                    pid,
                    tabs.firstOrNull { it.id == activeIdState.value }?.path ?: tabs.firstOrNull()?.path,
                    tabs.map { it.path },
                    pinnedPaths.toList(),
                )
            }
        }
    }


    // ── Autosave: every 30s write dirty tabs to .autosave/ ──────────────
    // On next launch (see restore block below), these are offered back to the user
    // as a restore dialog so no work is lost after a crash or force-close.
    val autosaveDir = remember(projectId) {
        projectId?.let {
            File(context.filesDir, "projects/$it/.autosave").also { d -> d.mkdirs() }
        }
    }

    LaunchedEffect(projectId) {
        while (true) {
            delay(30_000L)
            val dir = autosaveDir ?: continue
            // A preview cannot go dirty, so it can never be in this list - the readOnly term is
            // belt and braces so a future path that makes a preview dirty cannot write a slice.
            val dirty = tabs.filter { it.isDirty && !it.readOnly && it.path.startsWith("/") }
            withContext(Dispatchers.IO) {
                dirty.forEach { tab ->
                    try {
                        // P37-CORRUPTION-FIX: Use URL-encoded full path as autosave filename
                        // instead of just the file basename. Two files named "test.js" in
                        // different directories were overwriting each other's autosave,
                        // causing content from one file to be restored into the other on
                        // next launch — manifesting as "merged/tangled" file content.
                        val safeName = java.net.URLEncoder.encode(tab.path, "UTF-8")
                        File(dir, "$safeName.autosave").writeText(tab.content)
                    } catch (_: Exception) {}
                }
                // Remove autosave files for tabs that are now clean (saved or closed)
                val activePaths = tabs.filter { it.path.startsWith("/") }
                    .map { java.net.URLEncoder.encode(it.path, "UTF-8") + ".autosave" }.toSet()
                dir.listFiles()?.forEach { f -> if (f.name !in activePaths) f.delete() }
            }
        }
    }

    // ── Autosave restore: offer recovery dialog on first open if stale saves exist ──
    var showAutosaveRestoreDialog by remember { mutableStateOf(false) }
    // Autosaves that were REFUSED (looked like a slice) stay on disk untouched. They are offered
    // here as separate read-only files so the owner can recover by hand instead of losing them.
    var keptAutosaves by remember { mutableStateOf<List<File>>(emptyList()) }
    var autosaveFiles by remember { mutableStateOf<List<File>>(emptyList()) }

    LaunchedEffect(projectId) {
        val dir = autosaveDir ?: return@LaunchedEffect
        delay(1_500L) // let normal session restore settle first
        // P37-CORRUPTION-FIX: Delete old basename-based autosave files that
        // can't be matched to the correct file by full path. New format
        // starts with %2F (URL-encoded /). Old format was just the basename.
        withContext(Dispatchers.IO) {
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".autosave") && !f.name.startsWith("%2F")) {
                    f.delete()
                }
            }
        }
        val stale = withContext(Dispatchers.IO) {
            dir.listFiles()?.filter { it.name.endsWith(".autosave") } ?: emptyList()
        }
        if (stale.isNotEmpty()) {
            autosaveFiles = stale
            showAutosaveRestoreDialog = true
        }
    }

    if (showAutosaveRestoreDialog && autosaveFiles.isNotEmpty()) {
        key(orientation) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = {
                    // TB01 (P1): dismiss no longer DELETES the autosave files — they may
                    // be the only copy of unsaved edits; deleting them on a stray tap was
                    // backup destruction by accident. They re-list on next launch; the
                    // explicit Discard button remains the only destructive path.
                    showAutosaveRestoreDialog = false
                },
                title = { androidx.compose.material3.Text("Restore unsaved edits?") },
                text = {
                    Column {
                        androidx.compose.material3.Text(
                            "${autosaveFiles.size} file(s) have unsaved edits from the last session:",
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        autosaveFiles.forEach { f ->
                            androidx.compose.material3.Text(
                                "• ${try { java.net.URLDecoder.decode(f.name.removeSuffix(".autosave"), "UTF-8") } catch (_: Exception) { f.name.removeSuffix(".autosave") }}",
                                fontSize = 12.sp,
                                color = Color(0xFF89B4FA)
                            )
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.Button(onClick = {
                        showAutosaveRestoreDialog = false
                        // TB01 (P1): the old compare matched an ENCODED FULL PATH against
                        // File(tab.path).name — never equal — so nothing restored, the
                        // backup was deleted anyway, and the toast said "Edits restored ✓".
                        // Now: decode, match by full path, delete ONLY verified restores,
                        // keep backups for files not open or failed, report typed counts.
                        val (restoredCount, noTabCount, failedCount) = restoreAutosaveFiles(autosaveFiles, tabs)
                        // Anything still on disk was refused or not applied. Never delete it: it may
                        // be the only copy, and a refusal is a judgement, not proof of uselessness.
                        keptAutosaves = autosaveFiles.filter { it.exists() }
                        if (keptAutosaves.isNotEmpty()) {
                            com.codespace.ide.diagnostics.AppOutputLog.log(
                                "[guard] " + keptAutosaves.size + " unsaved copy(ies) kept but not " +
                                    "applied (they look like part of the file)", "warn",
                            )
                        }
                        autosaveFiles = emptyList()
                        val outcome = buildString {
                            append("Restored $restoredCount file(s)")
                            if (noTabCount > 0) append("; $noTabCount kept (file not open this session)")
                            if (failedCount > 0) append("; $failedCount kept (restore failed)")
                        }
                        NotificationStore.add(
                            "Autosave restore", outcome,
                            if (failedCount > 0) NotificationStore.Severity.ERROR
                            else if (noTabCount > 0) NotificationStore.Severity.WARNING
                            else NotificationStore.Severity.SUCCESS,
                            NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.LOW)
                    }) { androidx.compose.material3.Text("Restore") }
                },
                dismissButton = {
                    androidx.compose.foundation.layout.Row {
                        androidx.compose.material3.TextButton(onClick = {
                            showAutosaveRestoreDialog = false
                            autosaveFiles.forEach { it.delete() }
                            autosaveFiles = emptyList()
                        }) { androidx.compose.material3.Text("Discard") }
                        androidx.compose.material3.TextButton(onClick = {
                            // Recover by hand: open every kept copy as its OWN read-only file, so a
                            // refused autosave is never a dead end and never touches the real file.
                            showAutosaveRestoreDialog = false
                            val kept = autosaveFiles.filter { it.exists() }
                            kept.forEach { f ->
                                val label = try {
                                    java.net.URLDecoder.decode(f.name.removeSuffix(".autosave"), "UTF-8")
                                } catch (_: Exception) { f.name.removeSuffix(".autosave") }
                                val content = try { f.readText() } catch (_: Exception) { "" }
                                val copy = EditorTab(
                                    id = f.absolutePath + "::unsaved-copy",
                                    path = f.absolutePath,
                                    name = java.io.File(label).name + " (unsaved copy)",
                                    content = content,
                                    language = detectLanguage(java.io.File(label).name),
                                    readOnly = true,
                                    previewNote = "An unsaved copy of " + java.io.File(label).name +
                                        " was kept but not applied: it looks like part of the file.",
                                )
                                if (tabs.none { it.id == copy.id }) tabs.add(copy)
                            }
                            if (kept.isNotEmpty()) activeId = kept.first().absolutePath + "::unsaved-copy"
                            keptAutosaves = emptyList()
                            autosaveFiles = emptyList()
                        }) { androidx.compose.material3.Text("Open kept copies") }
                    }
                },
            )
        }
    }

    // No sample tabs — editor starts empty, waiting for Explorer

    Column(Modifier.fillMaxSize()) {
        // One line, with a way forward, when the restore guard held files back.
        if (restoreSkippedFiles.isNotEmpty()) {
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .background(Color(0x33332B1A), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Text(
                    "VN Code closed unexpectedly while " +
                        java.io.File(restoreSkippedFiles.first()).name +
                        " was open; it was not reopened",
                    color = Color(0xFFE8C07D),
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                androidx.compose.material3.TextButton(onClick = {
                    val toOpen = restoreSkippedFiles.toList()
                    restoreSkippedFiles = emptyList()
                    toOpen.forEach { path ->
                        val file = java.io.File(path)
                        if (!file.exists()) return@forEach
                        val text = loadFileContent(path)
                        val guarded = openDecision(guardContext, text, fontSize, wrap = false)
                        tabs.add(
                            EditorTab(
                                id = path,
                                path = path,
                                name = file.name,
                                content = guarded?.content ?: text,
                                language = detectLanguage(file.name),
                                readOnly = guarded != null,
                                previewNote = guarded?.note,
                                previewPageLines = guarded?.shownLines ?: 0,
                                previewTotalLines = guarded?.totalLines ?: 0,
                            ),
                        )
                        activeId = path
                    }
                }) {
                    androidx.compose.material3.Text("Reopen", color = Color(0xFF7FB2E5), fontSize = 11.sp)
                }
            }
        }
        // SPLIT-RELOCATE (2026-09-12): the toggle now lives in the SHELL's editor
        // toolbar (ProjectShellScreen) and flips the global SplitViewStore directly.
        // This effect keeps the ACTIVE view consistent no matter where the toggle was
        // tapped: (a) a split created for the active primary tab auto-focuses the new
        // view; (b) if the ACTIVE view is a split that was removed, fall back to its
        // primary tab (the old inline strip handler did both).
        LaunchedEffect(com.codespace.ide.editor.SplitViewStore.views.size) {
            // PERSIST-A: skip exactly once when the size change came from disk-restore.
            if (suppressSplitFocus) {
                suppressSplitFocus = false
                return@LaunchedEffect
            }
            val currentTab = resolveActiveTab(activeId, tabs)
            if (currentTab != null) {
                if (activeId == currentTab.id) {
                    // PAD-2: focus the MOST RECENTLY created split view for this path
                    com.codespace.ide.editor.SplitViewStore.latestIdFor(currentTab.path)?.let { activeId = it }
                }
            } else {
                val removedPath = com.codespace.ide.editor.SplitViewStore.pathOf(activeId)
                if (removedPath != null) {
                    val primary = tabs.firstOrNull { it.path == removedPath }
                    activeId = primary?.id ?: tabs.firstOrNull()?.id ?: activeId
                }
            }
        }

        // Tab bar — the SINGLE surviving strip (shell's 35dp mirror strip removed
        // 2026-09-11; its long-press context menu was ported HERE, and its themed
        // colors are passed down via tabColors so this strip keeps the removed
        // strip's active-tab look).
        if (tabs.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .background(tabColors.barBg)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.Bottom,
            ) {
                var tabContextMenuFor by remember { mutableStateOf<String?>(null) }
                tabs.forEach { tab ->
                    val isActive = tab.id == activeId
                    Box {
                        Column(
                            Modifier
                                .combinedClickable(
                                    onClick = { activeId = tab.id },
                                    onLongClick = { tabContextMenuFor = tab.id },
                                )
                                .background(if (isActive) tabColors.activeBg else tabColors.inactiveBg)
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    (if (tab.isDirty) "● " else "") + tab.name,
                                    fontSize = 11.sp,
                                    color = if (isActive) tabColors.text else tabColors.textInactive,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 120.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                // PAD-1: per-view scroll-lock padlock (genuine codicon)
                                com.codespace.ide.ui.panes.EditorViewLockIcon(
                                    viewKey = tab.id,
                                    activeTint = tabColors.activeIndicator,
                                    inactiveTint = tabColors.textInactive,
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Close",
                                    tint = tabColors.textInactive,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clickable {
                                            // TB03 (P1): close requests route through the dirty-close
                                            // gate (dialog for dirty tabs; direct close otherwise).
                                            requestCloseTabs(listOf(tab))
                                        },
                                )
                            }
                            if (isActive) Box(Modifier.fillMaxWidth().height(1.dp).background(tabColors.activeIndicator))
                        }
                        // Long-press context menu — ported from the removed shell strip
                        // (Close Others/All/Saved/Copy Path lived ONLY there). This version
                        // operates on the AUTHORITATIVE tab list (the shell version mutated
                        // the mirror, whose entries the pane's next sync resurrected).
                        androidx.compose.material3.DropdownMenu(
                            expanded = tabContextMenuFor == tab.id,
                            onDismissRequest = { tabContextMenuFor = null },
                        ) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Close", fontSize = 13.sp) },
                                onClick = {
                                    requestCloseTabs(listOf(tab))
                                    tabContextMenuFor = null
                                },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Close Others", fontSize = 13.sp) },
                                onClick = {
                                    requestCloseTabs(tabs.toList().filter { it.id != tab.id })
                                    activeId = tab.id
                                    tabContextMenuFor = null
                                },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Close All", fontSize = 13.sp) },
                                onClick = {
                                    requestCloseTabs(tabs.toList())
                                    tabContextMenuFor = null
                                },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Close Saved", fontSize = 13.sp) },
                                onClick = {
                                    tabs.toList().filter { !it.isDirty }.forEach { saved ->
                                        closeEditorTabInternal(context, saved, tabs, activeIdState, lspOpenedFiles)
                                    }
                                    tabContextMenuFor = null
                                },
                            )
                            androidx.compose.material3.HorizontalDivider()
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Copy Path", fontSize = 13.sp) },
                                onClick = {
                                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("path", tab.path))
                                    Toast.makeText(context, "Path copied", Toast.LENGTH_SHORT).show()
                                    tabContextMenuFor = null
                                },
                            )
                        }
                    }
                    Box(Modifier.width(1.dp).height(28.dp).background(tabColors.divider))
                }
                // SPLIT-VIEW tab entries (tab-based split, 2026-09-11): live-synced
                // second views of an open file, rendered right after the real tabs.
                // "⫽" prefix marks them; dirty state mirrors the shared buffer.
                com.codespace.ide.editor.SplitViewStore.views.forEach { sv ->
                    val isActive = sv.id == activeId
                    val primary = tabs.firstOrNull { it.path == sv.path }
                    Box {
                        Column(
                            Modifier
                                .combinedClickable(
                                    onClick = { activeId = sv.id },
                                    onLongClick = { tabContextMenuFor = sv.id },
                                )
                                .background(if (isActive) tabColors.activeBg else tabColors.inactiveBg)
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    // PAD-2: number siblings beyond the first ("⫽ f 2", "⫽ f 3", "⫽ f 4")
                                    (if (primary?.isDirty == true) "● " else "") + "⫽ " + (primary?.name ?: "…") +
                                        com.codespace.ide.editor.SplitViewStore.viewNumber(sv.id).let { n -> if (n > 1) " $n" else "" },
                                    fontSize = 11.sp,
                                    color = if (isActive) tabColors.text else tabColors.textInactive,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 120.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                // PAD-1: per-view scroll-lock padlock (genuine codicon)
                                com.codespace.ide.ui.panes.EditorViewLockIcon(
                                    viewKey = sv.id,
                                    activeTint = tabColors.activeIndicator,
                                    inactiveTint = tabColors.textInactive,
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Close Split View",
                                    tint = tabColors.textInactive,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clickable {
                                            com.codespace.ide.editor.SplitViewStore.removeById(sv.id)
                                            if (activeId == sv.id) activeId = primary?.id
                                        },
                                )
                            }
                            if (isActive) Box(Modifier.fillMaxWidth().height(1.dp).background(tabColors.activeIndicator))
                        }
                        androidx.compose.material3.DropdownMenu(
                            expanded = tabContextMenuFor == sv.id,
                            onDismissRequest = { tabContextMenuFor = null },
                        ) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Close Split View", fontSize = 13.sp) },
                                onClick = {
                                    com.codespace.ide.editor.SplitViewStore.removeById(sv.id)
                                    if (activeId == sv.id) activeId = primary?.id
                                    tabContextMenuFor = null
                                },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Copy Path", fontSize = 13.sp) },
                                onClick = {
                                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("path", sv.path))
                                    Toast.makeText(context, "Path copied", Toast.LENGTH_SHORT).show()
                                    tabContextMenuFor = null
                                },
                            )
                        }
                    }
                    Box(Modifier.width(1.dp).height(28.dp).background(tabColors.divider))
                }
                // SPLIT-RELOCATE (2026-09-12): the split toggle IconButton MOVED OUT of this
                // scrolling strip (it drifted with tab content, and the user wants it back
                // at the fixed editor toolbar) - it now lives in ProjectShellScreen's
                // editor toolbar row. It flips the GLOBAL SplitViewStore directly; the
                // LaunchedEffect near this strip focuses the created view and falls back
                // to the primary tab on removal.
                // Split view button
                IconButton(onClick = {
                    findReplaceOpen = !findReplaceOpen
                    onFindBarOpenChanged?.invoke(findReplaceOpen)
                }, modifier = Modifier.size(35.dp)) {
                    Icon(
                        androidx.compose.material.icons.Icons.Default.FindReplace,
                        contentDescription = "Find & Replace",
                        tint = if (findReplaceOpen) androidx.compose.ui.graphics.Color(0xFF007ACC)
                               else androidx.compose.ui.graphics.Color(0xFF858585),
                        modifier = Modifier.size(18.dp),
                    )
                }
                // P20-A: Git Blame toggle
                IconButton(onClick = { showBlame = !showBlame }, modifier = Modifier.size(35.dp)) {
                    Icon(
                        androidx.compose.material.icons.Icons.Default.Info,
                        contentDescription = "Git Blame",
                        tint = if (showBlame) androidx.compose.ui.graphics.Color(0xFF007ACC)
                               else androidx.compose.ui.graphics.Color(0xFF858585),
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = { goToLineOpen = !goToLineOpen }, modifier = Modifier.size(35.dp)) {
                    Icon(
                        androidx.compose.material.icons.Icons.Default.KeyboardArrowDown,
                        contentDescription = "Go to Line",
                        tint = if (goToLineOpen) androidx.compose.ui.graphics.Color(0xFF007ACC)
                               else androidx.compose.ui.graphics.Color(0xFF858585),
                        modifier = Modifier.size(18.dp),
                    )
                }
                // P22-E: Format Document button (built-in regex formatter)
                IconButton(
                    // BATCH4-P1b: shared with the Ctrl+Shift+I chord — same function.
                    onClick = { runFormatDocument() },
                    modifier = Modifier.size(35.dp)
                ) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        if (formatting) {
                            CircularProgressIndicator(color = androidx.compose.ui.graphics.Color(0xFF007ACC), modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                Icons.Default.Functions,
                                contentDescription = "Format Document",
                                tint = androidx.compose.ui.graphics.Color(0xFF858585),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        // P37-3: tiny "regex" label under the icon
                        Text("regex", fontSize = 6.sp, color = Color(0xFF858585))
                    }
                }
                // P22-G: LSP Hover toggle
                IconButton(onClick = { showLspHover = !showLspHover }, modifier = Modifier.size(35.dp)) {
                    Text(
                        text = "?",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (showLspHover) Color(0xFF007ACC) else TabTextInactive,
                    )
                }
                // P25-LSP: Format document button — calls LSP formatting when available
                IconButton(
                    onClick = {
                        val tab = resolveActiveTab(activeId, tabs)
                        if (tab != null && LspManager.isServerRunning(tab.language)) {
                            val uri = LspManager.fileUriFromHostPath(context, tab.path)
                            if (uri != null) {
                                val edits = try { LspManager.getFormatting(tab.language, uri) } catch (_: Exception) { null }
                                if (edits != null && edits.length() > 0) {
                                    val newContent = applyTextEdits(tab.content, edits)
                                    if (newContent != tab.content) {
                                        val idx = tabs.indexOfFirst { it.id == tab.id }
                                        if (tab.path.startsWith("/") && writeTabToDisk(tab.path, newContent)) {
                                            // G09 (P4b): typed write — verified persistence.
                                            if (idx >= 0) tabs[idx] = tab.copy(content = newContent, isDirty = false)
                                            FileCache.invalidate(tab.path)
                                            if (tab.path in diskWriteFailedPaths.value) diskWriteFailedPaths.value -= tab.path
                                        } else {
                                            // G09: write FAILED — keep buffer dirty, announce honestly.
                                            if (idx >= 0) tabs[idx] = tab.copy(content = newContent, isDirty = true)
                                            if (tab.path !in diskWriteFailedPaths.value) diskWriteFailedPaths.value += tab.path
                                            NotificationStore.add("Format saved?", "Formatted but the DISK WRITE FAILED for ${tab.name} — changes kept in editor (dirty)", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.NORMAL)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.size(35.dp)
                ) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text(
                            text = "{}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = run {
                                val t = resolveActiveTab(activeId, tabs)
                                if (t != null && LspManager.isServerRunning(t.language)) Color(0xFF4EC9B0) else TabTextInactive
                            },
                        )
                        // P37-3: tiny LSP/regex label under the icon
                        val t = resolveActiveTab(activeId, tabs)
                        Text(
                            if (t != null && LspManager.isServerRunning(t.language)) "LSP" else "",
                            fontSize = 7.sp,
                            color = Color(0xFF4EC9B0),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                // Phase R: Format Selection — formats the selected text range
                IconButton(
                    onClick = { formatSelectionTrigger++ },
                    modifier = Modifier.size(35.dp)
                ) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text(
                            text = "[|]",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = TabTextInactive,
                        )
                        Text("sel", fontSize = 6.sp, color = Color(0xFF858585))
                    }
                }
                // P2-9 Bookmarks panel toggle
                IconButton(onClick = { showBookmarkPanel = !showBookmarkPanel }, modifier = Modifier.size(35.dp)) {
                    Text(
                        text = "◆",
                        fontSize = 14.sp,
                        color = if (showBookmarkPanel) Color(0xFF61AFEF) else TabTextInactive,
                    )
                }
                // PAD-1: relocated controls from the removed shell toolbar row (zoom,
                // wrap, inlay, nav back/forward) — everything scrolls with the strip (D1).
                com.codespace.ide.ui.panes.EditorStripQuickActions(
                    fontSize = fontSize,
                    onFontSizeChange = { fs -> onFontSizeChange?.invoke(fs) },
                    wordWrap = wordWrap,
                    showInlayHints = showInlayHints,
                    navCanGoBack = navCanGoBack,
                    navCanGoForward = navCanGoForward,
                    onNavBack = onNavBack,
                    onNavForward = onNavForward,
                    separatorColor = tabColors.divider,
                )
            }
            HorizontalDivider(color = DividerColor)
        }

        // P2-9 Bookmark panel — dropdown list of all bookmarks across open files
        if (showBookmarkPanel) {
            val allBookmarks = fileBookmarks.flatMap { (filePath, lines) ->
                lines.sorted().map { line -> Pair(filePath, line) }
            }.sortedWith(compareBy({ it.first }, { it.second }))

            if (allBookmarks.isEmpty()) {
                androidx.compose.material3.Surface(
                    modifier = Modifier.fillMaxWidth().height(36.dp),
                    tonalElevation = 2.dp,
                ) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                        Text("No bookmarks — tap ◆ in the gutter to add one", fontSize = 12.sp, color = TabTextInactive)
                    }
                }
            } else {
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp)
                        .background(Color(0xFF252526)),
                ) {
                    items(allBookmarks) { (filePath, lineIdx) ->
                        val fileName = java.io.File(filePath).name
                        val lineContent = try {
                            java.io.File(filePath).readLines().getOrElse(lineIdx) { "" }.trim()
                        } catch (_: Exception) { "" }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    // TB08 (P4d): identity match — a bookmark
                                    // recorded under a different spelling still
                                    // resolves to the open tab instead of no-op.
                                    val tab = tabs.firstOrNull {
                                        com.codespace.ide.util.CanonicalPaths.sameFileIdentity(it.path, filePath)
                                    }
                                    if (tab != null) activeId = tab.id
                                    showBookmarkPanel = false
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("◆", color = Color(0xFF61AFEF), fontSize = 12.sp)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("$fileName : ${lineIdx + 1}", fontSize = 11.sp, color = Color(0xFF61AFEF), fontWeight = FontWeight.Bold)
                                if (lineContent.isNotBlank()) {
                                    Text(lineContent, fontSize = 11.sp, color = TabTextInactive, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        HorizontalDivider(color = DividerColor, thickness = 0.5.dp)
                    }
                }
            }
        }

        val active = resolveActiveTab(activeId, tabs) ?: tabs.firstOrNull()
        // 2026-11-05 (device finding #16): the shell's Edit menu holds no editor reference, so it
        // asks here. EditorUndoHost does the stack maths and the snapshot carries the selection;
        // this only applies the result: the tab content (CodeEditor picks it up through its
        // existing LaunchedEffect(content)) and the file on disk. Registered by the TAB HOST and
        // not by CodeEditor, whose composable is at the JVM 64KB method ceiling (CI 3552).
        val undoApplyLatest = rememberUpdatedState<(Boolean) -> Boolean> { redo ->
            val tab = active
            if (tab == null) {
                false
            } else {
                // UNDO-CARET (2026-11-05): the snapshot carries the caret the editor last reported.
                // It used to be TextRange.Zero, so every menu undo jumped to offset 0 while
                // EditorUndoHost promised the selection travelled with the snapshot.
                val remembered = com.codespace.ide.editor.EditorSelectionMemory.selectionFor(tab.path)
                val caret = if (remembered == null) {
                    androidx.compose.ui.text.TextRange.Zero
                } else {
                    val c = com.codespace.ide.editor.EditorSelectionMemory.clamp(remembered, tab.content.length)
                    androidx.compose.ui.text.TextRange(c.start, c.end)
                }
                val snap = com.codespace.ide.editor.undo.SnapshotUndoManager.TextSnapshot(
                    text = tab.content,
                    selection = caret,
                    extraCursors = emptyList(),
                )
                val next = com.codespace.ide.editor.EditorUndoHost.step(redo, tab.path, snap)
                if (next == null) {
                    false
                } else {
                    // The editor can only receive text, so the snapshot's selection is left for its
                    // next content sync to consume.
                    com.codespace.ide.editor.EditorSelectionMemory.requestRestore(
                        tab.path, next.selection.start, next.selection.end)
                    val idx = tabs.indexOfFirst { it.id == tab.id }
                    if (idx >= 0) tabs[idx] = tabs[idx].copy(content = next.text, isDirty = true)
                    if (tab.path.startsWith("/")) writeTabToDisk(tab.path, next.text)
                    true
                }
            }
        }
        DisposableEffect(Unit) {
            val undoFn: (Boolean) -> Boolean = { redo -> undoApplyLatest.value(redo) }
            com.codespace.ide.editor.EditorUndoBus.register(undoFn)
            onDispose { com.codespace.ide.editor.EditorUndoBus.unregister(undoFn) }
        }
        val lspSquiggles = active?.let { com.codespace.ide.editor.PerFileStateStore.stateFor(it.path).squiggles }
            ?: emptyList()
        // VS Code pattern: read THIS model's markers synchronously; cache pulls only update its store.
        LaunchedEffect(active?.id, active?.path, active?.language) {
            // No intermediate pane-wide diagnostics list and no persisted transient highlight restore.
            val snap = active ?: return@LaunchedEffect
            val stored = com.codespace.ide.editor.PerFileStateStore.stateFor(snap.path)
            fileBookmarks[snap.path] = stored.bookmarks
            val snapLang = snap.language ?: return@LaunchedEffect
            try {
                if (com.codespace.ide.lsp.LspManager.isSupported(snapLang)) {
                    val uri = com.codespace.ide.lsp.LspManager.fileUriFromHostPath(context, snap.path)
                    val diags = if (uri != null) com.codespace.ide.lsp.LspManager.getDiagnostics(snapLang, uri) else null
                    if (uri != null && diags != null &&
                        com.codespace.ide.lsp.LspManager.getServerGeneration(snapLang) > 0) {
                        val restored = lspDiagnosticsToLintErrors(diags, snap.content)
                        com.codespace.ide.editor.PerFileStateStore.setSquiggles(snap.path, restored)
                    }
                }
            } catch (_: Exception) { }
        }

        // TEST-70-FIX: Watch master LSP toggle — restart server when re-enabled
        LaunchedEffect(ProjectSettingsStore.lspEnabled.value) {
            if (ProjectSettingsStore.lspEnabled.value && active != null) {
                val snap = active
                if (LspManager.isSupported(snap.language) && projectRootPath != null) {
                    if (!LspManager.isServerRunning(snap.language)) {
                        AppOutputLog.log("[LSP] Master toggle re-enabled — restarting ${snap.language.displayName} server", "lsp")
                        val uri = LspManager.fileUriFromHostPath(context, snap.path)
                        val started = withContext(Dispatchers.IO) {
                            LspManager.startServer(context, snap.language, projectRootPath, projectId)
                        }
                        if (started && uri != null) {
                            delay(300)
                            val accepted = LspManager.didOpen(snap.language, uri, LspManager.languageId(snap.language), snap.content, LspManager.nextDocumentVersion(uri), previewTab = snap.readOnly)  // FIX-B: monotonic version
                            if (accepted) lspOpenedFiles[snap.path] = true  // LS02: mark only on an accepted send
                        }
                    }
                }
            }
        }
        // LS13 (P4b): diagnosticsSource (pylsp/pyright) and typescriptVersion (TS5/TS7)
        // applied only on the NEXT startServer — a running server kept its old identity
        // until it idled or died. Changing the setting now restarts the affected server
        // immediately; the recoverySignal collect above re-sends didOpen for open tabs
        // when the replacement reaches READY.
        val lastAppliedDiagSource = remember { mutableStateOf(ProjectSettingsStore.diagnosticsSource.value) }
        LaunchedEffect(ProjectSettingsStore.diagnosticsSource.value) {
            val current = ProjectSettingsStore.diagnosticsSource.value
            if (current == lastAppliedDiagSource.value) return@LaunchedEffect  // initial fire — no change
            lastAppliedDiagSource.value = current
            if (!ProjectSettingsStore.lspEnabled.value) return@LaunchedEffect
            val pyLang = com.codespace.ide.domain.Language.PYTHON
            if (LspManager.isServerRunning(pyLang)) {
                AppOutputLog.log("[LSP] diagnosticsSource changed — restarting Python server with the new source", "lsp")
                LspManager.stopServerAsync(pyLang, "diagnosticsSource-change")
                if (projectRootPath != null) {
                    withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                        LspManager.startServer(context, pyLang, projectRootPath, projectId)
                    }
                }
            }
        }
        val lastAppliedTsVersion = remember { mutableStateOf(ProjectSettingsStore.typescriptVersion.value) }
        LaunchedEffect(ProjectSettingsStore.typescriptVersion.value) {
            val current = ProjectSettingsStore.typescriptVersion.value
            if (current == lastAppliedTsVersion.value) return@LaunchedEffect  // initial fire — no change
            lastAppliedTsVersion.value = current
            if (!ProjectSettingsStore.lspEnabled.value) return@LaunchedEffect
            for (lang in listOf(com.codespace.ide.domain.Language.TYPESCRIPT, com.codespace.ide.domain.Language.JAVASCRIPT)) {
                if (!LspManager.isServerRunning(lang)) continue
                AppOutputLog.log("[LSP] typescriptVersion changed — restarting ${lang.displayName} server with the new version", "lsp")
                LspManager.stopServerAsync(lang, "typescriptVersion-change")
                if (projectRootPath != null) {
                    withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                        LspManager.startServer(context, lang, projectRootPath, projectId)
                    }
                }
            }
        }

        // P22-G / LSP-FIX: Split into two effects.
        // Effect A: keyed on (id, language) ONLY — starts the server and sends didOpen.
        // NOT keyed on content: prevents keystroke-triggered recomposition from cancelling
        // a long-running startServer() call mid-execution (install can take 10-120s).
        LaunchedEffect(active?.id, active?.language) {
            val snap = active ?: return@LaunchedEffect
            // BUG-7 FIX: Show informational note for unsupported languages instead of silent no-op
            if (!LspManager.isSupported(snap.language)) {
                // LS12 (P4b): the old comment claimed JSON/XML/Markdown/Shell have no
                // server — but configs INCLUDE JSON, HTML and CSS servers; the drift
                // misled triage. Support is decided by configs alone, not this list.
                // Language has no LSP server configured — keyword-only completion is used.
                AppOutputLog.log("[LSP] No LSP server configured for ${snap.language.displayName} — keyword completion only", "lsp")
                return@LaunchedEffect
            }
            if (projectRootPath == null) {
                AppOutputLog.log("[LSP] Effect-A: projectRootPath is null for ${snap.language.displayName} — projectId='$projectId' blank=${projectId.isNullOrBlank()} — file opened outside a project context", "lsp")
                com.codespace.ide.util.ProjectContextLogger.logContextLost(
                    context,
                    "Effect-A: projectRootPath is null for " + snap.language.displayName,
                    projectId,
                    filePath = snap.path,
                    language = snap.language.displayName,
                )
                return@LaunchedEffect
            }
            val uri = LspManager.fileUriFromHostPath(context, snap.path)
            android.util.Log.d("LspTrigger", "LSP Effect-A fired: path=${snap.path} lang=${snap.language} uri=$uri serverRunning=${LspManager.isServerRunning(snap.language)}")
            AppOutputLog.log("[LSP] Effect-A fired for ${snap.language.displayName}: ${snap.path.substringAfterLast('/')} — serverRunning=${LspManager.isServerRunning(snap.language)}", "lsp")
            if (uri == null) {
                android.util.Log.e("LspTrigger", "LSP Effect-A: uri is null for path=${snap.path} — file not in filesDir or rootfs bind-mount. LSP skipped.")
                AppOutputLog.log("[LSP] ERROR: Cannot map path to proot guest path — LSP skipped (${snap.path})", "lsp")
                lspStatusMessage = "LSP unavailable: file path not accessible inside Ubuntu rootfs (${snap.path})"
                return@LaunchedEffect
            }
            if (!LspManager.isServerRunning(snap.language)) {
                lspStatusMessage = "Starting ${snap.language.displayName} language server..."
                android.util.Log.d("LspTrigger", "LSP Effect-A: calling startServer for ${snap.language.displayName}")
                AppOutputLog.log("[LSP] Effect-A: starting ${snap.language.displayName} server for project $projectRootPath…", "lsp")
                // GUARD: Run install in NonCancellable context so that accidental
                // taps or tab switches during a long server install (10-120s)
                // do NOT cancel the coroutine and abort the download/extract.
                val lspStarted = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    LspManager.startServer(context, snap.language, projectRootPath, projectId)
                }
                android.util.Log.d("LspTrigger", "LSP Effect-A: startServer returned $lspStarted for ${snap.language.displayName}")
                AppOutputLog.log("[LSP] Effect-A: startServer returned $lspStarted for ${snap.language.displayName}", "lsp")
                lspStatusMessage = if (lspStarted) null
                else "LSP unavailable: ${snap.language.displayName} server failed to start. Check npm/pip in terminal."
            } else {
                AppOutputLog.log("[LSP] Effect-A: ${snap.language.displayName} server already running — skipping startServer", "lsp")
            }
            if (LspManager.isServerProcessAlive(snap.language)) {
                delay(300)
                if (lspOpenedFiles[snap.path] != true) {
                    android.util.Log.d("LspTrigger", "LSP Effect-A: sending didOpen for ${snap.path}")
                    AppOutputLog.log("[LSP] Effect-A: sending didOpen for ${snap.path.substringAfterLast('/')}", "lsp")
                    // LS02 (P4b): honor didOpen's Boolean. The old code marked the file
                    // OPENED no matter what — a server mid-initialize REJECTS didOpen,
                    // so the tab was stranded on a server instance that never saw it
                    // (no completions/diagnostics until a restart or tab re-key). Wait
                    // (bounded) for the other trigger's initialize, mark only on accept.
                    var accepted = false
                    var waitedMs = 0
                    while (!accepted && waitedMs < 30_000 && LspManager.isServerProcessAlive(snap.language)) {
                        accepted = LspManager.didOpen(snap.language, uri, LspManager.languageId(snap.language), snap.content, LspManager.nextDocumentVersion(uri), previewTab = snap.readOnly)  // FIX-B: monotonic version
                        if (!accepted) { delay(500); waitedMs += 500 }
                    }
                    if (accepted) {
                        lspOpenedFiles[snap.path] = true
                        AppOutputLog.log("[LSP] Effect-A: didOpen complete for ${snap.path.substringAfterLast('/')}", "lsp")
                    } else {
                        // Honest outcome — did NOT mark opened; next tab switch re-fires Effect-A.
                        AppOutputLog.log("[LSP] Effect-A: didOpen NOT accepted for ${snap.path.substringAfterLast('/')} within 30s (server died or still initializing) — not marking opened, will retry on next tab change", "lsp")
                    }
                }
            }
        }
        // Effect B: keyed on (id, content) — sends didChange on every edit.
        // PHASE-B/B3 (2026-09-06): debounce lowered 300ms -> 150ms. The completion
        // request fires at ~220ms after a keystroke (150ms debounce + 70ms show delay
        // in CompletionFetchEffect), so at 300ms the server could still hold PREVIOUS
        // content when a completion arrives — which previously forced the completion
        // provider to send its own redundant synchronous didChange (removed by B3).
        // At 150ms, Effect B now ALWAYS lands before the completion request, giving
        // the same freshness guarantee through the single regular channel. Still
        // coalesces rapid keystrokes (only the LAST content change per 150ms window
        // is sent), and sends strictly FEWER didChanges than the old force-sync-on-
        // every-completion behavior did.
        LaunchedEffect(active?.id, active?.content) {
            val snap = active ?: return@LaunchedEffect
            if (!LspManager.isSupported(snap.language)) return@LaunchedEffect
            if (!LspManager.isServerRunning(snap.language)) {
                // LS03 (P4b): idle auto-close (or a crash) stops the server while this
                // tab's keys never change, so Effect A never re-fires — typing silently
                // degraded to LOCAL-ONLY IntelliSense until a tab switch. The first
                // didChange that finds no server restarts it ON DEMAND, throttled to
                // one attempt per language per 15s so a broken install cannot loop.
                if (projectRootPath != null) {
                    val now = System.currentTimeMillis()
                    val lastAttempt = lspRestartLastAttempt[snap.language] ?: 0L
                    if (now - lastAttempt > 15_000) {
                        lspRestartLastAttempt[snap.language] = now
                        AppOutputLog.log("[LSP] No ${snap.language.displayName} server running (idle-closed or crashed) — restarting on demand", "lsp")
                        val restarted = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                            LspManager.startServer(context, snap.language, projectRootPath, projectId)
                        }
                        if (restarted) {
                            val reopenUri = LspManager.fileUriFromHostPath(context, snap.path)
                            if (reopenUri != null) {
                                val accepted = LspManager.didOpen(snap.language, reopenUri, LspManager.languageId(snap.language), snap.content, LspManager.nextDocumentVersion(reopenUri), previewTab = snap.readOnly)
                                if (accepted) lspOpenedFiles[snap.path] = true  // LS02: mark only on accept
                            }
                        }
                    }
                }
                return@LaunchedEffect
            }
            if (lspOpenedFiles[snap.path] != true) return@LaunchedEffect
            val uri = LspManager.fileUriFromHostPath(context, snap.path) ?: return@LaunchedEffect
            delay(150)  // PHASE-B/B3: MUST stay below completion debounce+delay (~220ms)
            // FIX-B (dot-completion bug): monotonic per-URI version — never goes backwards,
            // unlike the old clock-derived value which could interleave out-of-order.
            val version = LspManager.nextDocumentVersion(uri)
            withContext(Dispatchers.IO) {
                val sent = LspManager.didChange(snap.language, uri, snap.content, version)
                if (sent) {
                    lspLastEffectBVersion[uri] = version
                    lspLastEffectBContentLen[uri] = snap.content.length
                    AppOutputLog.log("[LSP-VERSION-DIAG] Effect-B sent: uri=" + uri + " version=" + version + " contentLen=" + snap.content.length, "lsp")
                } else {
                    // LS10: didChange failed (server dead or write lost) — do NOT record
                    // the version as sent; the server is analyzing stale content.
                    AppOutputLog.log("[LSP] Effect-B: didChange NOT accepted for ${snap.path.substringAfterLast('/')} — server content is stale, retrying on next edit", "lsp")
                }
            }
        }
        // GAP-9 FIX: Diagnostics subscription belongs in its own stable effect, NOT in the
        // hover effect that fires on every cursor move. Re-subscribing on every cursor move
        // was harmless but wasteful but could cause missed diagnostics if the handler
        // was replaced mid-delivery. Keyed on (id, language) so it re-subscribes only
        // when the file or language changes — exactly when a new uri is in scope.
        // SQUIGGLE-STALE-FIX (2026-09-10): liveTab mirrors `active` on every
        // recomposition so the diagnostics handler below can convert LSP positions
        // against the CURRENT content, not the content captured at file-open time.
        val liveTab by rememberUpdatedState(active)
        DisposableEffect(active?.id, active?.language) {
            val snap = active
            val snapLang = snap?.language
            var registered = false
            // BUG-B SPLIT-SAFE: this pane's OWN handler instance; hoisted so onDispose
            // can remove exactly ours without touching other split panes' handlers.
            var bugbHandlerRef: ((String, org.json.JSONArray) -> Unit)? = null
            if (snap != null && snapLang != null && LspManager.isSupported(snapLang)) {
                val uri = LspManager.fileUriFromHostPath(context, snap.path)
                if (uri != null) {
                    registered = true
            // SQUIGGLE-DIAG (2026-09-10): the 2026-09-10 stale-content fix did not
            // resolve on-device re-test (still no underline for `val number: String = 123`
            // in a .kt file). Rather than guess again, log EVERY decision point in this
            // handler so the next on-device run gives direct evidence of exactly where
            // it's failing: handler never firing at all (server sends no diagnostics —
            // plausible for kotlin-language-server on a file outside a real Gradle
            // project, since KLS's semantic/type-check pass needs a resolvable project
            // model and may only emit syntax-level diagnostics otherwise), the URI match
            // failing, the server-gen guard dropping it, or diags arriving but
            // lspDiagnosticsToLintErrors returning empty.
            AppOutputLog.log("[SQUIGGLE-DIAG] handler REGISTERED for uri=" + uri + " lang=" + snap.language.displayName, "lsp")
            // BUG-B SPLIT-SAFE: paired add/remove (each split pane keeps its own
            // handler; the old single-slot setHandler let pane B replace pane A).
            bugbHandlerRef = bugb@{ diagUri: String, diags: org.json.JSONArray ->
                AppOutputLog.log("[SQUIGGLE-DIAG] handler FIRED diagUri=" + diagUri + " diagCount=" + diags.length(), "lsp")
                // SQUIGGLE-STALE-FIX (2026-09-10): `snap` is captured once when the file
                // opens (content EMPTY for a newly created file), so snap.content is
                // STALE by the time diagnostics arrive after editing. Converting LSP
                // line/char positions against stale content produced wrong offsets and
                // coerceIn(1, 0) throws on empty content — squiggles NEVER rendered
                // while the Problems badge (separate path, no conversion) counted fine.
                // Read the live tab instead.
                val live = liveTab
                if (live == null || live.id != snap.id) {
                    AppOutputLog.log("[SQUIGGLE-DIAG] DROPPED — live tab mismatch (live=" + (live?.id ?: "null") + " snap=" + snap.id + ")", "lsp")
                    return@bugb
                }
                // Server-gen check at callback invocation time (handler survives server
                // restarts — must read CURRENT generation, not registration-time value).
                // Note: doc-version check doesn't apply to push-based diagnostics —
                // we don't know which document version the server computed these for.
                val gen = LspManager.getServerGeneration(live.language)
                if (gen == 0) {
                    AppOutputLog.log("[SQUIGGLE-DIAG] DROPPED — server generation is 0 (no healthy server) for " + live.language.displayName, "lsp")
                    return@bugb
                }
                // P33-INTELLISENSE: Normalize both URIs before comparing — server may
                // return %20 for spaces while our URI has raw spaces (or vice versa).
                val normDiag = LspManager.normalizeFileUri(diagUri)
                val normUri  = LspManager.normalizeFileUri(uri)
                // LS06 (P3b, PLAN A): the old BASENAME fallback ("diagFile == ourFile")
                // made two open tabs with the same filename receive each other's
                // diagnostics. Replaced by canonical identity on the resolved HOST
                // paths: URI -> host translation, then CanonicalPaths.sameFileIdentity
                // (handles prefix dialects and relative forms without the same-name
                // false match). Servers returning unmappable URIs now drop cleanly.
                val diagHostPath = LspManager.hostPathFromFileUri(context, diagUri)
                val canonicalMatch = diagHostPath != null &&
                    com.codespace.ide.util.CanonicalPaths.sameFileIdentity(diagHostPath, live.path)
                if (normDiag == normUri || canonicalMatch) {
                    val parsed = lspDiagnosticsToLintErrors(diags, live.content)
                    AppOutputLog.log("[SQUIGGLE-DIAG] MATCHED — parsed " + parsed.size + " lint error(s) from " + diags.length() + " raw diagnostic(s); raw=" + diags.toString().take(500), "lsp")
                    // PLAN A: persist under the CANONICAL identity so the ranges
                    // survive tab round-trips keyed to the right file.
                    com.codespace.ide.editor.PerFileStateStore.setSquiggles(live.path, parsed)
                } else {
                    AppOutputLog.log("[SQUIGGLE-DIAG] DROPPED — URI mismatch: diagUri=" + normDiag + " ourUri=" + normUri + " diagHost=" + diagHostPath + " tabPath=" + live.path, "lsp")
                }
                }
            }
                // CRASH FIX 2026-12-25 (bugreport 07-42-03, NPE at EditorPane.kt:2516).
                // This call used to sit OUTSIDE the `uri != null` branch and dereference
                // bugbHandlerRef with !!, but the handler is only assigned inside that branch.
                // A document the language server cannot address - workspaceGuestPath returns null
                // for a path outside the mapped workspace, which is exactly what a file the copilot
                // just created elsewhere gives - left the ref null and the !! threw a
                // NullPointerException inside a DisposableEffect. Because the editor restores the
                // last open tab, that turned into a crash on every launch, not one bad tap.
                // Codex's shape: a document the server cannot address is SKIPPED and logged; a
                // language-server feature is never allowed to take the app down.
                val handler = bugbHandlerRef
                if (handler != null) {
                    runCatching { LspManager.addDiagnosticsHandler(snap.language, handler) }
                        .onFailure {
                            registered = false
                            AppOutputLog.log(
                                "[SQUIGGLE-DIAG] handler registration FAILED for " + snap.path +
                                    " (" + (it.message ?: it::class.java.simpleName) + "); continuing without squiggles",
                                "lsp",
                            )
                        }
                } else {
                    AppOutputLog.log(
                        "[SQUIGGLE-DIAG] SKIPPED: the language server cannot address " + snap.path +
                            " (no guest path for it), so this document opens without squiggles",
                        "lsp",
                    )
                }
            }
            onDispose {
                // ZERO-TAB-LSP-FIX: without this unregister, the handler outlived its
                // tab and every server publish kept logging FIRED/DROPPED with NO editor
                // open at all — background LSP noise that never stops.
                // CRASH FIX 2026-12-25: same class of fault as the registration above. The null
                // check is on a captured var, so the ! is replaced by a read of the same value the
                // check saw: a tab that closes while the handler is being replaced cannot throw.
                val handler = bugbHandlerRef
                if (registered && snapLang != null && handler != null) {
                    AppOutputLog.log("[SQUIGGLE-DIAG] handler UNREGISTERED for " + snapLang.displayName + " (tab closed/switched)", "lsp")
                    runCatching { LspManager.removeDiagnosticsHandler(snapLang, handler) }
                }
            }
        }

        // P22-G: LSP hover on cursor position change (debounced)
        // P35 FIX: Guard against re-firing when cursor hasn't actually moved.
        // The LaunchedEffect re-fires on any TextFieldValue change (IME events, scroll,
        // auto-save reload) even when the cursor line/col haven't changed. The guard
        // tracks the last position queried and skips the LSP request if unchanged.
        // Phase X-5/X-8: Hover trigger — now fires on tap AND keyboard cursor move
        // (previously only fired on keyboard via onCursorChange). Stale-response protection
        // via hoverRequestGen ensures a slow hover from position A cannot overwrite position B.
        LaunchedEffect(lspCursorLine, lspCursorCol, showLspHover) {
            // IC10 (P4c): hover no longer REQUIRES an LSP server — with no server (or a
            // null LSP hover) it falls back to the curated doc table, so hovering works
            // in files/languages without a server instead of rendering nothing.
            if (showLspHover && active != null) {
                // Skip if this position was already queried — prevents idle spam
                if (lspCursorLine == lastHoverLine && lspCursorCol == lastHoverCol) return@LaunchedEffect
                delay(300)
                if (!LspManager.isServerRunning(active.language)) {
                    val snap = active
                    val fallbackWord = extractWordAtContent(snap.content, lspCursorLine, lspCursorCol)
                    lspHoverContent = fallbackWord?.let { w ->
                        com.codespace.ide.editor.hoverDocFor(w)?.let { doc -> w + ": " + doc }
                    }
                    return@LaunchedEffect
                }
                // Phase X-8: Increment generation for stale-response protection
                hoverRequestGen++
                val myGen = hoverRequestGen
                val myServerGen = LspManager.getServerGeneration(active.language)
                val myDocVersion = LspManager.getDocumentVersion(active.language, LspManager.fileUriFromHostPath(context, active.path) ?: "")
                lastHoverLine = lspCursorLine
                lastHoverCol = lspCursorCol
                val uri = LspManager.fileUriFromHostPath(context, active.path)
                if (uri != null) {
                    val hover = withContext(Dispatchers.IO) {
                        LspManager.getHover(active.language, uri, lspCursorLine, lspCursorCol)
                    }
                    // Phase X-8: Stale check — discard if a newer hover request was made
                    if (myGen != hoverRequestGen) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale request-gen for hover", "lsp")
                        return@LaunchedEffect
                    }
                    if (myServerGen != LspManager.getServerGeneration(active.language)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale generation for hover", "lsp")
                        return@LaunchedEffect
                    }
                    if (myDocVersion != LspManager.getDocumentVersion(active.language, uri)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale version for hover", "lsp")
                        return@LaunchedEffect
                    }
                    lspHoverContent = if (hover != null) parseHoverContent(hover) else {
                        // IC10 (P4c): server returned no hover — curated fallback
                        val snap = active
                        val fallbackWord = extractWordAtContent(snap.content, lspCursorLine, lspCursorCol)
                        fallbackWord?.let { w ->
                            com.codespace.ide.editor.hoverDocFor(w)?.let { doc -> w + ": " + doc }
                        }
                    }
                }
            }
        }

        // P2: hover-evaluate — evaluate the word under the cursor on the active
        // PAUSED debug session (DAP evaluate, hover context). Self-gates: stays
        // null when no session is paused or the adapter lacks supportsEvaluateForHovers.
        LaunchedEffect(lspCursorLine, lspCursorCol) {
            delay(350)
            val snap = active ?: return@LaunchedEffect
            val word = extractWordAtContent(snap.content, lspCursorLine, lspCursorCol)
            debugHoverValue = if (word == null) null else withContext(Dispatchers.IO) {
                com.codespace.ide.debug.UniversalDebugManager.evaluateOnActiveSession(word)
                    ?.let { v -> word + " = " + v }
            }
        }
        DisposableEffect(Unit) {
            val clearListener: (com.codespace.ide.debug.DebugSession) -> Unit = { s ->
                if (s.state == com.codespace.ide.debug.DebugState.STOPPED ||
                    s.state == com.codespace.ide.debug.DebugState.CRASHED ||
                    s.state == com.codespace.ide.debug.DebugState.FAILED ||
                    s.state == com.codespace.ide.debug.DebugState.ERROR
                ) {
                    debugHoverValue = null
                    // DEBUG-CRASH FIX (2026-09-10): clear the debug band the moment
                    // the session ends — a stale debugCurrentLine pointing at a file
                    // that is no longer open (or an empty editor) was a crash path.
                    debugCurrentLine = 0
                }
            }
            com.codespace.ide.debug.UniversalDebugManager.addOnSessionStateChangedListener(clearListener)
            onDispose {
                com.codespace.ide.debug.UniversalDebugManager.removeOnSessionStateChangedListener(clearListener)
            }
        }

        // P26-1: LSP Document Highlight — highlight all occurrences on cursor move (debounced)
        // P35 FIX: Same guard as hover — skip if position unchanged from last query.
        LaunchedEffect(lspCursorLine, lspCursorCol) {
            if (active != null && LspManager.isServerRunning(active.language)) {
                if (lspCursorLine == lastHighlightLine && lspCursorCol == lastHighlightCol) return@LaunchedEffect
                delay(400)
                lastHighlightLine = lspCursorLine
                lastHighlightCol = lspCursorCol
                val uri = LspManager.fileUriFromHostPath(context, active.path)
                if (uri != null) {
                    val myServerGen = LspManager.getServerGeneration(active.language)
                    val myDocVersion = LspManager.getDocumentVersion(active.language, uri)
                    val highlights = withContext(Dispatchers.IO) {
                        LspManager.getDocumentHighlight(active.language, uri, lspCursorLine, lspCursorCol)
                    }
                    if (myServerGen != LspManager.getServerGeneration(active.language)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale generation for document-highlight", "lsp")
                        return@LaunchedEffect
                    }
                    if (myDocVersion != LspManager.getDocumentVersion(active.language, uri)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale version for document-highlight", "lsp")
                        return@LaunchedEffect
                    }
                    if (highlights != null && highlights.length() > 0) {
                        val ranges = mutableListOf<Pair<Int, Int>>()
                        for (i in 0 until highlights.length()) {
                            val hl = highlights.optJSONObject(i) ?: continue
                            val range = hl.optJSONObject("range") ?: continue
                            val startLine = range.optJSONObject("start")?.optInt("line", -1) ?: -1
                            val endLine = range.optJSONObject("end")?.optInt("line", -1) ?: -1
                            if (startLine >= 0) ranges.add(startLine to endLine)
                        }
                        lspHighlightLines = ranges
                    } else {
                        lspHighlightLines = emptyList()
                    }
                }
            } else {
                lspHighlightLines = emptyList()
            }
        }

        // P35: Reset LSP query guards when switching files — ensures first cursor
        // position in a new file always gets queried even if it matches the last
        // position from the previous file (e.g. both open at line 0, col 0).
        // Phase X-11: File/tab isolation — clear ALL LSP UI results on switch.
        // Old completion/hover/signature results must not appear in the new document.
        // Stale async responses from previous document are discarded via generation counters.
        LaunchedEffect(active?.path) {
            lastHoverLine = -1
            lastHoverCol = -1
            lastHighlightLine = -1
            lastHighlightCol = -1
            // Phase X-11: Clear LSP UI state from previous document
            lspHoverContent = null
            hoverRequestGen++  // Invalidate any in-flight hover from previous file
            // Phase P: Publish lint diagnostics when switching to a tab
            if (active != null && active.path.isNotEmpty()) {
                DiagnosticPublisher.publishLintDiagnostics(active.path, active.content)
            }
        }

        // STALE-LSP-CLEAR (2026-09-19, audit F1): per-file LSP feature results (symbols,
        // folds, links, lenses, colors, inlay hints, semantic tokens, blame) live in plain
        // remember state, so they used to survive a tab switch and render the PREVIOUS
        // file's data on the new file — same class as the BUG-B squiggle fix. This guard
        // runs only when the active path actually CHANGES (a remembered previous path is
        // compared): content keystrokes never re-fire it, so the path+content-keyed
        // effects (semantic tokens, inlays, lenses) keep their data while typing. Split
        // views of the SAME file keep the path identical, so switching between them
        // never clears anything.
        LaunchedEffect(active?.path) {
            val prevFeaturePath = lastFeatureFilePath
            lastFeatureFilePath = active?.path
            if (prevFeaturePath != null && prevFeaturePath != active?.path) {
                lspDocumentSymbols = null
                lspFoldingRanges = emptyList()
                lspDocumentLinks = null
                lspCodeLenses = null
                lspDocumentColors = null
                lspInlayHints = null
                lspSemanticRanges = emptyList()
                blameData = null
            }
        }

        // P26-1: LSP Document Symbol — fetch outline structure on file open (debounced)
        LaunchedEffect(active?.path) {
            if (active != null && LspManager.isServerRunning(active.language)) {
                delay(500)
                val uri = LspManager.fileUriFromHostPath(context, active.path)
                if (uri != null) {
                    val myServerGen = LspManager.getServerGeneration(active.language)
                    val myDocVersion = LspManager.getDocumentVersion(active.language, uri)
                    val symbols = withContext(Dispatchers.IO) {
                        LspManager.getDocumentSymbol(active.language, uri)
                    }
                    if (myServerGen != LspManager.getServerGeneration(active.language)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale generation for document-symbol", "lsp")
                        return@LaunchedEffect
                    }
                    if (myDocVersion != LspManager.getDocumentVersion(active.language, uri)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale version for document-symbol", "lsp")
                        return@LaunchedEffect
                    }
                    lspDocumentSymbols = symbols
                    // P37-3fix: Share with OutlinePanel via cache to avoid duplicate request
                    DocumentSymbolCache.put(active.path, symbols)
                }
            } else {
                lspDocumentSymbols = null
            }
        }

        // P26-1: LSP Folding Range — fetch foldable regions on file open
        LaunchedEffect(active?.path) {
            if (active != null && LspManager.isServerRunning(active.language)) {
                delay(600)
                val uri = LspManager.fileUriFromHostPath(context, active.path)
                if (uri != null) {
                    val myServerGen = LspManager.getServerGeneration(active.language)
                    val myDocVersion = LspManager.getDocumentVersion(active.language, uri)
                    val ranges = withContext(Dispatchers.IO) {
                        LspManager.getFoldingRange(active.language, uri)
                    }
                    if (myServerGen != LspManager.getServerGeneration(active.language)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale generation for folding-range", "lsp")
                        return@LaunchedEffect
                    }
                    if (myDocVersion != LspManager.getDocumentVersion(active.language, uri)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale version for folding-range", "lsp")
                        return@LaunchedEffect
                    }
                    if (ranges != null && ranges.length() > 0) {
                        val foldRanges = mutableListOf<Pair<Int, Int>>()
                        for (i in 0 until ranges.length()) {
                            val r = ranges.optJSONObject(i) ?: continue
                            val startLine = r.optInt("startLine", -1)
                            val endLine = r.optInt("endLine", -1)
                            if (startLine >= 0 && endLine > startLine) foldRanges.add(startLine to endLine)
                        }
                        lspFoldingRanges = foldRanges
                    }
                }
            } else {
                // STALE-LSP-CLEAR: no server for this file's language (e.g. switched
                // from Kotlin to a .txt) — folds from the previous file must not survive.
                lspFoldingRanges = emptyList()
            }
        }

        // P26-1: LSP Code Lens — fetch inline annotations (ref count, run/test)
        // P41-T: Also generate synthetic test lenses for Run/Test CodeLens
        LaunchedEffect(active?.path, active?.content) {
            if (active != null) {
                // TG10 (2026-09-26): detectTestLenses used to rescan the FULL file on
                // every keystroke (per-content-change IO, no pause). Structural fix —
                // the same debounce pattern this pane already uses everywhere (the LSP
                // branch below waits 1200ms; hover 300ms; completion 150ms): detection
                // now waits 500ms after the last keystroke. No perf number is claimed —
                // per-keystroke rescans simply no longer exist.
                delay(500)
                // P41-T: Generate synthetic test lenses (works even without LSP server)
                var testLenses = withContext(Dispatchers.IO) {
                    // F1 (TG05 v2): annotation/framework-driven detection + TestId path strings.
                    com.codespace.ide.editor.TestLensDetector.detectTestLenses(active.content, active.language, active.path)
                }
                // TG01 (F2): a lens must never promise what its tap cannot do.
                // F5 (TG07p1): the capability bit is now honest per language —
                // Python/JS/TS debug lenses route through UniversalDebugManager;
                // every unsupported language keeps its debug lenses filtered out.
                if (!com.codespace.ide.testing.TestRunManager.supportsDebug(active.language)) {
                    val honest = org.json.JSONArray()
                    for (i in 0 until testLenses.length()) {
                        val lens = testLenses.optJSONObject(i)
                        val cmdName = lens?.optJSONObject("command")?.optString("command", "") ?: ""
                        if (lens != null && cmdName != "codespace.debugTest") honest.put(lens)
                    }
                    testLenses = honest
                }
                if (LspManager.isServerRunning(active.language)) {
                    // PHASE-B/B2 (2026-09-06): background-only feature — debounce raised
                    // 700 -> 1200ms so code lens waits longer while the user actively
                    // types (each keystroke restarts this effect); it is cosmetic and
                    // must not compete with completion/hover for server attention.
                    delay(1200)
                    val uri = LspManager.fileUriFromHostPath(context, active.path)
                    if (uri != null) {
                        val myServerGen = LspManager.getServerGeneration(active.language)
                        val myDocVersion = LspManager.getDocumentVersion(active.language, uri)
                        // PREVIEW ISOLATION (owner order 2026-11-07, item f): a preview's document
                        // was never sent to the server (didOpen refuses it), so lenses could only be
                        // resolved against page lines. Skip the fetch entirely and say nothing.
                        if (active.readOnly) return@LaunchedEffect
                        val lspLenses = withContext(Dispatchers.IO) {
                            LspManager.getCodeLens(active.language, uri)
                        }
                        // Two-level stale check for code lens
                        if (myServerGen != LspManager.getServerGeneration(active.language)) {
                            com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale generation for code-lens", "lsp")
                            return@LaunchedEffect
                        }
                        if (myDocVersion != LspManager.getDocumentVersion(active.language, uri)) {
                            com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale version for code-lens", "lsp")
                            return@LaunchedEffect
                        }
                        // Merge LSP lenses with synthetic test lenses.
                        // TG09 (2026-09-26): dedupe — an active server may return its
                        // OWN run/test codelenses, and appending synthetic ones
                        // unconditionally stacked DUPLICATE chips on the same line.
                        // A synthetic lens is skipped when the LSP set already covers
                        // its line.
                        val merged = org.json.JSONArray()
                        if (lspLenses != null) {
                            for (i in 0 until lspLenses.length()) {
                                merged.put(lspLenses.optJSONObject(i))
                            }
                        }
                        val lspLensLines = HashSet<Int>()
                        if (lspLenses != null) {
                            for (i in 0 until lspLenses.length()) {
                                val l = lspLenses.optJSONObject(i)
                                val line = l?.optJSONObject("range")?.optJSONObject("start")?.optInt("line", -1) ?: -1
                                if (line >= 0) lspLensLines.add(line)
                            }
                        }
                        for (i in 0 until testLenses.length()) {
                            val lens = testLenses.optJSONObject(i) ?: continue
                            val lensLine = lens.optJSONObject("range")?.optJSONObject("start")?.optInt("line", -1) ?: -1
                            if (lensLine >= 0 && lensLine in lspLensLines) continue
                            merged.put(lens)
                        }
                        lspCodeLenses = merged
                        // P41-K: Fetch document colors for inline swatches
                        val colors = withContext(Dispatchers.IO) {
                            LspManager.getDocumentColors(active.language, uri)
                        }
                        lspDocumentColors = colors
                    } else {
                        lspCodeLenses = testLenses
                        lspDocumentColors = null
                    }
                } else {
                    // No LSP server — still show test lenses
                    lspCodeLenses = testLenses
                    lspDocumentColors = null
                }
            } else {
                lspCodeLenses = null
                lspDocumentColors = null
            }
        }

        // P26-1: LSP Inlay Hints — fetch inline type/parameter hints
        LaunchedEffect(active?.path, active?.content) {
            if (active != null && LspManager.isServerRunning(active.language)) {
                // PHASE-B/B2 (2026-09-06): background-only feature — debounce raised
                // 800 -> 1200ms so inlay hints wait longer during active typing.
                delay(1200)
                val uri = LspManager.fileUriFromHostPath(context, active.path)
                if (uri != null) {
                    val myServerGen = LspManager.getServerGeneration(active.language)
                    val myDocVersion = LspManager.getDocumentVersion(active.language, uri)
                    val hints = withContext(Dispatchers.IO) {
                        LspManager.getInlayHints(active.language, uri)
                    }
                    if (myServerGen != LspManager.getServerGeneration(active.language)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale generation for inlay-hints", "lsp")
                        return@LaunchedEffect
                    }
                    if (myDocVersion != LspManager.getDocumentVersion(active.language, uri)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale version for inlay-hints", "lsp")
                        return@LaunchedEffect
                    }
                    lspInlayHints = hints
                }
            } else {
                lspInlayHints = null
            }
        }

        // P26-1: LSP Document Links — fetch clickable links in comments/strings
        LaunchedEffect(active?.path) {
            if (active != null && LspManager.isServerRunning(active.language)) {
                delay(500)
                val uri = LspManager.fileUriFromHostPath(context, active.path)
                if (uri != null) {
                    val myServerGen = LspManager.getServerGeneration(active.language)
                    val myDocVersion = LspManager.getDocumentVersion(active.language, uri)
                    val links = withContext(Dispatchers.IO) {
                        LspManager.getDocumentLinks(active.language, uri)
                    }
                    if (myServerGen != LspManager.getServerGeneration(active.language)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale generation for document-links", "lsp")
                        return@LaunchedEffect
                    }
                    if (myDocVersion != LspManager.getDocumentVersion(active.language, uri)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale version for document-links", "lsp")
                        return@LaunchedEffect
                    }
                    lspDocumentLinks = links
                }
            } else {
                lspDocumentLinks = null
            }
        }

        // P41-W: LSP Semantic Tokens — fetch server-provided syntax highlighting
        LaunchedEffect(active?.path, active?.content) {
            if (active != null && LspManager.isServerRunning(active.language)) {
                // PHASE-B/B2 (2026-09-06): background-only feature — debounce raised
                // 600 -> 1200ms so semantic tokens wait longer during active typing
                // (local highlighter covers the gap until server tokens land).
                delay(1200)
                val uri = LspManager.fileUriFromHostPath(context, active.path)
                if (uri != null) {
                    val myServerGen = LspManager.getServerGeneration(active.language)
                    val myDocVersion = LspManager.getDocumentVersion(active.language, uri)
                    val tokenData = withContext(Dispatchers.IO) {
                        LspManager.getSemanticTokens(active.language, uri)
                    }
                    if (myServerGen != LspManager.getServerGeneration(active.language)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale generation for semantic-tokens", "lsp")
                        return@LaunchedEffect
                    }
                    if (myDocVersion != LspManager.getDocumentVersion(active.language, uri)) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("LSP result discarded: stale version for semantic-tokens", "lsp")
                        return@LaunchedEffect
                    }
                    if (tokenData != null) {
                        // Extract legend from server capabilities
                        val caps = LspManager.getServerCapabilities(active.language)
                        val legend = caps?.optJSONObject("semanticTokensProvider")?.optJSONObject("legend")
                        lspSemanticRanges = SemanticTokensApplier.parse(tokenData, active.content, legend)
                    } else {
                        lspSemanticRanges = emptyList()
                    }
                } else {
                    lspSemanticRanges = emptyList()
                }
            } else {
                lspSemanticRanges = emptyList()
            }
        }

        // Sticky scroll — computed unconditionally (Compose rules of hooks)
        val stickyScope = remember(active?.content, scrollToLine) {
            if (scrollToLine <= 0 || active == null) null
            else {
                val lines = active.content.split("\n")
                val scopeKeywords = listOf("fun ", "class ", "object ", "interface ", "enum ", "@Composable", "if ", "when ", "for ", "while ", "struct ", "impl ", "fn ", "def ", "func ")
                (scrollToLine - 1 downTo 0)
                    .map { i -> lines.getOrNull(i)?.trim() }
                    .firstOrNull { line -> line != null && scopeKeywords.any { kw -> line!!.contains(kw) } }
            }
        }

        if (active != null) {
                // ── PRESERVED FROM OLD SPLIT BRANCH (2026-09-11): the blame fetch and the
                // LSP status banner previously lived ONLY inside the half-built split
                // render branch — in the normal path blameData was never fetched (the
                // Git Blame toggle was dead) and lspStatusMessage had no visible UI.
                // Extracted here so BOTH the primary tab and split views get them.
                // (Conflict detection needs no extraction: this branch has its own copy.)
                    // P20-A: Fetch git blame data
                    // PREVIEW ISOLATION (owner order 2026-11-07, item f): blame is keyed to REAL
                    // lines; a preview shows page lines, so the overlay would be a map of the wrong file.
                    if (showBlame && active != null && !active.readOnly) {
                        val blamePath = active.path
                        LaunchedEffect(showBlame, blamePath) {
                            if (showBlame) {
                                val result = withContext(Dispatchers.IO) {
                                    try {
                                        val repoDir2 = blamePath.substringBeforeLast("/")
                                        val fileName = blamePath.substringAfterLast("/")
                                        val guestPath = com.codespace.ide.terminal.ProotInstaller.hostToGuestPath(context, repoDir2)
                                        if (guestPath != null) {
                                            val raw = com.codespace.ide.scm.GitCommandExecutor.runRaw(context, "blame --line-porcelain '$fileName'", guestPath)
                                            val map = mutableMapOf<Int, com.codespace.ide.editor.BlameLine>()
                                            var idx = 1; var author = ""; var sha = ""
                                            raw.lines().forEach { ln ->
                                                if (ln.startsWith("author ") && !ln.startsWith("author-")) author = ln.removePrefix("author ").trim()
                                                else if (ln.length >= 40 && ln.matches(Regex("^[0-9a-f]{40}.*"))) sha = ln.substring(0, 8)
                                                else if (ln.startsWith("\t")) {
                                                    map[idx] = com.codespace.ide.editor.BlameLine(author.take(12), "", sha)
                                                    idx++
                                                }
                                            }
                                            map.toMap()
                                        } else null
                                    } catch (_: Exception) { null }
                                }
                                blameData = result
                            }
                        }
                    }
                    // P24: LSP status banner — visible in editor when server fails
                    lspStatusMessage?.let { msg ->
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(androidx.compose.ui.graphics.Color(0xFF3A2A00))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Text(
                                text = msg,
                                color = androidx.compose.ui.graphics.Color(0xFFFFCC44),
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f)
                            )
                            androidx.compose.material3.TextButton(
                                onClick = { lspStatusMessage = null },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text("✕", color = androidx.compose.ui.graphics.Color(0xFFFFCC44), fontSize = 11.sp)
                            }
                        }
                    }
                // ── Sticky Scroll header (computed above unconditionally) ───────────
                if (stickyScope != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1E1E1E).copy(alpha = 0.97f))
                            .zIndex(8f)
                            .padding(horizontal = 64.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = stickyScope,
                            color = Color(0xFF888888),
                            fontSize = 11.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                // SPLIT-VIEW: key on the VIEW id (tab id OR "split::<path>") — each
                // view gets its OWN CodeEditor instance state (cursor/scroll/selection)
                // while both bind the same buffer via resolveActiveTab.
                // .ipynb opens as a document, not as its JSON (2026-10-31): rendering it in
                // CodeEditor meant editing a notebook required editing nbformat by hand.
                // No early return here on purpose. A non-local return out of an inline lambda makes
                // Kotlin emit a synthetic $$$$$NON_LOCAL_RETURN$$$$$ class that D8 refuses to dex,
                // which passes in debug variants and only fails at packaging.
                val isNotebookTab = active.path.endsWith(".ipynb", ignoreCase = true) &&
                    com.codespace.ide.agent.NotebookModel.isNotebook(active.content)
                if (isNotebookTab) {
                    com.codespace.ide.ui.panes.NotebookCellView(
                        path = active.path,
                        content = active.content,
                        savedContent = active.savedContent,
                        onContentChange = { newText ->
                            val idx = tabs.indexOfFirst { it.id == active.id }
                            if (idx >= 0) tabs[idx] = active.copy(content = newText, isDirty = true)
                        },
                    )
                } else
                key(activeId, com.codespace.ide.util.CanonicalPaths.canonicalKey(active.path)) {
                    // P22-D: Detect merge conflicts in current file
                    val detectedConflicts = remember(active.content) {
                        if (MergeConflictParser.hasConflicts(active.content)) {
                            MergeConflictParser.parse(active.content)
                        } else null
                    }
                    if (conflictHunks != detectedConflicts) {
                        conflictHunks = detectedConflicts
                    }
                    // I1 — IN-EDITOR REVIEW: strip + gutter marks for AI staged edits
                    com.codespace.ide.ui.screens.AiReviewStrip(path = active.path)
                    val aiReviewTick = com.codespace.ide.chat.PendingChangesStore.revision.value
                    val aiReviewMarks = remember(active.path, active.content, aiReviewTick) {
                        val staged = com.codespace.ide.chat.PendingChangesStore.overlayFor(active.path)
                        if (staged == null || staged == active.content) emptySet()
                        else com.codespace.ide.ui.screens.aiReviewAffectedLines(active.content, staged)
                    }
                    // CW3: breakpoint condition editor overlay (no-op while condBpLine == null)
                    if (condBpLine != null) {
                        com.codespace.ide.ui.panels.BreakpointConditionDialog(
                            filePath = active.path,
                            line0 = condBpLine,
                            onDismiss = { condBpLine = null },
                        )
                    }
                    CodeEditor(
                        content = active.content,
                        language = active.language,
                        fontSize = fontSize,
                        savedContent = active.savedContent,
                        readOnly = active.readOnly,
                        noticeText = previewFindSummary ?: active.previewNote,
                        noticePrev = if (active.readOnly && active.previewStartLine > 0) {
                            { showPreviewPage(active.id, active.previewStartLine - active.previewPageLines) }
                        } else null,
                        noticeNext = if (active.readOnly &&
                            active.previewStartLine + active.previewPageLines < active.previewTotalLines
                        ) {
                            { showPreviewPage(active.id, active.previewStartLine + active.previewPageLines) }
                        } else null,
                        noticeGoToLine = if (active.readOnly && active.previewPageLines > 0) {
                            { previewGoToTarget = active.id }
                        } else null,
                        testLineStates = remember(active.path, testResultItems) {
                            com.codespace.ide.testing.TestResultStore.statesForFile(active.path)
                        },
                        reviewMarkLines = aiReviewMarks,
                        onContentChange = { newText ->
                            val idx = tabs.indexOfFirst { it.id == active.id }
                            if (idx >= 0) tabs[idx] = active.copy(content = newText, isDirty = true)
                            if (active.path.startsWith("/")) {
                                // G01 (P1): typed edit-time write. Failure keeps the tab dirty
                                // (set above), marks the path failed (one notification, not one
                                // per keystroke), and never invalidates the cache for content
                                // that never landed on disk.
                                if (writeTabToDisk(active.path, newText)) {
                                    if (active.path in diskWriteFailedPaths.value) diskWriteFailedPaths.value -= active.path
                                } else if (active.path !in diskWriteFailedPaths.value) {
                                    diskWriteFailedPaths.value += active.path
                                    NotificationStore.add("Save failed", "Disk write failed for ${active.name} — changes kept in editor", NotificationStore.Severity.ERROR, NotificationStore.Source.WORKSPACE, priority = NotificationStore.Priority.LOW)
                                }
                            }
                            // Phase P: Publish lint diagnostics to central store (debounced)
                            DiagnosticPublisher.publishLintDiagnostics(active.path, newText)
                        },
                        onInsertHandler = onInsertRequest,
                        modifier = Modifier.fillMaxSize(),
                        wordWrap = wordWrap,
                        // BATCH4-P1c: Ctrl+Shift+P chord — same shell palette the menu opens.
                        onOpenCommandPalette = onOpenCommandPalette,
                        // BATCH4-P1d: Ctrl+W / Ctrl+Tab / Ctrl+Shift+Tab chords.
                        onCloseActiveTab = { active?.let { chordCloseRequest = it.path } },
                        onCycleTab = { delta -> cycleTab(delta) },
                        // PAD-1/2: view id for per-view scroll lock AND state
                        // memory — must be activeId (the VIEW: path for primary,
                        // split id for splits), NOT active.id (always the tab path).
                        viewKey = activeId,
                        // PAD-2/PERSIST-A: mount-restore for this view; split views
                        // with no own entry fall back to the primary tab's entry.
                        initialScrollLine = tabScrollLines[activeId]
                            ?: com.codespace.ide.editor.SplitViewStore.pathOf(activeId)?.let { tabScrollLines[it] } ?: 0,
                        initialCursorOffset = tabCursorOffsets[activeId]
                            ?: com.codespace.ide.editor.SplitViewStore.pathOf(activeId)?.let { tabCursorOffsets[it] } ?: -1,
                        // PAD-2/PERSIST-A: LIVE capture — each CodeEditor instance
                        // reports (viewKey, first visible line, cursor offset) on
                        // dispose, with ITS OWN key from its own rememberUpdatedState
                        // (never this scope's live activeId, which has already
                        // flipped to the new view by dispose time).
                        onViewStateCapture = { key, line, off ->
                            tabScrollLines[key] = line
                            tabCursorOffsets[key] = off
                        },
                        // PERSIST-A: folds are per FILE — resolve the view id back to
                        // its primary tab's path before storing.
                        initialFoldedRanges = tabFoldedRanges[active.path] ?: emptySet(),
                        onFoldsChange = { key, folds ->
                            val p = com.codespace.ide.editor.SplitViewStore.pathOf(key) ?: key
                            tabFoldedRanges[p] = folds
                        },
                        showInlayHints = showInlayHints,
                        toggles = toggles,
                        formatSelectionTrigger = formatSelectionTrigger,
                        findReplaceOpen = findReplaceOpen,
                        onFindReplaceClose = { findReplaceOpen = false },
                        onFindReplaceOpen = { findReplaceOpen = true },
                        goToLineOpen = goToLineOpen,
                        onGoToLineClose = { goToLineOpen = false },
                        onGoToLineOpen = { goToLineOpen = true },
                        onSave = saveCurrentFile,
                        // P54-BREAKPOINTS: main editor instance was missing breakpoint
                        // wiring (only the split instance had it) - gutter taps were no-ops.
                        // DG08 (P3b): UDM's breakpoint store is the SINGLE representation
                        // — the old local fileBreakpoints map was a parallel writer that
                        // diverged (gutter dots ignored Explorer removals; a tap where
                        // only UDM had the bp toggled UDM off while the local map turned
                        // it back on). Both render and toggle go through UDM now.
                        breakpointLines = remember(active.path, bpVersion) {
                            udm?.getBreakpoints(active.path)
                                ?.map { it.line }?.toSet() ?: emptySet()
                        },
                        debugCurrentLine = debugCurrentLine,
                        onBreakpointToggle = { line ->
                            udm?.toggleBreakpoint(active.path, line)
                            // [BAND-DIAG]: 0-based gutter line as tapped and stored.
                            com.codespace.ide.diagnostics.AppOutputLog.log(
                                "[BAND-DIAG] toggle: gutterLine0=" + line + " file=" + active.path.takeLast(40), "lsp")
                        },
                        // CW3: conditional/log breakpoints render as rings; long-press edits them
                        conditionalBreakpointLines = remember(active.path, bpVersion) {
                            udm?.getBreakpoints(active.path)
                                ?.filter { it.condition != null || it.logMessage != null }
                                ?.map { it.line }?.toSet() ?: emptySet()
                        },
                        onBreakpointLongPress = { line ->
                            if (udm?.hasBreakpoint(active.path, line) == true) condBpLine = line
                            else udm?.toggleBreakpoint(active.path, line) // nothing to edit yet -> create one
                        },
                        initialBookmarks = fileBookmarks[active.path] ?: emptySet(),
                        onBookmarksChange = { updated ->
                            fileBookmarks[active.path] = updated
                            // PLAN A: persist under the canonical identity so
                            // bookmarks survive pane recreation and path aliases.
                            com.codespace.ide.editor.PerFileStateStore.setBookmarks(active.path, updated)
                        },
                        projectRoot = projectRootPath,
                        currentFilePath = active.path,
                        onOpenFileAtLine = { filePath, line ->
                            // BUG-A FIX (2026-09-16): matchers/LSP can hand us relative or
                            // differently-prefixed paths; the old exact-string tab lookup failed
                            // -> spawned a duplicate tab -> disk read of the bad path ->
                            // "Could not read file: denied". Now: normalize against the
                            // project root + canonicalize, resolve the EXISTING tab (exact,
                            // canonical, then path-suffix), and only create a new tab when the
                            // file is genuinely not open. Highlight lands on the resolved tab.
                            // P3b (PLAN A): the BUG-A resolution is now the SHARED
                            // CanonicalPaths form (exact -> canonical identity ->
                            // boundary-suffix) instead of an inline copy — the same
                            // identity logic the squiggle match (LS06) and the paused
                            // band (DG11) use.
                            val resolved = com.codespace.ide.util.CanonicalPaths.resolveAgainstRoot(
                                filePath, projectRootPath)
                            val matchTab = com.codespace.ide.util.CanonicalPaths.resolveTabMatch(
                                tabs.map { it.path }, resolved, projectRootPath)
                                ?.let { mp -> tabs.firstOrNull { it.path == mp } }
                            if (matchTab != null) {
                                activeId = matchTab.id
                            } else {
                                val file = java.io.File(resolved)
                                val content = try { file.readText() } catch (_: Exception) { "" }
                                tabs.add(EditorTab(
                                    id = resolved,
                                    path = resolved,
                                    name = file.name,
                                    content = content,
                                    language = Language.fromPath(resolved),
                                    isDirty = false,
                                    savedContent = content,
                                ))
                                activeId = resolved
                            }
                            // TEST-11-FIX: Schedule scroll-to-line AFTER the target tab is active
                            // C3 (2026-09-21): CodeEditor jump sources (peek, find-refs, call/type
                            // hierarchy, goto-dialog, documentLinks) are 0-BASED, -1 = open without
                            // scrolling. scrollToLine is 1-BASED — this wrapper owns the single +1.
                            if (line >= 0) {
                                scrollToLine = line + 1
                                // File-owned expiry cancels earlier timers on each new request.
                            }
                        },
                        blameData = if (showBlame) blameData else null,
                        conflictData = conflictHunks,
                        onResolveConflict = { hunk, resolution ->
                            val idx = tabs.indexOfFirst { it.id == active.id }
                            if (idx >= 0) {
                                val resolved = MergeConflictParser.resolveHunk(active.content, hunk, resolution)
                                tabs[idx] = active.copy(content = resolved, isDirty = true)
                                if (active.path.startsWith("/")) {
                                    try { if (!com.codespace.ide.editor.PreviewRegistry.isSliceOf(active.path, resolved)) { File(active.path).writeText(resolved); FileCache.invalidate(active.path) } else com.codespace.ide.diagnostics.AppOutputLog.log("[guard] write REFUSED for ${active.path}: preview slice", "warn") } catch (_: Exception) {}
                                }
                                // Re-detect remaining conflicts
                                conflictHunks = if (MergeConflictParser.hasConflicts(resolved)) {
                                    MergeConflictParser.parse(resolved)
                                } else null
                            }
                        },
                        onCursorChange = { line, col ->
                            lspCursorLine = line
                            lspCursorCol = col
                            onCursorChange?.invoke(line, col)
                        },
                        lspCompletionProvider = if (LspManager.isServerRunning(active.language)) {
                            { line, col ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    // PHASE-B/B3 (2026-09-06): the synchronous force-sync didChange that used
                                    // to run here was REMOVED — it duplicated Effect B's regular debounced
                                    // didChange (now 150ms, deliberately FASTER than this completion request at
                                    // ~220ms) so the server always has fresh content before a completion arrives.
                                    // Same freshness guarantee, none of the redundant writes or version-diag
                                    // churn. Monotonic versions + gen checks still guard stale responses.
                                    // Determine trigger character (e.g. "." for member completion) from the
                                    // actual buffer content so the server gets correct LSP completion context.
                                    val linesForTrigger = active.content.split("\n")
                                    val triggerChar = linesForTrigger.getOrNull(line)?.let { ln ->
                                        if (col > 0 && col <= ln.length) ln[col - 1].toString() else null
                                    }?.takeIf { it == "." }
                                    val (items, isIncomplete) = LspManager.getCompletionWithMeta(active.language, uri, line, col, triggerChar)
                                    AppOutputLog.log("[LSP-DIAG] Provider: getCompletionWithMeta returned " + (items?.length()?.toString() ?: "null") + " items isIncomplete=" + isIncomplete + " for line=" + line + " col=" + col + " trigger=" + triggerChar, "lsp")
                                    val parsed = items?.let { parseLspCompletions(it) } ?: emptyList()
                                    AppOutputLog.log("[LSP-DIAG] Provider: parseLspCompletions returned " + parsed.size + " items (from " + (items?.length() ?: 0) + " raw) isIncomplete=" + isIncomplete, "lsp")
                                    Pair(parsed, isIncomplete)
                                } else Pair(emptyList(), false)
                            }
                        } else null,
                        lspCommandExecutor = if (LspManager.isServerRunning(active.language)) {
                            { command, arguments ->
                                try {
                                    LspManager.executeCommand(active.language, command, arguments)
                                } catch (_: Exception) { /* safe failure */ }
                            }
                        } else null,
                        lspImportProvider = if (LspManager.isServerRunning(active.language)) {
                            { line, col ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    val actions = LspManager.getCodeActions(active.language, uri, line, col)
                                    actions?.let { parseImportEdits(it, uri) } ?: emptyList()
                                } else emptyList()
                            }
                        } else null,
                        // P41-F: Workspace symbol completion — cross-file symbol search
                        lspWorkspaceSymbolProvider = if (LspManager.isServerRunning(active.language) && LspManager.supportsWorkspaceSymbols(active.language)) {
                            { query ->
                                val symbols = LspManager.getWorkspaceSymbol(active.language, query)
                                symbols?.let { parseWorkspaceSymbols(it) } ?: emptyList()
                            }
                        } else null,
                        // P41-K: Lazy resolve — resolves documentation/detail for highlighted completion items
                        // Gated behind resolveProvider capability — servers that don't advertise
                        // resolveProvider will throw NotImplementedError, crashing the server.
                        lspCompletionResolver = if (LspManager.isServerRunning(active.language) && LspManager.supportsCompletionResolve(active.language)) {
                            { item ->
                                com.codespace.ide.lsp.resolveCompletionItem(active.language, item)
                            }
                        } else null,
                        // P41-K/X-7: Request cancellation — per-method to prevent cross-method cancellation
                        lspCancellationProvider = if (LspManager.isServerRunning(active.language)) {
                            { reqId ->
                                LspManager.cancelPendingRequest(active.language, "textDocument/completion", reqId)
                            }
                        } else null,
                        // P41-K/X-7: Request ID provider — per-method (completion only)
                        lspRequestIdProvider = if (LspManager.isServerRunning(active.language)) {
                            { -> LspManager.getPendingRequestId(active.language, "textDocument/completion") }
                        } else null,
                        // P41-M: Call Hierarchy — prepare call hierarchy at cursor
                        onPrepareCallHierarchy = if (LspManager.isServerRunning(active.language)) {
                            { line, col ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    val items = try {
                                        LspManager.prepareCallHierarchy(active.language, uri, line, col)
                                    } catch (_: Exception) { null }
                                    items?.let { com.codespace.ide.lsp.parseCallHierarchyItems(it) } ?: emptyList()
                                } else emptyList()
                            }
                        } else null,
                        // P41-M: Call Hierarchy — incoming calls (who calls this)
                        onCallHierarchyIncoming = if (LspManager.isServerRunning(active.language)) {
                            { item ->
                                val itemJson = try { org.json.JSONObject(item.rawJson) } catch (_: Exception) { null }
                                if (itemJson != null) {
                                    val result = try {
                                        LspManager.callHierarchyIncoming(active.language, itemJson)
                                    } catch (_: Exception) { null }
                                    result?.let { com.codespace.ide.lsp.parseIncomingCalls(it) } ?: emptyList()
                                } else emptyList()
                            }
                        } else null,
                        // P41-M: Call Hierarchy — outgoing calls (what this calls)
                        onCallHierarchyOutgoing = if (LspManager.isServerRunning(active.language)) {
                            { item ->
                                val itemJson = try { org.json.JSONObject(item.rawJson) } catch (_: Exception) { null }
                                if (itemJson != null) {
                                    val result = try {
                                        LspManager.callHierarchyOutgoing(active.language, itemJson)
                                    } catch (_: Exception) { null }
                                    result?.let { com.codespace.ide.lsp.parseOutgoingCalls(it) } ?: emptyList()
                                } else emptyList()
                            }
                        } else null,
                        // P41-M: Type Hierarchy — prepare type hierarchy at cursor
                        onPrepareTypeHierarchy = if (LspManager.isServerRunning(active.language)) {
                            { line, col ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    val items = try {
                                        LspManager.prepareTypeHierarchy(active.language, uri, line, col)
                                    } catch (_: Exception) { null }
                                    items?.let { com.codespace.ide.lsp.parseTypeHierarchyItems(it) } ?: emptyList()
                                } else emptyList()
                            }
                        } else null,
                        // P41-M: Type Hierarchy — supertypes (parent classes)
                        onTypeHierarchySupertypes = if (LspManager.isServerRunning(active.language)) {
                            { item ->
                                val itemJson = try { org.json.JSONObject(item.rawJson) } catch (_: Exception) { null }
                                if (itemJson != null) {
                                    val result = try {
                                        LspManager.typeHierarchySupertypes(active.language, itemJson)
                                    } catch (_: Exception) { null }
                                    result?.let { com.codespace.ide.lsp.parseTypeHierarchyItems(it) } ?: emptyList()
                                } else emptyList()
                            }
                        } else null,
                        // P41-M: Type Hierarchy — subtypes (child classes)
                        onTypeHierarchySubtypes = if (LspManager.isServerRunning(active.language)) {
                            { item ->
                                val itemJson = try { org.json.JSONObject(item.rawJson) } catch (_: Exception) { null }
                                if (itemJson != null) {
                                    val result = try {
                                        LspManager.typeHierarchySubtypes(active.language, itemJson)
                                    } catch (_: Exception) { null }
                                    result?.let { com.codespace.ide.lsp.parseTypeHierarchyItems(it) } ?: emptyList()
                                } else emptyList()
                            }
                        } else null,
                        // P37-4 + P39-FULL: LSP Code Actions (quick fixes in context menu)
                        // Requests ALL action kinds (no `only` filter) so the menu shows
                        // everything the server can do at this position.
                        lspCodeActionProvider = if (LspManager.isServerRunning(active.language)) {
                            { line ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null && LspManager.isServerRunning(active.language)) {
                                    // P39: Pass current diagnostics as context for targeted quick fixes
                                    val diagnostics = try {
                                        com.codespace.ide.lsp.buildDiagnosticsContext(lspSquiggles, line + 1)
                                    } catch (_: Exception) { org.json.JSONArray() }
                                    val actions = try {
                                        LspManager.getCodeActions(active.language, uri, line, 0, diagnostics = diagnostics)
                                    } catch (_: Exception) { null }
                                    val parsed = actions?.let { parseCodeActions(it) } ?: emptyList<LspCodeAction>()
                                    // P39-FULL: Resolve actions that have `data` but no `edit`
                                    // (server needs a second round-trip to provide the edit)
                                    parsed.map { action ->
                                        if (action.edit == null && action.data != null) {
                                            try {
                                                val resolvedJson = org.json.JSONObject()
                                                    .put("title", action.title)
                                                if (action.kind != null) resolvedJson.put("kind", action.kind)
                                                // data can be a JSON object, array, or primitive
                                                val dataObj = try { org.json.JSONObject(action.data) }
                                                    catch (_: Exception) { null }
                                                if (dataObj != null) {
                                                    resolvedJson.put("data", dataObj)
                                                } else {
                                                    resolvedJson.put("data", action.data)
                                                }
                                                val resolved = LspManager.resolveCodeAction(active.language, resolvedJson)
                                                if (resolved?.optJSONObject("edit") != null) {
                                                    action.copy(edit = resolved.getJSONObject("edit").toString())
                                                } else if (resolved?.optJSONObject("command") != null) {
                                                    action.copy(command = resolved.getJSONObject("command").toString())
                                                } else action
                                            } catch (_: Exception) { action }
                                        } else action
                                    }
                                    // P39: Add AI code actions if AI chat is available
                                    val aiActions = if (onAiFixRequest != null) {
                                        listOf(
                                            LspCodeAction("Explain Code", com.codespace.ide.lsp.CodeActionKind.AIExplain),
                                            LspCodeAction("Generate Documentation", com.codespace.ide.lsp.CodeActionKind.AIGenerateDoc),
                                            LspCodeAction("Generate Unit Tests", com.codespace.ide.lsp.CodeActionKind.AIGenerateTests),
                                            LspCodeAction("Optimize Code", com.codespace.ide.lsp.CodeActionKind.AIOptimize),
                                            LspCodeAction("Rewrite Code", com.codespace.ide.lsp.CodeActionKind.AIRewrite),
                                            LspCodeAction("Simplify Code", com.codespace.ide.lsp.CodeActionKind.AISimplify),
                                            LspCodeAction("Refactor with AI", com.codespace.ide.lsp.CodeActionKind.AIRefactor),
                                            LspCodeAction("Add Comments", com.codespace.ide.lsp.CodeActionKind.AIAddComments),
                                            LspCodeAction("Improve Performance", com.codespace.ide.lsp.CodeActionKind.AIImprovePerf),
                                        )
                                    } else emptyList()
                                    parsed + aiActions
                                } else emptyList()
                            }
                        } else null,
                        // P24-1: Pass LSP diagnostic squiggles to editor
                        lspDiagnosticErrors = lspSquiggles,
                        // PR14 (P4a-1): when an edit adds/removes lines, the
                        // Problems panel's LSP/lint rows for THIS file shift by
                        // the same line delta the editor's squiggles get — one
                        // choke point, so a squiggle and its matching panel row
                        // can never disagree mid-edit (PT35).
                        onDiagnosticsLineShift = { firstChangedLine0, lastChangedLine0, lineDelta ->
                            if (lineDelta != 0) {
                                com.codespace.ide.diagnostics.DiagnosticManager.shiftRowsBelow(
                                    active.path, firstChangedLine0, lastChangedLine0, lineDelta,
                                )
                            }
                        },
                        // P24-3: Find References via LSP
                        onFindReferences = if (LspManager.isServerRunning(active.language)) {
                            { word, refLine, refCol ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    val refs = try {
                                        LspManager.getReferences(active.language, uri, refLine, refCol)
                                    } catch (_: Exception) { null }
                                    refs?.let { arr ->
                                        (0 until arr.length()).mapNotNull { i ->
                                            val loc = arr.optJSONObject(i) ?: return@mapNotNull null
                                            val refUri = loc.optString("uri", "")
                                            // TEST-62-FIX: Convert guest URI to host path
                                            val refPath = LspManager.hostPathFromFileUri(context, refUri) ?: run {
                                                val raw = if (refUri.startsWith("file://")) refUri.removePrefix("file://") else refUri
                                                try { java.net.URLDecoder.decode(raw, "UTF-8") } catch (_: Exception) { raw }
                                            }
                                            val line = loc.optJSONObject("range")?.optJSONObject("start")?.optInt("line", 0) ?: 0
                                            val snippet = try { java.io.File(refPath).readLines().getOrElse(line) { "" } } catch (_: Exception) { "" }
                                            Triple(refPath, line, snippet)
                                        }
                                    } ?: emptyList()
                                } else emptyList()
                            }
                        } else null,
                        // P24-3: Rename Symbol — triggers LSP workspace rename after regex rename
                        onRenameSymbol = if (LspManager.isServerRunning(active.language)) {
                            { word, newName ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                        try {
                                            LspManager.rename(active.language, uri, lspCursorLine, lspCursorCol, newName)
                                        } catch (_: Exception) {}
                                    }
                                }
                            }
                        } else null,
                        // P25-LSP: LSP-backed signature help — knows ALL functions in codebase
                        lspSignatureHelpProvider = if (LspManager.isServerRunning(active.language)) {
                            { line, col ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    // C-5 FIX: Force-sync document state before signature help.
                                    // Without this, the server may have a stale version of the document
                                    // and reject the line parameter as "not in valid range" for large files.
                                    val syncVersion = LspManager.nextDocumentVersion(uri)  // FIX-B: monotonic version
                                    LspManager.didChange(active.language, uri, active.content, syncVersion)
                                    val sigHelp = try {
                                        LspManager.getSignatureHelp(active.language, uri, line, col)
                                    } catch (_: Exception) { null }
                                    if (sigHelp != null) {
                                        val sigs = sigHelp.optJSONArray("signatures")
                                        val activeSig = sigHelp.optInt("activeSignature", 0)
                                        val activeParam = sigHelp.optInt("activeParameter", 0)
                                        if (sigs != null && sigs.length() > 0) {
                                            val allOverloads = (0 until sigs.length()).mapNotNull { idx ->
                                                val s = sigs.optJSONObject(idx) ?: return@mapNotNull null
                                                val lbl = s.optString("label", "")
                                                val ps = s.optJSONArray("parameters")
                                                val pl = if (ps != null) {
                                                    (0 until ps.length()).mapNotNull { i ->
                                                        val p = ps.optJSONObject(i)
                                                        p?.optString("label", "")?.takeIf { it.isNotBlank() }
                                                    }
                                                } else {
                                                    lbl.substringAfter("(", "").substringBefore(")", "").split(",").map { it.trim() }.filter { it.isNotBlank() }
                                                }
                                                SignatureInfo(
                                                    name = lbl.substringBefore("(").trim(),
                                                    params = pl,
                                                    returnType = when (val doc = s.opt("documentation")) {
                                                        is String -> doc.takeIf { it.isNotBlank() }
                                                        is org.json.JSONObject -> doc.optString("value", "").takeIf { it.isNotBlank() }
                                                        else -> null
                                                    },
                                                    activeParam = if (idx == activeSig) activeParam else 0,
                                                )
                                            }
                                            val sig = sigs.optJSONObject(activeSig.coerceAtMost(sigs.length() - 1))
                                            if (sig != null) {
                                                val label = sig.optString("label", "")
                                                val params = sig.optJSONArray("parameters")
                                                val paramList = if (params != null) {
                                                    (0 until params.length()).mapNotNull { i ->
                                                        val p = params.optJSONObject(i)
                                                        p?.optString("label", "")?.takeIf { it.isNotBlank() }
                                                    }
                                                } else {
                                                    // Fallback: try to parse params from the label
                                                    label.substringAfter("(", "").substringBefore(")", "").split(",").map { it.trim() }.filter { it.isNotBlank() }
                                                }
                                                SignatureInfo(
                                                    name = label.substringBefore("(").trim(),
                                                    params = paramList,
                                                    returnType = when (val doc = sig.opt("documentation")) {
                            is String -> doc.takeIf { it.isNotBlank() }
                            is org.json.JSONObject -> doc.optString("value", "").takeIf { it.isNotBlank() }
                            else -> null
                        },
                                                    activeParam = activeParam,
                                                    allSignatures = allOverloads,
                                                )
                                            } else null
                                        } else null
                                    } else null
                                } else null
                            }
                        } else null,
                        // P38: Compact LSP hover content (rendered inside CodeEditor as overlay, not Popup)
                        lspHoverContent = if (showLspHover) lspHoverContent else null,
                        debugHoverValue = debugHoverValue,
                        // P38: LSP Go-to-Definition — real semantic navigation (BUG-4)
                        onLspDefinition = if (LspManager.isServerRunning(active.language)) {
                            { cursorLine, cursorCol ->  // TEST-11-FIX: use passed cursor position, not stale lspCursorLine/Col
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                var succeeded = false
                                if (uri != null && LspManager.isServerRunning(active.language)) {
                                    val defs = try { LspManager.getDefinition(active.language, uri, cursorLine, cursorCol) } catch (_: Exception) { null }
                                    if (defs != null && defs.length() > 0) {
                                        val loc = defs.optJSONObject(0)
                                        if (loc != null) {
                                            val defUri = loc.optString("uri", "")
                                            val defLine = loc.optJSONObject("range")?.optJSONObject("start")?.optInt("line", 0) ?: 0
                                            // BUG-4 FIX: use proper URI-to-host-path conversion
                                            var defPath = LspManager.hostPathFromFileUri(context, defUri)
                                            // TEST-60-FIX: Fallback — if URI conversion fails, try finding
                                            // the file by basename in the project root
                                            if (defPath == null && projectRootPath != null) {
                                                val defFileName = defUri.substringAfterLast("/").let {
                                                    try { java.net.URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it }
                                                }
                                                val found = findFileByName(java.io.File(projectRootPath), defFileName)
                                                if (found != null) defPath = found.absolutePath
                                            }
                                            if (defPath != null && java.io.File(defPath).exists()) {
                                                if (defPath == active.path) {
                                                    // Same file — scroll to the definition line
                                                    scrollToLine = defLine + 1
                                                } else {
                                                    // Different file — open it at the definition line
                                                    // C3: raw 0-based LSP line — the PSS wrapper adds the single +1 (A-9 was a double +1).
                                                    onOpenFileAtLine?.invoke(defPath, defLine)
                                                }
                                                succeeded = true
                                            }
                                        }
                                    }
                                }
                                succeeded
                            }
                        } else null,
                        // P41-O5: LSP Go-to-Declaration
                        onLspDeclaration = if (LspManager.isServerRunning(active.language)) {
                            { cursorLine, cursorCol ->  // TEST-11-FIX: use passed cursor position
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                var succeeded = false
                                if (uri != null) {
                                    val decls = try { LspManager.getDeclaration(active.language, uri, cursorLine, cursorCol) } catch (_: Exception) { null }
                                    if (decls != null && decls.length() > 0) {
                                        val loc = decls.optJSONObject(0)
                                        if (loc != null) {
                                            val declUri = loc.optString("uri", "")
                                            val declLine = loc.optJSONObject("range")?.optJSONObject("start")?.optInt("line", 0) ?: 0
                                            val declPath = LspManager.hostPathFromFileUri(context, declUri)
                                            if (declPath != null && java.io.File(declPath).exists()) {
                                                if (declPath == active.path) {
                                                    scrollToLine = declLine + 1
                                                } else {
                                                    // C3: raw 0-based LSP line — the PSS wrapper adds the single +1 (A-9 was a double +1).
                                                    onOpenFileAtLine?.invoke(declPath, declLine)
                                                }
                                                succeeded = true
                                            }
                                        }
                                    }
                                }
                                succeeded
                            }
                        } else null,
                        // P41-I: Source Actions — Organize Imports, Remove Unused, Fix All
                        // BATCH4-P1b: the Ctrl+Shift+I chord calls the SAME runFormatDocument as the button.
                        onFormatDocument = { runFormatDocument() },
                        onSourceAction = if (LspManager.isServerRunning(active.language)) {
                            { kind ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    val pos = lspCursorLine
                                    val actions = try {
                                        LspManager.getCodeActions(active.language, uri, pos, 0, only = listOf(kind))
                                    } catch (_: Exception) { null }
                                    if (actions != null && actions.length() > 0) {
                                        val action = actions.optJSONObject(0)
                                        if (action != null) {
                                            var edit = action.opt("edit")?.toString()
                                            var command = action.opt("command")?.toString()
                                            val data = action.opt("data")
                                            // If action has data but no edit, resolve it first
                                            if (edit == null && data != null) {
                                                try {
                                                    val resolved = LspManager.resolveCodeAction(active.language, action)
                                                    if (resolved != null) {
                                                        edit = resolved.opt("edit")?.toString()
                                                        command = resolved.opt("command")?.toString()
                                                    }
                                                } catch (_: Exception) {}
                                            }
                                            if (edit != null) {
                                                val newText = com.codespace.ide.lsp.applyWorkspaceEdit(edit, active.content, uri)
                                                if (newText != null && newText != active.content) {
                                                    val idx = tabs.indexOfFirst { it.id == active.id }
                                                    if (idx >= 0) {
                                                        tabs[idx] = active.copy(content = newText, isDirty = true)
                                                        try { if (!com.codespace.ide.editor.PreviewRegistry.isSliceOf(active.path, newText)) java.io.File(active.path).writeText(newText) else com.codespace.ide.diagnostics.AppOutputLog.log("[guard] write REFUSED for ${active.path}: preview slice", "warn") } catch (_: Exception) {}
                                                    }
                                                }
                                            } else if (command != null) {
                                                try {
                                                    val cmdJson = org.json.JSONObject(command)
                                                    val cmdName = cmdJson.optString("command", "")
                                                    val cmdArgs = cmdJson.optJSONArray("arguments")
                                                    if (cmdName.isNotEmpty()) {
                                                        LspManager.executeCommand(active.language, cmdName, cmdArgs)
                                                    }
                                                } catch (_: Exception) {}
                                            }
                                        }
                                    }
                                }
                            }
                        } else null,
                        // P25-LSP: Format document via LSP
                        // P26-1: LSP Document Highlight lines
                        lspHighlightLines = lspHighlightLines,
                        // P26-1: LSP Document Symbols (outline)
                        lspDocumentSymbols = lspDocumentSymbols,
                        // P26-1: LSP Folding Ranges
                        lspFoldingRanges = lspFoldingRanges,
                        // P26-1: LSP Code Lens
                        lspCodeLenses = lspCodeLenses,
                        lspDocumentColors = lspDocumentColors,
                        // P41-N/T: CodeLens click — resolve if needed, then execute command
                        // P41-T: Intercept codespace.runTest/codespace.debugTest for terminal execution
                        onCodeLensClick = { lensJson ->
                            val cmd = lensJson.optJSONObject("command")
                            val cmdStr = cmd?.opt("command") as? String
                            // P41-T: Handle synthetic test lens commands
                            if (cmdStr == "codespace.runTest" || cmdStr == "codespace.debugTest") {
                                // TG01/TG02 (F2): the run is REAL now — one tap runs exactly
                                // this test through TestRunManager (per-test command builder,
                                // TrustState gate, streaming to the test channel, typed result).
                                // DELETED: the F1-era log line that printed a file-wide command
                                // without executing anything.
                                val testArgs = cmd?.opt("arguments") as? org.json.JSONArray
                                val testId = testArgs?.optString(0, "") ?: ""
                                val testLine = (testArgs?.optInt(1, -1) ?: -1).coerceAtLeast(-1)
                                val suite = (cmd?.optString("title", "") ?: "").contains("Run Tests")
                                val filePath = active.path
                                val lang = active.language
                                // F5 (TG07p1): Debug Test starts a REAL debug session through
                                // UniversalDebugManager (debugpy module+args / jest inspect-brk
                                // attach) — breakpoints, pause, step and the Debug Console all
                                // work through the existing debug UI. Run stays the F2 path.
                                val isDebug = cmdStr == "codespace.debugTest"
                                kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
                                    if (isDebug) {
                                        com.codespace.ide.testing.TestRunManager.debugTest(
                                            context, projectRootPath, filePath, lang, testId, suite, testLine)
                                    } else {
                                        com.codespace.ide.testing.TestRunManager.runTest(
                                            context, projectRootPath, filePath, lang, testId, suite, testLine)
                                    }
                                }
                            } else if (cmdStr != null && LspManager.isServerRunning(active.language)) {
                                kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
                                    val args = cmd?.opt("arguments") as? org.json.JSONArray
                                    try {
                                        LspManager.executeCommand(active.language, cmdStr, args)
                                    } catch (e: Exception) {
                                        AppOutputLog.log("[LSP] CodeLens command '$cmdStr' failed: ${e.message}", "lsp")
                                    }
                                }
                            } else if (lensJson.has("data") && LspManager.isServerRunning(active.language)) {
                                kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
                                    try {
                                        val resolved = LspManager.resolveCodeLens(active.language, lensJson)
                                        if (resolved != null) {
                                            val rCmd = resolved.optJSONObject("command")
                                            val rCmdStr = rCmd?.opt("command") as? String
                                            if (rCmdStr != null) {
                                                val rArgs = rCmd?.opt("arguments") as? org.json.JSONArray
                                                LspManager.executeCommand(active.language, rCmdStr, rArgs)
                                            }
                                        }
                                    } catch (e: Exception) {
                                        AppOutputLog.log("[LSP] CodeLens resolve failed: ${e.message}", "lsp")
                                    }
                                }
                            }
                        },
                        // P26-1: LSP Inlay Hints
                        lspInlayHints = lspInlayHints,
                        // P26-1: LSP Document Links
                        lspDocumentLinks = lspDocumentLinks,
                        // P26-1: LSP Type Definition (context menu)
                        onLspTypeDefinition = if (LspManager.isServerRunning(active.language)) {
                            {
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                var succeeded = false
                                if (uri != null) {
                                    val typeDefs = try { LspManager.getTypeDefinition(active.language, uri, lspCursorLine, lspCursorCol) } catch (_: Exception) { null }
                                    if (typeDefs != null && typeDefs.length() > 0) {
                                        val loc = typeDefs.optJSONObject(0)
                                        if (loc != null) {
                                            val defUri = loc.optString("uri", "")
                                            val defLine = loc.optJSONObject("range")?.optJSONObject("start")?.optInt("line", 0) ?: 0
                                            val defPathRaw = if (defUri.startsWith("file://")) defUri.removePrefix("file://") else defUri
                                            val defPath = try { java.net.URLDecoder.decode(defPathRaw, "UTF-8") } catch (_: Exception) { defPathRaw }
                                            val targetText = if (defPath == active.path) active.content else try { java.io.File(defPath).readText() } catch (_: Exception) { null }
                                            if (targetText != null) {
                                                val allLines = targetText.split("\n")
                                                val startLine = (defLine - 3).coerceAtLeast(0)
                                                val endLine = (defLine + 8).coerceAtMost(allLines.size - 1)
                                                val snippet = allLines.subList(startLine, endLine + 1)
                                                lspTypeDefResult = PeekDefResult(defPath, defLine, snippet, defLine - startLine)
                                                succeeded = true
                                            }
                                        }
                                    }
                                }
                                succeeded
                            }
                        } else null,
                        // P26-1: LSP Implementation (context menu)
                        onLspImplementation = if (LspManager.isServerRunning(active.language)) {
                            { implLine, implCol ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                var succeeded = false
                                if (uri != null) {
                                    val impls = try { LspManager.getImplementation(active.language, uri, implLine, implCol) } catch (_: Exception) { null }
                                    val results = mutableListOf<Triple<String, Int, String>>()
                                    if (impls != null && impls.length() > 0) {
                                        for (i in 0 until impls.length()) {
                                            val loc = impls.optJSONObject(i) ?: continue
                                            val implUri = loc.optString("uri", "")
                                            val implLine = loc.optJSONObject("range")?.optJSONObject("start")?.optInt("line", 0) ?: 0
                                            val implPathRaw = if (implUri.startsWith("file://")) implUri.removePrefix("file://") else implUri
                                            val implPath = try { java.net.URLDecoder.decode(implPathRaw, "UTF-8") } catch (_: Exception) { implPathRaw }
                                            val snippet = try { java.io.File(implPath).readLines().getOrElse(implLine) { "" } } catch (_: Exception) { "" }
                                            results.add(Triple(implPath, implLine, snippet))
                                        }
                                        succeeded = results.isNotEmpty()
                                    }
                                    lspImplResults = results
                                }
                                succeeded
                            }
                        } else null,
                        // P26-1: LSP Selection Range
                        onLspSelectionRange = if (LspManager.isServerRunning(active.language)) {
                            { line, col ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    try { LspManager.getSelectionRange(active.language, uri, line, col) } catch (_: Exception) { null }
                                } else null
                            }
                        } else null,
                        // P26-1: LSP Prepare Rename
                        onLspPrepareRename = if (LspManager.isServerRunning(active.language)) {
                            { line, col ->
                                val uri = LspManager.fileUriFromHostPath(context, active.path)
                                if (uri != null) {
                                    try { LspManager.prepareRename(active.language, uri, line, col) } catch (_: Exception) { null }
                                } else null
                            }
                        } else null,
                        // P41-W: LSP Semantic Tokens
                        semanticTokens = lspSemanticRanges,
                        // Resource-filtered at render time, before any asynchronous effect can run.
                        // NAVIGATION INTO A PREVIEW (owner order 2026-11-07, item e): search results,
                        // go to definition, terminal file:line links, Source Control open-at-line,
                        // Problems and agent/Files Changed links all arrive as this owned jump. A
                        // preview holds one page and numbers it from 1, so the absolute line is
                        // converted to (page, page line) here.
                        scrollToLine = jumpPreviewTarget?.pageLine ?: ownedJump.lineFor(active.path),
                        // D2 (advisor round 2026-10-19): the owned jump's column.
                        scrollToColumn = ownedJump.colFor(active.path),
                        // A preview's text field starts at a line of the FILE, not at line 1, so the
                        // minimap ruler can name where the reader really is.
                        previewAbsoluteOffset = if (active.readOnly) active.previewStartLine else 0,
                    )
                }
                // P38: Hover popup now rendered inside CodeEditor as a compact overlay
                // (moved from here to CodeEditor.kt for scroll-offset + landscape fix)
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(id = R.drawable.vncode_watermark),
                        contentDescription = null,
                        alpha = 0.18f,
                        modifier = Modifier.fillMaxWidth(0.75f),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Open Explorer → tap a file to start",
                        fontSize = 13.sp,
                        color = Color(0xFFBBBBBB),
                        fontWeight = FontWeight.Light,
                    )
                }
            }
        }

        // P26-1: LSP Type Definition Peek overlay
        if (lspTypeDefResult != null) {
            val peek = lspTypeDefResult!!
            androidx.compose.material3.Card(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .fillMaxHeight(0.5f),
                colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = androidx.compose.ui.graphics.Color(0xFF1E1E1E)
                ),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            ) {
                androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(androidx.compose.ui.graphics.Color(0xFF252526))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Type Definition",
                            color = androidx.compose.ui.graphics.Color(0xFFC586C0),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                        )
                        val fileName = peek.filePath.substringAfterLast('/')
                        Text(
                            "$" + "fileName:$" + "{peek.line + 1}",
                            color = androidx.compose.ui.graphics.Color(0xFF888888),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { lspTypeDefResult = null }) {
                            Text("X", color = androidx.compose.ui.graphics.Color(0xFF888888), fontSize = 16.sp)
                        }
                    }
                    androidx.compose.material3.HorizontalDivider(color = androidx.compose.ui.graphics.Color(0xFF333333))
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                    ) {
                        peek.lines.forEachIndexed { idx, line ->
                            val isDefLine = idx == peek.defLine
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (isDefLine) androidx.compose.ui.graphics.Color(0xFF007ACC).copy(alpha = 0.15f) else androidx.compose.ui.graphics.Color.Transparent)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    "" + (peek.line - peek.defLine + idx + 1),
                                    color = if (isDefLine) androidx.compose.ui.graphics.Color(0xFF007ACC) else androidx.compose.ui.graphics.Color(0xFF858585),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.width(36.dp),
                                )
                                Text(
                                    line.take(120),
                                    color = if (isDefLine) androidx.compose.ui.graphics.Color(0xFFD4D4D4) else androidx.compose.ui.graphics.Color(0xFFAAAAAA),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                    androidx.compose.material3.HorizontalDivider(color = androidx.compose.ui.graphics.Color(0xFF333333))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { lspTypeDefResult = null }) {
                            Text("Close", color = androidx.compose.ui.graphics.Color(0xFF888888), fontSize = 12.sp)
                        }
                        Spacer(Modifier.width(4.dp))
                        TextButton(
                            onClick = {
                                val fp = peek.filePath
                                // TB08 (P4d): identity match — a peek target whose
                                // spelling differs from the open tab resolves to the
                                // EXISTING tab instead of opening a duplicate.
                                val matchTd = tabs.firstOrNull {
                                    com.codespace.ide.util.CanonicalPaths.sameFileIdentity(it.path, fp)
                                }
                                if (matchTd == null) {
                                    tabs.add(EditorTab(
                                        id = fp,
                                        path = fp,
                                        name = fp.substringAfterLast('/'),
                                        content = loadFileContent(fp),
                                        language = Language.fromPath(fp),
                                        isDirty = false,
                                        savedContent = loadFileContent(fp),
                                    ))
                                }
                                activeId = matchTd?.id ?: fp
                                lspTypeDefResult = null
                            }
                        ) {
                            Text("Go to Definition ->", color = androidx.compose.ui.graphics.Color(0xFF007ACC), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        // P26-1: LSP Find Implementations results overlay
        if (lspImplResults.isNotEmpty()) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { lspImplResults = emptyList() },
                containerColor = androidx.compose.ui.graphics.Color(0xFF252526),
                title = {
                    Text(
                        "Implementations (${lspImplResults.size})",
                        color = androidx.compose.ui.graphics.Color(0xFF4EC9B0),
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                },
                text = {
                    androidx.compose.foundation.lazy.LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(lspImplResults) { (path, line, snippet) ->
                            val fileName = path.substringAfterLast('/')
                            TextButton(
                                onClick = {
                                    val fp = path
                                    val matchImpl = tabs.firstOrNull {
                                        com.codespace.ide.util.CanonicalPaths.sameFileIdentity(it.path, fp)
                                    }
                                    if (matchImpl == null) {
                                        tabs.add(EditorTab(
                                            id = fp,
                                            path = fp,
                                            name = fp.substringAfterLast('/'),
                                            content = loadFileContent(fp),
                                            language = Language.fromPath(fp),
                                            isDirty = false,
                                            savedContent = loadFileContent(fp),
                                        ))
                                    }
                                    activeId = matchImpl?.id ?: fp
                                    lspImplResults = emptyList()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "$fileName:${line + 1}",
                                        color = androidx.compose.ui.graphics.Color(0xFF569CD6),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    Text(
                                        snippet.trim().take(100),
                                        color = androidx.compose.ui.graphics.Color(0xFFAAAAAA),
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { lspImplResults = emptyList() }) {
                        Text("Close", color = androidx.compose.ui.graphics.Color(0xFF888888), fontSize = 12.sp)
                    }
                },
            )
        }
    }
}

private val SAMPLE_TS = """
// Visual Node Code — TypeScript sample
interface User {
  id: string;
  name: string;
}

async function greet(user: User): Promise<string> {
  const message = `Hello, ${'$'}{user.name}!`;
  return message;
}

greet({ id: "1", name: "Ada" }).then(console.log);
""".trimIndent()

private val SAMPLE_PY = """
# Visual Node Code — Python sample
def fibonacci(n: int) -> list[int]:
    seq = [0, 1]
    while len(seq) < n:
        seq.append(seq[-1] + seq[-2])
    return seq[:n]

if __name__ == "__main__":
    print(fibonacci(10))
""".trimIndent()

/**
 * P25-LSP: Apply LSP TextEdits (JSONArray of {range: {start, end}, newText}) to content.
 * TextEdits are sorted from end to start so earlier edits don't shift positions of later ones.
 */
private fun applyTextEdits(content: String, edits: org.json.JSONArray): String {
    val editList = (0 until edits.length()).mapNotNull { i ->
        val edit = edits.optJSONObject(i) ?: return@mapNotNull null
        val range = edit.optJSONObject("range") ?: return@mapNotNull null
        val start = range.optJSONObject("start")
        val end = range.optJSONObject("end")
        if (start == null || end == null) return@mapNotNull null
        val newText = edit.optString("newText", "")
        TextEdit(
            startLine = start.optInt("line", 0),
            startChar = start.optInt("character", 0),
            endLine = end.optInt("line", 0),
            endChar = end.optInt("character", 0),
            newText = newText,
        )
    }.sortedByDescending { it.startLine * 100000 + it.startChar }

    var result = content
    val lines = result.split("\n").toMutableList()
    for (edit in editList) {
        if (edit.startLine >= lines.size) continue
        if (edit.startLine == edit.endLine) {
            // Single-line edit
            val line = lines[edit.startLine]
            val s = edit.startChar.coerceIn(0, line.length)
            val e = edit.endChar.coerceIn(0, line.length)
            lines[edit.startLine] = line.substring(0, s) + edit.newText + line.substring(e)
        } else {
            // Multi-line edit — replace from start to end
            val firstLine = lines[edit.startLine]
            val lastLine = if (edit.endLine < lines.size) lines[edit.endLine] else ""
            val before = firstLine.substring(0, edit.startChar.coerceIn(0, firstLine.length))
            val after = if (edit.endLine < lines.size) lastLine.substring(edit.endChar.coerceIn(0, lastLine.length)) else ""
            val replacement = before + edit.newText + after
            // Remove lines from startLine to endLine, insert replacement
            val newLines = lines.subList(0, edit.startLine) + replacement.split("\n") + lines.subList(minOf(edit.endLine + 1, lines.size), lines.size)
            lines.clear()
            lines.addAll(newLines)
        }
    }
    return lines.joinToString("\n")
}

private data class TextEdit(
    val startLine: Int,
    val startChar: Int,
    val endLine: Int,
    val endChar: Int,
    val newText: String,
)
/**
 * Decides how a file may be opened, in pixels rather than in a guessed line count.
 *
 * A single Compose text field cannot be taller than 262,143 px (Constraints), so a file whose
 * predicted layout height exceeds 90% of that is opened as a READ-ONLY PREVIEW of the first lines
 * that fit, with a thin note saying so. Refusing the open outright was the first version of this
 * guard and it was too strict: 5,000-line files had always opened.
 */
private fun openDecision(
    context: android.content.Context,
    content: String,
    fontSizeSp: Int,
    wrap: Boolean,
    fileName: String = "",
): com.codespace.ide.editor.EditorLayoutLimits.PreviewOrFull? {
    val dm = context.resources.displayMetrics
    val metrics = com.codespace.ide.editor.EditorLayoutLimits.Metrics(
        fontSizeSp = fontSizeSp.toFloat(),
        density = dm.density,
        fontScale = context.resources.configuration.fontScale,
        widthPx = dm.widthPixels,
    )
    val lines = 1 + content.count { it == '\n' }
    val avg = com.codespace.ide.editor.EditorLayoutLimits.averageLineChars(content, lines)
    val fitsHeight = com.codespace.ide.editor.EditorLayoutLimits.fits(lines, avg, metrics, wrap)

    // SPAN BUDGET (owner's ANR 2026-11-08, anr_...14-13-07-236): height alone declared a 5,000-line
    // .txt editable and the TEXT PAINT then walked its whole span array per drawn line and ANR'd.
    // The span count is measured ONCE here, on a buffer that already fits the height ceiling, so the
    // cost of measuring is bounded; plain text measures near zero.
    val visibleLines = com.codespace.ide.editor.EditorLayoutLimits.visibleLineEstimate(metrics)
    val spanMeasurement = com.codespace.ide.editor.EditorSpanCounter.measure(
        content, com.codespace.ide.editor.EditorSpanCounter.languageOf(fileName),
    )
    val spanPlan = com.codespace.ide.editor.EditorSpanBudget.plan(
        lineCount = lines,
        visibleLines = visibleLines,
        totalSpans = spanMeasurement.cappedTotal,
        fitsHeight = fitsHeight,
        averageLineChars = avg,
        sampledSpansPerLine = spanMeasurement.spansPerLine,
    )
    if (fileName.isNotEmpty()) {
        com.codespace.ide.diagnostics.AppOutputLog.log(
            com.codespace.ide.editor.EditorSpanBudget.describe(spanPlan, lines, fileName), "info",
        )
    }
    if (spanPlan.tier == com.codespace.ide.editor.EditorSpanBudget.Tier.EDIT) return null
    if (!fitsHeight) {
        val budget = com.codespace.ide.editor.EditorLayoutLimits.previewLineBudget(avg, metrics, wrap)
        return com.codespace.ide.editor.EditorLayoutLimits.PreviewOrFull(
            metricsText = com.codespace.ide.editor.EditorLayoutLimits.describe(metrics),
            content = com.codespace.ide.editor.EditorLayoutLimits.previewOf(content, budget),
            shownLines = budget,
            totalLines = lines,
            note = com.codespace.ide.editor.EditorLayoutLimits.previewMessage(budget, lines),
        )
    }
    // Height fits but the DRAW COST does not: page it so a page's own spans stay under budget.
    val pageLines = spanPlan.pageLines.coerceAtLeast(1)
    return com.codespace.ide.editor.EditorLayoutLimits.PreviewOrFull(
        metricsText = com.codespace.ide.editor.EditorLayoutLimits.describe(metrics),
        content = com.codespace.ide.editor.EditorLayoutLimits.previewOf(content, pageLines),
        shownLines = pageLines,
        totalLines = lines,
        note = com.codespace.ide.editor.EditorSpanBudget.temporaryNote() +
            " (highlighting this file would freeze the editor)",
    )
    val budget = com.codespace.ide.editor.EditorLayoutLimits.previewLineBudget(avg, metrics, wrap)
    return com.codespace.ide.editor.EditorLayoutLimits.PreviewOrFull(
        metricsText = com.codespace.ide.editor.EditorLayoutLimits.describe(metrics),
        content = com.codespace.ide.editor.EditorLayoutLimits.previewOf(content, budget),
        shownLines = budget,
        totalLines = lines,
        note = com.codespace.ide.editor.EditorLayoutLimits.previewMessage(budget, lines),
    )
}


