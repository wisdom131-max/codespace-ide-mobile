package com.codespace.ide.preview

import android.annotation.SuppressLint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Message
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * One WebView for browser mode, owned here instead of by the composable.
 *
 * Rotation was resetting the page because Compose discarded the AndroidView (the panel keys its
 * content on orientation, and the landscape layout is a different subtree). A WebView lives in a
 * view hierarchy, not in Compose state, so it has to be held somewhere that outlives
 * recomposition; the DOM, scroll position, history and form state then survive a rotate.
 *
 * The user agent is deliberately COHERENT rather than impressive. The old code forced a hardcoded
 * "Chrome/125 on Windows" string and a fake navigator.userAgentData. Sign-in providers and bot
 * checks compare the UA against the TLS/JS fingerprint and the engine's real version, so a client
 * claiming desktop Chrome 125 while running WebView 141 is exactly what "your browser is not
 * secure" means. We now report the engine's real version, with "; wv" removed.
 */
object BrowserSession {

    /** Where a long press landed, for the action sheet. */
    data class Target(val url: String, val isImage: Boolean, val anchorUrl: String?)

    /**
     * 2026-12-19 (owner): "you can now implement the multitab".
     *
     * A tab owns its own WebView, so history, scroll position, form state and any signed-in page
     * survive while another tab is in front. [webView] stays a single property on purpose: every
     * existing caller (the agent tools, downloads, long press, the user-agent switch) keeps asking
     * for "the browser" and gets the tab that is currently in front, so nothing that worked before
     * had to learn about tabs.
     */
    class Tab(val id: String, val view: WebView) {
        var title: String by androidx.compose.runtime.mutableStateOf("")
        var url: String by androidx.compose.runtime.mutableStateOf("")
    }

    private val openTabs = ArrayList<Tab>()
    private var tabCounter = 0

    var activeTabId: String? by androidx.compose.runtime.mutableStateOf(null)
        private set

    /** Bumped whenever the tab list or the active tab changes, so the strip recomposes. */
    var tabsRevision: Int by androidx.compose.runtime.mutableStateOf(0)
        private set

    val webView: WebView?
        get() = activeTab()?.view

    var desktopMode: Boolean = false
        private set

    fun tabs(): List<Tab> = openTabs.toList()

    fun activeTab(): Tab? = activeTabId?.let { id -> openTabs.firstOrNull { it.id == id } }

    fun newTab(context: Context, url: String? = null): Tab {
        val created = WebView(context.applicationContext)
        configure(created, context.applicationContext)
        val tab = Tab("tab-" + (++tabCounter), created)
        openTabs.add(tab)
        activeTabId = tab.id
        tabsRevision++
        url?.let { created.loadUrl(it) }
        return tab
    }

    fun switchTo(id: String): Boolean {
        if (openTabs.none { it.id == id }) return false
        activeTab()?.let { (it.view.parent as? android.view.ViewGroup)?.removeView(it.view) }
        activeTabId = id
        tabsRevision++
        return true
    }

    fun closeTab(id: String): Boolean {
        val idx = openTabs.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val gone = openTabs.removeAt(idx)
        (gone.view.parent as? android.view.ViewGroup)?.removeView(gone.view)
        try { gone.view.destroy() } catch (_: Throwable) {}
        if (activeTabId == id) {
            activeTabId = openTabs.getOrNull(idx.coerceAtMost(openTabs.size - 1))?.id
        }
        tabsRevision++
        return true
    }

    /** Records what a tab is showing; the strip reads it, nothing else changes. */
    fun noteTitle(view: WebView?, title: String) {
        openTabs.firstOrNull { it.view === view }?.let { it.title = title; tabsRevision++ }
    }

    fun noteUrl(view: WebView?, url: String) {
        openTabs.firstOrNull { it.view === view }?.let { it.url = url; tabsRevision++ }
    }

    /** Set by a long press; the action sheet reads and clears it. */
    var pendingLongPress: Target? by androidx.compose.runtime.mutableStateOf(null)

    /**
     * 2026-12-19 (owner): "untrusted prompts by pages making them limit me to only some controls".
     * A page's alert, confirm or prompt used to fall through to the platform dialog, and a page that
     * is waiting on one stops running its own JavaScript, so every control after it looks dead. The
     * page's question is now held here for the UI to answer, and answering it resumes the page.
     */
    /**
     * 2026-12-19 (owner, "build the three things VS Code's browser still has"): a page asking for
     * camera, microphone, geolocation or notifications. Nothing was answered before, so the site
     * concluded the browser refused and switched to its restricted mode. It is held here until the
     * pane answers, exactly like a JavaScript dialog, and the answer is remembered per origin for
     * the rest of the session so the page is not asked twice.
     */
    class PendingPermission(
        val origin: String,
        val kinds: List<String>,
        val grant: () -> Unit,
        val deny: () -> Unit,
    )

    var pendingPermission: PendingPermission? by androidx.compose.runtime.mutableStateOf(null)

    /** origin -> the kinds already allowed this session. Cleared with the view. */
    private val grantedOrigins = HashMap<String, MutableSet<String>>()

    fun rememberGrant(origin: String, kinds: List<String>) {
        grantedOrigins.getOrPut(origin) { HashSet() }.addAll(kinds)
    }

    fun alreadyGranted(origin: String, kinds: List<String>): Boolean =
        grantedOrigins[origin]?.containsAll(kinds) == true

    sealed class PendingDialog {
        data class Alert(val message: String, val result: android.webkit.JsResult) : PendingDialog()
        data class Confirm(val message: String, val result: android.webkit.JsResult) : PendingDialog()
        data class Prompt(
            val message: String,
            val default: String,
            val result: android.webkit.JsPromptResult,
        ) : PendingDialog()
    }

    var pendingDialog: PendingDialog? by androidx.compose.runtime.mutableStateOf(null)

    /** Fullscreen video is handed to the pane, which hosts the view over the whole window. */
    var onShowCustomView: ((android.view.View) -> Unit)? = null
    var onHideCustomView: (() -> Unit)? = null

    var onLongPress: ((Target) -> Unit)? = null
    var onRendererGone: (() -> Unit)? = null
    var onDownloadStarted: ((String) -> Unit)? = null

    fun attach(context: Context): WebView {
        activeTab()?.let { existing ->
            (existing.view.parent as? android.view.ViewGroup)?.removeView(existing.view)
            return existing.view
        }
        return newTab(context).view
    }

    fun release() {
        activeTab()?.let { (it.view.parent as? android.view.ViewGroup)?.removeView(it.view) }
    }

    fun destroy() {
        for (tab in openTabs.toList()) {
            (tab.view.parent as? android.view.ViewGroup)?.removeView(tab.view)
            try { tab.view.destroy() } catch (_: Throwable) {}
        }
        openTabs.clear()
        activeTabId = null
        tabsRevision++
    }

    fun applyUserAgent(context: Context, desktop: Boolean) {
        desktopMode = desktop
        webView?.let {
            it.settings.userAgentString = userAgent(context, desktop)
            it.reload()
        }
    }

    fun userAgent(context: Context, desktop: Boolean): String {
        val real = WebSettings.getDefaultUserAgent(context)
        return if (desktop) desktopUserAgentFrom(real) else mobileUserAgentFrom(real)
    }

    /**
     * The engine's own UA with the "wv" token removed: same Chrome major version, no WebView
     * branding. Coherence is the whole point - a UA that disagrees with the UA-CH metadata and
     * the JS APIs is what bot protection rejects.
     */
    /**
     * 2026-12-19 (owner): "I get restrictions a lot and untrusted prompts by pages making them limit
     * me to only some controls", and YouTube Shorts would not play. Two markers in the default
     * WebView agent give it away: "; wv" and "Version/4.0 ". A page that sees either serves a
     * degraded experience or refuses features outright. Removing both leaves a stock Chrome mobile
     * agent, which is what VS Code's embedded Chromium presents too.
     */
    fun mobileUserAgentFrom(real: String): String =
        real.replace("; wv", "").replace("Version/4.0 ", "")

    /** Desktop UA that still claims the engine's real version rather than an invented one. */
    fun desktopUserAgentFrom(real: String): String {
        val major = Regex("Chrome/(\\d+)").find(real)?.groupValues?.getOrNull(1) ?: "141"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView, appContext: Context) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            allowContentAccess = true
            allowFileAccess = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = userAgent(appContext, desktopMode)
        }
        // 2026-12-19 (owner): DevTools. Chrome only allows inspection while USB debugging is on,
        // and this mirrors it exactly: with developer options on, a desktop Chrome at
        // chrome://inspect sees this WebView and can drive it over CDP; with them off, nothing can
        // attach. Always-on debugging would have left a browser holding his logins inspectable by
        // any machine the phone is plugged into.
        val usbDebugging = try {
            android.provider.Settings.Global.getInt(
                appContext.contentResolver,
                android.provider.Settings.Global.ADB_ENABLED,
                0,
            ) == 1
        } catch (_: Throwable) {
            false
        }
        if (usbDebugging) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        attachDownloads(webView)
        attachLongPress(webView)
    }

    private fun attachLongPress(webView: WebView) {
        webView.setOnLongClickListener { view ->
            val wv = view as WebView
            val hit = wv.hitTestResult
            val url = hit.extra
            if (url.isNullOrBlank()) {
                false
            } else {
                when (hit.type) {
                    WebView.HitTestResult.IMAGE_TYPE -> {
                        onLongPress?.invoke(Target(url, isImage = true, anchorUrl = null))
                        true
                    }
                    WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                        // hit.extra is the image; the enclosing link is not exposed by the
                        // hit test, so offer the image actions only.
                        onLongPress?.invoke(Target(url, isImage = true, anchorUrl = null))
                        true
                    }
                    WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                        onLongPress?.invoke(Target(url, isImage = false, anchorUrl = url))
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun attachDownloads(webView: WebView) {
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                    .setMimeType(mimeType)
                    .addRequestHeader("User-Agent", userAgent)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setTitle(name)
                try {
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                } catch (_: Throwable) {
                    request.setDestinationInExternalFilesDir(
                        webView.context, Environment.DIRECTORY_DOWNLOADS, name,
                    )
                }
                val dm = webView.context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                onDownloadStarted?.invoke(name)
            } catch (_: Throwable) {
                // A refused download must not leave the browser looking dead.
            }
        }
    }

    /** Clients in one place, so browser mode cannot silently lose a handler again. */
    fun installClients(
        webView: WebView,
        onLoading: (Boolean) -> Unit,
        onTitle: (String) -> Unit,
        onNavChange: (canBack: Boolean, canForward: Boolean) -> Unit,
        onError: (String, String) -> Unit,
    ) {
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                onLoading(true)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                onLoading(false)
                val wv = view ?: return
                onTitle(wv.title ?: "")
                onNavChange(wv.canGoBack(), wv.canGoForward())
                CookieManager.getInstance().flush()
            }

            // Only a failed MAIN frame is an error page. The deprecated overload fired for every
            // subresource, so one broken avatar replaced a working page with "Cannot connect" —
            // that is the freeze that only a refresh cleared.
            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?,
            ) {
                if (request?.isForMainFrame != true) return
                onLoading(false)
                onError(request.url?.toString() ?: "", error?.description?.toString() ?: "Load failed")
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: android.webkit.SslErrorHandler?,
                error: android.net.http.SslError?,
            ) {
                handler?.proceed()
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                val scheme = url.substringBefore(':', "")
                val foreign = scheme !in setOf("http", "https", "about", "data", "blob", "file", "javascript")
                if (!foreign) return false
                return try {
                    view?.context?.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)),
                    )
                    true
                } catch (_: Throwable) {
                    true
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?,
            ): Boolean {
                // The renderer died (usually memory). Returning true keeps the app alive; the
                // pane rebuilds the view, which is what "tap refresh" was doing by hand.
                destroy()
                onRendererGone?.invoke()
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress == 100) onLoading(false)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                noteTitle(view, title ?: "")
                onTitle(title ?: "")
            }

            // 2026-12-19 (owner): the page's own questions are answered by the pane now.
            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: android.webkit.JsResult?,
            ): Boolean {
                if (result == null) return false
                pendingDialog = PendingDialog.Alert(message ?: "", result)
                return true
            }

            override fun onJsConfirm(
                view: WebView?,
                url: String?,
                message: String?,
                result: android.webkit.JsResult?,
            ): Boolean {
                if (result == null) return false
                pendingDialog = PendingDialog.Confirm(message ?: "", result)
                return true
            }

            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: android.webkit.JsPromptResult?,
            ): Boolean {
                if (result == null) return false
                pendingDialog = PendingDialog.Prompt(message ?: "", defaultValue ?: "", result)
                return true
            }

            // 2026-12-19 (owner): a video that goes fullscreen had nowhere to go, which is why
            // Shorts and full-screen players refused to play. The pane hosts the view itself.
            override fun onShowCustomView(
                view: android.view.View?,
                callback: CustomViewCallback?,
            ) {
                val host = onShowCustomView
                if (view == null || host == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                host(view)
            }

            override fun onHideCustomView() {
                onHideCustomView?.invoke()
            }

            // Popups and window.open used to open a window nobody displayed, so the page waited
            // forever for a handle it never got. Route the URL into this view instead.
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                val parent = view ?: return false
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val popup = WebView(parent.context.applicationContext)
                popup.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        request?.url?.toString()?.let { parent.loadUrl(it) }
                        return true
                    }
                }
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            /**
             * 2026-12-19 (owner, "build the three things VS Code's browser still has"): the old
             * handler answered by itself from the Android permission and never asked, and it granted
             * geolocation to every origin unconditionally. A page that gets a silent refusal switches
             * to its restricted mode, which is what "I get restrictions a lot" looked like. Now the
             * owner is asked once per origin, the answer holds for the session, and a kind the app
             * cannot legally use is denied with the reason named instead of failing mysteriously.
             */
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val origin = request.origin?.toString() ?: ""
                val kinds = request.resources?.map { kindName(it) } ?: emptyList()
                if (kinds.isEmpty()) { request.deny(); return }
                val refused = kinds.filter { !osAllows(it) }
                if (refused.isNotEmpty()) {
                    // Naming the missing Android permission is the difference between "the site is
                    // broken" and "this app was never given the camera".
                    request.deny()
                    com.codespace.ide.diagnostics.AppOutputLog.log("browser denied $kinds for $origin: no Android permission for $refused", "preview")
                    return
                }
                if (alreadyGranted(origin, kinds)) { request.grant(request.resources); return }
                pendingPermission = PendingPermission(
                    origin = origin,
                    kinds = kinds,
                    grant = { request.grant(request.resources) },
                    deny = { request.deny() },
                )
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?,
            ) {
                if (callback == null) return
                val source = origin ?: ""
                if (!osAllows("location")) {
                    callback.invoke(source, false, false)
                    return
                }
                if (alreadyGranted(source, listOf("location"))) {
                    callback.invoke(source, true, false)
                    return
                }
                pendingPermission = PendingPermission(
                    origin = source,
                    kinds = listOf("location"),
                    grant = { callback.invoke(source, true, false) },
                    deny = { callback.invoke(source, false, false) },
                )
            }
        }
    }

    @Suppress("unused")
    fun startDownload(context: Context, url: String, userAgent: String?, mimeType: String?) {
        try {
            val name = android.webkit.URLUtil.guessFileName(url, null, mimeType)
            val request = DownloadManager.Request(Uri.parse(url))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setTitle(name)
            userAgent?.let { request.addRequestHeader("User-Agent", it) }
            try {
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            } catch (_: Throwable) {
                request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, name)
            }
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            onDownloadStarted?.invoke(name)
        } catch (_: Throwable) {
        }
    }
    /** The resource constants turned into the words the owner will see in the dialog. */
    private fun kindName(resource: String): String = when (resource) {
        android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "camera"
        android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "microphone"
        android.webkit.PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> "protected media"
        android.webkit.PermissionRequest.RESOURCE_MIDI_SYSEX -> "MIDI device"
        else -> resource.substringAfterLast('/')
    }

    /** Whether Android itself would let this app use the kind the page is asking for. */
    private fun osAllows(kind: String): Boolean {
        val ctx = webView?.context ?: return false
        fun granted(permission: String): Boolean =
            ctx.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return when (kind) {
            "microphone" -> granted(android.Manifest.permission.RECORD_AUDIO)
            "camera" -> granted(android.Manifest.permission.CAMERA)
            "location" -> granted(android.Manifest.permission.ACCESS_FINE_LOCATION) ||
                granted(android.Manifest.permission.ACCESS_COARSE_LOCATION)
            else -> true
        }
    }

}
