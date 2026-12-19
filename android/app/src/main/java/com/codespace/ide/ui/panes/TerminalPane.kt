package com.codespace.ide.ui.panes

import android.content.Context
import android.graphics.Typeface
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.codespace.ide.terminal.ProotInstaller
import com.codespace.ide.environment.IdeEnvironment
import com.codespace.ide.terminal.TerminalSessionStore
import com.codespace.ide.data.NotificationStore
import com.codespace.ide.diagnostics.AppOutputLog
import com.codespace.ide.terminal.BackupManager
import com.codespace.ide.terminal.McpShellProfile
import android.content.ServiceConnection
import com.codespace.ide.terminal.TerminalService
import com.codespace.ide.terminal.SshProfileStore
import com.codespace.ide.terminal.TextExpansionStore
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.ui.text.style.TextOverflow
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Vibrator
import android.os.VibrationEffect
import android.os.Build
import android.net.Uri


internal class SimpleTerminalSessionClient : TerminalSessionClient {
    var onTextChanged: (() -> Unit)? = null
    /** TERMINAL-START-PERF one-shot: fires on this session's FIRST text update, then clears itself. */
    @kotlin.jvm.Volatile
    var firstFrameProbe: (() -> Unit)? = null
    var onTitleChanged: ((String?) -> Unit)? = null
    var onSessionFinished: (() -> Unit)? = null
    /** F1-1c: one-shot guard so the safety net relaunches a dying --cwd at most ONCE. */
    @kotlin.jvm.Volatile var relaunchedAfterEarlyExit: Boolean = false
    /**
     * F1-1c safety net: fires on EVERY unexpected (not expectedTeardown) session
     * finish with the exit code, from the session reader thread. Separate from
     * [onSessionFinished] on purpose — the active-view binding reassigns that
     * callback whenever a tab becomes visible, which would clobber a hook attached
     * at creation; this one survives the rebind.
     */
    @kotlin.jvm.Volatile var onEarlyExit: ((Int) -> Unit)? = null
    /** EXIT-9 FALSE-ALARM FIX (2026-10-03): true when the APP is intentionally
     *  closing/replacing this session — the SESSION FINISHED diag must then label
     *  it an expected teardown, never a crash / lmkd-OOM kill. */
    @kotlin.jvm.Volatile
    var expectedTeardown: Boolean = false
    var onCursorStateChange: ((Boolean) -> Unit)? = null
    var appContext: Context? = null

    fun initBell(ctx: Context) { /* sound pool reserved for future beep mode */ }
    fun releaseBell() {}

    // TP06 (2026-09-26): recency proxy for "a foreground process may be running" —
    // bumped on EVERY output batch, read by closeTab to decide whether killing the
    // shell needs a confirmation. Volatile: output arrives on the reader thread.
    @kotlin.jvm.Volatile
    var lastOutputAtMs: Long = 0L

    override fun onTextChanged(changedSession: TerminalSession) {
        lastOutputAtMs = android.os.SystemClock.elapsedRealtime()
        firstFrameProbe?.also { p -> firstFrameProbe = null; p() }
        onTextChanged?.invoke()
    }

    override fun onTitleChanged(changedSession: TerminalSession) {
        onTitleChanged?.invoke(changedSession.title)
    }

    override fun onSessionFinished(finishedSession: TerminalSession) {
        // Phase N: Notify terminal session ended
        val exitCode = finishedSession.exitStatus
        // F1-1c: fire the early-exit hook on every UNEXPECTED finish, before the
        // expectedTeardown/diag branches — the safety net must see it even while
        // the EXIT-9 diagnostics below run.
        if (!expectedTeardown) onEarlyExit?.invoke(exitCode)
        // EXIT-9 FALSE-ALARM FIX (2026-10-03): an INTENTIONAL teardown (placeholder
        // replaced by the real Ubuntu session, reattach cleanup, tab close) was
        // previously SIGKILLed -> exit=-9 -> "SIGNAL-DEATH signal=9 (lmkd/OOM kill)"
        // + a "Terminal session crashed" notification. It was our own kill all
        // along (proven: oomAdj=0, top-app cgroup, sysLowMemory=false on every
        // occurrence). Label it honestly and never report it as a crash.
        if (expectedTeardown) {
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "SESSION FINISHED (expected teardown): exit=" + exitCode +
                " — session intentionally closed/replaced by the app; NOT a crash",
                "terminal")
            onSessionFinished?.invoke()
            return
        }
        // ── EXIT-CODE DIAGNOSTICS (2026-09-05) ──────────────────────────────
        // HISTORY: an earlier blind fix attempt for the recurring exit-code-9
        // notification BROKE the terminal entirely and was fully reverted; the
        // real cause was never identified. Per instruction this adds DIAGNOSTICS
        // ONLY - capture the transcript at death so the actual reason becomes
        // visible in the Output tab (terminal channel). NO launch-behavior
        // change here; the isHarmless gating below is untouched.
        val deadTitle = try { finishedSession.title } catch (_: Exception) { null }
        val tailRaw = try {
            finishedSession.getEmulator()?.screen?.getTranscriptText()
        } catch (_: Exception) { null }
        val lastMeaningful = tailRaw?.lines()?.lastOrNull { it.isNotBlank() }?.take(100)
        // EXIT-9 EVIDENCE (2026-09-10): JNI.waitFor returns WEXITSTATUS for a normal
        // exit and NEGATIVE -WTERMSIG for a signal death. So exit=9 is a REAL 'exit 9'
        // (matches the useradd/groupadd wrapper 'already exists' path), while exit=-9
        // would mean SIGKILL (lmkd/OOM kill). Log which kind this was.
        val exitKind = if (exitCode < 0) {
            val sig = -exitCode
            val note = if (sig == 9) " (SIGKILL = lmkd/OOM kill)" else ""
            "SIGNAL-DEATH signal=" + sig + note
        } else {
            val note = if (exitCode == 9) " (matches useradd/groupadd wrapper already-exists)" else ""
            "REAL-EXIT code=" + exitCode + note
        }
        com.codespace.ide.diagnostics.AppOutputLog.log(
            "SESSION FINISHED diag: exit=" + exitCode + " [" + exitKind + "] title=" + (deadTitle ?: "?") +
            " lastLine=" + (lastMeaningful ?: "(blank transcript)"),
            "terminal")
        if (tailRaw != null) {
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "SESSION FINISHED transcript tail (exit=" + exitCode + "): " +
                tailRaw.takeLast(1200).replace('\n', ' '),
                "terminal")
        }
        // Exit code 9 = useradd/groupadd wrapper "already exists" (harmless, fires during
        // proot setup when apt-get tries to create a user that's already in /etc/passwd).
        // Don't show a crash notification for it — the terminal itself is still usable.
        // Exit code 0 = normal exit. Exit code 130 = Ctrl+C (SIGINT). Both are also fine.
        val isHarmless = exitCode == 0 || exitCode == 9 || exitCode == 130
        if (!isHarmless) {
            NotificationStore.notifyTerminalEvent(
                title = "Terminal session crashed",
                body = "Exit code: $exitCode — " + (lastMeaningful ?: "see Output tab (terminal channel) for the transcript tail"),
                isError = true,
            )
        }
        onSessionFinished?.invoke()
    }

    override fun onTerminalCursorStateChange(state: Boolean) {
        onCursorStateChange?.invoke(state)
    }
    override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
        if (text == null) return
        val ctx = appContext ?: return
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("terminal", text))
    }
    override fun onPasteTextFromClipboard(session: TerminalSession?) {
        val ctx = appContext ?: return
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = cm.primaryClip
        if (clip != null && clip.itemCount > 0) {
            val pasteText = clip.getItemAt(0).coerceToText(ctx)?.toString()
            if (pasteText != null) {
                session?.write(pasteText)
                // I2 — TERMINAL BRIDGE: command-like pastes surface the explain chip
                com.codespace.ide.terminal.TerminalAiBridge.recordPaste(pasteText)
            }
        }
    }
    override fun onBell(session: TerminalSession) {
        val ctx = appContext ?: return
        try {
            @Suppress("DEPRECATION")
            val v = ctx.getSystemService(android.content.Context.VIBRATOR_SERVICE) as? Vibrator
            if (v?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(80)
                }
            }
        } catch (_: Exception) {}
    }
    override fun onColorsChanged(session: TerminalSession) {}
    override fun setTerminalShellPid(session: TerminalSession, pid: Int) {
        // EXIT-9 DIAG (2026-09-10): memory pressure is RULED OUT by on-device evidence
        // (exit=-9 signal-9 with healthy sysAvailMb). Remaining suspect: Android 12+
        // PHANTOM PROCESS KILLER — a COUNT-based SIGKILL (default limit: 32 phantom
        // child processes per app) that fires exactly when a NEW child is spawned —
        // i.e. right at "Launching proot...". Log the app's live direct-child count
        // (what PPK counts toward its limit), the new child's oom_score_adj, and its
        // cgroup, so the next exit-9 event shows whether we were at/near the limit.
        try {
            val myPid = android.os.Process.myPid()
            var childCount = 0
            val childNames = StringBuilder()
            val procDir = java.io.File("/proc")
            procDir.listFiles()?.forEach { f ->
                val stat = runCatching { java.io.File(f, "stat").readText() }.getOrNull() ?: return@forEach
                // stat: pid (comm) state ppid ...
                val ppid = runCatching { stat.substringAfterLast(") ").split(" ")[1].toInt() }.getOrNull() ?: return@forEach
                if (ppid == myPid) {
                    childCount++
                    if (childNames.length < 300) {
                        val comm = runCatching { java.io.File(f, "comm").readText().trim() }.getOrDefault("?")
                        childNames.append(comm).append(' ')
                    }
                }
            }
            val oomAdj = runCatching { java.io.File("/proc/$pid/oom_score_adj").readText().trim() }.getOrDefault("?")
            val cgroup = runCatching { java.io.File("/proc/$pid/cgroup").readText().trim() }.getOrDefault("?")
            val diag = "[EXIT9-PHANTOM-DIAG] newChildPid=$pid oomAdj=$oomAdj directChildren=$childCount cgroup=$cgroup children: $childNames"
            android.util.Log.d("TerminalSession", diag)
            com.codespace.ide.diagnostics.AppOutputLog.log(diag, "terminal")
        } catch (e: Exception) {
            android.util.Log.d("TerminalSession", "EXIT9-PHANTOM-DIAG failed: ${e.message}")
        }
        // Move child process into foreground cgroup — PREVENTS phantom process killer (signal 31).
        // Android 12+ LMKD/phantom process killer kills child processes whose parent is NOT
        // a foreground service. setProcessGroup(pid, THREAD_GROUP_FOREGROUND) re-assigns
        // the child to the foreground cgroup, making Android treat it as a protected process.
        // WakeLock alone does NOT protect child processes on TECNO/Samsung Android 14.
        try {
            // Try TOP_APP first (highest priority cgroup — same as foreground UI).
            // Fallback to FOREGROUND if permission denied on some ROM builds.
            // setProcessGroup is a hidden API — call via reflection
            val m = android.os.Process::class.java.getMethod("setProcessGroup", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            m.invoke(null, pid, 5) // 5 = THREAD_GROUP_TOP_APP
            android.util.Log.d("TerminalSession", "setProcessGroup($pid, TOP_APP=5) — phantom kill protection active")
        } catch (_: Exception) {
            try {
                val m = android.os.Process::class.java.getMethod("setProcessGroup", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                m.invoke(null, pid, 1) // 1 = THREAD_GROUP_FOREGROUND
                android.util.Log.d("TerminalSession", "setProcessGroup($pid, FOREGROUND=1) — fallback protection active")
            } catch (e2: Exception) {
                android.util.Log.w("TerminalSession", "setProcessGroup failed entirely (non-fatal): ${e2.message}")
            }
        }
    }
    override fun getTerminalCursorStyle(): Int? = null
    override fun logError(tag: String?, message: String?) {
        Log.e(tag, message ?: "")
        // EXIT-CODE DIAGNOSTICS: emulator/JNI errors now visible in the Output tab too
        if (message != null) com.codespace.ide.diagnostics.AppOutputLog.log("term-err [" + (tag ?: "") + "] " + message, "terminal")
    }
    override fun logWarn(tag: String?, message: String?) {
        Log.w(tag, message ?: "")
        if (message != null) com.codespace.ide.diagnostics.AppOutputLog.log("term-warn [" + (tag ?: "") + "] " + message, "terminal")
    }
    override fun logInfo(tag: String?, message: String?) {
        Log.i(tag, message ?: "")
        // IME-DIAG (2026-09-06): route TerminalView IME/key logs (logInfo) to the Output
        // tab too — the emoji-input investigation needs these readable on-device without
        // logcat. Includes the unconditional non-ASCII IME-delivery diagnostics.
        if (message != null) com.codespace.ide.diagnostics.AppOutputLog.log("term [" + (tag ?: "") + "] " + message, "terminal")
    }
    override fun logDebug(tag: String?, message: String?) { Log.d(tag, message ?: "") }
    override fun logVerbose(tag: String?, message: String?) { Log.v(tag, message ?: "") }
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
    override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "", e) }
}

internal class SimpleTerminalViewClient : TerminalViewClient {
    var terminalView: TerminalView? = null
    // Shared font size — injected from TerminalPane state so all tabs + rotation stay in sync
    var currentTextSize: Int = 13
    var onFontSizeChanged: ((Int) -> Unit)? = null

    // Termux-exact constants from TermuxPreferenceConstants / TerminalView:
    // MIN_FONTSIZE=6, MAX_FONTSIZE=56, DEFAULT_FONTSIZE=13
    companion object {
        const val MIN_FONTSIZE     = 6
        const val MAX_FONTSIZE     = 56
        const val DEFAULT_FONTSIZE = 13
    }

    override fun onScale(scale: Float): Float {
        // Exact Termux TermuxTerminalViewClient.onScale() logic:
        // 'scale' here is TerminalView.mScaleFactor — the ACCUMULATED scale factor.
        // TerminalView does: mScaleFactor *= rawPinch; mScaleFactor = mClient.onScale(mScaleFactor)
        // We MUST return 1.0f to reset mScaleFactor back to neutral each call.
        // Without the 1.0f return, scale accumulates exponentially and font jumps wildly.
        //
        // Termux formula: newSize = (currentSize * scale + 0.5).toInt().coerceIn(MIN, MAX)
        // Threshold 0.9 / 1.1: ignore micro-wobbles from a two-finger touch that isn't a real pinch.
        if (scale < 0.9f || scale > 1.1f) {
            val newSize = (currentTextSize * scale + 0.5f).toInt().coerceIn(MIN_FONTSIZE, MAX_FONTSIZE)
            if (newSize != currentTextSize) {
                currentTextSize = newSize
                terminalView?.setTextSize(currentTextSize)
                onFontSizeChanged?.invoke(currentTextSize)
            }
        }
        return 1.0f   // ALWAYS reset mScaleFactor — prevents exponential accumulation
    }
    override fun onSingleTapUp(e: MotionEvent?) {
        val v = terminalView ?: return
        val emulator = v.mEmulator
        // URL detection on tap — matches Termux shouldOpenTerminalTranscriptURLOnClick
        // Uses Termux's full multi-scheme URL regex (TermuxUrlUtils)
        if (emulator != null && e != null) {
            // BATCH11-S1 (advisor report gap 2): ONE resolve per physical tap.
            // The vendored GestureAndScaleRecognizer routes BOTH onSingleTapUp
            // (at UP) and onSingleTapConfirmed (~300ms later) to this same
            // handler, so every tap used to run word/span/URL extraction AND the
            // whole resolve TWICE. Both callbacks carry the same MotionEvent
            // downTime; the second one inside the confirm window is a duplicate
            // and returns here (the first already ran the default tap path too).
            if (!tapDedupe.shouldHandle(e.downTime, System.currentTimeMillis())) {
                return
            }
            try {
                val colRow = v.getColumnAndRow(e, true)
                // BATCH8-P2 (advisor, owner device evidence 2026-10-18): OFF mode's soft
                // keyboard never opened — even without a tab switch. ROOT CAUSE (READ,
                // mine): BATCH7-P1's OFF gate did a bare `return` here, which swallowed the
                // DEFAULT tap path (requestFocus + showSoftInput) at the bottom of this
                // handler; before BATCH7, Off fell through to it. Correct semantics per
                // the advisor ruling: OFF skips LINK handling ONLY — no extraction, no
                // resolve, no probe — and ALWAYS continues to the default tap, so the
                // keyboard behaves identically in all four modes.
                val tapModeEarly = com.codespace.ide.terminal.LinkTapModeStore.current(v.context)
                val offMode = com.codespace.ide.terminal.LinkTapPolicy.skipsLinkHandling(tapModeEarly)
                if (offMode) {
                    com.codespace.ide.diagnostics.CrumbLog.crumbSync(
                        "tap", "mode OFF — link handling SKIPPED (no word/span/URL work); " +
                            "default tap path (focus + soft keyboard) continues " +
                            com.codespace.ide.diagnostics.CrumbLog.memorySnapshot(v.context),
                    )
                }
                if (colRow != null && colRow.size >= 2 && !offMode) {
                    val word = emulator.screen?.getWordAtLocation(colRow[0], colRow[1]) ?: ""
                    // A5-SPAN (2026-09-21): getWordAtLocation splits at whitespace, so a
                    // path with spaces ("My Project/src/Main.kt:42") was cut at the space and
                    // the resolver never saw the full token. Try a span match over the full
                    // WRAPPED line (same wrapped-line reconstruction getWordAtLocation uses);
                    // falls back to the legacy word for plain single-word tokens.
                    // BATCH11-S3: keep the wrapped-row TEXT + CHAR offset — the
                    // existence-gated expansion grows its chunk windows from THIS
                    // row text at tap time (window generation is pure; all probes
                    // run IO-side inside the async resolve).
                    var tapRowText: String? = null
                    var tapRowOffset = -1
                    val spanToken = try {
                        emulator.screen?.getWrappedLineAtLocation(colRow[0], colRow[1])?.let { wl ->
                            tapRowText = wl.text
                            tapRowOffset = wl.offset
                            com.codespace.ide.terminal.IdeTerminalBridge.extractFileLinkToken(wl.text, wl.offset)
                        }
                    } catch (_: Exception) { null }
                    // Full Termux URL regex — supports http/https/ftp/git/ssh/file/sftp/etc.
                    // BATCH7-P1: compiled ONCE (top-level TAP_URL_REGEX), and the match
                    // runs under the extraction deadline safety net — a very long word
                    // (a whole minified line is ONE word) can never hang the tap.
                    val urlMatch = try {
                        TAP_URL_REGEX.find(
                            com.codespace.ide.terminal.TerminalLinkExtractor.DeadlineCharSequence(
                                word,
                                System.nanoTime() + com.codespace.ide.terminal.TerminalLinkExtractor.EXTRACTION_DEADLINE_MS * 1_000_000,
                            )
                        )
                    } catch (_: Throwable) { null }
                    if (urlMatch != null) {
                        // A dev-server URL is only meaningful here; sending it to Chrome
                        // showed a page the browser could not reach half the time.
                        com.codespace.ide.preview.PreviewOpenUrl.open(v.context, urlMatch.value)
                        return
                    }
                    // A3: plain-text file-link detection - build errors print
                    // "src/Main.kt:42: unresolved reference" as PLAIN TEXT (not OSC-wrapped).
                    // Same tap position, same extracted word: try to resolve it as a
                    // project file path (absolute host / proot-guest / session-cwd-relative).
                    // ── Advisor Part 4 (2026-10-16): the staged Link tap mode ──────────
                    // Every stage boundary writes an fsynced breadcrumb: the LAST
                    // line in the crumb log shows exactly where a death happened.
                    // OFF / LOG_TOKEN / RESOLVE / FULL — set in Settings.
                    val tapMode = com.codespace.ide.terminal.LinkTapModeStore.current(v.context)
                    // BATCH6-P1 (advisor B3): log the MAPPING facts, not just the verdict —
                    // row/column as computed, the tapped row's text, the scroll topRow and
                    // the font size. An empty token now shows on-device whether the
                    // coordinate mapping or the parsing produced it.
                    val rowText = try {
                        emulator.screen?.getSelectedText(0, colRow[1], emulator.mColumns, colRow[1], true, true)?.take(120) ?: ""
                    } catch (_: Exception) { "" }
                    com.codespace.ide.diagnostics.CrumbLog.crumbSync(
                        "tap", "stage 1 done: extracted '" + (spanToken ?: word).take(80) + "' span=" + (spanToken != null) +
                            " (mode=" + tapMode + ") " + com.codespace.ide.diagnostics.CrumbLog.memorySnapshot(v.context),
                    )
                    // BATCH10-P0 (advisor Bug 2): DIAG-ONLY, NO BEHAVIOR CHANGE. One
                    // structured line per handler RUN (not per tap — two lines per
                    // physical tap are EXPECTED and are the point). Facts requested:
                    // mode + source, cwd + source (633 here; /proc value logs IO-side),
                    // roots count + loaded state, session id, unique run id. Everything
                    // here is a prefs or in-memory read — no new file/proc I/O on main.
                    val tapDiagId = tapDiagCounter.incrementAndGet()
                    val diagState = try {
                        com.codespace.ide.terminal.shellintegration.ShellIntegrationState.forSession(v.mTermSession)
                    } catch (_: Exception) { null }
                    com.codespace.ide.diagnostics.AppOutputLog.log(
                        "[TAPDIAG] id=" + tapDiagId +
                            " mode=" + tapMode + " source=link_tap_prefs" +
                            " span=" + (spanToken != null) +
                            " token='" + (spanToken ?: word).take(60) + "'" +
                            " projectId='" + projectId + "'" +
                            " roots=io-side(deferred)" +
                            " cwd633='" + (diagState?.currentCwd ?: "null") + "'" +
                            " sessionPid=" + (try { v.mTermSession?.pid ?: -1 } catch (_: Exception) { -3 }) +
                            " sessionHash=" + (try { System.identityHashCode(v.mTermSession) } catch (_: Exception) { -4 }) +
                            " lockedRoot='" + (try { lockedRootProvider?.invoke() } catch (_: Exception) { "<err>" }) + "'" +
                            " resolveScope=" + (resolveScope != null),
                        "terminal",
                    )
                    if (tapMode != com.codespace.ide.terminal.LinkTapModeStore.Mode.OFF) {
                        val mapLine = "[TAP] map: row=" + colRow[1] + " col=" + colRow[0] +
                            " topRow=" + v.topRow + " font=" + currentTextSize +
                            " rowText=\"" + rowText.replace('\n', ' ') + "\" token=\"" + (spanToken ?: word).take(80) + "\""
                        com.codespace.ide.diagnostics.AppOutputLog.log(mapLine, "terminal")
                        com.codespace.ide.diagnostics.CrumbLog.crumbSync("tap", mapLine.take(320))
                    }
                    // BATCH8-P2: OFF is excluded by the !offMode guard above — tapMode
                    // here is LOG_TOKEN / RESOLVE / FULL. (BATCH7's early `return` is gone:
                    // it swallowed the default tap path and killed the keyboard in Off.)
                    if (onFileLinkTap != null) {
                        val linkToken = (spanToken ?: word).trim()
                        // LOG_TOKEN: extract candidates and LOG them — NO file access.
                        if (tapMode == com.codespace.ide.terminal.LinkTapModeStore.Mode.LOG_TOKEN) {
                            val cands = com.codespace.ide.terminal.LinkCandidateBuilder.build(linkToken.trim().trimEnd(':', ',', ';'))
                            val candText = cands.joinToString(" | ") { c -> (if (c.explicit) "!" else "") + c.path + ":" + c.line + (if (c.col > 0) ":" + c.col else "") + "(" + c.origin + ")" }
                            com.codespace.ide.diagnostics.CrumbLog.crumbSync("tap", "stage 2 done (LOG_TOKEN, no file access): candidates=" + candText.take(200))
                            com.codespace.ide.diagnostics.AppOutputLog.log(
                                "[TAP] (Log token mode) candidates: " + candText, "terminal",
                            )
                            if (tapRowText != null) {
                                val winCount = com.codespace.ide.terminal.LinkExpansion.windows(tapRowText!!, tapRowOffset).size
                                com.codespace.ide.diagnostics.AppOutputLog.log(
                                    "[TAP] (Log token mode) expansion windows: " + winCount, "terminal",
                                )
                            }
                        } else if (com.codespace.ide.terminal.IdeTerminalBridge.isResolvableToken(linkToken)) {
                            // Advisor Part 3 (2026-10-16): resolve + exists + canonical
                            // work runs OFF the main thread with a 3s limit (hardening;
                            // NOT a claimed cause — the mode switch discriminates). The
                            // result posts back on this main-thread scope; the tap never
                            // blocks the UI thread on FUSE/proc I/O.
                            val scope = resolveScope
                            if (scope != null) {
                                com.codespace.ide.diagnostics.CrumbLog.crumbSync("tap", "stage 3 start: resolve dispatched async '" + linkToken.take(80) + "'")
                                // BATCH11-S1: ordered cwd context — built at TAP time via the
                                // provider (633 tracked cwd + this tab's initial dir, both
                                // in-memory reads; the /proc cwd is read IO-side).
                                val cwdCtx = try {
                                    cwdContextProvider?.invoke(v.mTermSession)
                                } catch (_: Exception) { null }
                                // BATCH11-S3: a NEW tap cancels the previous tap's
                                // in-flight resolve (advisor item 7) — one in-flight
                                // job per view, plus a per-tap request id so a stale
                                // result can never write messages or open files
                                // after a newer tap took over.
                                inFlightResolve?.cancel()
                                val myReqId = resolveReqCounter.incrementAndGet()
                                scope.launch {
                                    val r = com.codespace.ide.terminal.IdeTerminalBridge
                                        .resolveTappedFileLinkAsync(v.context, v.mTermSession, linkToken, projectId, lockedRootProvider?.invoke(), tapDiagId, cwdCtx, rowText = tapRowText, tapCharOffset = tapRowOffset)
                                    if (myReqId != resolveReqCounter.get()) {
                                        com.codespace.ide.diagnostics.CrumbLog.crumbSync("tap", "stage 3 done STALE (req " + myReqId + " superseded) — result dropped")
                                        return@launch
                                    }
                                    com.codespace.ide.diagnostics.CrumbLog.crumbSync(
                                        "tap", "stage 3 done: " +
                                            (if (r.file != null) "RESOLVED " + r.file.absolutePath + ":" + r.line
                                             else r.reason.name + (if (r.errorClass != null) "(" + r.errorClass + ")" else "")),
                                    )
                                    if (r.file != null && tapMode == com.codespace.ide.terminal.LinkTapModeStore.Mode.RESOLVE) {
                                        // RESOLVE mode: show the result, do NOT open.
                                        v.mTermSession?.write("\r\n[Link] Resolved (Resolve mode, not opened): " + r.file.absolutePath + ":" + r.line + (if (r.col > 0) " col " + r.col else "") + "\r\n")
                                        try {
                                            if (r.spanStart >= 0 && tapRowText != null && colRow != null) {
                                                val pieces = com.codespace.ide.terminal.LinkPaintOverlay.piecesFor(
                                                    v.mEmulator, colRow[1], tapRowText, r.spanStart, r.spanEnd)
                                                if (pieces != null) {
                                                    v.setLinkOverlay(pieces, com.codespace.ide.terminal.LinkPaintOverlay.expiresAt())
                                                }
                                            }
                                        } catch (_: Exception) {
                                            com.codespace.ide.diagnostics.CrumbLog.crumb("tap", "overlay mapping failed (non-fatal)")
                                        }
                                    } else if (r.file != null) {
                                        // D1 resolved-span overlay: the winning span, mapped to
                                        // cells, shown in the terminal for BOTH Resolve and Full
                                        // (detection can only underline the last chunk of an
                                        // unquoted spaces path — the overlay shows what the
                                        // resolver actually resolved).
                                        try {
                                            if (r.spanStart >= 0 && tapRowText != null && colRow != null) {
                                                val pieces = com.codespace.ide.terminal.LinkPaintOverlay.piecesFor(
                                                    v.mEmulator, colRow[1], tapRowText, r.spanStart, r.spanEnd)
                                                if (pieces != null) {
                                                    v.setLinkOverlay(pieces, com.codespace.ide.terminal.LinkPaintOverlay.expiresAt())
                                                }
                                            }
                                        } catch (_: Exception) {
                                            com.codespace.ide.diagnostics.CrumbLog.crumb("tap", "overlay mapping failed (non-fatal)")
                                        }
                                        com.codespace.ide.diagnostics.CrumbLog.crumbSync("tap", "stage 4 start: open " + r.file.absolutePath + ":" + r.line)
                                        onFileLinkTap?.invoke(r.file.absolutePath, r.line, maxOf(r.col, 0))
                                        com.codespace.ide.diagnostics.CrumbLog.crumbSync("tap", "stage 4 done: open handed to editor")
                                    } else if (r.reason == com.codespace.ide.terminal.LinkResolveReason.AMBIGUOUS) {
                                        // Real tie between distinct files — show the choice, never pick silently.
                                        com.codespace.ide.diagnostics.CrumbLog.crumb("tap", "AMBIGUOUS: " + r.ambiguousPaths.joinToString(" | "))
                                        v.mTermSession?.write("\r\n[Link] Multiple files match: " + r.ambiguousPaths.joinToString(" | ") + " — tap a more specific path\r\n")
                                    } else if (r.reason == com.codespace.ide.terminal.LinkResolveReason.DIRECTORY) {
                                        com.codespace.ide.diagnostics.CrumbLog.crumb("tap", "DIRECTORY match only (not opened as a file)")
                                        v.mTermSession?.write("\r\n[Link] That path is a directory (not opened as a file)\r\n")
                                    } else if (r.reason == com.codespace.ide.terminal.LinkResolveReason.TIMEOUT) {
                                        // TIMEOUT = the 3s probe budget was REALLY exceeded — the
                                        // only case where "storage busy" is an honest suggestion
                                        // (advisor: the old wording said it for EVERY failure).
                                        com.codespace.ide.diagnostics.CrumbLog.crumb("tap", "resolve TIMED OUT '" + linkToken.take(80) + "'")
                                        v.mTermSession?.write("\r\n[Link] Lookup timed out after probe budget (3s): " + linkToken + " — storage may be busy, see Output [TAP] lines\r\n")
                                    } else if (r.reason == com.codespace.ide.terminal.LinkResolveReason.ERROR) {
                                        com.codespace.ide.diagnostics.CrumbLog.crumb("tap", "resolve ERROR " + r.errorClass + " '" + linkToken.take(80) + "'")
                                        v.mTermSession?.write("\r\n[Link] Lookup failed: " + linkToken.trim().trimEnd(':', ',', ';') + " (error: " + (r.errorClass ?: "unknown") + ", see Output [TAP] lines)\r\n")
                                    } else {
                                        com.codespace.ide.diagnostics.CrumbLog.crumb("tap", "unresolved: no branch matched '" + linkToken.take(80) + "'")
                                        v.mTermSession?.write("\r\n[Link] File not found: " + linkToken.trim().trimEnd(':', ',', ';') + " (probed absolute, guest map, cwd, project roots)\r\n")
                                    }
                                }
                                // BATCH8-P2: FULL returns — a resolved file is about to open
                                // and take focus. RESOLVE does NOT: it shows the result without
                                // opening, so the terminal keeps the keyboard (owner sheet:
                                // the keyboard must open in every mode on a plain-text tap).
                                if (com.codespace.ide.terminal.LinkTapPolicy.returnsEarlyAfterDispatch(tapMode)) return
                            }
                            // Fallback (no scope wired — split panel edge): the old sync path.
                            // BATCH11-S1: same cwd context + honest ERROR wording as async.
                            val syncCwdCtx = try {
                                cwdContextProvider?.invoke(v.mTermSession)
                            } catch (_: Exception) { null }
                            val resolved = try {
                                com.codespace.ide.terminal.IdeTerminalBridge
                                    .resolveTappedFileLink(v.context, v.mTermSession, linkToken, projectId, lockedRootProvider?.invoke(), tapDiagId, syncCwdCtx)
                            } catch (t: Throwable) {
                                v.mTermSession?.write("\r\n[Link] Lookup failed: " + linkToken.trim().trimEnd(':', ',', ';') + " (error: " + t.javaClass.simpleName + ", see Output [TAP] lines)\r\n")
                                return
                            }
                            if (resolved != null) {
                                if (tapMode == com.codespace.ide.terminal.LinkTapModeStore.Mode.RESOLVE) {
                                    // BATCH8-P2: the sync fallback OPENED files in Resolve mode —
                                    // breaking the mode's show-without-open contract on the
                                    // scope-null edge. Parity with the async path now.
                                    v.mTermSession?.write("\r\n[Link] Resolved (Resolve mode, not opened): " + resolved.first.absolutePath + ":" + resolved.second + "\r\n")
                                } else {
                                    com.codespace.ide.diagnostics.CrumbLog.crumb(
                                        "tap", "resolved -> open " + resolved.first.absolutePath + ":" + resolved.second,
                                    )
                                    onFileLinkTap?.invoke(resolved.first.absolutePath, resolved.second, 0)
                                    return
                                }
                            }
                            // Advisor 1e (2026-10-15): a missing file must be VISIBLE,
                            // not silent — the owner tapped a link and got nothing.
                            com.codespace.ide.diagnostics.CrumbLog.crumb("tap", "unresolved: no branch matched '" + linkToken.take(80) + "'")
                            v.mTermSession?.write("\r\n[Link] File not found: " + linkToken.trim().trimEnd(':', ',', ';') + "\r\n")
                        }
                    }
                }
            } catch (t: Throwable) {
                // Advisor 1e (2026-10-15): a tap must NEVER close the app. The old
                // catch swallowed only Exception — an Error (AssertionError family)
                // would have escaped this boundary. Contain Throwable, pin it in the
                // persistent crumb log, keep the app alive.
                com.codespace.ide.diagnostics.CrumbLog.crumb(
                    "tap", "resolution threw " + t.javaClass.simpleName + ": " + (t.message ?: "").take(120),
                )
            }
        }
        // BATCH6-P1 (advisor B4): stage entry for the DEFAULT tap path too — if the
        // freeze lives in requestFocus/showSoftInput (a binder call into a stalled
        // IME process), the last fsynced crumb names it exactly.
        com.codespace.ide.diagnostics.CrumbLog.crumbSync("tap", "default tap path: requestFocus+showSoftInput start")
        v.requestFocus()
        val imm = v.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.showSoftInput(v, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        com.codespace.ide.diagnostics.CrumbLog.crumbSync("tap", "default tap path: done")
    }
    override fun shouldBackButtonBeMappedToEscape(): Boolean = false
    // TYPE_NULL is the correct input type (Termux default).
    // TYPE_TEXT_VARIATION_VISIBLE_PASSWORD is only needed for Samsung stock keyboards.
    // This device is TECNO — use TYPE_NULL (shouldEnforceCharBasedInput = false).
    override fun shouldEnforceCharBasedInput(): Boolean = false
    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
    override fun isTerminalViewSelected(): Boolean = true
    override fun copyModeChanged(copyMode: Boolean) {}
    // Key state tracking — Termux pattern for hardware keyboard modifier awareness
    private var ctrlKeyDown  = false
    private var altKeyDown   = false
    private var shiftKeyDown = false

    // Callbacks wired from TerminalPane so shortcuts can act on tab state
    // A3: plain-text file-link tap ("path/File.kt:42") -> open in editor.
    // D2 (advisor round 2026-10-19): the COLUMN rides along (1-based, LSP/gcc/
    // ripgrep convention; 0 or negative = start of line). Wired in TerminalPane.
    var onFileLinkTap: ((String, Int, Int) -> Unit)? = null
    // Project context for the tap resolver's workspace-root fallback (set at
    // view creation from the composable's projectId param).
    var projectId: String? = null
    // LOCKED-ROOT (2026-09-12): provider for the tap resolver's locked-root guard -
    // returns the ACTIVE terminal tab's lockedRootPath at tap time (null = unlocked).
    var lockedRootProvider: (() -> String?)? = null
    // Advisor Part 3 (2026-10-16): the pane's main-thread scope — when present, the
    // file-link resolve runs on Dispatchers.IO with a time limit and posts back here.
    var resolveScope: kotlinx.coroutines.CoroutineScope? = null
    // BATCH10-P0 (advisor Bug 2, 2026-10-18): DIAG-only unique tap-run id. Android's
    // GestureDetector fires onSingleTapUp AND onSingleTapConfirmed for ONE physical
    // tap (see GestureAndScaleRecognizer: BOTH route to mListener.onSingleTapUp), so
    // the handler runs TWICE per tap — every [TAPDIAG] pair with the same second and
    // DIFFERENT ids is one physical tap, making duplicates visible in the logs.
    private val tapDiagCounter = java.util.concurrent.atomic.AtomicInteger(0)

    // BATCH11-S1 (advisor approved design item 4): per-view tap dedupe gate — see
    // LinkTapDedupe. One Gate per view; both recognizer callbacks arrive on main.
    private val tapDedupe = com.codespace.ide.terminal.LinkTapDedupe.Gate()

    // BATCH11-S3 (advisor item 7): the current tap's in-flight async resolve — a
    // NEW tap cancels it; results older than resolveReqCounter are dropped.
    internal var inFlightResolve: kotlinx.coroutines.Job? = null
    internal val resolveReqCounter = java.util.concurrent.atomic.AtomicInteger(0)

    // BATCH11-S1: ordered cwd context for the resolver — VERIFIED 633 tracked cwd
    // FIRST, then the /proc cwd (resolver inserts it IO-side), then this tab's
    // recorded initial dir. A provider (not a frozen value) so a recomposition
    // can never leave the resolver with a stale cwd (Bug-2 class of defect).
    var cwdContextProvider: ((com.termux.terminal.TerminalSession?) -> com.codespace.ide.terminal.IdeTerminalBridge.CwdContext?)? = null

    var onNewTab:      (() -> Unit)? = null
    var onCloseTab:    (() -> Unit)? = null
    var onPrevTab:     (() -> Unit)? = null
    var onNextTab:     (() -> Unit)? = null
    var onClearScreen: (() -> Unit)? = null

    override fun readControlKey(): Boolean = ctrlKeyDown
    override fun readAltKey():     Boolean = altKeyDown
    override fun readShiftKey():   Boolean = shiftKeyDown
    override fun readFnKey():      Boolean = false

    override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean {
        val isCtrl  = e?.isCtrlPressed  == true
        val isAlt   = e?.isAltPressed   == true
        val _isShift = e?.isShiftPressed == true
        // Track modifier state for readControlKey()/readAltKey()
        if (keyCode == KeyEvent.KEYCODE_CTRL_LEFT  || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT)  { ctrlKeyDown = true;  return false }
        if (keyCode == KeyEvent.KEYCODE_ALT_LEFT   || keyCode == KeyEvent.KEYCODE_ALT_RIGHT)   { altKeyDown  = true;  return false }
        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) { shiftKeyDown = true; return false }
        // ── Termux-style Ctrl+Alt shortcuts ──
        // Ctrl+Alt+N = new tab, Ctrl+Alt+W = close tab
        // Ctrl+Alt+← / P = prev tab, Ctrl+Alt+→ / N = next tab
        // Ctrl+Alt+L = clear screen
        if (isCtrl && isAlt) {
            when (keyCode) {
                KeyEvent.KEYCODE_N                  -> { onNewTab?.invoke();      return true }
                KeyEvent.KEYCODE_W                  -> { onCloseTab?.invoke();    return true }
                KeyEvent.KEYCODE_P,
                KeyEvent.KEYCODE_DPAD_LEFT          -> { onPrevTab?.invoke();     return true }
                KeyEvent.KEYCODE_DPAD_RIGHT         -> { onNextTab?.invoke();     return true }
                KeyEvent.KEYCODE_L                  -> { onClearScreen?.invoke(); return true }
            }
        }
        // Ctrl+L = clear screen (common convention, non-destructive)
        if (isCtrl && keyCode == KeyEvent.KEYCODE_L && !isAlt) {
            session?.write("")  // form feed = clear
            return true
        }
        return false
    }

    override fun onKeyUp(keyCode: Int, e: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_CTRL_LEFT  || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT)  { ctrlKeyDown = false;  return false }
        if (keyCode == KeyEvent.KEYCODE_ALT_LEFT   || keyCode == KeyEvent.KEYCODE_ALT_RIGHT)   { altKeyDown  = false;  return false }
        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) { shiftKeyDown = false; return false }
        return false
    }

    override fun onLongPress(e: MotionEvent?): Boolean = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
    override fun onEmulatorSet() {
        terminalView?.setTerminalCursorBlinkerState(true, true)
    }
    override fun logError(tag: String?, message: String?) {
        Log.e(tag, message ?: "")
        // EXIT-CODE DIAGNOSTICS: emulator/JNI errors now visible in the Output tab too
        if (message != null) com.codespace.ide.diagnostics.AppOutputLog.log("term-err [" + (tag ?: "") + "] " + message, "terminal")
    }
    override fun logWarn(tag: String?, message: String?) {
        Log.w(tag, message ?: "")
        if (message != null) com.codespace.ide.diagnostics.AppOutputLog.log("term-warn [" + (tag ?: "") + "] " + message, "terminal")
    }
    override fun logInfo(tag: String?, message: String?) {
        Log.i(tag, message ?: "")
        // IME-DIAG (2026-09-06): route TerminalView IME/key logs (logInfo) to the Output
        // tab too — the emoji-input investigation needs these readable on-device without
        // logcat. Includes the unconditional non-ASCII IME-delivery diagnostics.
        if (message != null) com.codespace.ide.diagnostics.AppOutputLog.log("term [" + (tag ?: "") + "] " + message, "terminal")
    }
    override fun logDebug(tag: String?, message: String?) { Log.d(tag, message ?: "") }
    override fun logVerbose(tag: String?, message: String?) { Log.v(tag, message ?: "") }
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
    override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "", e) }
}

internal data class TabSession(
    val id: String,
    val name: String,
    val session: TerminalSession,
    val client: SimpleTerminalSessionClient,
    // Part B: non-null = this terminal is locked to a specific workspace root;
    // its workDir/$WORKSPACE_PATH resolve to this root at every (re)creation.
    // Null = unlocked (follows the app's active root at session creation).
    val lockedRootPath: String? = null,
    // V0-f-a (2026-10-06, owner design direction): this tab's OWN CWD at session
    // creation — recorded once, never re-resolved. The save path stamps it into
    // TerminalSessionStore per tab, and restore uses it so a restored tab starts
    // where IT was, not where the app's active root happens to point now (the
    // CWD-independence rule: roots and per-tab CWD are separate concepts).
    val initialWorkDir: String? = null,
)

// ── Built-in color schemes — matching Termux's bundled themes ──────────────────
internal object TerminalSchemes {
    data class Scheme(val name: String, val fg: Int, val bg: Int, val cursor: Int, val colors: IntArray)

    // Helper: apply a scheme to the static COLOR_SCHEME singleton that all TerminalColors instances reset from
    fun apply(scheme: Scheme) {
        val cs = com.termux.terminal.TerminalColors.COLOR_SCHEME
        cs.mDefaultColors[com.termux.terminal.TextStyle.COLOR_INDEX_FOREGROUND] = scheme.fg
        cs.mDefaultColors[com.termux.terminal.TextStyle.COLOR_INDEX_BACKGROUND] = scheme.bg
        cs.mDefaultColors[com.termux.terminal.TextStyle.COLOR_INDEX_CURSOR]     = scheme.cursor
        for (i in scheme.colors.indices.take(16)) cs.mDefaultColors[i] = scheme.colors[i]
    }

    val DARK = Scheme("Dark",
        fg     = 0xFFE5E5E5.toInt(),
        bg     = 0xFF000000.toInt(),
        cursor = 0xFFFFFFFF.toInt(),
        colors = intArrayOf(
            0xFF000000.toInt(), 0xFFCD0000.toInt(), 0xFF00CD00.toInt(), 0xFFCDCD00.toInt(),
            0xFF6495ED.toInt(), 0xFFCD00CD.toInt(), 0xFF00CDCD.toInt(), 0xFFE5E5E5.toInt(),
            0xFF7F7F7F.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFFFFFF00.toInt(),
            0xFF5C5CFF.toInt(), 0xFFFF00FF.toInt(), 0xFF00FFFF.toInt(), 0xFFFFFFFF.toInt()
        ))

    val DRACULA = Scheme("Dracula",
        fg     = 0xFFF8F8F2.toInt(),
        bg     = 0xFF282A36.toInt(),
        cursor = 0xFFBBBBBB.toInt(),
        colors = intArrayOf(
            0xFF21222C.toInt(), 0xFFFF5555.toInt(), 0xFF50FA7B.toInt(), 0xFFF1FA8C.toInt(),
            0xFFBD93F9.toInt(), 0xFFFF79C6.toInt(), 0xFF8BE9FD.toInt(), 0xFFF8F8F2.toInt(),
            0xFF6272A4.toInt(), 0xFFFF6E6E.toInt(), 0xFF69FF94.toInt(), 0xFFFFFFA5.toInt(),
            0xFFD6ACFF.toInt(), 0xFFFF92DF.toInt(), 0xFFA4FFFF.toInt(), 0xFFFFFFFF.toInt()
        ))

    val SOLARIZED_DARK = Scheme("Solarized Dark",
        fg     = 0xFF839496.toInt(),
        bg     = 0xFF002B36.toInt(),
        cursor = 0xFF839496.toInt(),
        colors = intArrayOf(
            0xFF073642.toInt(), 0xFFDC322F.toInt(), 0xFF859900.toInt(), 0xFFB58900.toInt(),
            0xFF268BD2.toInt(), 0xFFD33682.toInt(), 0xFF2AA198.toInt(), 0xFF839496.toInt(),
            0xFF002B36.toInt(), 0xFFCB4B16.toInt(), 0xFF586E75.toInt(), 0xFF657B83.toInt(),
            0xFF839496.toInt(), 0xFF6C71C4.toInt(), 0xFF93A1A1.toInt(), 0xFFFDF6E3.toInt()
        ))

    val MONOKAI = Scheme("Monokai",
        fg     = 0xFFF8F8F2.toInt(),
        bg     = 0xFF1B1D1E.toInt(),
        cursor = 0xFFF92672.toInt(),
        colors = intArrayOf(
            0xFF1B1D1E.toInt(), 0xFFF92672.toInt(), 0xFFA6E22E.toInt(), 0xFFFD971F.toInt(),
            0xFF66D9EF.toInt(), 0xFF9E6EFE.toInt(), 0xFF529B2F.toInt(), 0xFFF8F8F2.toInt(),
            0xFF75715E.toInt(), 0xFFF92672.toInt(), 0xFFA6E22E.toInt(), 0xFFF4BF75.toInt(),
            0xFF66D9EF.toInt(), 0xFFAE81FF.toInt(), 0xFFA1EFE4.toInt(), 0xFFF9F8F5.toInt()
        ))

    val GRUVBOX = Scheme("Gruvbox",
        fg     = 0xFFEBDBB2.toInt(),
        bg     = 0xFF282828.toInt(),
        cursor = 0xFFEBDBB2.toInt(),
        colors = intArrayOf(
            0xFF282828.toInt(), 0xFFCC241D.toInt(), 0xFF98971A.toInt(), 0xFFD79921.toInt(),
            0xFF458588.toInt(), 0xFFB16286.toInt(), 0xFF689D6A.toInt(), 0xFFA89984.toInt(),
            0xFF928374.toInt(), 0xFFFB4934.toInt(), 0xFFB8BB26.toInt(), 0xFFFABD2F.toInt(),
            0xFF83A598.toInt(), 0xFFD3869B.toInt(), 0xFF8EC07C.toInt(), 0xFFEBDBB2.toInt()
        ))

    val ALL = listOf(DARK, DRACULA, SOLARIZED_DARK, MONOKAI, GRUVBOX)
}

internal fun createTerminalSession(
    context: Context,
    isUbuntu: Boolean = false,
    workDir: String? = null,
    projectId: String = "default",
): Pair<TerminalSession, SimpleTerminalSessionClient> {
    val client = SimpleTerminalSessionClient()
    client.appContext = context.applicationContext

    if (isUbuntu) {
        // Gap 1+3: Use IdeEnvironment for central env config + baked WORKSPACE_PATH.
        // TP14 (2026-09-26): projectId is threaded through (was hardcoded "default" —
        // the pane fallback built the session for the WRONG project while the service
        // path used the real one: dual-factory drift).
        // D15-a: same nonce + per-session state wiring as TerminalService.createSession —
        // the dual factory (TP14) means BOTH sites must attach or pane-created tabs
        // stay unintegrated while service tabs work.
        val shellNonce = com.codespace.ide.terminal.shellintegration.ShellIntegrationState.newNonce()
        val prootEnv = IdeEnvironment.forTerminal(
            context, projectId, workDir,
            extraEnv = listOf(com.codespace.ide.terminal.shellintegration.ShellIntegrationState.NONCE_ENV + "=" + shellNonce),
        )
        val session = TerminalSession(prootEnv.proot, "/", prootEnv.args, prootEnv.envVars, 4000, client)
        com.codespace.ide.terminal.shellintegration.ShellIntegrationState.attach(session, shellNonce)
        // TP14 (2026-09-26): single session registry — pane-created sessions used to be
        // invisible to the service (TB02 dual-writer family: one concept, two owners):
        // service-level reattach/cleanup missed them. Registered exactly like
        // TerminalService.createSession does.
        com.codespace.ide.terminal.TerminalService.registerLiveSession(session, projectId)
        // Fallback: session.write() commands as belt-and-suspenders (env already baked).
        IdeEnvironment.workspacePathFallbackCommands(prootEnv.workspacePath).forEach { cmd ->
            session.write(cmd)
        }
        return Pair(session, client)
    }

    // Non-Ubuntu path is ONLY ever used as an inert placeholder — e.g. to hold a PTY open
    // and display progress text (via writeToDisplay's direct emulator buffer append) while
    // the real Ubuntu proot session installs/launches in the background. It is never
    // exposed to the user as a selectable shell. We deliberately removed the old
    // busybox/ash and Termux-bootstrap/bash dual-shell system (see AGENTS.md) — Ubuntu proot
    // is now the only terminal environment the app ships. Use the OS's own /system/bin/sh
    // so no bundled binary is needed at all for this placeholder.
    val home = File(context.filesDir, "home").also { it.mkdirs() }.absolutePath
    val env = arrayOf(
        "HOME=$home",
        "PWD=$home",
        "TERM=xterm-256color",
        "PATH=/system/bin:/system/xbin"
    )
    val session = TerminalSession("/system/bin/sh", home, arrayOf("sh"), env, 4000, client)
    return Pair(session, client)
}


// ─────────────────────────────────────────────────────────────────────────────
// Shared terminal state — lifted up so TerminalPane and SplitTerminalPanel
// can both read the same sessions and active tab.
// ─────────────────────────────────────────────────────────────────────────────
internal class TerminalState(
    val tabs: androidx.compose.runtime.snapshots.SnapshotStateList<TabSession>,
    initialActiveId: String,
) {
    var activeId by androidx.compose.runtime.mutableStateOf(initialActiveId)
    var pinnedId by androidx.compose.runtime.mutableStateOf<String?>(null)  // pinned mirror session
    // Project context shared with split panels for the A3 tap-to-open resolver
    // (workspace-root fallback). Set by every TerminalPane composition.
    var projectId by androidx.compose.runtime.mutableStateOf<String?>(null)
    // Guards the one-time Ubuntu bootstrap so it only runs once even if this state is
    // shared across multiple TerminalPane composables (split panels).
    var ubuntuBootstrapStarted by androidx.compose.runtime.mutableStateOf(false)

    // P14-A: cached TerminalView instances keyed by tab ID so Compose reuse avoids
    // scrollback loss when the bottom panel is hidden/reshown or tabs are switched.
    val viewCache = mutableMapOf<String, com.termux.view.TerminalView>()

    val active: TabSession? get() = tabs.firstOrNull { it.id == activeId }
    val pinned: TabSession? get() = tabs.firstOrNull { it.id == (pinnedId ?: activeId) }
}

@androidx.compose.runtime.Composable
internal fun rememberTerminalState(context: android.content.Context): TerminalState {
    return androidx.compose.runtime.remember {
        // App ships Ubuntu proot as the only terminal environment. The initial tab starts
        // as an inert placeholder (see createTerminalSession) and gets upgraded to the real
        // Ubuntu proot session by the bootstrap LaunchedEffect in TerminalPane below.
        val (session, client) = createTerminalSession(context)  // service not yet bound at init time
        val tabs = androidx.compose.runtime.mutableStateListOf(TabSession("1", "Ubuntu", session, client))
        TerminalState(tabs, "1")
    }
}










// Delegates to ProjectPathResolver for consistent project-root resolution across
// all components (editor, LSP, git, preview, terminal). Resolution order:
// 1. workspace_prefs (user override), 2. pathOrUrl from project metadata,
// 3. filesDir/projects/$projectId (legacy fallback).
private fun loadWorkspacePath(context: android.content.Context, projectId: String): String? =
    com.codespace.ide.util.ProjectPathResolver.resolveProjectRoot(context, projectId)

@Composable
internal fun TerminalPane(
    initialCommand: String? = null,
    onCommandConsumed: () -> Unit = {},
    externalState: TerminalState? = null,          // if provided, uses shared state
    projectId: String = "default",                 // fix #12: scopes session tracking/reattach
    onFileSystemChanged: () -> Unit = {},          // notify explorer of fs changes
    // Part A: open-file-at-line entry point (0-based line; same lambda convention
    // as EditorPane/ProjectShellScreen onOpenFileAtLine). Used by OSC 7777 and tap detection.
    onOpenFileAtLine: ((String, Int) -> Unit)? = null,
    /** D2 (advisor round 2026-10-19): the TAP open path with a COLUMN
     *  (1-based; 0/negative = start of line). When wired, taps use this seam
     *  so :line:col tokens place the caret at the column. OSC 7777 keeps the
     *  2-arg [onOpenFileAtLine] (its protocol carries no column). */
    onOpenFileAtLineCol: ((String, Int, Int) -> Unit)? = null,
    /** I2 — TERMINAL BRIDGE: explain-chip callback (opens chat with a prompt). */
    onAskAi: ((String) -> Unit)? = null,
) {
    val context      = LocalContext.current
    val scope        = androidx.compose.runtime.rememberCoroutineScope()

    // ── Moved up: needed by the lifecycle observer (visibility tracking) below.
    //    TP07 (2026-09-26): the comment above used to claim an ON_STOP handler that
    //    calls killAllSessions() — that handler NEVER existed in this file. Sessions
    //    deliberately PERSIST across minimize: the foreground service owns their
    //    lifetime. Do NOT resurrect an ON_STOP kill-everything path here: it would
    //    kill all sessions on every minimize and reintroduce the exact behavior the
    //    FGS design removed (the abandoned HiOS workaround).
    // Use shared state if provided, otherwise own state
    val sharedState = externalState ?: rememberTerminalState(context)
    val tabs = sharedState.tabs
    // Service binding — declared early; the pane falls back to its own factory when
    // the service is not bound yet (TP14: pane sessions register into the SAME registry).
    var boundService by remember { mutableStateOf<TerminalService?>(null) }

    // ── Activity visibility tracker — mirrors Termux's mActivity.isVisible() check in
    //    onTextChanged. Without this, terminal output triggers wasted onScreenUpdated()
    //    posts even when the app is minimized, burning CPU on a 3GB device and attracting
    //    OEM power manager kills. Confirmed from decompiled TermuxTerminalSessionClient.smali
    //    line 113: "if (!mActivity.isVisible()) return;" before any redraw.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var isActivityVisible by remember { mutableStateOf(true) }
    androidx.lifecycle.LifecycleEventObserver { _, event ->
        when (event) {
            androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> isActivityVisible = false
            androidx.lifecycle.Lifecycle.Event.ON_RESUME -> isActivityVisible = true
            else -> {}
        }
    }.also { observer ->
        DisposableEffect(lifecycleOwner) {
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }
    // ── Font size state — persisted via SharedPreferences (Termux KEY_FONTSIZE pattern) ──
    // MIN=6, MAX=56, DEFAULT=13 — survives rotation, tab switches, process restarts
    val prefs = remember { context.getSharedPreferences("terminal_prefs", android.content.Context.MODE_PRIVATE) }
    var terminalFontSize by remember { mutableStateOf(prefs.getInt("KEY_FONTSIZE", SimpleTerminalViewClient.DEFAULT_FONTSIZE).coerceIn(SimpleTerminalViewClient.MIN_FONTSIZE, SimpleTerminalViewClient.MAX_FONTSIZE)) }
    // Observe screen configuration for rotation — triggers updateSize() on all TerminalViews
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    @Suppress("UNUSED_VARIABLE")
    val screenWidthDp  = configuration.screenWidthDp   // read to subscribe to config changes
    @Suppress("UNUSED_VARIABLE")
    val screenHeightDp = configuration.screenHeightDp
    // FIXED 2026-07-03: "rotating added a new tab I never tapped." The tab-strip "+" icon
    // sits exactly where a finger resting on the glass during a physical rotate gesture
    // ends up once the layout reflows for the new orientation -- Android can dispatch that
    // as a genuine ghost-tap on whatever is now under the finger. Track the last orientation
    // flip and have addTab() ignore any call landing within the same short window.
    var lastOrientationChangeAt by remember { mutableStateOf(0L) }
    LaunchedEffect(configuration.orientation) { lastOrientationChangeAt = System.currentTimeMillis() }
    var bootstrapReady by remember { mutableStateOf(false) }
    var showTapToStart by remember { mutableStateOf(false) }
    var autoStartCountdownDone by remember { mutableStateOf(false) }
    var showMenu        by remember { mutableStateOf(false) }
    var lockMenuRoot    by remember { mutableStateOf<String?>(null) }   // Part B: root-lock second menu
    var renameTargetId  by remember { mutableStateOf<String?>(null) }
    // TP06 (2026-09-26): tab close awaiting confirmation — non-null while the
    // kill-processes dialog is showing.
    var pendingCloseId  by remember { mutableStateOf<String?>(null) }
    var renameValue     by remember { mutableStateOf("") }
    var showSshManager    by remember { mutableStateOf(false) }
    var showTextExpansions by remember { mutableStateOf(false) }
    var showExtraKeys     by remember { mutableStateOf(false) }
    // 2026-12-18 (owner): one persistent switch for the copilot's terminal work, so hiding it is a
    // setting rather than dismissing runs one at a time. Default on: hiding is a choice, not a
    // behaviour change for anyone who has not asked for it.
    var showAgentWork     by remember { mutableStateOf(prefs.getBoolean("KEY_AGENT_WORK", true)) }
    var showQuickActions by remember { mutableStateOf(true) }
    var isRootMode        by remember { mutableStateOf(false) }
    var acEnabled         by remember { mutableStateOf(false) }
    var showCustomCmds    by remember { mutableStateOf(false) }
    var showHistorySearch  by remember { mutableStateOf(false) }
    // P14-C: detected URLs from terminal transcript
    var detectedUrls       by remember { mutableStateOf<List<String>>(emptyList()) }
    var urlBarDismissed    by remember { mutableStateOf(false) }
    // P14-F: quick command palette (recent 5 commands strip)
    var showCmdPalette     by remember { mutableStateOf(false) }
    var _showSttHint       by remember { mutableStateOf(false) }
    var zshSetupDone      by remember { mutableStateOf(false) }
    var showSchemeMenu    by remember { mutableStateOf(false) }
    var activeScheme      by remember { mutableStateOf(TerminalSchemes.DARK) }
    // E17-b (2026-10-07, advisor): grant-vs-download choice for the first-run
    // restore gate. The install THREAD polls grantChoiceMachine (500ms ticks).
    var showGrantChoice by remember { mutableStateOf(false) }
    var grantChoiceBackupMb by remember { mutableStateOf(0L) }
    // Bug 3 (owner round 2026-10-14): the auto-restore notice's description line.
    var grantChoiceBackupInfo by remember { mutableStateOf("") }
    // E17-c (2026-10-08): the choice logic moved into InstallChoiceMachine (pure
    // Kotlin, JVM-tested — E17cDialogStateMachineTest); this UI layer only renders
    // the dialog and feeds the machine user taps. The install thread drives it.
    val grantChoiceMachine = remember { com.codespace.ide.terminal.InstallChoiceMachine() }
    // kind 0 = E17-b grant-vs-download; kind 1 = E17-c retry-restore-vs-download
    var grantChoiceKind by remember { mutableStateOf(0) }
    var grantChoiceReason by remember { mutableStateOf("") }
    val currentView = remember { androidx.compose.runtime.mutableStateOf<com.termux.view.TerminalView?>(null) }

    LaunchedEffect(Unit) {
        // Ubuntu proot install/launch progress renders directly inside the terminal tab
        // itself (see addUbuntuTab below) — no separate loading-screen gate needed.
        bootstrapReady = true
    }

    // Keep TerminalService alive for the entire lifetime of TerminalPane.
    // Matches Termux: TermuxService runs as long as ANY terminal session is open.
    // Without this, the foreground service stops after Ubuntu setup and the ash tab
    // is left completely unprotected — OEM power manager sends signal 31 and kills it.
    // Bind to TerminalService so sessions are forked from Service context (not Activity).
    // This matches Termux's architecture: phantom process killer spares children of FGS.
    DisposableEffect(Unit) {
        TerminalService.start(context, "Terminal session active")
        // Start Agent API server + install agent shell profile for terminal AI
        McpShellProfile.install(context)
        val conn = object : android.content.ServiceConnection {
            override fun onServiceConnected(name: android.content.ComponentName, binder: android.os.IBinder) {
                boundService = (binder as TerminalService.LocalBinder).service
            }
            override fun onServiceDisconnected(name: android.content.ComponentName) {
                boundService = null
            }
        }
        context.bindService(
            android.content.Intent(context, TerminalService::class.java),
            conn,
            android.content.Context.BIND_AUTO_CREATE
        )
        onDispose {
            try { context.unbindService(conn) } catch (_: Exception) {}
            McpShellProfile.stop()
        }
    }

    if (!bootstrapReady) {
        Box(Modifier.fillMaxSize().background(Color(0xFF1E1E1E)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = Color(0xFF89B4FA))
                Text("Setting up terminal...", color = Color(0xFF969696), fontSize = 13.sp)
            }
        }
        return
    }

    var activeId by remember { androidx.compose.runtime.mutableStateOf(sharedState.activeId) }
    // Keep sharedState.activeId in sync with local activeId
    LaunchedEffect(activeId) { sharedState.activeId = activeId }
    // A3: share project context with split panels for tap-to-open resolution
    LaunchedEffect(projectId) { sharedState.projectId = projectId }
    // Also sync from external state changes (split panel switching tabs)
    LaunchedEffect(sharedState.activeId) { if (sharedState.activeId != activeId) activeId = sharedState.activeId }

    val active = tabs.firstOrNull { it.id == activeId } ?: tabs.firstOrNull()

    // U-W1c (Wave 1 Group C, 2026-11-11): publish THIS pane's tabs so terminal_list / terminal_kill
    // have a real source of truth. The registry is a view of state the pane already owns - the tab
    // id, whether its shell is running, its cwd and pid - and the stopper is the same teardown a
    // tab close uses (expectedTeardown, then finishIfRunning), minus removing the row. Extracted to
    // a top-level helper so nothing inline is added to this composable body.
    val registryKey = tabs.joinToString("|") {
        it.id + ":" + it.name + ":" + it.session.isRunning + ":" + it.session.cwd
    } + "|active=" + activeId
    // C1 (2026-12-19, owner: "I need to know if my Copilot can create a terminal that can be
    // visible"). The copilot could list, read, type into and stop terminals but could not OPEN one.
    // This holder is declared here and filled in further down, because addUbuntuTab is a local
    // function declared later in this body: a lambda that names it before its declaration does not
    // compile, and the publisher has to be set up before it can be given the creator.
    val openTerminalTab = java.util.concurrent.atomic.AtomicReference<(() -> String?)?>(null)
    // T2 (2026-12-19, Wave 3): select and rename by id, filled in further down for the same reason
    // the creator is: renameTab is a local function declared later in this body.
    val focusTerminalTab = java.util.concurrent.atomic.AtomicReference<((String) -> Boolean)?>(null)
    val renameTerminalTab = java.util.concurrent.atomic.AtomicReference<((String, String) -> Boolean)?>(null)
    LaunchedEffect(registryKey) {
        publishTerminalSessions(
            tabs, activeId,
            create = { _ -> openTerminalTab.get()?.invoke() },
            focus = { id -> focusTerminalTab.get()?.invoke(id) ?: false },
            rename = { id, name -> renameTerminalTab.get()?.invoke(id, name) ?: false },
        )
    }
    DisposableEffect(Unit) {
        onDispose { com.codespace.ide.terminal.TerminalSessionRegistry.clear() }
    }

    // I2 — TERMINAL BRIDGE: expose the live active-tab transcript to the chat
    // attach picker (screen.getTranscriptText is the full scrollback buffer).
    DisposableEffect(Unit) {
        com.codespace.ide.terminal.TerminalAiBridge.transcriptProvider = {
            val tab = sharedState.tabs.firstOrNull { it.id == activeId } ?: sharedState.tabs.firstOrNull()
            tab?.session?.getEmulator()?.screen?.getTranscriptText()
        }
        onDispose { com.codespace.ide.terminal.TerminalAiBridge.transcriptProvider = null }
    }

    DisposableEffect(activeId) {
        val tab = tabs.firstOrNull { it.id == activeId }
        // Termux pattern: only redraw if activity is visible (smali line 113)
        tab?.client?.onTextChanged = {
            if (isActivityVisible) currentView.value?.post { currentView.value?.onScreenUpdated() }
        }
        // Debounced file-system change notification: wait 1.5s after terminal output
        // settles, then notify the explorer to re-scan. This catches `echo > file.txt`,
        // `mkdir`, `touch`, `git checkout`, etc. without spamming on every keystroke.
        var fsNotifyJob: kotlinx.coroutines.Job? = null
        tab?.client?.onTextChanged = {
            if (isActivityVisible) currentView.value?.post { currentView.value?.onScreenUpdated() }
            fsNotifyJob?.cancel()
            fsNotifyJob = scope.launch {
                kotlinx.coroutines.delay(1500L)
                onFileSystemChanged()
            }
        }
        onDispose { tab?.client?.onTextChanged = null; fsNotifyJob?.cancel() }
    }

    // TP16 (2026-09-26): append cap — declared above writeToDisplay (local
    // declaration-order rule). Unbounded appends previously burned transcript
    // rows silently; anything past the cap is truncated with an honest log.
    val maxDisplayAppendChars = 64_000

    fun writeToDisplay(session: TerminalSession, text: String) {
        val clipped = if (text.length > maxDisplayAppendChars) {
            AppOutputLog.log("writeToDisplay truncated " + text.length + " -> " + maxDisplayAppendChars + " chars", "terminal")
            text.substring(0, maxDisplayAppendChars)
        } else {
            text
        }
        val bytes = clipped.toByteArray(Charsets.UTF_8)
        session.getEmulator()?.append(bytes, bytes.size)
        currentView.value?.post { currentView.value?.onScreenUpdated() }
    }

    // ── F3 (owner-approved 2026-10-09): per-tab LIVE cwd tracking + persistence ──
    // IntelliJ workingDirectoryFlow pattern: every 633 P;Cwd report updates this
    // map; the debounced persist writes count/order/names/active/cwd — so process
    // death restores the SAME tabs (a closed tab STAYS closed: the save happens at
    // close time), each spawning a fresh shell AT its last live cwd.
    val liveCwds = java.util.Collections.synchronizedMap(HashMap<String, String>())
    val cwdPersistArmed = java.util.concurrent.atomic.AtomicBoolean(false)
    // F3: suppresses the active-switch persist until restore finished (an early
    // persist would clobber the not-yet-spawned tabs out of the store).
    var f3RestoreDone by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    fun persistTabs() {
        scope.launch { TerminalSessionStore.save(context, projectId, activeId, tabs.map {
            TerminalSessionStore.SavedTab(
                it.id, it.name,
                // F3: the tab's LIVE cwd (633 P;Cwd) wins; then its creation-time dir;
                // then the active root; "/root" is the unresolved fallback.
                liveCwds[it.id] ?: it.initialWorkDir ?: loadWorkspacePath(context, projectId) ?: "/root",
                it.lockedRootPath)
        }) }
    }

    fun scheduleCwdPersist() {
        // Coalescing debounce: the FIRST change arms one 2s-delayed save; later
        // changes inside the window are absorbed because persistTabs re-reads the
        // live map when it runs.
        if (!cwdPersistArmed.compareAndSet(false, true)) return
        scope.launch {
            kotlinx.coroutines.delay(2000)
            cwdPersistArmed.set(false)
            persistTabs()
        }
    }

    fun attachCwdTracking(tabId: String, session: TerminalSession) {
        val state = com.codespace.ide.terminal.shellintegration.ShellIntegrationState.forSession(session) ?: return
        com.codespace.ide.diagnostics.AppOutputLog.log("F3 cwd-tracking attached for tab '$tabId'", "terminal")
        state.addListener { kind ->
            if (kind == com.codespace.ide.terminal.shellintegration.ShellIntegrationState.ChangeKind.CWD) {
                val cwd = state.currentCwd
                if (cwd != null) {
                    liveCwds[tabId] = cwd
                    scheduleCwdPersist()
                }
            }
        }
    }

    /**
     * F3 sequential restore signal: TRUE once this tab's shell has rendered its
     * first prompt — operationalized as the session's FIRST 633 P;Cwd report (the
     * same signal the status strip trusts; it accompanies the first prompt). Re-reads
     * the tab BY ID every poll so the placeholder -> real-session in-place swap of the
     * first-tab upgrade path is picked up automatically.
     */
    suspend fun awaitTabFirstPrompt(tabId: String, timeoutMs: Long): Boolean {
        val start = android.os.SystemClock.elapsedRealtime()
        while (android.os.SystemClock.elapsedRealtime() - start < timeoutMs) {
            val tab = tabs.firstOrNull { it.id == tabId }
            if (tab != null) {
                val state = com.codespace.ide.terminal.shellintegration.ShellIntegrationState.forSession(tab.session)
                if (state?.currentCwd != null) return true
            }
            kotlinx.coroutines.delay(250L)
        }
        return false
    }

    // Part B: toggle a terminal's lock to a workspace root. Lock persists in
    // TerminalSessionStore and feeds workDir/$WORKSPACE_PATH at every session
    // (re)creation. No live-cd of a running shell (VS Code model, confirmed).
    fun toggleTabRootLock(tabId: String, root: String) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val cur = tabs[idx].lockedRootPath
        tabs[idx] = tabs[idx].copy(lockedRootPath = if (cur == root) null else root)
        // LOCK-CD-FIX (2026-09-11): the lock used to feed workDir/$WORKSPACE_PATH only
        // at the NEXT session (re)creation - a terminal locked to a non-primary root
        // kept its shell cwd at the OLD root, so `ide open file.kt:42` resolved against
        // the stale cwd and the ide CLI printed "does not exist". cd the RUNNING shell
        // into the new root immediately (unlock does NOT cd - VS Code model).
        if (cur != root) {
            // Guest-style roots (/root/..., /sdcard/...) are valid inside Ubuntu as-is;
            // host-style roots (filesDir, rootfs, /storage/emulated/0) translate.
            val guest = if (root.startsWith("/root") || root.startsWith("/sdcard")) root
                        else com.codespace.ide.terminal.ProotInstaller.hostToGuestPath(context, root)
            val session = tabs[idx].session
            if (guest != null) {
                session.write("cd \"$guest\" 2>/dev/null && echo \"[LOCK] cwd -> $guest\" || echo \"[LOCK-DIAG] cd to '$root' failed inside Ubuntu - keeping current cwd\"\n")
            } else {
                writeToDisplay(session, "\r\n[LOCK-DIAG] '$root' is not reachable inside Ubuntu (no bind mount covers it) - ide open will resolve against the current cwd\r\n")
            }
        }
        persistTabs()
    }

    fun renameTab(id: String, newName: String) {
        val trimmed = newName.trim().ifBlank { "Ubuntu" }
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx >= 0) {
            tabs[idx] = tabs[idx].copy(name = trimmed)
            // F3 (advisor review 2026-10-10): names are part of the restore
            // contract — persist immediately, or a rename followed straight by
            // process death (no tab switch to trigger the activeId flow) was
            // silently lost before this line.
            persistTabs()
        }
    }

    // T2 (2026-12-19, Wave 3): select and rename by id, for the copilot.
    //
    // Both hop to the main thread, because they touch Compose state and a tool call arrives on a
    // background coroutine. The wait is bounded: a hook that never answers must not hang a tool, and
    // a false answer is reported as "not done" rather than assumed.
    focusTerminalTab.set { id ->
        if (tabs.none { it.id == id }) {
            false
        } else {
            val ok = java.util.concurrent.atomic.AtomicBoolean(false)
            val latch = java.util.concurrent.CountDownLatch(1)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { activeId = id; ok.set(true) }
                latch.countDown()
            }
            runCatching { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
            ok.get()
        }
    }
    renameTerminalTab.set { id, name ->
        if (tabs.none { it.id == id } || name.isBlank()) {
            false
        } else {
            val ok = java.util.concurrent.atomic.AtomicBoolean(false)
            val latch = java.util.concurrent.CountDownLatch(1)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { renameTab(id, name); ok.set(true) }
                latch.countDown()
            }
            runCatching { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
            ok.get()
        }
    }

    // ── F1-1c safety net (owner-approved 2026-10-09; advisor fix 2026-10-10) ──
    // A shell launched with a non-/root --cwd that dies BEFORE ITS FIRST PROMPT
    // (no 633;A mark seen — proot chdir failure, dead rootfs bind) is relaunched
    // ONCE at /root and logged, so a bad (but host-valid-looking) cwd can never
    // leave the user with a dead terminal tab. Advisor fix: NEVER relaunch after a
    // prompt has been shown (a shell the owner used, then crashed, stays as-is),
    // and user-intentional ends never trigger it either — a typed `exit` requires
    // a prompt (blocked by the same flag) and closeTab/placeholder-replacement
    // set expectedTeardown, which suppresses onEarlyExit upstream.

    fun relaunchSessionInPlace(tabId: String) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val old = tabs[idx]
        // E (2026-10-11): a damaged container must NEVER be relaunched into —
        // check health first and offer Restore/Download instead of a retry loop.
        val rootfsForHealth = ProotInstaller.rootfsDir(context)
        val health = com.codespace.ide.terminal.ContainerSafety.healthOf(rootfsForHealth)
        if (!health.ok) {
            val verdict = "Ubuntu is damaged: restore needed (missing ${health.missingCritical.joinToString(", ")})"
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "[SAFETY-NET] refusing to relaunch into a damaged container — $verdict\n[SAFETY-NET] health: ${health.lines.joinToString("; ")}",
                "terminal",
            )
            writeToDisplay(tabs[idx].session, "\r\n[Ubuntu] \u2717 $verdict\r\n[Ubuntu] Use the Restore backup button below, or download a fresh Ubuntu.\r\n")
            return
        }
        // Intentional teardown of the (already dead or dying) old session.
        old.client.expectedTeardown = true
        try { old.session.finishIfRunning() } catch (_: Throwable) {}
        // E (2026-10-11): the retry is FORCED to /root. The old call passed
        // workDir=null, which the factory re-resolved to the SAME saved project
        // path the dead shell was launched with — the 14:15 relaunch died on
        // '--cwd=/sdcard/My codespace app 3' a second time. "/root" passes
        // through workspaceToGuest as-is and host-validates as the guest /root.
        val (session, client) = (boundService?.createSession(isUbuntu = true, projectId = projectId, workDir = "/root") ?: createTerminalSession(context, isUbuntu = true, workDir = "/root", projectId = projectId))
        if (onOpenFileAtLine != null) {
            com.codespace.ide.terminal.IdeTerminalBridge.attachOscIdeOpen(context, session, onOpenFileAtLine!!)
        }
        tabs[idx] = old.copy(session = session, client = client, initialWorkDir = null)
        // F3: the fresh shell's cwd is unknown until its first P;Cwd report — drop
        // the dead shell's last report so persist never writes a stale path for it.
        liveCwds.remove(tabId)
        com.codespace.ide.diagnostics.AppOutputLog.log("F1 safety-net: tab '${old.name}' relaunched with FORCED --cwd=/root (previous --cwd shell died early)", "terminal")
        // E (2026-10-11): the relaunch is a DIAGNOSTIC, not a retry loop — if the
        // /root shell ALSO dies before its first prompt, the failure was never
        // cwd-related: report a damaged container, never relaunch again.
        client.onEarlyExit = { _ ->
            val st = com.codespace.ide.terminal.shellintegration.ShellIntegrationState.forSession(session)
            if (st?.promptStartSeen != true) {
                val h = com.codespace.ide.terminal.ContainerSafety.healthOf(rootfsForHealth)
                val verdict = if (!h.ok) {
                    "Ubuntu is damaged: restore needed (missing ${h.missingCritical.joinToString(", ")})"
                } else {
                    "Ubuntu failed to start even in /root — likely damaged; restore the container"
                }
                com.codespace.ide.diagnostics.AppOutputLog.log(
                    "[SAFETY-NET] relaunch in /root also died before its first prompt — $verdict\n[SAFETY-NET] health: ${h.lines.joinToString("; ")}",
                    "terminal",
                )
                writeToDisplay(session, "\r\n[Ubuntu] \u2717 $verdict\r\n")
            }
        }
        attachCwdTracking(tabId, session)
        persistTabs()
    }

    fun attachEarlyExitSafetyNet(tabId: String, wd: String?, client: SimpleTerminalSessionClient, session: TerminalSession) {
        if (wd == null || wd == "/root") return
        client.onEarlyExit = { exitCode ->
            val state = com.codespace.ide.terminal.shellintegration.ShellIntegrationState.forSession(session)
            val promptSeen = state?.promptStartSeen == true
            if (!promptSeen && !client.relaunchedAfterEarlyExit) {
                client.relaunchedAfterEarlyExit = true
                com.codespace.ide.diagnostics.AppOutputLog.log(
                    "F1 safety-net: shell started with --cwd='$wd' died before its first prompt (exit=$exitCode) — relaunching tab in /root", "terminal")
                android.os.Handler(android.os.Looper.getMainLooper()).post { relaunchSessionInPlace(tabId) }
            }
        }
    }


    // Ubuntu proot is the ONLY terminal environment this app ships (bash/ash removed —
    // see AGENTS.md). This single function handles both cases:
    //  - replaceTabId == null: user tapped "+" / "New Ubuntu Terminal" — add another
    //    independent proot session tab. If Ubuntu is already installed this is instant
    //    (no progress screen needed).
    //  - replaceTabId != null: upgrade an existing placeholder tab in place (used once,
    //    for the very first tab on app launch, by the bootstrap LaunchedEffect below).
    /**
     * V0-f-a: [savedWorkDir] is ONLY for the restore path — the tab's persisted
     * CWD. Precedence: explicit lock (user intent, still-existence-validated)
     * > savedWorkDir (this tab's own CWD at save time) > the app's active root
     * (fresh tabs; VS Code-style init-at-active-root with no lock required).
     * New tab creation passes null — only restore passes a value.
     */
    fun addUbuntuTab(replaceTabId: String? = null, lockedRoot: String? = null, savedWorkDir: String? = null) {
        val ctx = context

        // Fast path: already installed, just opening another tab — fork immediately.
        if (replaceTabId == null && ProotInstaller.isInstalled(ctx)) {
            // Ensure agent tools are available in this new terminal tab
            McpShellProfile.install(ctx)
            // A2: install the `ide` CLI (OSC 7777 helper) into the rootfs — idempotent
            com.codespace.ide.terminal.IdeTerminalBridge.installIdeCli(ctx)
            val id = System.currentTimeMillis().toString()
            // Part B: locked root (if any) wins over the app's active root.
            // V0-f-a: savedWorkDir (restore) sits between lock and active root.
            val wd = lockedRoot ?: savedWorkDir ?: loadWorkspacePath(ctx, projectId)
            val (session, client) = (boundService?.createSession(isUbuntu = true, projectId = projectId, workDir = wd) ?: createTerminalSession(ctx, isUbuntu = true, workDir = wd, projectId = projectId))
            if (onOpenFileAtLine != null) {
                com.codespace.ide.terminal.IdeTerminalBridge.attachOscIdeOpen(ctx, session, onOpenFileAtLine!!)
            }
            attachEarlyExitSafetyNet(id, wd, client, session)
            attachCwdTracking(id, session)
            tabs.add(TabSession(id, "Ubuntu", session, client, lockedRootPath = lockedRoot, initialWorkDir = wd))
            activeId = id
            // Phase 4: persist after opening a new tab
            persistTabs()
            return
        }

        // S1-c WARM-PATH REVERTED (2026-10-06, owner request — terminal freeze hunt):
        // the intermittent terminal-freeze/app-close correlates with the S1-c
        // warm-path skip (the only recent terminal-startup change), and two
        // attempts captured NO crash evidence. PRAGMATIC REVERT, NOT A ROOT-CAUSE
        // FIX: placeholder-tab upgrades now flow through the original slow path
        // again ("Checking installation..." progress dance, foreground-service
        // setup, full PTY create/teardown) — pre-S1-c behavior. If the freeze
        // disappears, S1-c's pattern is implicated and can be reintroduced piece
        // by piece; if it persists, the hunt moves elsewhere with the warm path
        // ruled out.

        // FIXED 2026-07-03: an install is already actively running (e.g. user tapped "+"
        // for another tab while the first-run download/extract is still going). Jump
        // straight to that tab — which already shows the real % progress — instead of
        // spawning a second, duplicate progress tab that would only ever show a repeating
        // "waiting..." line with no real information. This was the "fills the screen and
        // the real progress bar doesn't show" complaint.
        if (replaceTabId == null && ProotInstaller.isInstallRunning()) {
            val runningId = ProotInstaller.installingTabId
            if (runningId != null && tabs.any { it.id == runningId }) {
                activeId = runningId
                return
            }
        }

        // Slow path: first-time install, or upgrading the initial placeholder tab.
        TerminalStartupProbe.mark("addUbuntuTab entered")
        val id = replaceTabId ?: System.currentTimeMillis().toString()
        val existing = replaceTabId?.let { rid -> tabs.firstOrNull { it.id == rid } }
        // Part B: lock for this tab - explicit param first (restore path), then the
        // tab's own existing lock (upgrade-in-place must never silently unlock).
        val tabLock = lockedRoot ?: existing?.lockedRootPath
        val (progressSession, progressClient) = existing?.let { Pair(it.session, it.client) }
            ?: createTerminalSession(ctx, isUbuntu = false)
        if (existing == null) {
            tabs.add(TabSession(id, "Ubuntu", progressSession, progressClient))
        }
        TerminalStartupProbe.mark("placeholder session created")
        activeId = id
        progressClient.onTextChanged = {
            if (isActivityVisible) currentView.value?.post { currentView.value?.onScreenUpdated() }
        }
        val isFirstTimeInstall = !ProotInstaller.isInstalled(ctx)
        writeToDisplay(progressSession, "\r\n[Ubuntu] Checking installation...\r\n")
        // Start foreground service BEFORE extraction — this raises process OOM priority so
        // Samsung's memory manager won't kill us mid-extraction (plain background threads
        // have the lowest OOM score and get killed first on 3 GB devices under memory pressure).
        TerminalService.start(ctx, "Setting up Ubuntu...")
        ProotInstaller.installingTabId = id
        Thread {
            var installFailed = false
            try {
                // Ensure Termux proot binaries are extracted from assets
                writeToDisplay(progressSession, "[Ubuntu] Preparing proot runtime...\r\n")
                ProotInstaller.ensureBinaries(ctx)
                // S1-b RESTORE-DIAG (2026-10-04, owner finding A): the full-uninstall
                // restore failure had no captured signature. Every fact the restore
                // DECISION depends on, logged where it survives a failed run (Output
                // panel terminal channel), so the next failing device run names the
                // exact stage — storage permission, missing backup, or extraction.
                runCatching {
                    val bDir = BackupManager.backupDir()
                    val bFile = BackupManager.backupFile()
                    val sdcard = android.os.Environment.getExternalStorageDirectory()
                    val rootfsDirFile = ProotInstaller.rootfsDir(ctx)
                    val diag = "[RESTORE-DIAG] decision inputs: isFirstTimeInstall=$isFirstTimeInstall " +
                        "rootfsExists=${rootfsDirFile.exists()} " +
                        "sdcardCanRead=${sdcard.canRead()} sdcardCanWrite=${sdcard.canWrite()} " +
                        "backupDirExists=${bDir.exists()} " +
                        "backupFileExists=${bFile.exists()} backupCanRead=${bFile.canRead()} backupBytes=${bFile.length()} " +
                        "usableSpaceMb=${(rootfsDirFile.parentFile?.usableSpace ?: 0L) / (1024 * 1024)}"
                    android.util.Log.d("TerminalPane", diag)
                    com.codespace.ide.diagnostics.AppOutputLog.log(diag, "terminal")
                }
                // Bug 1a/1b/1d (owner round 2026-10-14): the ONE decision every
                // tab consults — decideTabInstall reads the install marker
                // (healthy rootfs + .ubuntu_version, now written on restore
                // success too). A tab that opens while a restore runs WAITS and
                // re-decides; it never starts a second restore (that replaced
                // the rootfs and destroyed freshly-made changes).
                // Advisor review of 3b34e27: LEGACY input — a healthy rootfs with
                // a missing/stale marker (pre-marker-build container like the
                // owner's b068d06 restore, or an app update). Never adopted while
                // an install or restore is mid-flight in another tab.
                val legacyHealthy = !com.codespace.ide.terminal.ProotInstaller.isInstalled(ctx) &&
                    !com.codespace.ide.terminal.ProotInstaller.isInstallRunning() &&
                    !com.codespace.ide.terminal.BackupManager.isRestoreRunning() &&
                    com.codespace.ide.terminal.ProotInstaller.rootfsHealthy(ctx)
                var setupDecision = com.codespace.ide.terminal.BackupManager.decideTabInstall(
                    com.codespace.ide.terminal.BackupManager.hasBackup(),
                    com.codespace.ide.terminal.ProotInstaller.isInstalled(ctx),
                    com.codespace.ide.terminal.BackupManager.isRestoreRunning(),
                    legacyRootfs = legacyHealthy,
                )
                if (setupDecision == com.codespace.ide.terminal.BackupManager.TabInstallAction.WAIT_FOR_RESTORE) {
                    writeToDisplay(progressSession, "[Ubuntu] A restore is already running in another tab — this tab will attach when it finishes.\r\n")
                    com.codespace.ide.terminal.BackupManager.awaitRestoreDone()
                    setupDecision = com.codespace.ide.terminal.BackupManager.decideTabInstall(
                        com.codespace.ide.terminal.BackupManager.hasBackup(),
                        com.codespace.ide.terminal.ProotInstaller.isInstalled(ctx),
                        false,
                        legacyRootfs = legacyHealthy,
                    )
                    writeToDisplay(progressSession, if (setupDecision == com.codespace.ide.terminal.BackupManager.TabInstallAction.ATTACH_INSTALLED)
                        "[Ubuntu] ✓ Restore finished — launching your Ubuntu.\r\n\r\n" else
                        "[Ubuntu] The restore in the other tab did not produce a usable container — continuing setup...\r\n",
                    )
                }
                // Advisor review of 3b34e27: ADOPT the legacy container — write the
                // missing marker with the CURRENT version, then attach. No restore,
                // no notice, no re-download; the backup file is never touched. This
                // also retires the version-mismatch path: an app UPDATE adopts the
                // container instead of re-installing it.
                if (setupDecision == com.codespace.ide.terminal.BackupManager.TabInstallAction.ADOPT_LEGACY) {
                    com.codespace.ide.terminal.ProotInstaller.writeVersionMarker(ctx)
                    writeToDisplay(progressSession, "[Ubuntu] \u2713 Found your existing Ubuntu (installed by an older build) \u2014 adopted. No restore, no re-download.\r\n\r\n")
                    com.codespace.ide.diagnostics.AppOutputLog.log(
                        "[ADOPT-DIAG] legacy healthy rootfs adopted (bash present, marker absent/stale) \u2014 marker written, attach path taken",
                        "terminal",
                    )
                    setupDecision = com.codespace.ide.terminal.BackupManager.TabInstallAction.ATTACH_INSTALLED
                }
                if (setupDecision == com.codespace.ide.terminal.BackupManager.TabInstallAction.RESTORE_BACKUP) {
                    // A previous container backup exists in shared storage (survives uninstall) —
                    // restore it instead of downloading a fresh Ubuntu rootfs from scratch. This is
                    // what makes every GitHub Actions rebuild's forced uninstall/reinstall NOT wipe
                    // Node/ffmpeg/Piper/Claude Code/projects every single time.
                    // E17 GRANT GATE (2026-10-07) + E17-b (advisor): a full uninstall
                    // revokes the per-install All-files-access grant; FUSE then reports the
                    // backup as present while reads fail EACCES, so an ungated restore
                    // silently degraded into a fresh download. See the E17-b CHOICE block
                    // below: explicit grant-vs-download dialog, never a silent download.
                    // E17 GRANT GATE (2026-10-07) + E17-b CHOICE (advisor ruling):
                    // a full uninstall revokes the per-install All-files-access
                    // grant; FUSE then reports the backup as present while reads
                    // fail EACCES. NO silent download on mobile data: the user
                    // explicitly chooses grant-and-restore vs download-fresh. No
                    // choice within 10 minutes = install SKIPPED (never a default
                    // download); a grant-choice that never lands within 90s also
                    // skips (reopen the tab to retry — the backup is untouched).
                    var e17FreshChosen = false
                    if (!com.codespace.ide.terminal.BackupManager.hasAllFilesAccess()) {
                        grantChoiceMachine.begin(0)
                        grantChoiceBackupMb = try {
                            com.codespace.ide.terminal.BackupManager.backupFile().length() / (1024 * 1024)
                        } catch (_: Exception) { 0L }
                        showGrantChoice = true
                        writeToDisplay(progressSession, "[Ubuntu] Container backup found, but \"All files access\" is not granted after the reinstall.\r\n[Ubuntu] Waiting for your choice: grant access to restore the backup, or download a fresh Ubuntu (~58 MB)...\r\n")
                        while (!grantChoiceMachine.tick()) {
                            try { Thread.sleep(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
                        }
                        showGrantChoice = false
                        when (grantChoiceMachine.outcomeOrNull()) {
                            com.codespace.ide.terminal.InstallChoice.GRANT_OR_RETRY -> {
                                writeToDisplay(progressSession, "[Ubuntu] Grant \"All files access\" in the Settings screen that just opened — waiting up to 90s...\r\n")
                                try {
                                    val gi = android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                        data = android.net.Uri.parse("package:" + ctx.packageName)
                                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    ctx.startActivity(gi)
                                } catch (_: Exception) { }
                                val grantedNow = com.codespace.ide.terminal.BackupManager.awaitAllFilesGrant()
                                if (!grantedNow) {
                                    writeToDisplay(progressSession, "[Ubuntu] Permission still not granted within 90s — install skipped. Grant \"All files access\" and reopen this tab to retry.\r\n")
                                    return@Thread
                                }
                                writeToDisplay(progressSession, "[Ubuntu] ✓ Permission granted — restoring...\r\n")
                            }
                            com.codespace.ide.terminal.InstallChoice.DOWNLOAD_FRESH -> {
                                e17FreshChosen = true
                                writeToDisplay(progressSession, "[Ubuntu] Downloading a fresh Ubuntu (~58 MB) — your backup stays in shared storage (Settings → Restore can recover it later).\r\n")
                            }
                            else -> {
                                writeToDisplay(progressSession, "[Ubuntu] No choice made — install skipped. Reopen this tab to retry.\r\n")
                                return@Thread
                            }
                        }
                    }
                    // Bug 3 (owner round 2026-10-14): AUTO-RESTORE NOTICE —
                    // visible and cancellable, default ON (Settings > Container
                    // Backup > "Restore automatically"). The 5-second countdown
                    // defaults to RESTORE; [Restore now] starts immediately;
                    // [Start fresh instead] downloads Ubuntu. With the default
                    // off the same dialog waits with NO countdown and a timeout
                    // SKIPS the install (a choice is always a tap).
                    if (!e17FreshChosen) {
                        val bInfo = com.codespace.ide.terminal.BackupManager.backupInfo() ?: "unreadable"
                        val autoOn = com.codespace.ide.terminal.BackupManager.autoRestoreEnabled(ctx)
                        grantChoiceKind = 3
                        grantChoiceBackupInfo = bInfo
                        if (autoOn) {
                            writeToDisplay(progressSession, "[Ubuntu] Found your backup ($bInfo).\r\n")
                            writeToDisplay(progressSession, "[Ubuntu] Restoring in 5 seconds — restore now, or start fresh instead.\r\n")
                            grantChoiceMachine.begin(3, timeoutMs = 5_000)
                            showGrantChoice = true
                            // Advisor follow-up: the countdown runs ONLY while
                            // the app is foreground and resumed; backgrounded
                            // time is frozen and no restore ever fires unseen.
                            while (!grantChoiceMachine.tick(active = com.codespace.ide.AppForeground.resumed)) {
                                try { Thread.sleep(200) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
                            }
                            showGrantChoice = false
                            when (grantChoiceMachine.outcomeOrNull()) {
                                com.codespace.ide.terminal.InstallChoice.GRANT_OR_RETRY ->
                                    writeToDisplay(progressSession, "[Ubuntu] Restoring now...\r\n\r\n")
                                com.codespace.ide.terminal.InstallChoice.DOWNLOAD_FRESH -> {
                                    e17FreshChosen = true
                                    writeToDisplay(progressSession, "[Ubuntu] Starting fresh instead — downloading Ubuntu (~58 MB)...\r\n\r\n")
                                }
                                com.codespace.ide.terminal.InstallChoice.SKIPPED_TIMEOUT ->
                                    writeToDisplay(progressSession, "[Ubuntu] No choice in 5 seconds — restoring automatically (turn it off in Settings > Container Backup > Restore automatically).\r\n\r\n")
                                com.codespace.ide.terminal.InstallChoice.SKIPPED_DISMISSED, null -> {
                                    writeToDisplay(progressSession, "[Ubuntu] Restore cancelled — install skipped. Reopen this tab to retry.\r\n")
                                    return@Thread
                                }
                            }
                        } else {
                            writeToDisplay(progressSession, "[Ubuntu] Found your backup ($bInfo) — choose what to do.\r\n")
                            grantChoiceMachine.begin(3, timeoutMs = 600_000)
                            showGrantChoice = true
                            while (!grantChoiceMachine.tick(active = com.codespace.ide.AppForeground.resumed)) {
                                try { Thread.sleep(200) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
                            }
                            showGrantChoice = false
                            when (grantChoiceMachine.outcomeOrNull()) {
                                com.codespace.ide.terminal.InstallChoice.GRANT_OR_RETRY ->
                                    writeToDisplay(progressSession, "[Ubuntu] Restoring now...\r\n\r\n")
                                com.codespace.ide.terminal.InstallChoice.DOWNLOAD_FRESH -> {
                                    e17FreshChosen = true
                                    writeToDisplay(progressSession, "[Ubuntu] Starting fresh instead — downloading Ubuntu (~58 MB)...\r\n\r\n")
                                }
                                else -> {
                                    writeToDisplay(progressSession, "[Ubuntu] No choice made — install skipped. Reopen this tab to retry.\r\n")
                                    return@Thread
                                }
                            }
                        }
                    }
                    if (e17FreshChosen) {
                        writeToDisplay(progressSession, "[Ubuntu] First-time setup: downloading Ubuntu rootfs (~58 MB)...\r\n[Ubuntu] This may take a few minutes on mobile data.\r\n\r\n")
                        ProotInstaller.install(ctx) { msg ->
                            TerminalService.updateProgress(ctx, msg.take(60))
                            writeToDisplay(progressSession, "  $msg\r\n")
                        }
                        writeToDisplay(progressSession, "\r\n[Ubuntu] ✓ Installation complete! Launching...\r\n\r\n")
                    } else {
                    writeToDisplay(progressSession, "[Ubuntu] Found a container backup — restoring instead of a fresh install...\r\n\r\n")
                    BackupManager.restorePrefs(ctx)
                    // RG02/RG08 (P3a): restoreBackup returns a TYPED result — the old
                    // code printed "Restored from backup!" without reading it. On failure
                    // the live container is untouched.
                    // E17-c (advisor 2026-10-07): a failed restore (grant present, other
                    // reason — corrupted backup, EACCES mid-copy, space) must NOT silently
                    // download ~58 MB either: the SAME explicit choice — "Try restore
                    // again" vs "Download fresh (~58 MB)". Every retry is a user tap;
                    // outside-tap/no choice = install skipped (backup untouched).
                    var restoreOk = false
                    // ADVISOR 2026-10-13 (items 3/4b): one-shot sources from the
                    // restore row (picker copy / previous generation) + the
                    // restore-anyway confirmation flag. Retries reuse the same
                    // source so the owner sees the SAME file re-verified.
                    val rowSource = com.codespace.ide.terminal.BackupManager.consumePickedSource()
                    val rowUsePrev = com.codespace.ide.terminal.BackupManager.consumeUsePrevious()
                    var restoreAnyway = false
                    while (!restoreOk) {
                        // NOTE (trailing-lambda pitfall, same family as the
                        // refreshLive red): usePrevious is now the LAST parameter,
                        // so onProgress MUST be passed by name — a trailing lambda
                        // would bind to the Boolean instead.
                        val restoreResult = BackupManager.restoreBackup(
                            ctx,
                            onProgress = { msg ->
                                TerminalService.updateProgress(ctx, msg.take(60))
                                writeToDisplay(progressSession, "  $msg\r\n")
                            },
                            usePrevious = rowUsePrev,
                            sourceFile = rowSource,
                            restoreAnyway = restoreAnyway,
                        )
                        if (restoreResult.ok && restoreResult.healthy) {
                            writeToDisplay(progressSession, "\r\n[Ubuntu] \u2713 Restored from backup! Launching...\r\n\r\n")
                            restoreOk = true
                        } else if (restoreResult.verdict == com.codespace.ide.terminal.BackupManager.RestoreVerdict.NEEDS_RESTORE_ANYWAY) {
                            // ADVISOR 2026-10-13 (item 3): NOTHING TO LOSE — the
                            // backup failed the gate BUT no working container is
                            // installed either. Dead-end refusal helps nobody:
                            // explicit choice, Restore anyway vs Download fresh.
                            // The backup file stays untouched either way.
                            grantChoiceKind = 2
                            grantChoiceReason = restoreResult.message
                            grantChoiceMachine.begin(2, restoreResult.message)
                            showGrantChoice = true
                            writeToDisplay(progressSession, "[Ubuntu] Waiting for your choice: restore this backup anyway, or download a fresh Ubuntu (~58 MB)...\r\n")
                            while (!grantChoiceMachine.tick()) {
                                try { Thread.sleep(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
                            }
                            showGrantChoice = false
                            when (grantChoiceMachine.outcomeOrNull()) {
                                com.codespace.ide.terminal.InstallChoice.GRANT_OR_RETRY -> {
                                    writeToDisplay(progressSession, "[Ubuntu] Restoring anyway (nothing to lose)...\r\n\r\n")
                                    restoreAnyway = true
                                }
                                com.codespace.ide.terminal.InstallChoice.DOWNLOAD_FRESH -> {
                                    writeToDisplay(progressSession, "[Ubuntu] Downloading a fresh Ubuntu (~58 MB)...\r\n")
                                    ProotInstaller.install(ctx) { msg ->
                                        TerminalService.updateProgress(ctx, msg.take(60))
                                        writeToDisplay(progressSession, "  $msg\r\n")
                                    }
                                    writeToDisplay(progressSession, "\r\n[Ubuntu] \u2713 Installation complete! Launching...\r\n\r\n")
                                    restoreOk = true
                                }
                                else -> {
                                    writeToDisplay(progressSession, "[Ubuntu] No choice made — install skipped. Reopen this tab to retry.\r\n")
                                    return@Thread
                                }
                            }
                        } else if (restoreResult.ok && !restoreResult.healthy) {
                            // C (2026-10-11): the swap happened, but the backup itself
                            // contains a DAMAGED container (missing env/bin/lib...).
                            // NEVER launch proot into it — the 147 MB backup restored
                            // "successfully" on device and proot died on
                            // execve /usr/bin/env. Same explicit choice: restore
                            // again vs download fresh.
                            writeToDisplay(progressSession, "\r\n[Ubuntu] \u2717 Ubuntu is damaged: restore needed — the backup contains an incomplete container (${restoreResult.message}).\r\n")
                            writeToDisplay(progressSession, "[Ubuntu] The restored container is NOT usable as-is; it was NOT launched.\r\n")
                            grantChoiceKind = 1
                            grantChoiceReason = "the backup contains a damaged container — restore cannot fix it, only a fresh Ubuntu (or a different backup) can"
                            grantChoiceMachine.begin(1, grantChoiceReason)
                            showGrantChoice = true
                            writeToDisplay(progressSession, "[Ubuntu] Waiting for your choice: try restoring again, or download a fresh Ubuntu (~58 MB)...\r\n")
                            while (!grantChoiceMachine.tick()) {
                                try { Thread.sleep(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
                            }
                            showGrantChoice = false
                            when (grantChoiceMachine.outcomeOrNull()) {
                                com.codespace.ide.terminal.InstallChoice.GRANT_OR_RETRY -> writeToDisplay(progressSession, "[Ubuntu] Retrying the restore...\r\n\r\n")
                                com.codespace.ide.terminal.InstallChoice.DOWNLOAD_FRESH -> {
                                    writeToDisplay(progressSession, "[Ubuntu] Downloading a fresh Ubuntu (~58 MB)...\r\n")
                                    ProotInstaller.install(ctx) { msg ->
                                        TerminalService.updateProgress(ctx, msg.take(60))
                                        writeToDisplay(progressSession, "  $msg\r\n")
                                    }
                                    writeToDisplay(progressSession, "\r\n[Ubuntu] \u2713 Installation complete! Launching...\r\n\r\n")
                                    restoreOk = true
                                }
                                else -> {
                                    writeToDisplay(progressSession, "[Ubuntu] No choice made — install skipped. Reopen this tab to retry.\r\n")
                                    return@Thread
                                }
                            }
                        } else {
                            writeToDisplay(progressSession, "\r\n[Ubuntu] \u2717 Backup restore FAILED (${restoreResult.message}).\r\n")
                            grantChoiceKind = 1
                            grantChoiceReason = restoreResult.message
                            grantChoiceMachine.begin(1, restoreResult.message)
                            showGrantChoice = true
                            writeToDisplay(progressSession, "[Ubuntu] Waiting for your choice: try restoring again, or download a fresh Ubuntu (~58 MB)...\r\n")
                            while (!grantChoiceMachine.tick()) {
                                try { Thread.sleep(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
                            }
                            showGrantChoice = false
                            when (grantChoiceMachine.outcomeOrNull()) {
                                com.codespace.ide.terminal.InstallChoice.GRANT_OR_RETRY -> writeToDisplay(progressSession, "[Ubuntu] Retrying the restore...\r\n\r\n")
                                com.codespace.ide.terminal.InstallChoice.DOWNLOAD_FRESH -> {
                                    writeToDisplay(progressSession, "[Ubuntu] First-time setup: downloading Ubuntu rootfs (~58 MB)...\r\n")
                                    ProotInstaller.install(ctx) { msg ->
                                        TerminalService.updateProgress(ctx, msg.take(60))
                                        writeToDisplay(progressSession, "  $msg\r\n")
                                    }
                                    writeToDisplay(progressSession, "\r\n[Ubuntu] \u2713 Installation complete! Launching...\r\n\r\n")
                                    restoreOk = true
                                }
                                else -> {
                                    writeToDisplay(progressSession, "[Ubuntu] No choice made — install skipped. Reopen this tab to retry.\r\n")
                                    return@Thread
                                }
                            }
                        }
                    }
                    }
                } else if (setupDecision == com.codespace.ide.terminal.BackupManager.TabInstallAction.FRESH_INSTALL) {
                    // P24: explicitly tell user no backup was found — so a ~250MB download
                    // is expected and not mistaken for a bug or unnecessary reinstall.
                    writeToDisplay(progressSession, "[Ubuntu] No container backup found in /sdcard/CodespaceIDE/ — fresh install.\r\n")
                    writeToDisplay(progressSession, "[Ubuntu] First-time setup: downloading Ubuntu rootfs (~58 MB)...\r\n")
                    writeToDisplay(progressSession, "[Ubuntu] This may take a few minutes on mobile data.\r\n\r\n")
                    ProotInstaller.install(ctx) { msg ->
                        // Mirror progress to the foreground notification so Android sees activity,
                        // AND append it into the terminal as plain scrolling text (Termux-style
                        // bootstrap-unpack look) — every line is appended, never overwritten, so
                        // status text and the numeric "% downloaded" lines both stay visible
                        // together the whole time, including if mobile data drops mid-download.
                        TerminalService.updateProgress(ctx, msg.take(60))
                        writeToDisplay(progressSession, "  $msg\r\n")
                    }
                    writeToDisplay(progressSession, "\r\n[Ubuntu] ✓ Installation complete! Launching...\r\n\r\n")
                } else {
                    writeToDisplay(progressSession, "[Ubuntu] ✓ Already installed. Launching...\r\n\r\n")
                }
                // Owner finding (B): re-apply the LSP /opt snapshot after ANY setup path
                // (restore, restore-fallback-fresh, fresh) so downloaded servers survive
                // full uninstalls even when the container backup was stale or absent.
                // No-op when no snapshot exists; never blocks the launch path on failure.
                runCatching {
                    if (BackupManager.applyLspOptSnapshot(ctx)) {
                        writeToDisplay(progressSession, "[Ubuntu] LSP server files restored from snapshot.\r\n")
                    }
                }
                // Pre-flight binary diagnostics — logcat only (adb debugging), not written to
                // the terminal, to keep the visible text focused on setup status/progress.
                val nativeDir = ctx.applicationInfo.nativeLibraryDir
                val prootBin  = java.io.File(nativeDir, "libproot.so")
                val loaderBin = java.io.File(nativeDir, "libproot-loader.so")
                val tallocBin = java.io.File(nativeDir, "libtalloc.so")
                val shmemBin  = java.io.File(nativeDir, "libandroid-shmem.so")
                val rootfsDir = ProotInstaller.rootfsDir(ctx)
                val bashBin   = java.io.File(rootfsDir, "usr/bin/bash")
                android.util.Log.d(
                    "TerminalPane",
                    "nativeLibraryDir=$nativeDir proot=${prootBin.exists()}/${prootBin.canExecute()} " +
                    "loader=${loaderBin.exists()} talloc=${tallocBin.exists()} shmem=${shmemBin.exists()} " +
                    "rootfs=${rootfsDir.absolutePath} bash=${bashBin.exists()}"
                )
                // EXIT-9-MEM-DIAG (2026-09-10): on-device evidence now shows exit=-9
                // SIGNAL-DEATH signal=9 (lmkd/OOM kill) firing right at "Launching proot...",
                // ruling out the earlier useradd/profile.d exit-code-9 theory entirely.
                // Log real memory numbers at the exact moment of the kill window — both
                // system-wide (ActivityManager.MemoryInfo, what lmkd itself watches) and
                // this app's own process (Debug.MemoryInfo / Runtime), so we know whether
                // it's overall device pressure or this app's own footprint before proot
                // even starts. TECNO KL4 is ~2.8GB total RAM — a device this size can be
                // sitting at <150MB free after Android + other apps before we launch
                // anything, which is a fundamentally different problem than a leak.
                try {
                    val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                    val mi = android.app.ActivityManager.MemoryInfo()
                    am.getMemoryInfo(mi)
                    val pid = android.os.Process.myPid()
                    val procMemInfo = am.getProcessMemoryInfo(intArrayOf(pid)).firstOrNull()
                    val ourPssMb = (procMemInfo?.totalPss ?: 0) / 1024
                    val runtime = Runtime.getRuntime()
                    val jvmUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
                    val jvmMaxMb = runtime.maxMemory() / (1024 * 1024)
                    val diagLine = "[EXIT9-MEM-DIAG] pre-launch: sysAvailMb=" + (mi.availMem / (1024 * 1024)) +
                        " sysTotalMb=" + (mi.totalMem / (1024 * 1024)) +
                        " sysLowMemory=" + mi.lowMemory +
                        " sysThresholdMb=" + (mi.threshold / (1024 * 1024)) +
                        " ourProcessPssMb=" + ourPssMb +
                        " jvmUsedMb=" + jvmUsedMb + "/" + jvmMaxMb
                    android.util.Log.d("TerminalPane", diagLine)
                    com.codespace.ide.diagnostics.AppOutputLog.log(diagLine, "terminal")
                } catch (e: Exception) {
                    android.util.Log.d("TerminalPane", "EXIT9-MEM-DIAG failed: ${e.message}")
                }
                writeToDisplay(progressSession, "[Ubuntu] Launching proot...\r\n\r\n")
            } catch (e: Exception) {
                // TP04 (P4e): install() now fails HONESTLY (checksum mismatch, zero files
                // written, unresolved symlink census) instead of marking a broken rootfs
                // as installed — this catch is the user-visible surface for that verdict.
                // The thread previously had NO catch at all: any thrown failure died
                // silently on the thread and the progress tab just sat there.
                installFailed = true
                writeToDisplay(progressSession, "\r\n[Ubuntu] \u2717 Installation FAILED: ${e.message}\r\n[Ubuntu] The rootfs was NOT marked installed — re-open the Ubuntu tab to retry.\r\n\r\n")
                TerminalService.updateProgress(ctx, "Ubuntu setup failed")
                android.util.Log.e("TerminalPane", "Ubuntu install failed", e)
            } finally {
                // Do NOT stop TerminalService here — it must stay alive for the proot session.
                // TerminalService is stopped only when TerminalPane is disposed (all tabs closed).
                if (!installFailed) TerminalService.updateProgress(ctx, "Ubuntu terminal active")
            }
            // C (2026-10-11): NEVER fork a proot session after a failed install or
            // restore — the post below used to run unconditionally, launching
            // proot into whatever half-state was on disk (execve ENOSYS storm).
            // The progress tab keeps the failure text; the persistent Restore
            // backup / Download buttons stay available on it.
            if (installFailed) {
                com.codespace.ide.diagnostics.AppOutputLog.log(
                    "[SETUP-GUARD] session creation skipped — installFailed=true (no valid Ubuntu)",
                    "terminal",
                )
                return@Thread
            }
            TerminalStartupProbe.mark("setup-thread done — real session about to be created")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                // Replace the progress tab with real Ubuntu proot session
                val idx = tabs.indexOfFirst { it.id == id }
                // EXIT-9 FALSE-ALARM FIX: graceful placeholder teardown instead of
                // SIGKILL — ask the shell to exit cleanly (2s SIGKILL fallback
                // guarantees no leak), and mark the client so the diag never calls
                // our own intentional kill an lmkd/OOM crash.
                progressClient.expectedTeardown = true
                progressSession.gracefulExit()
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    try { progressSession.finishIfRunning() } catch (_: Throwable) {}
                }, 2000)
                // Part B: locked root wins; also keep the lock valid only while the
                // root still exists (validated at every re-creation, per VS Code model).
                val activeRoots = com.codespace.ide.util.ProjectPathResolver.getAllWorkspaceRoots(ctx, projectId)
                val validLock = tabLock?.takeIf { it in activeRoots }
                // V0-f-a: same wd precedence chain as fast/warm paths.
                val wd = validLock ?: savedWorkDir ?: loadWorkspacePath(ctx, projectId)
                val (session, client) = (boundService?.createSession(isUbuntu = true, projectId = projectId, workDir = wd) ?: createTerminalSession(ctx, isUbuntu = true, workDir = wd, projectId = projectId))
                attachEarlyExitSafetyNet(id, wd, client, session)
                attachCwdTracking(id, session)
                TerminalStartupProbe.mark("real session created — proot forking")
                client.firstFrameProbe = { TerminalStartupProbe.mark("first-frame — prompt visible, session usable") }
                if (onOpenFileAtLine != null) {
                    com.codespace.ide.terminal.IdeTerminalBridge.attachOscIdeOpen(ctx, session, onOpenFileAtLine!!,
                        lockedRootProvider = { tabs.firstOrNull { it.id == id }?.lockedRootPath })
                }
                com.codespace.ide.terminal.IdeTerminalBridge.installIdeCli(ctx)
                if (idx >= 0) {
                    tabs[idx] = TabSession(id, "Ubuntu", session, client, lockedRootPath = validLock, initialWorkDir = wd)
                } else {
                    tabs.add(TabSession(id, "Ubuntu", session, client, lockedRootPath = validLock, initialWorkDir = wd))
                }
                activeId = id
            }
        }.apply { isDaemon = false; name = "UbuntuSetupThread"; start() }  // non-daemon: survives app backgrounding during extraction
    }

    /**
     * C1: what the copilot calls to open a visible terminal. It goes through addUbuntuTab on the
     * main thread, so the tab is the same kind of tab the + button opens. Null when the Ubuntu
     * session is not installed: installing is a long operation the owner should see, not something
     * a tool call starts behind their back.
     */
    openTerminalTab.set {
        if (!ProotInstaller.isInstalled(context)) {
            null
        } else {
            val created = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val done = java.util.concurrent.CountDownLatch(1)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    addUbuntuTab()
                    created.set(tabs.lastOrNull()?.id)
                } catch (_: Throwable) {
                    created.set(null)
                } finally {
                    done.countDown()
                }
            }
            done.await(6, java.util.concurrent.TimeUnit.SECONDS)
            created.get()
        }
    }

    fun addTab() {
        // Swallow ghost-taps landing within 600ms of a rotation (see lastOrientationChangeAt
        // above) -- this is what was silently spawning an extra Ubuntu tab on rotate.
        if (System.currentTimeMillis() - lastOrientationChangeAt < 600) {
            android.util.Log.d("TerminalPane", "addTab() ignored — within 600ms of a rotation (ghost-tap guard)")
            return
        }
        addUbuntuTab(replaceTabId = null)
    }

    // One-time: upgrade the initial placeholder tab (created synchronously in
    // rememberTerminalState) into the real Ubuntu proot session. Guarded by
    // sharedState.ubuntuBootstrapStarted so split panels sharing this state don't
    // race to install Ubuntu twice.
    //
    // FIXED 2026-07-03 — session-stacking leak: this used to unconditionally call
    // addUbuntuTab() (spawn a brand new real proot+bash session) on every fresh
    // Composition, with no check for an already-running session. Since `remember`
    // state resets completely whenever the Activity is destroyed/recreated (which
    // TECNO HiOS does on a plain minimize while TerminalService/the process survive),
    // every reopen after minimizing spawned ANOTHER live Ubuntu session on top of
    // whatever was already running — never cleaned up unless the user manually closed
    // the tab. Stacking multiple live proot+bash+rootfs-mount trees is a very
    // plausible OOM trigger on a 3GB device, and it fires at exactly the moment of
    // reopening — matching the reported "opens then instantly closes" symptom.
    //
    // Fix: wait for the service binding, then check TerminalService.findLiveUbuntuSession()
    // first. If a live session already exists (survived from before this Activity was
    // recreated), REATTACH to it via updateTerminalSessionClient() instead of forking a
    // duplicate. Only fall through to addUbuntuTab() (real install/fork path) if nothing
    // is already running.
    LaunchedEffect(boundService) {
        val svc = boundService ?: return@LaunchedEffect  // wait until service is actually bound
        if (sharedState.ubuntuBootstrapStarted) return@LaunchedEffect
        sharedState.ubuntuBootstrapStarted = true

        // Rebuild the ENTIRE tab list from every live session the Service already has,
        // not just one — matches real Termux's TermuxService.getTermuxSessions() pattern
        // (confirmed via decompile of the reference APK): the Service's session list is
        // the single source of truth, and reconnecting swaps a fresh UI client onto EVERY
        // session, never just the first. Reattaching only one session would silently
        // orphan any additional Ubuntu tabs that were open before this Activity was
        // torn down and recreated (e.g. OEM killing the Activity on minimize while the
        // Service/process survive).
        val existingSessions = svc.getLiveUbuntuSessions(projectId)
        if (existingSessions.isNotEmpty()) {
            TerminalStartupProbe.begin("reattach path — ${existingSessions.size} live session(s)")
            // Kill the placeholder /system/bin/sh session created by rememberTerminalState —
            // it's not in the Service's liveSessions list, so getLiveUbuntuSessions() won't
            // clean it up. Without this, every Activity recreate leaks a sh process.
            tabs.forEach {
                try {
                    it.client.expectedTeardown = true
                    it.session.gracefulExit()
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        try { it.session.finishIfRunning() } catch (_: Throwable) {}
                    }, 2000)
                } catch (_: Throwable) {}
            }
            try {
                val rebuiltTabs = existingSessions.mapIndexed { index, session ->
                    val newClient = SimpleTerminalSessionClient().apply { appContext = context }
                    session.updateTerminalSessionClient(newClient)
                    val name = if (existingSessions.size > 1) "Ubuntu ${index + 1}" else "Ubuntu"
                    TabSession("resumed-$index-${session.hashCode()}", name, session, newClient)
                }
                tabs.clear()
                tabs.addAll(rebuiltTabs)
                rebuiltTabs.forEach { attachCwdTracking(it.id, it.session) }
                activeId = rebuiltTabs.first().id
                f3RestoreDone = true
            } catch (e: Throwable) {
                // Session reattach failed (sessions may be dead/corrupted after OEM kill,
                // or OOM on 3GB device with multiple surviving proot trees).
                // KILL all old sessions before creating a new one — without this, every
                // failed reattach stacks another proot+bash+rootfs-mount tree on top of
                // the old ones, causing OOM "opens then instantly closes" on 3GB devices.
                android.util.Log.e("TerminalPane", "Session reattach failed, killing old sessions and starting fresh", e)
                tabs.clear()
                try {
                    val stale = svc.getLiveUbuntuSessions(projectId)
                    stale.forEach {
                        try {
                            (it.client as? SimpleTerminalSessionClient)?.expectedTeardown = true
                            it.finishIfRunning()
                        } catch (_: Throwable) {}
                    }
                } catch (_: Throwable) {}
                addUbuntuTab(replaceTabId = null)
            }
        } else {
            // No existing sessions found. Two cases:
            // 1. First boot after install (ubuntu_first_boot_completed=false) → auto-start immediately.
            //    The app is fresh and stable — no crash risk.
            // 2. Reopen after minimize (ubuntu_first_boot_completed=true) → DON'T fork proot
            //    instantly. Show a brief loading state (~8s) to let the app fully stabilize
            //    after Activity recreation, THEN auto-fork proot. Forking immediately on
            //    reopen was causing OOM/SIGKILL on 3GB devices — a short delay avoids it
            //    without requiring the user to tap anything.
            if (ProotInstaller.isInstalled(context)) {
                val bootPrefs = context.getSharedPreferences("terminal_prefs", android.content.Context.MODE_PRIVATE)
                if (bootPrefs.getBoolean("ubuntu_first_boot_completed", false)) {
                    TerminalStartupProbe.begin("spinner-shown — no live session, rootfs already installed")
                    showTapToStart = true
                } else {
                    bootPrefs.edit().putBoolean("ubuntu_first_boot_completed", true).apply()
                    tabs.firstOrNull()?.let { addUbuntuTab(replaceTabId = it.id) }
                    // First boot: nothing saved to restore — open the persist phase.
                    f3RestoreDone = true
                }
            } else {
                tabs.firstOrNull()?.let { addUbuntuTab(replaceTabId = it.id) }
                // Fresh install: no store yet — open the persist phase.
                f3RestoreDone = true
            }
            // (The showTapToStart path deliberately does NOT set the flag — the
            // restore effect owns it there, and an early persist mid-restore would
            // clobber the not-yet-spawned saved tabs.)
        }
    }

    // D13 (2026-10-02): readiness gate replaces the fixed 8s countdown — fork
    // proot only once the Activity is resumed, the terminal service is bound,
    // and no install is mid-flight, instead of guessing "8s should be enough".
    // 30s safety cap falls through to start-anyway (same as the Back path).
    LaunchedEffect(showTapToStart) {
        if (showTapToStart && !autoStartCountdownDone) {
            val gateOk = awaitTerminalReadiness(
                activityResumed = { isActivityVisible },
                serviceBound = { boundService != null },
            )
            TerminalStartupProbe.mark("gate-pass ok=$gateOk")
            autoStartCountdownDone = true
            showTapToStart = false
            TerminalStartupProbe.mark("spinner-hidden — terminal view composes")
            // Phase 4: try session restore (loop-guarded, crash-safe)
            // F3 (2026-10-09, owner-approved): the full restore contract — SAME tab
            // count, order, names, ACTIVE tab, and each tab's last live cwd (633
            // P;Cwd persisted per tab on every change, debounced — never only on
            // clean exit). Shells spawn ONE AT A TIME (owner decision): the saved
            // ACTIVE tab first, then the rest in saved order; each next spawn waits
            // for the previous tab's first prompt or a 15s per-tab cap, and a stuck
            // tab is logged BY NAME and skipped, never blocking the others. A stale/
            // unreachable saved cwd falls back to /root through the SAME F1
            // host-side validation (forTerminal), with a log line naming the tab.
            // NOT restorable (stated in the checklist): running processes and
            // on-screen scrollback — restore spawns FRESH shells at the saved cwd.
            val restored = if (TerminalSessionStore.claimRestoreAttempt(context)) {
                TerminalSessionStore.load(context, projectId)
            } else TerminalSessionStore.DecodedTabs(null, emptyList())
            TerminalStartupProbe.mark("store-restore loaded=${restored.tabs.size}")
            if (restored.tabs.isNotEmpty()) {
                // Part B: only re-apply a saved lock if that root still exists.
                val activeRoots = com.codespace.ide.util.ProjectPathResolver.getAllWorkspaceRoots(context, projectId)
                // Spawn order: saved ACTIVE first, then the rest in saved order.
                val savedActiveIdx = restored.tabs.indexOfFirst { it.id == restored.activeId }
                val spawnOrder = buildList {
                    if (savedActiveIdx >= 0) add(savedActiveIdx)
                    restored.tabs.indices.forEach { if (it != savedActiveIdx) add(it) }
                }
                var restoredActiveNewId: String? = null
                spawnOrder.forEachIndexed { pos, savedIdx ->
                    val saved = restored.tabs[savedIdx]
                    val validLock = saved.lockedRoot?.takeIf { it in activeRoots }
                    // V0-f-a: restore each tab with ITS OWN persisted CWD, not the
                    // app's CURRENT active root — the save used to stamp every tab
                    // with the active root and the restore ignored SavedTab.workingDir
                    // entirely, so relaunching after switching roots retroactively
                    // re-cd'd every terminal (violates the CWD-independence rule).
                    // "/root" is the legacy placeholder for "unresolved" — treat it
                    // as absent so old saves degrade to init-at-active-root.
                    val savedWd = saved.workingDir.takeUnless { it == "/root" }
                    com.codespace.ide.diagnostics.AppOutputLog.log(
                        "F3 restore: spawning tab '${saved.name}' (pos=${pos + 1}/${spawnOrder.size}, cwd=${savedWd ?: "/root (default)"})", "terminal")
                    // Only the very FIRST spawn upgrades the initial placeholder tab
                    // (the S1-c slow path — untouched; extra tabs spawn only after
                    // its first prompt, so the placeholder path is never changed).
                    if (pos == 0) {
                        tabs.firstOrNull()?.let { addUbuntuTab(replaceTabId = it.id, lockedRoot = validLock, savedWorkDir = savedWd) }
                    } else {
                        addUbuntuTab(replaceTabId = null, lockedRoot = validLock, savedWorkDir = savedWd)
                    }
                    // The new tab id: fast path appends at the end; the placeholder
                    // upgrade keeps the placeholder's id.
                    val newTabId = if (pos == 0) tabs.firstOrNull()?.id else tabs.lastOrNull()?.id
                    if (newTabId == null) {
                        com.codespace.ide.diagnostics.AppOutputLog.log(
                            "F3 restore: tab '${saved.name}' could not be created — skipping (logged, others continue)", "terminal")
                        return@forEachIndexed
                    }
                    // Wait for THIS tab's first prompt before spawning the next (F3-c).
                    val ready = awaitTabFirstPrompt(newTabId, 15_000L)
                    if (ready) {
                        com.codespace.ide.diagnostics.AppOutputLog.log("F3 restore: tab '${saved.name}' ready (first prompt seen)", "terminal")
                    } else {
                        com.codespace.ide.diagnostics.AppOutputLog.log(
                            "F3 restore: tab '${saved.name}' showed no first prompt within 15s — moving on to the next tab", "terminal")
                    }
                    // Apply the saved name + record the restored active pointer.
                    // (Done AFTER the await: the placeholder-upgrade thread swaps in
                    // the real TabSession with the default name only once the shell
                    // is up, so renaming earlier would be overwritten.)
                    val idxNow = tabs.indexOfFirst { it.id == newTabId }
                    if (idxNow >= 0) {
                        tabs[idxNow] = tabs[idxNow].copy(name = saved.name)
                        if (savedIdx == savedActiveIdx) restoredActiveNewId = newTabId
                    }
                }
                // Restore the saved ACTIVE pointer (the first-tab upgrade defaults
                // active to itself; the owner contract wants the saved active tab).
                // Smart-cast rule (#2724 family): the loop var is closure-captured,
                // so capture a plain local before the null check.
                val restoredActive = restoredActiveNewId
                if (restoredActive != null && tabs.any { it.id == restoredActive }) {
                    activeId = restoredActive
                }
                persistTabs()
            } else {
                tabs.firstOrNull()?.let { addUbuntuTab(replaceTabId = it.id) }
            }
            // F3: only now may an active-switch persist (see f3RestoreDone above).
            f3RestoreDone = true
        }
    }

    // Back button during loading screen: skip the delay and start terminal immediately
    BackHandler(enabled = showTapToStart) {
        showTapToStart = false
        autoStartCountdownDone = true
        tabs.firstOrNull()?.let { addUbuntuTab(replaceTabId = it.id) }
        f3RestoreDone = true
    }

    // F3: persist when the user SWITCHES tabs — the active pointer is part of the
    // restore contract ("which tab was active"). The f3RestoreDone guard blocks the
    // initial emission AND any mid-restore change, so a partial tab set can never
    // clobber the store before the saved set is fully spawned.
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { activeId }.collect {
            if (f3RestoreDone) persistTabs()
        }
    }

    // TP06 (2026-09-26): the actual kill, extracted so the confirm path and the
    // silent path share ONE implementation. Declared ABOVE closeTab (local-function
    // declaration-order rule).
    fun performCloseTab(id: String) {
        if (tabs.size <= 1) return
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx < 0) return
        // EXIT-9 FALSE-ALARM FIX: closing a tab is an intentional teardown — label
        // it so the SIGKILL of the closed session is never reported as a crash.
        tabs[idx].client.expectedTeardown = true
        tabs[idx].session.finishIfRunning()
        com.codespace.ide.terminal.shellintegration.ShellIntegrationState.detach(tabs[idx].session)
        tabs.removeAt(idx)
        sharedState.viewCache.remove(id) // P14-A: evict cached view so it can be GC'd
        if (activeId == id) activeId = tabs.getOrNull(idx - 1)?.id ?: tabs.first().id
        // Phase 4: persist updated tab list
        persistTabs()
    }

    fun closeTab(id: String) {
        if (tabs.size <= 1) return
        // TP06 (2026-09-26): closing previously SIGKILLed the shell pid with NO check
        // and NO confirm — gradle/apt chains died silently mid-run. Honest heuristic:
        // output in the last 15 seconds implies a live foreground process (quiet
        // processes are missed — documented bound, wrong-close beats wrong-kill).
        val tab = tabs.firstOrNull { it.id == id } ?: return
        val recentOutput = tab.client.lastOutputAtMs > 0 &&
            (android.os.SystemClock.elapsedRealtime() - tab.client.lastOutputAtMs) < 15_000L
        if (recentOutput && tab.session.isRunning) {
            pendingCloseId = id
            return
        }
        performCloseTab(id)
    }

    LaunchedEffect(initialCommand, active?.id) {
        val command = initialCommand ?: return@LaunchedEffect
        AppOutputLog.log("Terminal command: ${command.take(80)}", "terminal")
        active?.session?.write(command)
        onCommandConsumed()
    }

    // P14-C: Scan terminal transcript for URLs every 2s — update chip bar
    val urlRegex = remember {
        Regex("""https?://[\w\-._~:/?#\[\]@!$&'()*+,;=%]+""")
    }
    LaunchedEffect(active?.id) {
        // PG04/TP08 (P3c): the 2s loop now GATES on the emulator's revision counter
        // (one volatile int read per pass, bumped per processed output batch). The
        // full-transcript rebuild + regex runs ONLY when output actually arrived —
        // was: a full String allocation + regex over the entire 4000-row transcript
        // every 2s forever, idle or not. lastRev is effect-local and keyed to this
        // tab by LaunchedEffect(active?.id): a tab switch restarts the effect and
        // forces exactly one fresh scan.
        var lastRev = -1
        while (true) {
            kotlinx.coroutines.delay(2000L)
            val em = active?.session?.getEmulator()
            val rev = em?.revision ?: 0
            if (rev == lastRev) continue
            lastRev = rev
            val text = em?.screen?.getTranscriptText() ?: ""
            val urls = urlRegex.findAll(text)
                .map { it.value.trimEnd('.', ',', ')', ']') }
                .distinct()
                .take(5)
                .toList()
            if (urls != detectedUrls) {
                detectedUrls = urls
                if (urls.isNotEmpty()) urlBarDismissed = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF1E1E1E))) {
        // Tab bar
        Row(Modifier.fillMaxWidth().height(28.dp).background(Color(0xFF252526)), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                tabs.forEach { tab ->
                    val isActive = tab.id == activeId
                    Column(
                        Modifier
                            .background(if (isActive) Color(0xFF1E1E1E) else Color(0xFF2D2D2D))
                            .pointerInput(tab.id) {
                                detectTapGestures(
                                    onTap = { activeId = tab.id },
                                    onLongPress = {
                                        renameTargetId = tab.id
                                        renameValue = tab.name
                                    },
                                )
                            }
                            .height(28.dp)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .widthIn(min = 60.dp, max = 140.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        // Tab title + controls
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(tab.name, color = if (isActive) Color.White else Color(0xFF969696),
                                fontSize = 12.sp, fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            Text("✎", color = Color(0xFF666666), fontSize = 9.sp,
                                modifier = Modifier.clickable { renameTargetId = tab.id; renameValue = tab.name }.padding(2.dp))
                            if (tabs.size > 1) {
                                Icon(Icons.Default.Close, null, tint = Color(0xFF666666),
                                    modifier = Modifier.size(10.dp).clickable { closeTab(tab.id) })
                            }
                        }
                        // (PiP mini-preview second line removed 2026-07-06 — it made this row
                        // taller than the tab strip above it and duplicated info already visible
                        // the instant you tap the tab.)
                    }
                }
            }
            IconButton(onClick = { addTab() }) { Icon(Icons.Default.Add, null, tint = Color(0xFF969696)) }
            Box {
                IconButton(onClick = { showMenu = true }) { Icon(Icons.Default.MoreVert, null, tint = Color(0xFF969696)) }
                // CRASH-FIX: Material3's DropdownMenu ALREADY wraps [content] in its own
                // internal scrollable Column (confirmed from AndroidX source doc: "the content
                // is placed inside a scrollable Column"). Adding our own .verticalScroll() on
                // top of that (previous fix for "menu unreachable past one screen") nested two
                // vertical scrollables and threw: "Vertically scrollable component was measured
                // with an infinity maximum height". heightIn(max=...) alone is enough — it just
                // caps the popup's height; the framework's own internal scroll handles overflow.
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false },
                    offset = DpOffset(0.dp, 4.dp), modifier = Modifier
                        .background(Color(0xFF2D2D2D))
                        .heightIn(max = 420.dp)) {
                    // ── TERMINALS ──────────────────────────────────────────
                    DropdownMenuItem(
                        leadingIcon = { Text("  ", fontSize = 10.sp, color = Color(0xFF717171)) },
                        text = { Text("TERMINALS", fontSize = 10.sp, color = Color(0xFF717171), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
                        onClick = {}, enabled = false)
                    DropdownMenuItem(
                        leadingIcon = { Text("🐧", fontSize = 13.sp) },
                        text = { Text("New Ubuntu Terminal", color = Color(0xFF89B4FA), fontSize = 13.sp) },
                        onClick = { showMenu = false; addUbuntuTab() })
                    HorizontalDivider(color = Color(0xFF444444), modifier = Modifier.padding(vertical = 2.dp))
                    // ── WORKSPACE ROOTS (Part B: per-terminal root locking) ─────
                    WorkspaceRootsSection(
                        roots = com.codespace.ide.util.ProjectPathResolver.getAllWorkspaceRoots(context, projectId),
                        activeRootPath = com.codespace.ide.util.ProjectPathResolver.resolveProjectRoot(context, projectId),
                        onRootSelected = { rootPath -> showMenu = false; lockMenuRoot = rootPath })
                    // ── AI & TOOLS ─────────────────────────────────────────────
                    DropdownMenuItem(
                        leadingIcon = { Text("  ", fontSize = 10.sp, color = Color(0xFF717171)) },
                        text = { Text("AI & TOOLS", fontSize = 10.sp, color = Color(0xFF717171), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
                        onClick = {}, enabled = false)

                    DropdownMenuItem(
                        leadingIcon = { Text("🔌", fontSize = 13.sp) },
                        text = { Text("Show Agent Tools (30)", color = Color(0xFFCCCCCC), fontSize = 13.sp) },
                        onClick = {
                            showMenu = false
                            // The real local agent API (AgentApiServer, port 8765) is already auto-started
                            // for this session via McpShellProfile — no separate "start" step needed.
                            // This just lists the 31 tools any AI in this terminal can call via `agent <tool>`.
                            active?.session?.write(". ~/.agent-profile.sh 2>/dev/null; agent_tools\n")
                            android.widget.Toast.makeText(context, "Listing available agent tools…", android.widget.Toast.LENGTH_SHORT).show()
                        })
                    DropdownMenuItem(
                        leadingIcon = { Text("📜", fontSize = 13.sp) },
                        text = { Text("Make Script from History", color = Color(0xFFCCCCCC), fontSize = 13.sp) },
                        onClick = {
                            showMenu = false
                            // Actually writes the last 20 commands to a real, executable .sh file
                            // instead of just printing history and telling the user to copy it manually.
                            val cmd = "hist_file=~/script_\$(date +%Y%m%d_%H%M%S).sh; " +
                                "history | tail -21 | head -20 | sed -E 's/^[ ]*[0-9]+[ ]*//' > \"\$hist_file\"; " +
                                "chmod +x \"\$hist_file\"; " +
                                "echo -e \"\\033[1;32mSaved:\\033[0m \$hist_file\"; cat \"\$hist_file\"\n"
                            active?.session?.write(cmd)
                            android.widget.Toast.makeText(context, "Saving script from recent history…", android.widget.Toast.LENGTH_SHORT).show()
                        })
                    HorizontalDivider(color = Color(0xFF444444), modifier = Modifier.padding(vertical = 2.dp))
                    // ── MANAGE ─────────────────────────────────────────────────
                    DropdownMenuItem(
                        leadingIcon = { Text("  ", fontSize = 10.sp, color = Color(0xFF717171)) },
                        text = { Text("MANAGE", fontSize = 10.sp, color = Color(0xFF717171), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
                        onClick = {}, enabled = false)
                    DropdownMenuItem(
                        leadingIcon = { Text("🔑", fontSize = 13.sp) },
                        text = { Text("SSH Manager", color = Color(0xFFCCCCCC), fontSize = 13.sp) },
                        onClick = { showMenu = false; showSshManager = true })
                    DropdownMenuItem(
                        leadingIcon = { Text("⚡", fontSize = 13.sp) },
                        text = { Text("Text Expansions", color = Color(0xFFCCCCCC), fontSize = 13.sp) },
                        onClick = { showMenu = false; showTextExpansions = true })
                    DropdownMenuItem(
                        leadingIcon = { Text(if (showExtraKeys) "▲" else "▼", fontSize = 13.sp, color = Color(0xFF969696)) },
                        text = { Text(if (showExtraKeys) "Hide Extra Keys" else "Show Extra Keys", color = Color(0xFFCCCCCC), fontSize = 13.sp) },
                        onClick = { showMenu = false; showExtraKeys = !showExtraKeys })
                    DropdownMenuItem(
                        leadingIcon = { Text(if (showQuickActions) "▲" else "▼", fontSize = 13.sp, color = Color(0xFF969696)) },
                        text = { Text(if (showQuickActions) "Hide Quick Actions" else "Show Quick Actions", color = Color(0xFFCCCCCC), fontSize = 13.sp) },
                        onClick = { showMenu = false; showQuickActions = !showQuickActions })
                    DropdownMenuItem(
                        leadingIcon = { Text(if (showAgentWork) "\u25C9" else "\u25CB", fontSize = 13.sp, color = Color(0xFF969696)) },
                        text = { Text(if (showAgentWork) "Hide Copilot's Terminal Work" else "Show Copilot's Terminal Work", color = Color(0xFFCCCCCC), fontSize = 13.sp) },
                        onClick = {
                            showMenu = false
                            showAgentWork = !showAgentWork
                            prefs.edit().putBoolean("KEY_AGENT_WORK", showAgentWork).apply()
                        })
                    DropdownMenuItem(
                        leadingIcon = { Text("🎨", fontSize = 13.sp, color = Color(0xFFCCCCCC)) },
                        text = { Text("Color Scheme: ${activeScheme.name}", color = Color(0xFFCCCCCC), fontSize = 13.sp) },
                        onClick = { showMenu = false; showSchemeMenu = true }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Text("✕", fontSize = 13.sp, color = Color(0xFFFF6B6B)) },
                        text = { Text("Close This Tab", color = Color(0xFFFF6B6B), fontSize = 13.sp) },
                        onClick = { showMenu = false; if (tabs.size > 1) closeTab(activeId) })
                    // Phase 4: clear saved sessions
                    DropdownMenuItem(
                        text = { Text("Clear saved sessions", fontSize = 12.sp) },
                        onClick = {
                            showMenu = false
                            scope.launch { TerminalSessionStore.wipe(context, projectId) }
                        }
                    )
                }
                // Part B: second-level ROOT LOCK menu - reads the SHARED tabs
                // SnapshotStateList directly, so it live-updates while open.
                lockMenuRoot?.let { rootPath ->
                    RootTerminalLockMenu(
                        rootPath = rootPath,
                        tabs = tabs,
                        onDismiss = { lockMenuRoot = null },
                        onToggleLock = { tabId, root -> toggleTabRootLock(tabId, root) },
                    )
                }
            }
        }

        // P14-B: Shell history search overlay
        if (showHistorySearch) {
            ShellHistorySearchOverlay(
                onDismiss = { showHistorySearch = false },
                onSelect  = { cmd ->
                    active?.session?.write(cmd)
                    TerminalHistoryStore.append(context, cmd)
                },
                historyLines = remember { TerminalHistoryStore.load(context).reversed() },
            )
        }

        // E17 DEVICE FIX (2026-10-11, advisor item 2): the E17-b/c choice dialog
        // was accidentally nested INSIDE the rename branch ("if (renameTargetId != null)")
        // and therefore NEVER composed on device — the owner saw only the terminal
        // text "Waiting for your choice" with no buttons. It now renders at pane
        // level, and the same choices are INLINE buttons right below the tab bar
        // so they are always visible in the terminal itself.
        // Advisor review of 3b34e27: kind 3 (auto-restore notice) renders as the
        // INLINE panel only — the modal dialog's else-branch text ("Backup
        // restore failed") must never appear for a healthy backup notice.
        if (showGrantChoice && grantChoiceKind != 3) {
            AlertDialog(
                onDismissRequest = { grantChoiceMachine.dismiss() },
                title = { Text(when (grantChoiceKind) { 0 -> "Storage permission needed"; 2 -> "Restore this backup anyway?"; else -> "Backup restore failed" }) },
                text = {
                    if (grantChoiceKind == 2) {
                        Text(
                            "${grantChoiceReason}\n\n" +
                                "There is no working Ubuntu installed, so installing this backup cannot make things worse. The backup file itself is never modified."
                        )
                    } else if (grantChoiceKind == 0) {
                        Text(
                            "A container backup (${grantChoiceBackupMb} MB) was found in shared storage, but the app no longer has the \"All files access\" permission after the reinstall.\n\n" +
                                "Grant access to restore your backup (the Settings screen opens), or download a fresh Ubuntu (~58 MB) on your connection."
                        )
                    } else {
                        Text(
                            "The container backup could not be restored: ${grantChoiceReason}\n\n" +
                                "Try restoring again, or download a fresh Ubuntu (~58 MB) on your connection. The backup stays in shared storage either way."
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { grantChoiceMachine.choose(1) }) {
                        Text(when (grantChoiceKind) { 0 -> "Grant access now"; 2 -> "Restore anyway"; else -> "Try restore again" })
                    }
                },
                dismissButton = {
                    TextButton(onClick = { grantChoiceMachine.choose(2) }) { Text("Download fresh (~58 MB)") }
                },
            )
        }
        // INLINE choice buttons — always visible while the install thread waits.
        if (showGrantChoice) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF252526))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (grantChoiceKind == 0)
                        "Backup found (${grantChoiceBackupMb} MB) — grant access to restore it."
                    else if (grantChoiceKind == 2)
                        "Backup failed the check, but no working Ubuntu is installed — restore anyway or download fresh."
                    else if (grantChoiceKind == 3)
                        "Found your backup ($grantChoiceBackupInfo). Restore it, or start fresh instead?"
                    else
                        "Restore failed — try again or download fresh.",
                    color = Color(0xFFCCCCCC),
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { grantChoiceMachine.choose(1) }) {
                    Text(when (grantChoiceKind) { 0 -> "Grant access"; 2 -> "Restore anyway"; 3 -> "Restore now"; else -> "Try restore again" })
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { grantChoiceMachine.choose(2) }) {
                    Text(if (grantChoiceKind == 3) "Start fresh instead (~58 MB)" else "Download fresh (~58 MB)", fontSize = 11.sp)
                }
            }
            // Advisor review of 3b34e27: the notice MUST have a plain Cancel /
            // Keep-current option — a visible button, not only the back-press.
            if (grantChoiceKind == 3) {
                Text(
                    "Cancel keeps everything exactly as it is \u2014 the install is skipped and nothing changes. Reopen this tab to try again.",
                    color = Color(0xFF888888),
                    fontSize = 10.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                TextButton(
                    onClick = { grantChoiceMachine.dismiss() },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Cancel \u2014 keep as is", fontSize = 11.sp) }
            }
        }
        // Bug 2 (owner round 2026-10-14): ONE compact, DISMISSIBLE line. Shows
        // only when a backup exists AND no healthy container is installed — with
        // the marker fix (bug 1a) a finished restore sets isInstalled() and this
        // row disappears on its own. The ✕ dismisses it for THIS launch
        // (BackupManager.restoreRowDismissed — process lifetime, NOT persisted:
        // the next launch shows it again). Restore / Choose file / Check backup
        // live permanently in Settings > Container Backup.
        if (!showGrantChoice &&
            !com.codespace.ide.terminal.BackupManager.restoreRowDismissed &&
            com.codespace.ide.terminal.BackupManager.hasBackup() &&
            !com.codespace.ide.terminal.ProotInstaller.isInstalled(context) &&
            !com.codespace.ide.terminal.ProotInstaller.isInstallRunning() &&
            !com.codespace.ide.terminal.BackupManager.isRestoreRunning()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF252526))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Backup found (${com.codespace.ide.terminal.BackupManager.backupInfo() ?: "unreadable"}) — no Ubuntu installed.",
                    color = Color(0xFFCCCCCC),
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = {
                    val ubuntuTab = tabs.firstOrNull { it.name == "Ubuntu" }
                    com.codespace.ide.terminal.BackupManager.usePreviousOnNextRestore = false
                    com.codespace.ide.terminal.BackupManager.pickedSource = null
                    addUbuntuTab(replaceTabId = ubuntuTab?.id)
                }) { Text("Restore backup") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { com.codespace.ide.terminal.BackupManager.restoreRowDismissed = true }) {
                    Text("✕", fontSize = 12.sp)
                }
            }
        }
        // Rename dialog
        if (renameTargetId != null) {
            // Rotation fix (#8): see color scheme picker above for rationale.
            key(configuration.orientation) {
            AlertDialog(
                onDismissRequest = { renameTargetId = null; renameValue = "" },
                title = { Text("Rename terminal") },
                text = {
                    OutlinedTextField(value = renameValue, onValueChange = { renameValue = it },
                        label = { Text("Terminal name") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                },
                confirmButton = {
                    TextButton(onClick = { renameTargetId?.let { renameTab(it, renameValue) }; renameTargetId = null; renameValue = "" }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { renameTargetId = null; renameValue = "" }) { Text("Cancel") }
                },
            )
            }
        }

        // TP06 (2026-09-26): kill-processes confirmation — closing a tab whose
        // session showed output in the last 15s (a gradle/apt chain may be running).
        // Rotation fix (#8): same key(orientation) rationale as the rename dialog.
        if (pendingCloseId != null) {
            key(configuration.orientation) {
            AlertDialog(
                onDismissRequest = { pendingCloseId = null },
                title = { Text("Close terminal?") },
                text = {
                    Text("This terminal showed recent output — a build or install may still be running. Closing kills its processes immediately.")
                },
                confirmButton = {
                    TextButton(onClick = {
                        val target = pendingCloseId
                        pendingCloseId = null
                        target?.let { performCloseTab(it) }
                    }) { Text("Kill and close") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingCloseId = null }) { Text("Cancel") }
                },
            )
            }
        }

        // D15-b B1+B2 wiring: the ACTIVE tab's shell-integration surfaces — cwd/exit
        // status strip + shell-run recorder (extracted file; own state holders, no
        // pane recomposition on mark arrival).
        val activeSession633 = tabs.firstOrNull { it.id == activeId }?.session
        TerminalShellStatusBar(activeSession633)
        ShellRunRecorder(activeSession633)

        // ── NewTermux-style toolbar row ────────────────────────────
        // Fixed single-line height + horizontal scroll: in portrait, this row must never wrap to a
        // second line (which would steal vertical space the terminal output needs) and must never
        // silently clip buttons off the right edge either — scrolling keeps every action reachable
        // while staying a single compact row no matter how narrow the screen is.
        // P14-F: Quick command palette — ALL command history (scrollable)
        if (showCmdPalette) {
            val allCmds = remember(showCmdPalette) {
                TerminalHistoryStore.load(context).reversed() // newest first
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 200.dp)
                    .background(Color(0xFF1A1A2E))
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Command history (${allCmds.size})", color = Color(0xFF569CD6), fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Box(
                        Modifier
                            .background(Color(0xFF2A2A2A),
                                androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                            .clickable { showCmdPalette = false }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) { Text("✕", color = Color(0xFF808080), fontSize = 10.sp) }
                }
                if (allCmds.isEmpty()) {
                    Text("No history yet",
                        color = Color(0xFF555555), fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(allCmds) { cmd ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        active?.session?.write(cmd)
                                        TerminalHistoryStore.append(context, cmd)
                                        showCmdPalette = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("›", color = Color(0xFF569CD6), fontSize = 13.sp,
                                    modifier = Modifier.padding(end = 6.dp))
                                Text(cmd, color = Color(0xFFCCCCCC), fontSize = 12.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                            HorizontalDivider(color = Color(0xFF2A2A2A), thickness = 0.5.dp)
                        }
                    }
                    // Full search footer
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clickable { showCmdPalette = false; showHistorySearch = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Search history →", color = Color(0xFF569CD6), fontSize = 11.sp)
                    }
                }
            }
        }

        // P14-C: URL chip bar — appears when URLs are detected in terminal output
        if (detectedUrls.isNotEmpty() && !urlBarDismissed) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0D1117))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Links:", color = Color(0xFF569CD6), fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(end = 2.dp))
                detectedUrls.forEach { url ->
                    val displayUrl = if (url.length > 38) url.take(35) + "…" else url
                    Box(
                        Modifier
                            .background(Color(0xFF1C2333),
                                androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .clickable {
                                try {
                                    com.codespace.ide.preview.PreviewOpenUrl.open(context, url)
                                } catch (_: Exception) {
                                    android.widget.Toast.makeText(
                                        context, "Cannot open: $url", android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text(displayUrl, color = Color(0xFF4EC9B0),
                            fontSize = 10.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    }
                }
                Spacer(Modifier.width(4.dp))
                // Dismiss button
                Box(
                    Modifier
                        .background(Color(0xFF2A2A2A),
                            androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                        .clickable { urlBarDismissed = true }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) { Text("✕", color = Color(0xFF808080), fontSize = 10.sp) }
            }
        }

        if (showQuickActions) {
        Row(
            Modifier.fillMaxWidth().height(34.dp).background(Color(0xFF161616))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // STT (Speech to Text)
            val sttLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                contract = androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
            ) { result ->
                val data = result.data
                val results = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                if (!results.isNullOrEmpty()) {
                    val sttCmd = results[0]
                    active?.session?.write(sttCmd)
                    TerminalHistoryStore.append(context, sttCmd)
                }
            }
            Box(
                Modifier.background(Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable {
                        try {
                            val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak a terminal command…")
                            }
                            sttLauncher.launch(intent)
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(context, "STT not available on this device", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("🎤 STT", color = Color(0xFFCCCCCC), fontSize = 11.sp) }

            // Root toggle
            Box(
                Modifier.background(if (isRootMode) Color(0xFF7A1A1A) else Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable {
                        if (!isRootMode) {
                            active?.session?.write("su\n")
                            isRootMode = true
                            android.widget.Toast.makeText(context, "Root shell requested — grant in prompt", android.widget.Toast.LENGTH_SHORT).show()
                        } else {
                            active?.session?.write("exit\n")
                            isRootMode = false
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text(if (isRootMode) "# ROOT" else "Root", color = if (isRootMode) Color(0xFFFF6B6B) else Color(0xFFCCCCCC), fontSize = 11.sp) }

            // Zsh + OMZ setup
            Box(
                Modifier.background(if (zshSetupDone) Color(0xFF1A4A1A) else Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable {
                        val cmd = buildString {
                            append("pkg install -y zsh curl git && ")
                            append("sh -c \"\$(curl -fsSL https://raw.githubusercontent.com/ohmyzsh/ohmyzsh/master/tools/install.sh)\" -- --unattended && ")
                            append("chsh -s zsh && ")
                            append("echo \"Zsh + Oh My Zsh ready!\"\n")
                        }
                        active?.session?.write(cmd)
                        zshSetupDone = true
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text(if (zshSetupDone) "✓ Zsh" else "Zsh+OMZ", color = if (zshSetupDone) Color(0xFF4EC9B0) else Color(0xFFCCCCCC), fontSize = 11.sp) }

            // Font size controls — Termux-style pinch zoom equivalent via buttons
            Box(
                Modifier.background(Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable {
                        val newSize = (terminalFontSize - 1).coerceAtLeast(SimpleTerminalViewClient.MIN_FONTSIZE)
                        terminalFontSize = newSize
                        prefs.edit().putInt("KEY_FONTSIZE", newSize).apply()
                        currentView.value?.setTextSize(newSize)
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("A−", color = Color(0xFFCCCCCC), fontSize = 11.sp) }
            Text("${terminalFontSize}sp", color = Color(0xFF555555), fontSize = 9.sp,
                modifier = Modifier.padding(horizontal = 2.dp))
            Box(
                Modifier.background(Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable {
                        val newSize = (terminalFontSize + 1).coerceAtMost(SimpleTerminalViewClient.MAX_FONTSIZE)
                        terminalFontSize = newSize
                        prefs.edit().putInt("KEY_FONTSIZE", newSize).apply()
                        currentView.value?.setTextSize(newSize)
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("A+", color = Color(0xFFCCCCCC), fontSize = 11.sp) }

            // Clear screen
            Box(
                Modifier.background(Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable { active?.session?.write("clear\n") }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("Clear", color = Color(0xFFCCCCCC), fontSize = 11.sp) }


            // Export terminal output to file
            Box(
                Modifier.background(Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable {
                        try {
                            val screen = active?.session?.getEmulator()?.screen
                            val text = screen?.getTranscriptText() ?: ""
                            val file = java.io.File(context.getExternalFilesDir(null), "terminal_export_${System.currentTimeMillis()}.txt")
                            file.writeText(text)
                            android.widget.Toast.makeText(context, "Saved to: ${file.name}", android.widget.Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(context, "Export failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("Export", color = Color(0xFFCCCCCC), fontSize = 11.sp) }

            Spacer(Modifier.width(16.dp))
            // Pkg update shortcut
            Box(
                Modifier.background(Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable { active?.session?.write("pkg update -y && pkg upgrade -y\n") }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("Pkg↑", color = Color(0xFFCCCCCC), fontSize = 11.sp) }

            // AC — toggle autocorrect on the keyboard
            Box(
                Modifier.background(if (acEnabled) Color(0xFF1A3A4A) else Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable {
                        acEnabled = !acEnabled
                        android.widget.Toast.makeText(context, if (acEnabled) "Autocorrect ON" else "Autocorrect OFF", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("AC", color = if (acEnabled) Color(0xFF4EC9B0) else Color(0xFFCCCCCC), fontSize = 11.sp) }

            // Custom cmds drawer toggle
            Box(
                Modifier.background(if (showCustomCmds) Color(0xFF2A1A4A) else Color(0xFF2A2A2A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable { showCustomCmds = !showCustomCmds }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("Cmds", color = if (showCustomCmds) Color(0xFFBB86FC) else Color(0xFFCCCCCC), fontSize = 11.sp) }

            // Quick command palette — P14-F: single-tap toggle (H5 fix: long-press was unreliable)
            Box(
                Modifier
                    .background(
                        if (showCmdPalette) Color(0xFF1A3A2A) else Color(0xFF2A2A2A),
                        androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable { showCmdPalette = !showCmdPalette }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("⚡ Cmds", color = if (showCmdPalette) Color(0xFF4EC9B0) else Color(0xFFCCCCCC), fontSize = 11.sp) }

            // History search — P14-B: tap = full overlay
            Box(
                Modifier
                    .background(
                        if (showHistorySearch) Color(0xFF1A3A2A) else Color(0xFF2A2A2A),
                        androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .clickable { showHistorySearch = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("🔍 Hist", color = if (showHistorySearch) Color(0xFF4EC9B0) else Color(0xFFCCCCCC), fontSize = 11.sp) }
        }
        }
        HorizontalDivider(color = Color(0xFF2A2A2A))

        // ── Custom commands drawer ────────────────────────────────────────────
        if (showCustomCmds) {
            val savedCmds = remember {
                val localPrefs = context.getSharedPreferences("custom_cmds", android.content.Context.MODE_PRIVATE)
                val raw = localPrefs.getString("cmds", null)
                val list = mutableStateListOf<Pair<String,String>>() // label, command
                if (!raw.isNullOrBlank()) {
                    raw.split("|SEP|").forEach { entry ->
                        val parts = entry.split("|CMD|")
                        if (parts.size == 2) list.add(Pair(parts[0], parts[1]))
                    }
                }
                if (list.isEmpty()) {
                    list.add(Pair("ls -la", "ls -la\n"))
                    list.add(Pair("top", "top\n"))
                    list.add(Pair("df -h", "df -h\n"))
                }
                list
            }
            fun saveCmds() {
                val encoded = savedCmds.joinToString("|SEP|") { "${it.first}|CMD|${it.second}" }
                context.getSharedPreferences("custom_cmds", android.content.Context.MODE_PRIVATE)
                    .edit().putString("cmds", encoded).apply()
            }
            var addLabel by remember { mutableStateOf("") }
            var addCmd   by remember { mutableStateOf("") }
            var showAdd  by remember { mutableStateOf(false) }

            Column(
                Modifier.fillMaxWidth().background(Color(0xFF1A1A2A)).padding(4.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Custom Commands", color = Color(0xFFBB86FC), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Row {
                        Box(
                            Modifier.background(Color(0xFF2A1A4A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                                .clickable { showAdd = !showAdd }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) { Text("+", color = Color(0xFFBB86FC), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    }
                }

                if (showAdd) {
                    Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = addLabel, onValueChange = { addLabel = it },
                            placeholder = { Text("Label", fontSize = 10.sp) },
                            modifier = Modifier.width(80.dp),
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                        )
                        OutlinedTextField(
                            value = addCmd, onValueChange = { addCmd = it },
                            placeholder = { Text("command\n", fontSize = 10.sp) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                        )
                        Box(
                            Modifier.background(Color(0xFF007ACC), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                                .clickable {
                                    if (addLabel.isNotBlank() && addCmd.isNotBlank()) {
                                        val cmd = if (addCmd.endsWith("\n")) addCmd else "$addCmd\n"
                                        savedCmds.add(Pair(addLabel.trim(), cmd))
                                        saveCmds()
                                        addLabel = ""; addCmd = ""; showAdd = false
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .align(Alignment.CenterVertically)
                        ) { Text("Add", color = Color.White, fontSize = 11.sp) }
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    items(savedCmds.size) { idx ->
                        val (label, cmd) = savedCmds[idx]
                        Box(
                            Modifier
                                .background(Color(0xFF2A2A3A), androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                                .clickable { active?.session?.write(cmd) }
                                .pointerInput(idx) {
                                    detectTapGestures(
                                        onLongPress = {
                                            savedCmds.removeAt(idx)
                                            saveCmds()
                                        }
                                    )
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) { Text(label, color = Color(0xFFCCCCCC), fontSize = 11.sp) }
                    }
                }
                Text("Tap to run • Long-press to delete", color = Color(0xFF555555), fontSize = 9.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
            }
            HorizontalDivider(color = Color(0xFF2A2A2A))
        }

        // I2 — TERMINAL BRIDGE: paste→explain chip (VS Code chatTerminalCommandPaste analog)
        TerminalPasteAiChip(onAskAi = onAskAi)

        // U6-c: the agent run strip used to be drawn HERE, as a Column sibling, and that is what
        // made the terminal go black: the strip's appearance changed the height the TerminalView
        // was measured against, and the native surface kept its old geometry until a resize forced
        // a new layout. It now renders as an overlay inside the terminal's own Box (see below), so
        // the terminal is measured identically whether or not a run is showing.

        // ── Full laptop-style extra keys bar ───────────────────────────────────
        // Row 1: F1–F12  |  Row 2: Sticky modifiers + nav cluster + symbols + Ctrl combos
        if (showExtraKeys) {
            var ctrlArmed  by remember { mutableStateOf(false) }
            var altArmed   by remember { mutableStateOf(false) }
            var shiftArmed by remember { mutableStateOf(false) }

            fun send(seq: String) {
                val session = active?.session ?: return
                var out = seq
                if (ctrlArmed && seq.length == 1) {
                    val cp = seq[0].uppercaseChar().code
                    if (cp in 64..95) out = (cp - 64).toChar().toString()
                    ctrlArmed = false; altArmed = false; shiftArmed = false
                } else if (altArmed) {
                    out = "\u001B$seq"; altArmed = false; ctrlArmed = false; shiftArmed = false
                } else if (shiftArmed && seq.length == 1) {
                    out = seq.uppercase(); shiftArmed = false; ctrlArmed = false; altArmed = false
                } else {
                    ctrlArmed = false; altArmed = false; shiftArmed = false
                }
                session.write(out)
            }

            @Composable
            fun KeyBtn(label: String, seq: String = "", wide: Boolean = false,
                       accent: Boolean = false, armed: Boolean = false,
                       onTap: (() -> Unit)? = null) {
                val bg = when {
                    armed  -> Color(0xFF007ACC)
                    accent -> Color(0xFF3A3A3A)
                    else   -> Color(0xFF2D2D2D)
                }
                Box(
                    modifier = Modifier
                        .background(bg, shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                        .clickable { onTap?.invoke() ?: send(seq) }
                        .padding(horizontal = if (wide) 14.dp else 9.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = if (armed) Color.White else Color(0xFFCCCCCC),
                        fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }

            // ── Row 1: F1–F12 ────────────────────────────────────────────────────
            val fKeys = listOf(
                "F1" to "\u001BOP",    "F2" to "\u001BOQ",    "F3" to "\u001BOR",    "F4" to "\u001BOS",
                "F5" to "\u001B[15~",  "F6" to "\u001B[17~",  "F7" to "\u001B[18~",  "F8" to "\u001B[19~",
                "F9" to "\u001B[20~",  "F10" to "\u001B[21~", "F11" to "\u001B[23~", "F12" to "\u001B[24~"
            )
            Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF141414))
                    .horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                fKeys.forEach { (l, s) -> KeyBtn(l, s) }
            }

            // ── Row 2: Modifiers + nav + symbols + Ctrl combos ───────────────────
            Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF1A1A1A))
                    .horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                // Sticky modifier keys
                KeyBtn("CTRL", accent = true, armed = ctrlArmed,
                    onTap = { ctrlArmed = !ctrlArmed; altArmed = false; shiftArmed = false })
                KeyBtn("ALT",  accent = true, armed = altArmed,
                    onTap = { altArmed = !altArmed; ctrlArmed = false; shiftArmed = false })
                KeyBtn("SHFT", accent = true, armed = shiftArmed,
                    onTap = { shiftArmed = !shiftArmed; ctrlArmed = false; altArmed = false })
                // Nav cluster
                listOf(
                    "ESC"  to "\u001B",    "TAB" to "\t",
                    "HOME" to "\u001B[H",  "END" to "\u001B[F",
                    "INS"  to "\u001B[2~", "DEL" to "\u001B[3~",
                    "PGUP" to "\u001B[5~", "PGDN" to "\u001B[6~",
                    "\u2191" to "\u001B[A", "\u2193" to "\u001B[B",
                    "\u2190" to "\u001B[D", "\u2192" to "\u001B[C"
                ).forEach { (l, s) -> KeyBtn(l, s) }
                // Symbol keys
                listOf("|","/","\\","~","`","-","_","=","+","[","]","{","}","(",")",
                       "<",">",";",":","'","\"","!","@","#","$","^","&","*").forEach { sym ->
                    KeyBtn(sym, sym)
                }
                // Ctrl combos
                listOf(
                    "C-c" to "\u0003", "C-d" to "\u0004", "C-z" to "\u001A",
                    "C-a" to "\u0001", "C-e" to "\u0005", "C-k" to "\u000B",
                    "C-u" to "\u0015", "C-l" to "\u000C", "C-r" to "\u0012",
                    "C-w" to "\u0017", "C-b" to "\u0002", "C-f" to "\u0006",
                    "C-p" to "\u0010", "C-n" to "\u000E", "C-t" to "\u0014"
                ).forEach { (l, s) -> KeyBtn(l, s) }
            }
        }

        // SSH Manager sheet
        if (showSshManager) {
            SshManagerSheet(
                onDismiss = { showSshManager = false },
                onConnect = { label, cmd ->
                    // Ubuntu proot is the only terminal environment now — openssh-client
                    // lives in the rootfs (apt install openssh-client), not on the host.
                    val id = System.currentTimeMillis().toString()
                    val (session, client) = (boundService?.createSession(isUbuntu = true, projectId = projectId) ?: createTerminalSession(context, isUbuntu = true, workDir = loadWorkspacePath(context, projectId), projectId = projectId))
                    tabs.add(TabSession(id, label, session, client))
                    activeId = id
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        session.write(cmd + "\n")
                    }, 300)
                }
            )
        }

        // Color scheme picker dialog
        if (showSchemeMenu) {
            // Rotation fix (#8): key on orientation so this Dialog gets a fresh,
            // correctly-sized window on rotation instead of a stuck stale one.
            key(configuration.orientation) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { showSchemeMenu = false }) {
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = Color(0xFF252526)),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
                ) {
                    // Was missing scroll entirely — with more schemes than fit on screen
                    // (esp. landscape after rotation) the list just clipped with no way
                    // to reach the rest. Bounded height + scroll fixes both issues.
                    Column(Modifier.padding(16.dp).heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        Text("Terminal Color Scheme", color = Color(0xFFCCCCCC), fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
                        TerminalSchemes.ALL.forEach { scheme ->
                            val isActive = scheme.name == activeScheme.name
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        activeScheme = scheme
                                        TerminalSchemes.apply(scheme)
                                        // Reset emulator colors so change takes effect immediately
                                        currentView.value?.mEmulator?.mColors?.reset()
                                        currentView.value?.onScreenUpdated()
                                        showSchemeMenu = false
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Color preview swatch
                                Box(Modifier.size(20.dp)
                                    .background(Color(scheme.bg.toLong() or 0xFF000000L), androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                                    .border(1.dp, Color(scheme.fg.toLong() or 0xFF000000L), androidx.compose.foundation.shape.RoundedCornerShape(3.dp)))
                                Spacer(Modifier.width(10.dp))
                                Text(scheme.name, color = if (isActive) Color(0xFF89B4FA) else Color(0xFFCCCCCC), fontSize = 13.sp)
                                if (isActive) { Spacer(Modifier.weight(1f)); Text("✔", color = Color(0xFF89B4FA), fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
            }
        }

        // Text Expansion manager sheet
        if (showTextExpansions) {
            TextExpansionSheet(onDismiss = { showTextExpansions = false })
        }

        // ── Auto-start loading screen ──────────────────────────────────────
        // Shown briefly on reopen after minimize (Ubuntu already installed, no live
        // session). Gives the app ~8s to stabilize after Activity recreation before
        // auto-forking proot — avoids the OOM/SIGKILL that happened when forking
        // proot immediately on reopen on 3GB devices. No tap needed, just a short wait.
        if (showTapToStart && active != null) {
            Box(
                Modifier.fillMaxSize().background(Color(0xFF1E1E1E)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = Color(0xFF89B4FA))
                    Text("Starting terminal...", color = Color(0xFF969696), fontSize = 13.sp)
                }
            }
        }

        // Terminal view
        if (active != null && !showTapToStart) {
            key(active.id) {
                Box(Modifier.fillMaxSize()) {
                    AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TerminalView(ctx, null).apply {
                            // terminal_selection: the selection lives in this view only, so it
                            // publishes a reader instead of copying state on every touch.
                            com.codespace.ide.agent.TerminalSelectionState.register { getSelectedText() }
                            val viewClient = SimpleTerminalViewClient()
                            viewClient.terminalView  = this
                            viewClient.currentTextSize = terminalFontSize
                            // A3: project context for tap-to-open resolution
                            viewClient.projectId = projectId
                            // Advisor Part 3: async tap resolve posts back on the pane scope
                            viewClient.resolveScope = scope
                            // LOCKED-ROOT (2026-09-12): tap resolver reads the ACTIVE tab's lock
                            viewClient.lockedRootProvider = { tabs.firstOrNull { it.id == activeId }?.lockedRootPath }
                            // BATCH11-S1: ordered cwd context provider — fresh read at TAP time
                            // (633 tracked cwd from the tapped session + the tab's initial dir;
                            // both in-memory). A provider, not a frozen value, so recomposition
                            // can never leave a stale context in the client (Bug-2 class).
                            viewClient.cwdContextProvider = { tappedSession ->
                                val tracked = try {
                                    if (tappedSession == null) null
                                    else com.codespace.ide.terminal.shellintegration.ShellIntegrationState.forSession(tappedSession)?.currentCwd
                                } catch (_: Exception) { null }
                                val initial = tabs.firstOrNull { it.session === tappedSession }?.initialWorkDir
                                com.codespace.ide.terminal.IdeTerminalBridge.CwdContext(tracked633 = tracked, initialDir = initial)
                            }
                            // Propagate pinch-zoom font changes back to Compose state + SharedPrefs
                            viewClient.onFontSizeChanged = { newSize ->
                                prefs.edit().putInt("KEY_FONTSIZE", newSize).apply()
                                // Post to main thread — ViewClient callbacks may be on any thread
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    // Update compose state so all views stay in sync
                                }
                            }
                            setTerminalViewClient(viewClient)
                            setTextSize(terminalFontSize)
                            setTypeface(android.graphics.Typeface.MONOSPACE)
                            isFocusable = true
                            isFocusableInTouchMode = true
                            // Keep screen on while terminal is visible — matches Termux setKeepScreenOn()
                            keepScreenOn = true
                            // PTY resize on layout change — without this, vim/nano use wrong cols/rows
                            // Also fires on rotation — updateSize() sends new COLUMNS/ROWS to PTY
                            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or2, ob ->
                                if ((r - l) != (or2 - ol) || (b - t) != (ob - ot)) {
                                    post { onScreenUpdated() }
                                }
                            }
                        }
                    },
                    update = { view ->
                        // Sync external font size changes (e.g. +/- buttons) to the view
                        val viewClient = view.mClient as? SimpleTerminalViewClient
                        if (viewClient != null && viewClient.currentTextSize != terminalFontSize) {
                            viewClient.currentTextSize = terminalFontSize
                            view.setTextSize(terminalFontSize)
                        }
                        // Rotation / screen resize: notify PTY of new dimensions
                        // Compose recomposes when screenWidthDp/screenHeightDp change — this fires
                        view.post { view.onScreenUpdated() }
                        // ALWAYS rewire callbacks on every recomposition — Termux pattern:
                        // TermuxTerminalSessionActivityClient re-sets client on every onStart().
                        // Stale callbacks cause screen-not-updating and cursor-blink bugs.
                        active.client.onTextChanged = {
                            if (isActivityVisible) view.post { view.onScreenUpdated() }
                        }
                        active.client.onTitleChanged = { title ->
                            if (!title.isNullOrBlank()) {
                                val idx = tabs.indexOfFirst { it.id == active.id }
                                if (idx >= 0) {
                                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                                        tabs[idx] = tabs[idx].copy(name = title.take(20))
                                    }
                                }
                            }
                        }
                        active.client.onSessionFinished = {
                            val idx = tabs.indexOfFirst { it.id == active.id }
                            if (idx >= 0 && !tabs[idx].name.contains("[exited]")) {
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    tabs[idx] = tabs[idx].copy(name = tabs[idx].name + " [exited]")
                                }
                            }
                        }
                        active.client.onCursorStateChange = { enabled ->
                            view.setTerminalCursorBlinkerState(enabled, false)
                        }
                        currentView.value = view
                        // Only call attachSession if session actually changed — it resets scroll
                        if (view.mTermSession != active.session) {
                            view.attachSession(active.session)
                            active.client.initBell(view.context)
                            // Wire hardware keyboard shortcuts to tab actions
                            val viewClient2 = view.mClient as? SimpleTerminalViewClient
                            if (viewClient2 != null) {
                                viewClient2.onNewTab      = { addTab() }
                                viewClient2.onFileLinkTap = { p, l, c ->
                                    if (onOpenFileAtLineCol != null) onOpenFileAtLineCol!!.invoke(p, l, c)
                                    else onOpenFileAtLine?.invoke(p, l)
                                }
                                viewClient2.resolveScope = scope
                                viewClient2.onCloseTab    = { closeTab(active.id) }
                                viewClient2.onPrevTab     = { val i = tabs.indexOfFirst { it.id == activeId }; if (i > 0) activeId = tabs[i-1].id else if (tabs.isNotEmpty()) activeId = tabs.last().id }
                                viewClient2.onNextTab     = { val i = tabs.indexOfFirst { it.id == activeId }; activeId = if (i < tabs.size-1) tabs[i+1].id else tabs.first().id }
                                viewClient2.onClearScreen = { active.session.write("clear\n") }
                            }
                            view.requestFocus()
                        }
                    }
                )
                    // U6-c (2026-12-18 owner): the agent run strip floats OVER the terminal instead
                    // of sharing its column, so showing a run cannot change the height the terminal
                    // is measured against - that height change is what turned the terminal black
                    // until a resize forced a new layout. Declared after the view so it draws on
                    // top, and top-aligned because terminal output scrolls upward: it covers the
                    // oldest lines, never the prompt being typed at the bottom.
                    if (showAgentWork) TerminalAgentRunStrip(Modifier.align(Alignment.TopCenter))
                } // close Box
            }
        }
    }
}


// ─────────────────────────────────────────────────────────────────────────────
// SplitTerminalPanel — replaces the AI tab
//
// Shows the SAME terminal sessions as the main TerminalPane.
// • By default mirrors whatever tab is currently active in the main pane
// • Tap 📌 to pin it — it stays on that session even if you switch in the main pane
// • Tap ◀ / ▶ arrows to manually pick which tab to show on the right
// • The pinned session is fully interactive (same PTY, real input/output)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
internal fun SplitTerminalPanel(sharedState: TerminalState, onFileSystemChanged: () -> Unit = {}) {
    val context  = androidx.compose.ui.platform.LocalContext.current
    val scope    = androidx.compose.runtime.rememberCoroutineScope()
    val prefs    = remember { context.getSharedPreferences("terminal_prefs", android.content.Context.MODE_PRIVATE) }
    var terminalFontSize by remember { mutableStateOf(prefs.getInt("KEY_FONTSIZE", SimpleTerminalViewClient.DEFAULT_FONTSIZE).coerceIn(SimpleTerminalViewClient.MIN_FONTSIZE, SimpleTerminalViewClient.MAX_FONTSIZE)) }
    // Observe rotation / config changes
    val configuration  = androidx.compose.ui.platform.LocalConfiguration.current
    @Suppress("UNUSED_VARIABLE") val screenWidthDp  = configuration.screenWidthDp
    @Suppress("UNUSED_VARIABLE") val screenHeightDp = configuration.screenHeightDp
    val tabs     = sharedState.tabs
    var isPinned by remember { mutableStateOf(sharedState.pinnedId != null) }

    // Which session to show in the mirror
    var mirrorId by remember {
        mutableStateOf(sharedState.pinnedId ?: sharedState.activeId)
    }

    // Auto-follow active tab unless pinned
    LaunchedEffect(sharedState.activeId) {
        if (!isPinned) mirrorId = sharedState.activeId
    }

    val mirrorTab = tabs.firstOrNull { it.id == mirrorId } ?: tabs.firstOrNull()

    // Pin state persisted into sharedState
    LaunchedEffect(isPinned, mirrorId) {
        sharedState.pinnedId = if (isPinned) mirrorId else null
    }

    fun prevTab() {
        val idx = tabs.indexOfFirst { it.id == mirrorId }
        if (idx > 0) mirrorId = tabs[idx - 1].id else mirrorId = tabs.last().id
        isPinned = true
    }

    fun nextTab() {
        val idx = tabs.indexOfFirst { it.id == mirrorId }
        mirrorId = if (idx < tabs.size - 1) tabs[idx + 1].id else tabs.first().id
        isPinned = true
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF1E1E1E))) {

        // Header bar
        Row(
            Modifier.fillMaxWidth().height(32.dp).background(Color(0xFF252526)).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Tab navigator arrows
            Text("◀", color = if (tabs.size > 1) Color(0xFF969696) else Color(0xFF444444),
                fontSize = 13.sp, modifier = Modifier.clickable(enabled = tabs.size > 1) { prevTab() }.padding(4.dp))

            // Tab chips — tap to switch mirror target
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                tabs.forEach { tab ->
                    val isShown = tab.id == mirrorId
                    Box(
                        Modifier
                            .background(if (isShown) Color(0xFF007ACC) else Color(0xFF3A3A3A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                            .clickable { mirrorId = tab.id; isPinned = true }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(tab.name,
                            color = if (isShown) Color.White else Color(0xFF969696),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(4.dp))
                }
            }

            Text("▶", color = if (tabs.size > 1) Color(0xFF969696) else Color(0xFF444444),
                fontSize = 13.sp, modifier = Modifier.clickable(enabled = tabs.size > 1) { nextTab() }.padding(4.dp))

            // Pin button
            Box(
                Modifier
                    .size(26.dp)
                    .background(if (isPinned) Color(0xFF007ACC) else Color(0xFF3A3A3A), CircleShape)
                    .clickable { isPinned = !isPinned; if (!isPinned) mirrorId = sharedState.activeId },
                contentAlignment = Alignment.Center,
            ) {
                Text("📌", fontSize = 11.sp)
            }
        }

        // Mirrored terminal — points at exactly the same TerminalSession
        if (mirrorTab != null) {
            key(mirrorTab.id) {
                Box(Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TerminalView(ctx, null).apply {
                            // terminal_selection: the selection lives in this view only, so it
                            // publishes a reader instead of copying state on every touch.
                            com.codespace.ide.agent.TerminalSelectionState.register { getSelectedText() }
                            val viewClient = SimpleTerminalViewClient()
                            viewClient.terminalView  = this
                            viewClient.currentTextSize = terminalFontSize
                            // A3: project context for tap-to-open resolution
                            // A3: split panel reads project context from the shared state
                            viewClient.projectId = sharedState.projectId
                            viewClient.onFontSizeChanged = { newSize ->
                                prefs.edit().putInt("KEY_FONTSIZE", newSize).apply()
                            }
                            setTerminalViewClient(viewClient)
                            setTextSize(terminalFontSize)
                            setTypeface(android.graphics.Typeface.MONOSPACE)
                            isFocusable = true
                            isFocusableInTouchMode = true
                            keepScreenOn = true  // mirror pane also keeps screen on
                        }
                    },
                    update = { view ->
                        // Sync font size + rotation for split panel
                        val splitVc = view.mClient as? SimpleTerminalViewClient
                        if (splitVc != null && splitVc.currentTextSize != terminalFontSize) {
                            splitVc.currentTextSize = terminalFontSize
                            view.setTextSize(terminalFontSize)
                        }
                        view.post { view.onScreenUpdated() }
                        if (view.mTermSession != mirrorTab.session) {
                            view.attachSession(mirrorTab.session)
                            var fsJob: kotlinx.coroutines.Job? = null
                            mirrorTab.client.onTextChanged = {
                                if (view.isShown) view.post { view.onScreenUpdated() }
                                fsJob?.cancel()
                                fsJob = scope.launch {
                                    kotlinx.coroutines.delay(1500L)
                                    onFileSystemChanged()
                                }
                            }
                            view.requestFocus()
                        }
                    }
                )
                } // close Box
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No terminal open — open a terminal tab first",
                    color = Color(0xFF969696), fontSize = 13.sp)
            }
        }
    }
}








/**
 * I2 — TERMINAL BRIDGE: compact chip shown after a command-like paste into the
 * terminal. Tap = send an explain prompt to the AI chat panel via the host's
 * onAskAi callback; ✕ dismisses. Visible only while a pasted command is pending.
 */
@Composable
internal fun TerminalPasteAiChip(onAskAi: ((String) -> Unit)?) {
    val chipCmd = com.codespace.ide.terminal.TerminalAiBridge.pastedChip.value ?: return
    if (onAskAi == null) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
            color = Color(0xFF1E1E1E),
            modifier = Modifier
                .weight(1f)
                .clickable {
                    com.codespace.ide.terminal.TerminalAiBridge.pastedChip.value = null
                    onAskAi.invoke(
                        "Explain this terminal command briefly — what it does, its options, and anything risky about running it:\n" + chipCmd
                    )
                },
        ) {
            Text(
                "\u26a1 Explain \u201c" + (if (chipCmd.length > 28) chipCmd.take(28) + "\u2026" else chipCmd) + "\u201d in AI chat",
                color = Color(0xFFCCCCCC),
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        androidx.compose.material3.TextButton(
            onClick = { com.codespace.ide.terminal.TerminalAiBridge.pastedChip.value = null },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) { Text("\u2715", color = Color(0xFF888888), fontSize = 12.sp) }
    }
}


// BATCH7-P1 (advisor 1c): the tap-path URL pattern, hoisted OUT of the per-tap
// handler — the old code compiled this on EVERY tap on the main thread.
private val TAP_URL_REGEX: Regex = Regex(
    """((?:dav|dict|dns|file|finger|ftp(?:s?)|git|gemini|gopher|http(?:s?)|imap(?:s?)|irc(?:[6s]?)|ip[fn]s|ldap(?:s?)|pop3(?:s?)|redis(?:s?)|rsync|rtsp(?:[su]?)|sftp|smb(?:s?)|smtp(?:s?)|svn(?:(?:\+ssh)?)|tcp|telnet|tftp|udp|vnc|ws(?:s?))://)""" +
    """((?:\S+(?::\S*)?@)?(?:(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)|(?:(?:[\p{L}0-9]-*)*[\p{L}0-9]+)(?:(?:\.(?:[\p{L}0-9]-*)*[\p{L}0-9]+)*(?:\.(?:[\p{L}0-9]-*){1,}[\p{L}0-9]{1,}))?|/(?:(?:[\p{L}0-9]-*)*[\p{L}0-9]+))(?::\d{1,5})?(?:/[a-zA-Z0-9:@%\-._~!${'$'}&()*+,;=?/]*)?(?:#[a-zA-Z0-9:@%\-._~!${'$'}&()*+,;=?/]*)?)""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL)
)

/**
 * U-W1c (Wave 1 Group C): hand the terminal pane's own sessions to the tool registry.
 *
 * Deliberately top-level and free of Compose: the pane's bytecode budget is a standing constraint,
 * and this body is logic, not layout. Only what the pane truly knows is published - no /proc scan,
 * no invented pids, no session the app did not start.
 */
private fun publishTerminalSessions(
    tabs: List<TabSession>,
    activeId: String?,
    /**
     * C1 (2026-12-19, owner: "I need to know if my Copilot can create a terminal that can be
     * visible"). The copilot could list, read, type into and stop terminals but could not OPEN one;
     * the only way a terminal existed was the owner tapping +. The pane passes its own tab creation
     * in here, so a terminal the copilot opens is the same kind of tab the owner opens: visible, in
     * the strip, stoppable, and readable by the other terminal tools. Null means "this pane cannot
     * open one right now", which the tool reports instead of pretending.
     */
    create: ((String?) -> String?)? = null,
    /** T2: select a tab by id. Supplied by the pane so a tool selects the tab the owner sees. */
    focus: ((String) -> Boolean)? = null,
    /** T2: rename a tab by id, through the pane's own rename so it persists like a manual rename. */
    rename: ((String, String) -> Boolean)? = null,
): Unit {
    val now = System.currentTimeMillis()
    val rows = ArrayList<com.codespace.ide.terminal.TerminalSessionRegistry.Session>(tabs.size)
    for (tab in tabs) {
        val running = try { tab.session.isRunning } catch (_: Exception) { false }
        val cwd = try { tab.session.cwd } catch (_: Exception) { null }
        val pid = try { tab.session.pid } catch (_: Exception) { -1 }
        rows.add(
            com.codespace.ide.terminal.TerminalSessionRegistry.Session(
                id = tab.id,
                name = tab.name,
                running = running,
                cwd = cwd,
                pid = pid,
                lockedRoot = tab.lockedRootPath,
                isActive = tab.id == activeId,
                updatedAtMs = now,
            )
        )
    }
    com.codespace.ide.terminal.TerminalSessionRegistry.publish(
        rows,
        write = { id, text ->
            val tab = tabs.firstOrNull { it.id == id }
            if (tab == null) {
                false
            } else {
                try {
                    // The pane's own session, so this is a keystroke and not a second process.
                    tab.session.write(text)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        },
        read = { id ->
            val tab = tabs.firstOrNull { it.id == id }
            try {
                tab?.session?.getEmulator()?.screen?.getTranscriptText()
            } catch (_: Exception) {
                null
            }
        },
        stop = { id ->
            val tab = tabs.firstOrNull { it.id == id }
            if (tab == null) {
                false
            } else {
                try {
                    // Same intentional-teardown labelling as performCloseTab, so the SIGKILL of a
                    // tool-stopped session is never reported as a crash.
                    tab.client.expectedTeardown = true
                    tab.session.finishIfRunning()
                    true
                } catch (_: Exception) {
                    false
                }
            }
        },
        create = create,
        // T1: the live session behind the row, so a command can be run IN this terminal and its
        // shell integration (exit code, working directory) is readable.
        session = { id -> tabs.firstOrNull { it.id == id }?.session },
        focus = focus,
        rename = rename,
    )
}
