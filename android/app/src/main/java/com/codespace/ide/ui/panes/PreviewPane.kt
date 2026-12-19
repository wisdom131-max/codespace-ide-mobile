package com.codespace.ide.ui.panes

import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.RoundedCornerShape
import android.annotation.SuppressLint
import android.webkit.SslErrorHandler
import android.webkit.WebSettings
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.UserAgentMetadata
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import android.webkit.ValueCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.codespace.ide.domain.Language
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import org.json.JSONArray
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.automirrored.filled.*

// ─────────────────────────────────────────────────────────────────────────────
// PreviewPane — live preview for HTML/CSS/JS, Markdown, SVG, and local servers
// Shown as BottomTab.PREVIEW in ProjectShellScreen
// ─────────────────────────────────────────────────────────────────────────────

enum class PreviewMode(val label: String) {
    HTML("HTML"),
    MARKDOWN("Markdown"),
    SVG("SVG"),
    BROWSER("Browser"),
}

// ─────────────────────────────────────────────────────────────────────────────
// Shared preview state — lifted up to ProjectShellScreen so switching to a
// different bottom tab (Terminal, Problems, etc.) and back doesn't reset the
// active sub-tab or the connected URL.
// one address bar (typing a port in one used to "mirror" into the other because
// they were literally the same two variables) — each mode now gets its own.
// ─────────────────────────────────────────────────────────────────────────────
class PreviewState(initialMode: PreviewMode) {
    var activeMode by androidx.compose.runtime.mutableStateOf(initialMode)
    // Kept after the browser removal: a localhost link in the terminal still records the URL it
    // wanted opened, and the pending browser panel shows it. The new browser reads these back.
    var browserUrl by androidx.compose.runtime.mutableStateOf("http://localhost:3000")
    var browserInput by androidx.compose.runtime.mutableStateOf("http://localhost:3000")
}

@Composable
fun rememberPreviewState(): PreviewState {
    return remember { PreviewState(PreviewMode.HTML) }
}

private val BgDark      = Color(0xFF1E1E1E)
private val Surface     = Color(0xFF252526)
private val Border      = Color(0xFF3C3C3C)
private val TextPrimary = Color(0xFFD4D4D4)
private val TextMuted   = Color(0xFF717171)
private val Accent      = Color(0xFF007ACC)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewPane(
    activeFilePath: String = "",
    initialPort: Int? = null,
    externalState: PreviewState? = null,
    projectId: String? = null,
    onClosePreview: () -> Unit = {},
    onOpenLine: (String, Int) -> Unit = { _, _ -> },
) {
    // Rotation fix (#8): key the fullscreen Dialog on orientation so it gets a fresh,
    // correctly-sized window on rotation instead of being stuck at the pre-rotation size.
    val orientation = LocalConfiguration.current.orientation
    val context = LocalContext.current

    // PhaseX: Start LivePreviewServer when a project is active
    val projectRootPath = com.codespace.ide.util.ProjectPathResolver.resolveProjectRoot(context, projectId)
    LaunchedEffect(projectId) {
        if (projectRootPath != null && java.io.File(projectRootPath).exists()) {
            com.codespace.ide.preview.LivePreviewServer.start(projectRootPath)
        }
    }
    DisposableEffect(projectId) {
        onDispose {
            // Stop server when leaving preview or switching projects
            com.codespace.ide.preview.LivePreviewServer.stop()
        }
    }

    // Refresh trigger — increments when the user taps the refresh button to force a
    // re-read from disk. Without this, produceState only re-reads when activeFilePath
    // changes, so editing the file in the editor + pressing refresh shows stale content.
    var refreshTrigger by remember { mutableStateOf(0) }
    // P-LIVE: Read file content from disk whenever path changes OR refresh is triggered.
    // Also polls file lastModified every 500ms so edits made in the editor (which
    // writes to disk on every keystroke) show up in the preview instantly — no
    // manual refresh button press needed.
    val content by produceState(initialValue = "", key1 = activeFilePath, key2 = refreshTrigger) {
        if (activeFilePath.isNotBlank()) {
            var lastMod = 0L
            value = try { java.io.File(activeFilePath).readText() } catch (_: Exception) { "" }
            lastMod = try { java.io.File(activeFilePath).lastModified() } catch (_: Exception) { 0L }
            // Poll for file changes — editor writes to disk on every keystroke, so
            // we pick up changes within 500ms without needing a manual refresh.
            while (true) {
                kotlinx.coroutines.delay(500)
                val currentMod = try { java.io.File(activeFilePath).lastModified() } catch (_: Exception) { 0L }
                if (currentMod != lastMod) {
                    lastMod = currentMod
                    value = try { java.io.File(activeFilePath).readText() } catch (_: Exception) { "" }
                }
            }
        } else {
            value = ""
        }
    }
    val language = remember(activeFilePath) {
        when {
            activeFilePath.endsWith(".html") || activeFilePath.endsWith(".htm") -> Language.HTML
            activeFilePath.endsWith(".md") || activeFilePath.endsWith(".markdown") -> Language.MARKDOWN
            activeFilePath.endsWith(".svg") -> Language.XML
            activeFilePath.endsWith(".css") || activeFilePath.endsWith(".scss") -> Language.CSS
            activeFilePath.endsWith(".js") || activeFilePath.endsWith(".ts") -> Language.JAVASCRIPT
            else -> Language.HTML
        }
    }
    // Auto-detect mode from file language
    val defaultModeForFile = when (language) {
        Language.HTML                          -> PreviewMode.HTML
        Language.MARKDOWN                      -> PreviewMode.MARKDOWN
        Language.XML                           -> if (activeFilePath.endsWith(".svg")) PreviewMode.SVG else PreviewMode.HTML
        Language.CSS, Language.JAVASCRIPT,
        Language.TYPESCRIPT                    -> PreviewMode.HTML
        else                                   -> PreviewMode.HTML
    }

    // sharedState lives above this composable (in ProjectShellScreen), so switching bottom
    // tabs away and back doesn't reset the active mode or the connected URL. Reads/writes
    // below go straight through sharedState.X (Kotlin doesn't allow custom accessors on
    // local variables, so we reference the shared property directly rather than aliasing it).
    val sharedState = externalState ?: rememberPreviewState()
    // BUG-FIX (Goodluck report 2026-08-16): defaultModeForFile was computed correctly per
    // file type (HTML/MARKDOWN/SVG) but was DEAD CODE — never applied anywhere. sharedState
    // survives across file switches (by design, so manually switching tabs doesn't reset the
    // user's chosen mode), which meant opening an .svg file after an .html or .md file kept
    // showing the PREVIOUS file's mode (e.g. SVG content rendered through the HTML or
    // Markdown viewer) instead of switching to the SVG viewer. Auto-apply the detected mode
    // whenever the active file path actually changes — the user can still manually switch
    // modes afterwards for that same file if they want a different view.
    LaunchedEffect(activeFilePath) {
        sharedState.activeMode = defaultModeForFile
    }
    var showGuide by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }



    var pageTitle by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    // P48: Shared WebView instance for Browser mode — survives fullscreen
    // toggle without reloading the page. The same WebView is reused in both inline
    // and fullscreen, so scroll position, login state, and video playback are preserved.
    // First time this pane sees a deep-linked port (from the Ports panel), jump straight to
    // Browser mode pointed at it. Only fires on an actual initialPort change, not every
    // recomposition, so it doesn't fight with the user manually switching modes afterwards.
    LaunchedEffect(initialPort) {
        if (initialPort != null) {
            sharedState.activeMode = PreviewMode.BROWSER
            sharedState.browserUrl = "http://localhost:$initialPort"
            sharedState.browserInput = "http://localhost:$initialPort"
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // ── Top bar ─────────────────────────────────────────────────────────
        // heightIn(min=) instead of a fixed height() — at larger system font/display scale
        // ("zoom" in device Settings > Display), a fixed height clipped the mode-tab labels
        // and icons instead of growing to fit them.
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp)
                .background(Surface)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Mode tabs
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PreviewMode.entries.forEach { mode ->
                    val active = mode == sharedState.activeMode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (active) Accent.copy(alpha = 0.2f) else Color.Transparent)
                            .border(
                                width = if (active) 1.dp else 0.dp,
                                color = if (active) Accent else Color.Transparent,
                                shape = RoundedCornerShape(4.dp)
                            )
                            .clickable { sharedState.activeMode = mode }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            mode.label,
                            fontSize = 11.sp,
                            color = if (active) Accent else TextMuted,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            // Right controls
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = Accent,
                        strokeWidth = 2.dp,
                    )
                }
                // P45-4: Close button to dismiss the preview tab
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Close preview",
                    tint = TextMuted,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { onClosePreview() }
                )
                Icon(
                    Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = "How to use Preview",
                    tint = TextMuted,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { showGuide = true }
                )
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = "Refresh",
                    tint = TextMuted,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable {
                            // Force re-read from disk (editor writes to disk on every keystroke,
                            // but produceState above only re-reads when the path changes, not when
                            // the file content changes). Incrementing refreshTrigger retriggers
                            // produceState, which feeds fresh content into the WebView's update block.
                            refreshTrigger++
                            // Also tell the WebView to reload — covers the case where the content
                            // hasn't changed but the user just wants to re-render (e.g. external CSS).
                            when (sharedState.activeMode) {
                                PreviewMode.BROWSER -> webViewRef?.reload()
                                else -> webViewRef?.reload()
                            }
                        }
                )
                Icon(
                    Icons.Default.Fullscreen,
                    contentDescription = "Fullscreen preview",
                    tint = TextMuted,
                    modifier = Modifier.size(18.dp).clickable {
                        isFullscreen = true
                    }
                )
            }
        }


        HorizontalDivider(color = Border, thickness = 1.dp)


        // (Redundant "page title" strip removed 2026-07-06 — it repeated info already visible
        // in the mode tab pill above and the editor tab/filename, adding a dead breadcrumb row
        // under every Preview sub-tab for no benefit.)

        // ── How-to-use guide dialog ─────────────────────────────────────
        if (showGuide) {
            key(orientation) {
            AlertDialog(
                onDismissRequest = { showGuide = false },
                containerColor = Color(0xFF1E1E1E),
                titleContentColor = Color(0xFFD4D4D4),
                textContentColor = Color(0xFF9CDCFE),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Visibility, null, tint = Color(0xFFFF79C6), modifier = Modifier.size(20.dp))
                        Text("How to use Preview", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        PreviewGuideRow("HTML", Color(0xFF4EC9B0),
                            "Open any .html, .htm file. Full JS + CSS rendering. CSS files preview against demo elements. JS files capture console.log output.")
                        PreviewGuideRow("Markdown", Color(0xFF569CD6),
                            "Open any .md file. Rendered with dark-mode styling (h1–h4, code blocks, tables, blockquotes). Offline rendering with bundled marked.js.")
                        PreviewGuideRow("SVG", Color(0xFFF1FA8C),
                            "Open any .svg file. Rendered centered on a dark background. No JS.")
                        PreviewGuideRow("Browser", Color(0xFFFF79C6),
                            "Being rebuilt. The previous browser was archived on 19 December 2026 so its layout and sizing could be redesigned; the tab is empty until the new one lands.")
                        HorizontalDivider(color = Color(0xFF3C3C3C))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF252526))
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(Icons.Default.Lightbulb, null, tint = Color(0xFFF1FA8C), modifier = Modifier.size(14.dp))
                            Text("Tap ↺ to manually refresh. The preview auto-updates as you type — no refresh needed.", fontSize = 12.sp, color = Color(0xFFCCCCCC), lineHeight = 18.sp)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showGuide = false }) {
                        Text("Got it", color = Accent, fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            }
        }

        // ── Preview body ────────────────────────────────────────────────────
        // P48: Only render inline when NOT fullscreen — the shared WebView moves
        // to the fullscreen Dialog when isFullscreen is true, preventing duplicate WebViews
        if (!isFullscreen) {
            Box(Modifier.fillMaxSize()) {
                PreviewBody(
                onOpenLine = onOpenLine,
                    activeMode = sharedState.activeMode,
                    content = content,
                    language = language,
                    activeFilePath = activeFilePath,
                    browserUrl = sharedState.browserUrl,
                    projectRootPath = projectRootPath,
                    onWebView = { webViewRef = it },
                    onTitle = { pageTitle = it },
                    onLoading = { isLoading = it },
                )
            }
        }
    }

    // P-C: a verified save reloads the preview. The SSE channel existed since PhaseX with
    // zero callers, so "live preview" only refreshed when the user tapped reload.
    val previewReloadRevision by com.codespace.ide.preview.PreviewReloadBus.revision.collectAsState()
    LaunchedEffect(previewReloadRevision) {
        if (previewReloadRevision > 0L) {
            webViewRef?.reload()
        }
    }

    // ── Fullscreen overlay ───────────────────────────────────────────────────
    // Tapping the fullscreen icon opens the SAME preview content in a window-filling Dialog —
    // centered, with its own back/X so there's always a clear way out. Works identically for
    // every sub-tab (HTML, Markdown, SVG, Browser) since it just re-renders
    // the shared PreviewBody at fillMaxSize.
    if (isFullscreen) {
        key(orientation) {
        Dialog(
            onDismissRequest = { isFullscreen = false },
            // P25-4: usePlatformDefaultWidth=false makes it fill the screen.
            // decorFitsSystemWindows is NOT set to false — leaving it at the default (true)
            // means Android manages system bar insets normally and they are never hidden.
            // The previous fix incorrectly hid the status bar via a DisposableEffect, which
            // made the blank-status-bar bug permanent while in fullscreen instead of fixing it.
            // Full screen, edge to edge: the dialog itself must stop applying system-bar
            // insets, and the header row takes the top inset instead, so the page reaches
            // the bottom of the phone rather than sitting above a dead band.
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(BgDark),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .statusBarsPadding()
                        .background(Surface)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(
                                sharedState.activeMode.label,
                                fontSize = 12.sp,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Exit fullscreen",
                        tint = TextMuted,
                        modifier = Modifier
                            .size(22.dp)
                            .clickable {
                                isFullscreen = false
                            },
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    PreviewBody(
                onOpenLine = onOpenLine,
                        activeMode = sharedState.activeMode,
                        content = content,
                        language = language,
                        activeFilePath = activeFilePath,
                        browserUrl = sharedState.browserUrl,
                            projectRootPath = projectRootPath,
                        onWebView = { wv -> webViewRef = wv },
                        onTitle = { pageTitle = it },
                        onLoading = { isLoading = it },
                    )
                }
            }
        }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// PreviewBody — mode dispatch, shared between the inline pane and the fullscreen Dialog so
// both always render identically.
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun PreviewBody(
    activeMode: PreviewMode,
    content: String,
    language: Language,
    activeFilePath: String,
    browserUrl: String,
    projectRootPath: String?,
    onWebView: (WebView) -> Unit,
    onTitle: (String) -> Unit,
    onLoading: (Boolean) -> Unit,
    onOpenLine: (String, Int) -> Unit = { _, _ -> },
) {
    val consoleEntries by com.codespace.ide.preview.PreviewConsole.entries.collectAsState()
    Box(Modifier.fillMaxSize()) {
    when (activeMode) {
        PreviewMode.HTML      -> {
                // PhaseX: Use LivePreviewServer for project web files, inline for standalone
                val isWebFile = activeFilePath.endsWith(".html") || activeFilePath.endsWith(".htm") ||
                    activeFilePath.endsWith(".css") || activeFilePath.endsWith(".js") ||
                    activeFilePath.endsWith(".mjs")
                val useLiveServer = projectRootPath != null && isWebFile
                val liveUrl = if (useLiveServer && com.codespace.ide.preview.LivePreviewServer.isRunning()) {
                    if (activeFilePath.endsWith(".html") || activeFilePath.endsWith(".htm")) {
                        com.codespace.ide.preview.LivePreviewServer.getPreviewUrl(activeFilePath)
                    } else {
                        // CSS/JS file — serve the project root (index.html) so the
                        // preview shows the rendered page, and SSE reloads it on change
                        com.codespace.ide.preview.LivePreviewServer.getPreviewUrl("")
                    }
                } else null
                HtmlPreview(content, language, onWebView = onWebView, onTitle = onTitle, onLoading = onLoading, liveUrl = liveUrl)
            }
        PreviewMode.MARKDOWN  -> MarkdownPreview(content, activeFilePath, onWebView = onWebView, onLoading = onLoading, onOpenLine = onOpenLine)
        PreviewMode.SVG       -> {
            // P-A: SVG gets a real origin too, so external refs and @import inside the
            // document resolve instead of silently failing under about:blank.
            val svgServedUrl = if (projectRootPath != null && activeFilePath.endsWith(".svg") &&
                com.codespace.ide.preview.LivePreviewServer.isRunning()
            ) com.codespace.ide.preview.LivePreviewServer.getPreviewUrl(activeFilePath) else null
            SvgViewer(content = content, fileName = activeFilePath, onWebView = onWebView, servedBaseUrl = svgServedUrl)
        }
        // 2026-12-19 (owner): the browser was removed from this pane on purpose. The engine,
        // the chrome, the tab strip and the eight copilot tools were archived whole
        // (repo vn-code-archive, folder browser-removed-2026-12-19; restore point tag
        // browser-archive-2026-12-19 in this repo). The sub-tab stays, empty, so the new
        // browser's layout and sizing can be settled here before anything is wired back up.
        PreviewMode.BROWSER   -> BrowserPendingPanel(url = browserUrl)
    }
        if (activeMode != PreviewMode.BROWSER) {
            PreviewConsoleButton(
                entries = consoleEntries,
                onClear = { com.codespace.ide.preview.PreviewConsole.clear() },
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
            )
        }
        // Custom stylesheet editing: Markdown only, and in the pane's own overlay row so no
        // existing control moves.
        if (activeMode == PreviewMode.MARKDOWN) {
            PreviewThemeButton(modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Shared file-chooser bridge for every preview WebView (#9 hard-bucket fix).
// WebView never implements onShowFileChooser out of the box, so any
// <input type="file"> anywhere — a user-built upload form in HtmlPreview,
// or a CSV import — silently does nothing
// when tapped. This bridges WebView's chooser callback to a real Android
// document picker and feeds the result back into the page's JS callback.
// Supports both single-file and native multi-file (<input multiple>) inputs.
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun rememberOnShowFileChooser(): (ValueCallback<Array<Uri>>?, WebChromeClient.FileChooserParams?) -> Boolean {
    var pending by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val singleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        pending?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        pending = null
    }
    val multiLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        pending?.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
        pending = null
    }

    return onShowFileChooser@{ filePathCallback, params ->
        if (filePathCallback == null) return@onShowFileChooser false
        // A prior chooser that never got a result (e.g. page navigated away) must be
        // released here, not just overwritten — WebView leaks/hangs otherwise.
        pending?.onReceiveValue(null)
        pending = filePathCallback

        val acceptTypes = params?.acceptTypes?.filter { it.isNotBlank() && it != "*/*" } ?: emptyList()
        val mime = if (acceptTypes.size == 1) acceptTypes[0] else "*/*"
        val allowMultiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE

        try {
            if (allowMultiple) multiLauncher.launch(mime) else singleLauncher.launch(mime)
        } catch (_: Exception) {
            pending?.onReceiveValue(null)
            pending = null
        }
        true
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// HTML / CSS / JS Preview
// Renders file content directly; injects CSS resets and JS
// ─────────────────────────────────────────────────────────────────────────────
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HtmlPreview(
    content: String,
    language: Language,
    onWebView: (WebView) -> Unit,
    onTitle: (String) -> Unit,
    onLoading: (Boolean) -> Unit,
    liveUrl: String? = null,
) {
    val fileChooserHandler = rememberOnShowFileChooser()
    // Detect React/JSX content
    val isReact = content.contains("import React") || content.contains("from 'react'") ||
                  content.contains("from \"react\"") || content.contains("ReactDOM") ||
                  content.contains("useState") || content.contains("jsx")
    
    val html = remember(content, language, isReact) {
        when (language) {
            Language.CSS -> """
                <!DOCTYPE html><html><head>
                <meta name="viewport" content="width=device-width, initial-scale=1.0, minimum-scale=0.5, maximum-scale=6.0, user-scalable=yes">
                <style>$content</style>
                </head><body style="background:#fff;padding:16px;font-family:sans-serif;">
                <h2>CSS Preview</h2><p class="demo">Sample paragraph</p>
                <button class="demo">Button</button>
                <div class="demo" style="width:80px;height:80px;margin-top:12px;"></div>
                </body></html>
            """.trimIndent()
            Language.JAVASCRIPT, Language.TYPESCRIPT -> """
                <!DOCTYPE html><html><head>
                <meta name="viewport" content="width=device-width, initial-scale=1.0, minimum-scale=0.5, maximum-scale=6.0, user-scalable=yes">
                <style>body{background:#1e1e1e;color:#d4d4d4;font-family:monospace;padding:16px;}</style>
                </head><body>
                <div id="output" style="white-space:pre-wrap;"></div>
                <script>
                const _log=console.log;
                const out=document.getElementById('output');
                console.log=(...a)=>{out.textContent+=a.join(' ')+'\n';_log(...a)};
                try{ $content }catch(e){ out.textContent+='Error: '+e.message; }
                </script></body></html>
            """.trimIndent()
            else -> {
                if (isReact) {
                    // React/JSX support via Babel standalone
                    val reactCode = content
                        .replace("import React from 'react'", "")
                        .replace("import React from \"react\"", "")
                        .replace("import ReactDOM from 'react-dom'", "")
                        .replace("import ReactDOM from \"react-dom\"", "")
                        .replace("import { useState, useEffect, useRef } from 'react'", "")
                        .replace("import { useState, useEffect, useRef } from \"react\"", "")
                        .replace("import './", "// import './")
                        .replace("export default ", "// export default ")
                    """<!DOCTYPE html><html><head>
                    <meta name="viewport" content="width=device-width, initial-scale=1.0, minimum-scale=0.5, maximum-scale=6.0, user-scalable=yes">
                    <script src="https://cdn.jsdelivr.net/npm/react@18/umd/react.development.js"></script>
                    <script src="https://cdn.jsdelivr.net/npm/react-dom@18/umd/react-dom.development.js"></script>
                    <script src="https://cdn.jsdelivr.net/npm/@babel/standalone/babel.min.js"></script>
                    <style>body{margin:0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;background:#1e1e1e;color:#d4d4d4;}
                    *{box-sizing:border-box;}</style>
                    </head><body>
                    <div id="root"></div>
                    <script type="text/babel">
                    const { useState, useEffect, useRef } = React;
                    $reactCode
                    </script>
                    </body></html>"""
                } else {
                    content.ifBlank {
                        """<!DOCTYPE html><html><body style="background:#1e1e1e;color:#717171;display:flex;align-items:center;justify-content:center;height:100vh;font-family:sans-serif;">
                        <p>Open an HTML file to preview it here.</p></body></html>"""
                    }
                }
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                // P-ZOOM: Enable pinch-to-zoom for HTML preview
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        onLoading(true)
                        view?.evaluateJavascript(USER_AGENT_DATA_OVERRIDE_JS, null)
                    }
                    override fun onPageFinished(view: WebView?, url: String?) {
                        onLoading(false)
                        onTitle(view?.title ?: "")
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        onTitle(title ?: "")
                    }
                    override fun onShowFileChooser(
                        view: WebView?, filePathCallback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: WebChromeClient.FileChooserParams?,
                    ): Boolean = fileChooserHandler(filePathCallback, fileChooserParams)
                    // P-B: a blank preview is usually an exception in the page. Capture it.
                    override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                        com.codespace.ide.preview.PreviewConsole.add(
                            level = consoleLevel(msg),
                            message = msg?.message() ?: "",
                            source = msg?.sourceId() ?: "",
                            line = msg?.lineNumber() ?: 0,
                        )
                        return true
                    }
                }
                onWebView(this)
            }
        },
        update = { wv ->
            // P-RENDER: Use content-based key for inline HTML — html.take(64) was
            // always the template header for CSS/JS, so the WebView never reloaded.
            val lastTag = wv.tag as? String
            val currentTag = if (liveUrl != null) liveUrl else content.take(128)
            if (lastTag != currentTag) {
                wv.tag = currentTag
                if (liveUrl != null) {
                    // PhaseX: Load from LivePreviewServer — gets auto-reload via SSE
                    wv.loadUrl(liveUrl)
                } else {
                    wv.loadDataWithBaseURL("about:blank", html, "text/html", "UTF-8", null)
                }
            }
            onWebView(wv)
        },
        onRelease = { wv -> (wv.parent as? android.view.ViewGroup)?.removeView(wv) },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * Route one link tapped in a preview.
 *
 * Relative hrefs are resolved against the directory of the document being previewed, which is
 * the same rule the renderer used to resolve images: `../docs/a.md` from `docs/guide/b.md` lands
 * two directories up, not in the process working directory. A resolved file opens in the editor
 * at line 1; anything with a web scheme goes to the platform browser, because a preview pane
 * that navigates to a website is no longer a preview.
 */
private fun resolvePreviewLink(
    href: String,
    activeFilePath: String,
    context: android.content.Context?,
    onOpenLine: (String, Int) -> Unit,
) {
    val clean = href.substringBefore('#').substringBefore('?')
    if (clean.isBlank()) return
    val lower = clean.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("mailto:")) {
        if (context == null) return
        try {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(clean)))
        } catch (_: Exception) {}
        return
    }
    val base = java.io.File(activeFilePath).parentFile ?: return
    val target = try {
        java.io.File(base, clean).canonicalFile
    } catch (_: Exception) {
        java.io.File(base, clean)
    }
    if (target.exists()) onOpenLine(target.absolutePath, 1)
}

// ─────────────────────────────────────────────────────────────────────────────
// Markdown Preview — uses local MarkdownRenderer (offline, no CDN dependency)
// ─────────────────────────────────────────────────────────────────────────────
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MarkdownPreview(
    content: String,
    activeFilePath: String,
    onWebView: (WebView) -> Unit,
    onLoading: (Boolean) -> Unit,
    onOpenLine: (String, Int) -> Unit = { _, _ -> },
) {
    // P-RENDER: Use local MarkdownRenderer instead of CDN marked.js — works offline.
    val mdContext = androidx.compose.ui.platform.LocalContext.current
    var mdWebView by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(mdContext) { com.codespace.ide.preview.PreviewTheme.ensureLoaded(mdContext) }
    val customCss = com.codespace.ide.preview.PreviewTheme.css
    val html = remember(content, customCss) {
        // mermaid is only inlined when a diagram is actually present: it is ~1 MB.
        val diagramScript = if (com.codespace.ide.preview.MermaidAssets.hasMermaidFence(content)) {
            com.codespace.ide.preview.MermaidAssets.script(mdContext)
        } else null
        com.codespace.ide.editor.MarkdownRenderer.render(
            content,
            customCss = customCss,
            mermaidJs = diagramScript,
        )
    }

    // Editor → preview: VS Code calls this scrollPreviewWithEditor. The caret line becomes a
    // scroll ratio, so the two panes track each other without a block-to-line map.
    val syncLine = com.codespace.ide.preview.PreviewScrollSync.line
    val syncPath = com.codespace.ide.preview.PreviewScrollSync.filePath
    val totalLines = remember(content) { content.lines().size.coerceAtLeast(1) }
    LaunchedEffect(syncLine, syncPath, activeFilePath) {
        if (syncPath != null && syncPath == activeFilePath) {
            val ratio = com.codespace.ide.preview.PreviewScrollSync.ratio(syncLine, totalLines)
            mdWebView?.evaluateJavascript("window.vncodeScrollToRatio && window.vncodeScrollToRatio($ratio)", null)
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                // P-D: JS is required for the copy button, the double-tap-to-editor
                // mapping and for window.onerror to reach onConsoleMessage. The renderer
                // escapes user text before adding tags, so the document has no injectable
                // script surface of its own.
                settings.javaScriptEnabled = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                // P-ZOOM: Enable pinch-to-zoom
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        onLoading(true)
                    }
                    override fun onPageFinished(view: WebView?, url: String?) { onLoading(false) }
                    // P-D: the rendered document posts to a private scheme for the two
                    // gestures a preview cannot express on its own — "take me to the
                    // source line" and "this link is not a document".
                    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                        val target = url ?: return false
                        if (target.startsWith(PREVIEW_LINE_SCHEME)) {
                            val line = target.removePrefix(PREVIEW_LINE_SCHEME).toIntOrNull() ?: 0
                            if (line > 0) onOpenLine(activeFilePath, line)
                            return true
                        }
                        if (target.startsWith(PREVIEW_LINK_SCHEME)) {
                            val href = android.net.Uri.decode(target.removePrefix(PREVIEW_LINK_SCHEME))
                            resolvePreviewLink(href, activeFilePath, view?.context, onOpenLine)
                            return true
                        }
                        if (target.startsWith("http://") || target.startsWith("https://")) {
                            // Navigating the pane away from the document loses the render;
                            // hand the link to the platform browser instead.
                            try {
                                view?.context?.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(target),
                                    ),
                                )
                            } catch (_: Exception) {}
                            return true
                        }
                        return false
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                        com.codespace.ide.preview.PreviewConsole.add(
                            level = consoleLevel(msg),
                            message = msg?.message() ?: "",
                            source = msg?.sourceId() ?: "",
                            line = msg?.lineNumber() ?: 0,
                        )
                        return true
                    }
                }
                mdWebView = this
                onWebView(this)
            }
        },
        update = { wv ->
            mdWebView = wv
            // P-RENDER: Use content-based key — html.take(64) was always the template
            // header, so the WebView never reloaded when markdown content arrived.
            // MD-IMG: base = file:// URL of the file's directory so RELATIVE image
            // paths in the repo (images/logo.png) resolve correctly — VS Code parity
            // (markdown-language-features uses asWebviewUri + localResourceRoots for
            // the same net effect). Spaces/etc are percent-encoded per segment.
            // P-A: prefer the served origin. A file:// document cannot load remote
            // http(s) images, and cannot use fetch/localStorage at all; the loopback
            // origin can do both and still resolves repo-relative images.
            val servedDir = if (activeFilePath.isNotBlank() &&
                com.codespace.ide.preview.LivePreviewServer.isRunning()
            ) {
                val fileUrl = com.codespace.ide.preview.LivePreviewServer.getPreviewUrl(activeFilePath)
                fileUrl.substringBeforeLast('/') + "/"
            } else null
            val baseDir = java.io.File(activeFilePath).parent ?: "/"
            val baseUrl = servedDir ?: ("file://" + baseDir.split("/").map { seg ->
                if (seg.isEmpty()) "" else java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
            }.joinToString("/"))
            wv.settings.allowFileAccess = true
            val contentKey = content.take(128)
            if (wv.tag as? String != contentKey) {
                wv.tag = contentKey
                wv.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
            }
            onWebView(wv)
        },
        onRelease = { wv -> (wv.parent as? android.view.ViewGroup)?.removeView(wv) },
        modifier = Modifier.fillMaxSize(),
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// SVG Preview
// ─────────────────────────────────────────────────────────────────────────────
// ─────────────────────────────────────────────────────────────────────────────
// Browser Preview — points at localhost or any URL (e.g. running dev server)
// ─────────────────────────────────────────────────────────────────────────────
// P48: JavaScript to override navigator.userAgentData so Google/YouTube
// don't detect this as an embedded WebView and block login.
// Also overrides Sec-CH-UA, platform, mobile, and forces desktop viewport.
private const val USER_AGENT_DATA_OVERRIDE_JS = """
(function() {
  try {
    // Override navigator.userAgentData — Google checks this to detect WebViews
    Object.defineProperty(navigator, 'userAgentData', {
      get: function() {
        return {
          brands: [
            {brand: 'Google Chrome', version: '125'},
            {brand: 'Chromium', version: '125'},
            {brand: 'Not.A/Brand', version: '24'}
          ],
          mobile: false,
          platform: 'Windows'
        };
      },
      configurable: true
    });
  } catch(e) {}
  // Override navigator.platform to match desktop Chrome
  try {
    Object.defineProperty(navigator, 'platform', {
      get: function() { return 'Win32'; },
      configurable: true
    });
  } catch(e) {}
  // Override navigator.maxTouchPoints — 0 indicates a desktop (no touch)
  try {
    Object.defineProperty(navigator, 'maxTouchPoints', {
      get: function() { return 0; },
      configurable: true
    });
  } catch(e) {}
  // TEST-51-FIX: Add window.chrome object — Google checks for this to detect real Chrome.
  // Without it, Google shows "insecure browser" and blocks sign-in.
  try {
    if (!window.chrome) {
      window.chrome = {
        runtime: { id: undefined, onConnect: {}, onMessage: {}, connect: function(){}, sendMessage: function(){} },
        app: { isInstalled: false, InstallState: { DISABLED: 'disabled', INSTALLED: 'installed', NOT_INSTALLED: 'not_installed' }, RunningState: { CANNOT_RUN: 'cannot_run', READY_TO_RUN: 'ready_to_run', RUNNING: 'running' } },
        csi: function() { return { onloadT: Date.now(), pageT: 0, startE: Date.now(), tran: 15 }; },
        loadTimes: function() { return { commitLoadTime: Date.now()/1000, connectionInfo: 'h2', finishDocumentLoadTime: Date.now()/1000, finishLoadTime: Date.now()/1000, firstPaintAfterLoadTime: Date.now()/1000, firstPaintTime: Date.now()/1000, navigationType: 'Other', npnNegotiatedProtocol: 'h2', requestTime: Date.now()/1000, startDnsLoopTime: Date.now()/1000, startLoadTime: Date.now()/1000, timeToFirstByte: 0 }; }
      };
    }
  } catch(e) {}
  // TEST-51-FIX: Override navigator.webdriver — Google detects automation
  try {
    Object.defineProperty(navigator, 'webdriver', {
      get: function() { return false; },
      configurable: true
    });
  } catch(e) {}
})();
"""




// ─────────────────────────────────────────────────────────────────────────────
// PreviewGuideRow — used inside the how-to-use dialog
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun PreviewGuideRow(mode: String, accent: Color, description: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(accent.copy(alpha = 0.15f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(mode, fontSize = 10.sp, color = accent, fontWeight = FontWeight.Bold)
        }
        Text(description, fontSize = 12.sp, color = Color(0xFFCCCCCC), lineHeight = 18.sp, modifier = Modifier.weight(1f))
    }
}


/** Private navigation scheme used by the rendered markdown for "go to source line". */
private const val PREVIEW_LINE_SCHEME = "vncode://line/"

/**
 * Links inside a rendered Markdown document come back over a private scheme so the pane never
 * navigates away from the document it just rendered. A relative link is a repository file and
 * belongs in the editor; an absolute web link belongs in the browser.
 */
private const val PREVIEW_LINK_SCHEME = "vncode://link/"

/** Maps a WebView console message level to the preview console's own levels. */
private fun consoleLevel(msg: android.webkit.ConsoleMessage?): com.codespace.ide.preview.PreviewConsole.Level =
    when (msg?.messageLevel()) {
        android.webkit.ConsoleMessage.MessageLevel.ERROR -> com.codespace.ide.preview.PreviewConsole.Level.ERROR
        android.webkit.ConsoleMessage.MessageLevel.WARNING -> com.codespace.ide.preview.PreviewConsole.Level.WARN
        else -> com.codespace.ide.preview.PreviewConsole.Level.INFO
    }

// ─────────────────────────────────────────────────────────────────────────────
// BrowserPendingPanel — the Browser sub-tab, deliberately empty while its UI is
// redesigned. The previous browser (WebView engine, address bar, tab strip,
// find/zoom, permission prompts, fullscreen video, eight copilot tools) was
// removed on 2026-12-19 and archived whole:
//   repo vn-code-archive, folder browser-removed-2026-12-19
//   restore point: tag browser-archive-2026-12-19 (commit 41b7fad)
// Nothing here pretends to work. It is where sizing and layout get decided
// before any of it is wired back up.
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun BrowserPendingPanel(url: String) {
    Column(
        Modifier
            .fillMaxSize()
            .background(BgDark)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Default.Language, null, tint = Color(0xFFFF79C6), modifier = Modifier.size(18.dp))
            Text("Browser", fontSize = 15.sp, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Box(
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFFFF79C6).copy(alpha = 0.15f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) { Text("pending", fontSize = 10.sp, color = Color(0xFFFF79C6)) }
        }
        Text(
            "The old browser was removed on 19 December 2026 so its UI and sizing could be " +
                "designed properly. It is archived, not lost.",
            fontSize = 12.sp,
            color = TextPrimary,
            lineHeight = 18.sp,
        )
        if (url.isNotBlank()) {
            Text("Asked to open: $url", fontSize = 12.sp, color = Color(0xFF9CDCFE))
        }
        Text(
            "What the rebuild settles here: how much height the pane gives the page at every " +
                "window size, the address bar and tab strip, find and zoom, page permission " +
                "prompts, fullscreen video, and how the copilot drives it.",
            fontSize = 12.sp,
            color = TextMuted,
            lineHeight = 18.sp,
        )
    }
}
