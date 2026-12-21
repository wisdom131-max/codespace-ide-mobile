package com.codespace.ide

import android.app.Application
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.termux.terminal.JNI
import dagger.hilt.android.HiltAndroidApp
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import com.codespace.ide.editor.FeatureToggleStore
import com.codespace.ide.editor.ProjectSettingsStore
import com.codespace.ide.editor.KeyBindingRegistry
import com.codespace.ide.editor.settings.JsonSettingsStore
import com.codespace.ide.editor.textmate.TextMateEngineHolder
import com.codespace.ide.data.NotificationStore
import com.codespace.ide.diagnostics.AppOutputLog
import com.codespace.ide.ui.screens.SettingsUsageTracker

@HiltAndroidApp
class CodeSpaceApplication : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    /** How many activities are between onStart and onStop; zero means the app is not on screen. */
    @Volatile private var visibleActivities: Int = 0

    override fun onCreate() {
        // G21: the connector approval modes live on disk; the gate reads them without a Context,
        // so the cache has to be filled before any tool can run.
        runCatching { com.codespace.ide.agent.ManagedPolicy.load(this) }
        runCatching { com.codespace.ide.agent.ConnectorApproval.load(this) }
        // P4.4: attach the diagnostic sink before anything else can fail, so events from startup
        // onward survive a restart. A failure here leaves diagnostics memory-only - it must never
        // block startup.
        // 2026-12-14 (owner): keep the Render backend awake while the app is open and online, so a
        // connector tap never lands on a sleeping instance. Foreground only, best effort, and it
        // stops itself when there is no network. See BackendWarmup for the measured reason.
        try {
            val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager
            val hasNetwork = {
                val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            }
            // 2026-12-14 (owner): no visibility gate. The app is built to hold up in the background
            // like Termux, so the warmup keeps running whenever the process is alive and online.
            com.codespace.ide.data.BackendWarmup.start(hasNetwork = hasNetwork)
        } catch (_: Throwable) { /* a warmup must never block startup */ }
        // A resume is the one moment worth an immediate ping: Doze can freeze the loop while the app
        // is backgrounded, so coming back to the screen refreshes liveness instead of waiting for the
        // next tick. This is not a gate - the loop keeps running in the background too.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                visibleActivities++
                try {
                    val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                        as? android.net.ConnectivityManager
                    com.codespace.ide.data.BackendWarmup.pingNow {
                        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                        caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                    }
                } catch (_: Throwable) { /* never blocks a resume */ }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                if (visibleActivities > 0) visibleActivities--
            }
            override fun onActivityCreated(activity: android.app.Activity, bundle: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, bundle: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
        try {
            com.codespace.ide.agent.CopilotDiag.attach(
                java.io.File(filesDir, "diagnostics/copilot-events.jsonl"),
            )
        } catch (_: Throwable) { /* diagnostics never block startup */ }
        // A2 (2026-12-19): a command that finished while the app was closed still reports itself on
        // the next request. Attached here, beside the other durable sinks, and never allowed to
        // block startup.
        try {
            com.codespace.ide.agent.CommandNotifications.attach(
                java.io.File(filesDir, "diagnostics/finished-commands.txt"),
            )
        } catch (_: Throwable) { /* notifications stay memory-only, which is the old behaviour */ }
        // E9 (2026-12-19): a command that was still running when the app died reports itself on the
        // next request. The ledger is attached first, then reconciled, so the report lands in the
        // queue the prompt already drains. Both are best-effort: startup never blocks on this.
        try {
            com.codespace.ide.agent.RunLedger.attach(
                java.io.File(filesDir, "diagnostics/running-commands.tsv"),
            )
            com.codespace.ide.agent.RunLedger.reconcile()
        } catch (_: Throwable) { /* a lost ledger is the old behaviour: silence */ }
        // WAVE 5 (2026-12-20): point the goal store at its directory, so a plan survives a restart
        // and a bare "continue" resumes the same goal. Idempotent and never throws.
        try {
            com.codespace.ide.agent.goal.PlanState.attach(this)
        } catch (_: Throwable) { /* plans stay in memory, which is the old behaviour */ }
        // C2 (2026-12-20): the consolidation pass, run once per app start on its own low-priority
        // thread. Codex runs phase 2 "when a root session starts", asynchronously and in the
        // background; this is the same trigger for an app instead of a CLI. It takes a global lock,
        // so a second start cannot overlap the first, and it writes nothing at all when there is
        // nothing to merge (Codex's no-op gate). Never allowed to block or fail startup.
        try {
            Thread({
                runCatching {
                    com.codespace.ide.agent.facts.MemoryConsolidationPass
                        .consolidateIn(com.codespace.ide.agent.facts.FactsStore.memoryDir(this))
                }
            }, "memory-consolidation").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }.start()
        } catch (_: Throwable) { /* memory stays unconsolidated, which is the old behaviour */ }
        // OWNER REQUEST (2026-11-28): delete the previous thinking-tree schema once, at startup,
        // before any chat panel can read it. Those files are what kept a stale tree appearing in a
        // new chat. Idempotent (a marker stops it) and never blocks startup.
        try {
            val removed = com.codespace.ide.chat.ThinkingTreeStore.migrateOnce(filesDir)
            if (removed > 0) {
                com.codespace.ide.agent.CopilotDiag.record(
                    kind = com.codespace.ide.agent.CopilotDiag.Kind.SESSION,
                    name = "TREE_SCHEMA_PURGED",
                    ok = true,
                    detail = removed.toString() + " stale tree file(s) removed",
                )
            }
        } catch (_: Throwable) { /* a purge failure must never block startup */ }
        // BATCH10-P00 (advisor addendum 2026-10-18): BUILD STAMP is the FIRST Output
        // line — "[start] build <hash> run <n> <time>". The owner's saved logs then
        // always identify WHICH APK produced them (we were guessing before). The
        // line is also kept in AppOutputLog's protected buffer (survives Clear) and
        // shown in Settings → About.
        try { com.codespace.ide.diagnostics.AppOutputLog.log(com.codespace.ide.diagnostics.AppOutputLog.buildStampLine(), "info") }
        catch (_: Throwable) { /* never let a stamp failure block startup */ }
        // Advisor A.2 (2026-10-15, approved): persistent breadcrumb log init FIRST —
        // it reads the previous process exit (ApplicationExitInfo) and pins it on
        // disk before anything else can fail.
        com.codespace.ide.diagnostics.CrumbLog.logStartup(this)
        // BATCH6-P1 (advisor B2): main-thread watchdog — a frozen main thread is
        // sampled every second and pinned to the crumb log with fsync, so the
        // NEXT start shows exactly where it was stuck (the owner's tap ANR).
        com.codespace.ide.diagnostics.MainThreadWatchdog.start()
        // RG05/RG06 (2026-09-26): auto prefs-backup + fresh-install restore must run
        // BEFORE any store init — the first load of each prefs/JSON store then sees the
        // restored state (restores through the prefs API; never overwrites a surviving
        // backup with empty data).
        // PG10 (2026-09-27): startup phase marks at every init boundary — the
        // remaining chain's duration is now visible per-subsystem in the Output tab
        // ([perf] lines; PerfProbe.startupSummary() for the whole attributed chain).
        com.codespace.ide.editor.PerfProbe.markStartupPhase("app-create")
        com.codespace.ide.terminal.BackupManager.onAppStart(this)
        com.codespace.ide.editor.PerfProbe.markStartupPhase("prefs-backup-restore")
        // Initialize unified JSON settings store first — other stores delegate to it
        JsonSettingsStore.init(this)
        FeatureToggleStore.init(this)
        ProjectSettingsStore.init(this)
        // Custom OpenAI-compatible endpoint base URL (config, not a credential)
        com.codespace.ide.chat.CustomEndpointStore.init(this)
        // PERSIST-A: find-widget state (query + toggles) — plain prefs, cross-project.
        com.codespace.ide.editor.EditorFindState.init(this)
        // P4 (BATCH3): opt-in 402 failover flag (default OFF) — cached in memory
        // for the key-failover engine, which has no Context.
        // REMOVAL 4/7 repair: ChatImageAttachments deleted with the engine (its ChatRequest* types
        // lived in the deleted ChatProvider); pruneOldImages init call removed with the class.
        com.codespace.ide.editor.PerfProbe.markStartupPhase("stores-init")
        // Initialize TextMate engine (loads bundled grammars from assets)
        TextMateEngineHolder.get(this)
        com.codespace.ide.editor.PerfProbe.markStartupPhase("textmate-init")
        NotificationStore.init(this) // P-NOTIF-RESTRUCTURE: persisted settings + sound
        // Phase N: Register notification action handlers
        NotificationStore.registerActionHandler("view_logs") { _, _ ->
            // Opens the LSP output log — handled by ProjectShellScreen via activeOutputTarget
            AppOutputLog.log("[Notification] View Logs action triggered", "system")
        }
        NotificationStore.registerActionHandler("restart") { item, _ ->
            // BATCH9-P1c: REAL manual retry — was a log-only stub. The LSP
            // notification's dedup key is lsp:<LANGUAGE_NAME>:<event>; the language
            // is parsed from it and LspManager.manualRetry clears the rolling
            // crash window (FAILED_DISABLED only exits through this path) and
            // restarts from the last known workspace. Non-LSP keys keep the old
            // log-only behavior.
            val key = item.deduplicationKey
            val lang = key?.split(":")?.getOrNull(1)?.let { name ->
                runCatching { com.codespace.ide.domain.Language.valueOf(name) }.getOrNull()
            }
            if (key != null && key.startsWith("lsp:") && lang != null) {
                val accepted = com.codespace.ide.lsp.LspManager.manualRetry(lang, this)
                AppOutputLog.log("[Notification] Restart action: manual retry for ${lang.displayName} accepted=$accepted", "system")
            } else {
                AppOutputLog.log("[Notification] Restart action triggered (no LSP language in dedup key: $key)", "system")
            }
        }
        SettingsUsageTracker.init(this)
        // OWNER DIRECTIVE (2026-11-24): one full wipe of the thinking tree before the rebuild.
        val treePrefs = getSharedPreferences("thinking_tree_wipe", MODE_PRIVATE)
        if (!treePrefs.getBoolean("thinking_tree_wiped_v1", false)) {
            val n = com.codespace.ide.chat.ThinkingTreeStore.wipeAll(this)
            treePrefs.edit().putBoolean("thinking_tree_wiped_v1", true).apply()
            android.util.Log.i("ThinkingTree", "wiped " + n + " stored trees before the rebuild")
        }
        // OWNER DECISION (2026-11-24): the downloaded speech model is deleted permanently. This runs
        // once; the asr folder is removed from both the shared and the private home and is never
        // fetched again because nothing asks for it any more.
        val speechWipe = getSharedPreferences("speech_model_wipe", MODE_PRIVATE)
        if (!speechWipe.getBoolean("done_v1", false)) {
            com.codespace.ide.agent.models.ModelDownloads.deleteSpeechModel(this)
            speechWipe.edit().putBoolean("done_v1", true).apply()
        }
        // OWNER REPORT (2026-11-24): counts recorded by scrolling were making "Commonly Used" list
        // settings nobody touched. Wiped once; from here on only real taps count.
        val usageReset = getSharedPreferences("settings_usage_reset", MODE_PRIVATE)
        if (!usageReset.getBoolean("wiped_v2", false)) {
            SettingsUsageTracker.reset()
            usageReset.edit().putBoolean("wiped_v2", true).apply()
        } // P-SETTINGS-RESTRUCTURE: track setting usage for "Commonly Used" ranking
        KeyBindingRegistry.init(this) // Load persisted keybinding overrides
        super.onCreate()
        // OWNER REPORT (2026-11-24): connectors timed out because nothing kept the server
        // warm. Started here, once, before any chat can ask for a tool.
        com.codespace.ide.agent.McpClientManager.startKeepWarm(this)
        // PROJECT NINE 10.27: fetch the trained embedding model in the background. Search works
        // on the built-in matcher until it is verified, so this can never block a cold start.
        // The trained search model is fetched once, and a copy is kept in the owner's own backup
        // so a reinstall restores it instead of downloading 110MB again. Both are best effort:
        // a missing token or backend only means the download path is used.
        val embedBackend = runCatching {
            com.codespace.ide.BuildConfig.API_BASE_URL.removeSuffix("/api/v1")
        }.getOrDefault("")
        val embedToken = runCatching {
            com.codespace.ide.data.SecureTokenStore(this).lastAccessToken ?: ""
        }.getOrDefault("")
        com.codespace.ide.agent.embedding.TrainedEmbeddings.ensure(this, embedBackend, embedToken)
        // MK-RESTRUCTURE v2: endpoint registry must be initialized (prefs +
        // legacy migration + provider sync) BEFORE anything enumerates providers.
        try { com.codespace.ide.chat.CustomEndpointStore.init(this) } catch (_: Exception) { }
        // G-E-a capability table (INERT: switch OFF by default; nothing reads
        // it yet — the gate returns the provider constant unchanged until the
        // owner flips it after the device pass; init is poison-safe by design).
        // REMOVAL 4/7: model-capability init calls removed with the capabilities package.
        // X7 fix: Start Agent API server on app launch so the MCP status indicator
        // is green from startup, not just when a terminal session is created.
        // start() no-ops if already running, so this is safe to call here.
        com.codespace.ide.agent.AgentApiServer.start(this)
        // IG03 (P3d): tasks.json was written but NEVER restored — "re-scheduled on
        // app restart" existed only in KDoc while restoreAll() had zero callers, so
        // schedule() reported success for a persistence that did not exist beyond
        // process lifetime. One call at startup makes the claim true. Failures are
        // swallowed here the same way surrounding init is: startup must not die on
        // a corrupt tasks.json (readTasks already degrades bad JSON to an empty task set).
        try { com.codespace.ide.agent.AgentScheduler.restoreAll(this) } catch (_: Exception) { }
        // PR13 (P4a-2): restore last-known TaskRunner states; any entry persisted
        // as RUNNING died with the old process — swept to FAILED with an honest
        // interruption message. Swallowed like the surrounding init calls.
        try { com.codespace.ide.project.TaskRunner.restorePersistedState(this) } catch (_: Exception) { }
        com.codespace.ide.editor.PerfProbe.markStartupPhase("onCreate-end")
        // CRITICAL: Do NOT acquire WakeLocks or start foreground service here.
        //
        // TECNO HiOS power management kills apps that acquire WakeLocks + start FGS
        // immediately on process startup — especially on restart after being killed.
        // This was the root cause of the 16x crash loop: each restart acquired 2
        // WakeLocks + started FGS within 1 second → TECNO SIGKILL'd it → repeat.
        //
        // Termux does NOT do this — it only starts the service + WakeLock when a
        // terminal session is actually being created (from the Activity, not Application).
        // We match that pattern: service starts from TerminalPane's DisposableEffect.
        // C12-U6-b item 3 (advisor ruling 2026-10-23): the ONLY keep-alive work
        // at process start is a timestamp stamp for the crash-loop guard — a
        // plain file write. No WakeLock, no FGS, nothing the old crash-loop
        // trigger (the block above) ever touched: AppKeepAlive starts the
        // service >= 5 s after the FIRST MainActivity.onResume, visible-only,
        // and skips entirely when the guard detects a fresh crash or rapid
        // restarts.
        try {
            com.codespace.ide.terminal.AppKeepAlive.recordProcessStart(this)
        } catch (_: Exception) { }
        installCrashLogger()
        installNativeCrashHandler()
    }

    /**
     * Covers the crash class installCrashLogger() CANNOT see: native signal crashes
     * (SIGSEGV/SIGABRT/SIGBUS/SIGILL/SIGFPE) never reach a JVM UncaughtExceptionHandler at
     * all -- they're handled by the kernel/debuggerd directly. This is exactly the "signal
     * 11" crash class this app has hit before, so a real device crash going completely
     * unlogged (empty CrashLog on the backend after a confirmed device crash) points
     * straight at this gap. See pty_native.c's native_crash_handler for what gets written
     * (minimal, async-signal-safe only) and MainActivity.readAndUploadCrashLogs() for how
     * it gets picked up and streamed to the agent on the next successful launch.
     */
    private fun installNativeCrashHandler() {
        try {
            val dir = File(filesDir, "crash_logs").apply { mkdirs() }
            val path = File(dir, "native_crash_pending.txt").absolutePath
            JNI.installCrashHandler(path)
        } catch (e: Throwable) {
            Log.e("CodeSpaceApp", "Failed to install native crash handler: ${e.message}")
        }
    }

    /**
     * App-level PARTIAL_WAKE_LOCK — manually toggled by the user from the gear menu.
     *
     * NOT auto-acquired from onCreate() — that caused the TECNO crash loop (16 SIGKILLs
     * in 90 seconds because TECNO HiOS kills apps that acquire WakeLocks on startup).
     * Now matches Termux: the user explicitly toggles it when they need extra protection
     * (e.g. long-running terminal tasks).
     */
    private var appWakeLock: PowerManager.WakeLock? = null

    val isAppWakeLockHeld: Boolean get() = appWakeLock?.isHeld == true

    fun acquireAppWakeLock() {
        if (appWakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            appWakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "CodeSpaceIDE::AppWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
            Log.d("CodeSpaceApp", "App WakeLock acquired (manual)")
        } catch (e: Throwable) {
            Log.e("CodeSpaceApp", "Failed to acquire app WakeLock: ${e.message}")
        }
    }

    fun releaseAppWakeLock() {
        try {
            appWakeLock?.let { if (it.isHeld) it.release() }
            appWakeLock = null
            Log.d("CodeSpaceApp", "App WakeLock released (manual)")
        } catch (e: Throwable) {
            Log.e("CodeSpaceApp", "Failed to release app WakeLock: ${e.message}")
        }
    }

    /**
     * Writes any uncaught exception's full stack trace to a plain-text file in
     * filesDir/crash_logs/ BEFORE letting the crash proceed normally.
     *
     * Why: this app has no ADB/logcat access available during remote debugging sessions
     * (see AGENTS.md — "signal 11" and "app closes instantly on reopen" reports). Without
     * this, a real Android-level crash (as opposed to a terminal child-process crash, which
     * already prints its own message inside the terminal) is completely invisible to us.
     *
     * MainActivity reads and surfaces the latest file from this dir on next launch (see
     * MainActivity.kt's crash-log dialog) so the user can copy/paste it back to us — no
     * root, no ADB, no file manager needed.
     */
    private fun installCrashLogger() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val stackTrace = sw.toString()

            // 1. Local file fallback (works even with zero connectivity) — MainActivity
            //    reads this on next successful launch and shows a copy/paste dialog.
            try {
                val dir = File(filesDir, "crash_logs").apply { mkdirs() }
                // BUILD STAMP (owner order 2026-11-07): every crash log names the exact build it
                // came from, so a report can never be matched to the wrong commit again.
                val buildStamp = try {
                    val info = packageManager.getPackageInfo(packageName, 0)
                    val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
                    "Build: " + info.versionName + " (" + code + ") on " +
                        android.os.Build.MODEL + " / Android " + android.os.Build.VERSION.RELEASE
                } catch (_: Throwable) {
                    "Build: unknown"
                }
                val header = "Thread: " + thread.name + "\nTime: " + stamp + "\n" + buildStamp + "\n\n"
                File(dir, "crash_$stamp.txt").writeText(header + stackTrace)
                dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
            } catch (_: Throwable) { /* never let logging interfere with the real crash */ }

            // 2. Stream it to the agent on a BACKGROUND thread — doing network I/O on
            //    the crashing thread (often the main thread) throws
            //    NetworkOnMainThreadException, which was silently swallowed by the
            //    catch block, meaning crash logs were NEVER uploaded. Now we spawn a
            //    daemon thread so the network call actually executes, and the crashing
            //    thread can proceed to chain the original handler immediately.
            Thread {
                try {
                    reportCrashOverNetwork(thread.name, stamp, stackTrace)
                } catch (_: Throwable) { /* best-effort only */ }
            }.start()

            // Chain to the original handler so normal Android crash behavior (dialog,
            // process kill, ANR reporting) still happens exactly as before.
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    /**
     * POSTs the crash directly to the CodeSpace IDE Superagent's reportCrash backend
     * function, which stores it in the CrashLog entity. The agent can read it back with
     * read_entities the moment the user says "it crashed again" — no file transfer step.
     * Blocking call on the crashing thread is intentional: the process is about to die
     * either way, and a 4s timeout is cheap insurance against losing the only copy of a
     * crash we can't otherwise see (no ADB/logcat access to this device).
     */
    private fun reportCrashOverNetwork(threadName: String, stamp: String, stackTrace: String) {
        val url = URL(CRASH_SINK_URL)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.setRequestProperty("Content-Type", "application/json")

        val body = JSONObject().apply {
            put("app_package", packageName)
            put("device_model", Build.MODEL)
            put("android_version", Build.VERSION.RELEASE)
            put("thread_name", threadName)
            put("stack_trace", stackTrace)
            put("app_version", BuildConfig.VERSION_NAME)
            put("version_code", BuildConfig.VERSION_CODE)
            put("git_hash", BuildConfig.GIT_HASH)
            put("device_timestamp", stamp)
            // P32: If this is the Compose concurrent change crash, flag it with state-object context
            if (stackTrace.contains("Unsupported concurrent change during composition")) {
                put("crash_type", "COMPOSE_CONCURRENT_CHANGE")
                put("active_threads", Thread.getAllStackTraces().keys.joinToString(", ") { it.name })
                // P32-CRASH-CONTEXT: Log sizes of all known global Compose state objects
                // so the exact state object involved in the next crash is directly identifiable
                try {
                    val appLog = com.codespace.ide.diagnostics.AppOutputLog
                    put("state_appoutputlog_lines_size", appLog.lines.size.toString())
                    put("state_appoutputlog_internal_size", appLog.internalLines.size.toString())
                    val notif = com.codespace.ide.data.NotificationStore
                    put("state_notificationstore_items_size", notif.items.size.toString())
                    put("state_appoutputlog_max", "500")
                    put("state_notificationstore_max", "50")
                } catch (e: Throwable) {
                    put("state_context_error", e.message ?: "unknown")
                }
            }
        }

        OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
        // RG01 (P4e): the response used to be read and IGNORED -- a dead endpoint
        // 404'd silently while the pipeline claimed to be working. The crash-time
        // POST stays best-effort (it races process death by design; the RELIABLE
        // path is MainActivity's next-launch retry of the persisted local file),
        // but a failure is now at least RECORDED instead of vanishing.
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299) {
            Log.e("CodeSpaceApp", "reportCrash POST failed with HTTP $code (best-effort; MainActivity will retry the persisted local file)")
        }
    }

}
