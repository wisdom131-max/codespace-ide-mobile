package com.codespace.ide.terminal

import com.codespace.ide.data.NotificationStore
import com.codespace.ide.diagnostics.AppOutputLog

import android.content.Context
import android.util.Log
import java.io.File
import java.net.URL
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

/**
 * Manages Ubuntu proot installation and launch.
 *
 * Uses pre-built Termux proot binaries from jniLibs/arm64-v8a/ (packaged by Gradle
 * into nativeLibraryDir — always executable on Android, no W^X issues).
 *
 * Binaries in nativeLibraryDir:
 *   libproot.so         — the real proot PIE binary (entry point, not a shared lib)
 *   libproot-loader.so  — proot's guest ELF loader
 *   libtalloc.so        — talloc (SONAME patched to libtalloc.so)
 *   libandroid-shmem.so — Android shared memory shim required by proot
 *
 * On first Ubuntu launch:
 *  1. [install] downloads + extracts the Ubuntu rootfs tarball
 *  2. [launchArgs] returns correct executable + env vars using nativeLibraryDir paths
 *
 * MEMORY BUDGET (3 GB Samsung device):
 *   - Download buffer: 64 KB (was 1 MB — no gain from larger buf on compressed stream)
 *   - XZCompressorInputStream memoryLimitInKb: 96 MB  — caps XZ decoder RAM usage.
 *     Default is unlimited; ubuntu-questing-aarch64 uses ~80 MB peak.  96 MB is safe.
 *   - Extraction buf per file: 8 KB   (unchanged — streaming, no per-file heap spike)
 */
object ProotInstaller {

    private const val TAG = "ProotInstaller"
    private const val ROOTFS_URL =
        "https://github.com/termux/proot-distro/releases/download/v4.30.1/ubuntu-questing-aarch64-pd-v4.30.1.tar.xz"
    const val VERSION = "ubuntu-questing-v4.30.1-r7"  // internal: used by LspManager marker repair

    // TP04 (P4e): pinned-asset integrity. The v4.30.1 release asset is stable, so its
    // exact size and SHA-256 are recorded here. The download path previously verified
    // NOTHING: a corrupted resume prefix or a broken byte was extracted anyway, and the
    // old 250 MB expected-size estimate was itself stale (the real asset is ~58 MB).
    private const val EXPECTED_ROOTFS_SHA256 =
        "5ab35b90cd9a9f180656261ba400a135c4c01c2da4b74522118342f985c2d328"
    private const val EXPECTED_ROOTFS_BYTES = 57_831_960L

    /** TP04 (P4e): a tar symlink entry whose creation had to be deferred to the
     *  install-end census pass (create failed mid-loop, or the target file was not
     *  extracted yet — tar does not guarantee a link comes after its target). */
    private data class PendingSymlink(val outFile: File, val name: String, val linkName: String)

    /** TP04 (P4e): stream-hash a file (~1-2s for the 58 MB tarball). */
    private fun sha256OfFile(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } != -1) digest.update(buf, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // XZ memory limit in KiB — caps decoder RAM to 96 MB. Ubuntu .xz needs ~80 MB peak.
    // Without this, XZCompressorInputStream allocates whatever XZ blocks request (up to 800 MB).
    private const val XZ_MEMORY_LIMIT_KIB = 96 * 1024  // 96 MB

    // ── concurrent-install guard ────────────────────────────────────────────
    // install() used to have NO protection against being called twice concurrently.
    // addUbuntuTab()'s bootstrap can re-fire (e.g. if Compose state gets recreated
    // mid-download for any reason -- rotation on some OEM firmwares, process
    // restarts, a second tab tapped while setup is still running) and, without this
    // guard, a second thread would open a SECOND HttpURLConnection to the exact same
    // cacheDir/ubuntu.tar.xz file and interleave writes with the first, corrupting the
    // download and making it look like the download "restarts"/"interrupts itself."
    // Now: only one thread ever actually downloads/extracts; anyone else just waits
    // on the shared lock and re-checks isInstalled() once the first finishes.
    @Volatile private var installJob: Thread? = null
    private val installLock = Object()

    // Which UI tab (TabSession.id, set by TerminalPane) currently owns the real install
    // progress display. Lets a second caller (e.g. tapping "+" for another tab while the
    // first-run install is still going) jump straight to the tab already showing real
    // progress, instead of spawning a duplicate tab that only ever repeats "waiting...".
    @Volatile var installingTabId: String? = null

    fun isInstallRunning(): Boolean = installJob?.isAlive == true

    // ── public helpers ────────────────────────────────────────────────────────

    fun rootfsDir(context: Context): File = File(context.filesDir, "ubuntu-rootfs")

    /**
     * Maps a guest-side path (as seen inside the proot rootfs, e.g. "/root/myproject") to the
     * real host-side File backing it (e.g. .../files/ubuntu-rootfs/root/myproject). proot is
     * just a namespace/bind-mount overlay — the underlying files physically live on the host,
     * so plain host File I/O against this mapped path works fine without going through proot
     * at all (only running guest ELF binaries needs the proot wrapper — see execOnce above).
     */
    // BUG-A ROOT-CAUSE FIX (2026-09-19): this was missing the /sdcard special case
    // that its own REVERSE function (hostToGuestPath, below) already has — every
    // guest path got dumped verbatim under rootfsDir, so "/sdcard/x" resolved to
    // "<rootfs>/sdcard/x" (a real but WRONG, unreadable location: EACCES) instead of
    // the actual Android storage path "/storage/emulated/0/x". This is the exact
    // path IdeTerminalBridge.guestPathToHostFile already handles correctly in its
    // own reimplementation — mirrored here so every caller (LspManager, AgentTools
    // git checks, Problems-panel jump-to-source) gets the same correct mapping.
    fun guestToHostPath(context: Context, guestPath: String): File {
        return com.codespace.ide.resolver.PathDialects.guestToHost(
            guestPath, rootfsDir(context).absolutePath, context.filesDir.absolutePath,
        )
    }

    /**
     * Reverse of guestToHostPath: maps a real Android host path (e.g. one picked via the
     * Explorer's device folder browser) to the guest-side path proot/git/bash would see it as,
     * so SourceControlPane can run git against ANY folder the Explorer lets you open — not just
     * ones already known to be inside the Ubuntu rootfs. Returns null if the path isn't
     * reachable from inside proot at all (no bind-mount covers it) — see launchArgs binds.
     */
    fun hostToGuestPath(context: Context, hostPath: String): String? {
        return com.codespace.ide.resolver.PathDialects.hostToGuest(
            hostPath, rootfsDir(context).absolutePath, context.filesDir.absolutePath,
        )
    }

    fun isInstalled(context: Context): Boolean {
        val versionFile = File(context.filesDir, ".ubuntu_version")
        return versionFile.exists() &&
               versionFile.readText().trim() == VERSION &&
               File(rootfsDir(context), "usr/bin/bash").exists()
    }

    /** Advisor follow-up (2026-10-15): the adoption bar = THE SAME critical
     *  health the restore gate uses (ContainerSafety.healthOf.ok: bash AND env,
     *  warnings never pass a damaged container) — bash alone would adopt the
     *  leftover of a half-finished restore. A rootfs with bash but NO env is
     *  DAMAGED and goes to the restore/download path.
     *
     *  Advisor review of 3b34e27 (2026-10-15): LEGACY detection — a healthy
     *  rootfs whose marker is ABSENT (containers restored
     *  by builds before the marker fix, e.g. b068d06) or STALE (marker holds an
     *  older app version after an update). Such a container is ADOPTED (marker
     *  written with the CURRENT version), never restored over, never re-downloaded,
     *  and never shown the auto-restore notice. The version content therefore
     *  CANNOT trigger an upgrade or reinstall flow: a version mismatch means
     *  "adopt", not "re-install". */
    fun rootfsHealthy(context: Context): Boolean =
        com.codespace.ide.terminal.ContainerSafety.healthOf(rootfsDir(context)).ok

    /**
     * ONE writer for the installed marker (owner round 2026-10-14, bug 1a):
     * restoreBackup MUST write the same marker install() writes, or isInstalled()
     * stays false forever after a restore and EVERY new tab re-entered the
     * install flow and restored again (rootfs replaced — changes lost, running
     * shells broken). This is the single source of truth both paths write.
     */
    fun writeVersionMarker(context: Context) {
        File(context.filesDir, ".ubuntu_version").writeText(VERSION)
    }

    /** No-op: binaries are in nativeLibraryDir (Gradle packages them automatically) */
    fun ensureBinaries(context: Context) {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        Log.d(TAG, "nativeLibraryDir=$nativeDir")
        val proot  = File(nativeDir, "libproot.so")
        val loader = File(nativeDir, "libproot-loader.so")
        Log.d(TAG, "proot:  exists=${proot.exists()}  exec=${proot.canExecute()}  size=${proot.length()}")
        Log.d(TAG, "loader: exists=${loader.exists()}  exec=${loader.canExecute()}  size=${loader.length()}")
    }

    /**
     * Ensure libdpkg_android_fix.so is present in the guest rootfs's /usr/lib/.
     *
     * The shim is copied into the rootfs during initial extraction (install()). But if
     * the user's rootfs was extracted before this shim was added, or if a package upgrade
     * clobbered /usr/lib, the file is absent. When absent, the 99-dpkg-fix.sh guard
     * silently skips setting LD_PRELOAD, and every subsequent apt-get call fails with:
     *   "unable to make backup link of '...' before installing new version: Permission denied"
     * because dpkg uses link() for status-file backups and Android blocks hardlinks.
     *
     * This function is a self-heal: called from LspManager.startServer() before any
     * install command so the shim is guaranteed present for the apt-get calls that follow.
     * It is a pure host-side file copy — no proot invocation needed — and is idempotent
     * (skipped if dst already exists with the same size as src).
     */
    /**
     * D15-a: write the shell-integration emitter (99-shell-integration.sh) into the
     * rootfs profile.d. Adapted from VS Code shellIntegration-bash.sh (MIT) — see the
     * script header for exactly what was kept/removed. Called from BOTH the fresh
     * extraction path (next to 99-dpkg-fix.sh) AND ensureShimInstalled() (self-heal:
     * an existing rootfs from an older build gets the script without a re-extraction,
     * and an accidentally modified/removed script is restored every session start —
     * same always-overwrite pattern as 00-ld-preload-shim.sh).
     *
     * Why the nonce reads the ENV and not the args: the app injects
     * CODESPACE_SHELL_NONCE per session via the /usr/bin/env -i arg list
     * (IdeEnvironment.forTerminal extraEnv); the script captures it, UNSETS it so
     * child processes cannot read it, and echoes it on every 633;E mark for the
     * host-side ShellIntegrationState to validate.
     */
    fun writeShellIntegrationScript(rootfs: File) {
        val profileDDir = File(rootfs, "etc/profile.d")
        val script = File(profileDDir, "99-shell-integration.sh")
        val content =
                listOf(
                "#!/bin/bash",
                "# 99-shell-integration.sh — Codespace IDE shell integration (D15-a).",
                "# Adapted from VS Code shellIntegration-bash.sh (MIT, microsoft/vscode) with:",
                "#   KEPT verbatim (in substance): bash-only guard, idempotent re-entry guard,",
                "#   DEBUG-trap preservation (parse + chain, never replace), starship",
                "#   bash_preexec interop, PROMPT_COMMAND preservation with \$? restore",
                "#   (the original array/string is saved and re-evaluated with the exit code",
                "#   restored first — so 02-bash-history.sh's \"history -a\" and any \$?-sensitive",
                "#   prompt logic keep working), PS1/PS2 re-wrap on change detection, the",
                "#   escape-value rule (backslash doubling, \\x3b for semicolons, \\xNN for",
                "#   control chars, fast path for inputs >= 2000 chars), history-verified",
                "#   command capture, and the first-prompt gate.",
                "#   REMOVED (no host consumer yet — D15-b/c may restore from source):",
                "#   env-collection reporting, Python activation, IsWindows, PromptType,",
                "#   Prompt/ContinuationPrompt property reports, HasRichCommandDetection.",
                "# Marks emitted: 633;A 633;B 633;C 633;D[;exit] 633;E;cmd;nonce",
                "#                633;F 633;G 633;P;Cwd=<escaped>",
                "# Consumed on the host by ShellIntegrationParser; never rendered.",
                "",
                "# bash-only: profile.d is sourced by /etc/profile under the login shell; a",
                "# non-bash shell (sh/dash) must no-op rather than choke on bashisms.",
                "if [ -z \"\${BASH_VERSION:-}\" ]; then",
                "    return 0 2>/dev/null",
                "fi",
                "",
                "# Idempotent install: sourcing twice must emit no duplicate marks.",
                "if [ -n \"\${CODESPACE_SHELL_INTEGRATION:-}\" ]; then",
                "    builtin return",
                "fi",
                "CODESPACE_SHELL_INTEGRATION=1",
                "",
                "# Per-session nonce, injected by the app through /usr/bin/env. Captured then",
                "# UNSET so child processes cannot read it. Empty when injection was skipped —",
                "# marks still emit; the host flags E events UNVALIDATED.",
                "__csi_nonce=\"\${CODESPACE_SHELL_NONCE:-}\"",
                "unset CODESPACE_SHELL_NONCE",
                "",
                "__csi_get_trap() {",
                "    # 'trap -p DEBUG' outputs a shell command like `trap -- '…shellcode…' DEBUG`.",
                "    # Splice the quoted terms into an array expression to preserve quoting exactly",
                "    # (VS Code __vsc_get_trap, unchanged in substance).",
                "    builtin local -a terms",
                "    builtin eval \"terms=( \$(trap -p \"\${1:-DEBUG}\") )\"",
                "    builtin printf '%s' \"\${terms[2]:-}\"",
                "}",
                "",
                "__csi_escape_value_fast() {",
                "    builtin local LC_ALL=C out",
                "    out=\${1//\\\\/\\\\\\\\}",
                "    out=\${out//;/\\\\x3b}",
                "    builtin printf '%s\\n' \"\${out}\"",
                "}",
                "",
                "__csi_escape_value() {",
                "    # Escape per contract: backslash -> \\\\, ';' -> \\x3b, control chars (<31) -> \\xNN.",
                "    if [ \"\${#1}\" -ge 2000 ]; then",
                "        __csi_escape_value_fast \"\$1\"",
                "        builtin return",
                "    fi",
                "    builtin local -r LC_ALL=C",
                "    builtin local -r str=\"\${1}\"",
                "    builtin local -i i",
                "    builtin local -i val",
                "    builtin local byte",
                "    builtin local token",
                "    builtin local out=''",
                "    for (( i=0; i<\"\${#str}\"; ++i )); do",
                "        byte=\"\${str:\$i:1}\"",
                "        builtin printf -v val '%d' \"'\$byte\"",
                "        if (( val < 31 )); then",
                "            builtin printf -v token '\\\\x%02x' \"'\$byte\"",
                "        elif (( val == 92 )); then",
                "            token=\"\\\\\\\\\"",
                "        elif (( val == 59 )); then",
                "            token=\"\\\\x3b\"",
                "        else",
                "            token=\"\$byte\"",
                "        fi",
                "        out+=\"\$token\"",
                "    done",
                "    builtin printf '%s\\n' \"\$out\"",
                "}",
                "",
                "__csi_prompt_start() {",
                "    builtin printf '\\e]633;A\\a'",
                "}",
                "",
                "__csi_prompt_end() {",
                "    builtin printf '\\e]633;B\\a'",
                "}",
                "",
                "__csi_update_cwd() {",
                "    __csi_cwd=\"\$PWD\"",
                "    builtin printf '\\e]633;P;Cwd=%s\\a' \"\$(__csi_escape_value \"\${__csi_cwd}\")\"",
                "}",
                "",
                "__csi_continuation_start() {",
                "    builtin printf '\\e]633;F\\a'",
                "}",
                "",
                "__csi_continuation_end() {",
                "    builtin printf '\\e]633;G\\a'",
                "}",
                "",
                "__csi_command_output_start() {",
                "    if [[ -z \"\${__csi_first_prompt-}\" ]]; then",
                "        builtin return",
                "    fi",
                "    builtin printf '\\e]633;E;%s;%s\\a' \"\$(__csi_escape_value \"\${__csi_current_command}\")\" \"\$__csi_nonce\"",
                "    builtin printf '\\e]633;C\\a'",
                "}",
                "",
                "__csi_command_complete() {",
                "    if [[ -z \"\${__csi_first_prompt-}\" ]]; then",
                "        __csi_update_cwd",
                "        builtin return",
                "    fi",
                "    if [ \"\$__csi_current_command\" = \"\" ]; then",
                "        builtin printf '\\e]633;D\\a'",
                "    else",
                "        builtin printf '\\e]633;D;%s\\a' \"\$__csi_status\"",
                "    fi",
                "    __csi_update_cwd",
                "}",
                "",
                "__csi_update_prompt() {",
                "    # in command execution: wrap PS1/PS2 with the start/end marks. Re-detects a",
                "    # user re-export of PS1 (custom prompt managers) and re-wraps.",
                "    if [ \"\$__csi_in_command_execution\" = \"1\" ]; then",
                "        if [[ \"\$__csi_custom_PS1\" == \"\" || \"\$__csi_custom_PS1\" != \"\$PS1\" ]]; then",
                "            __csi_original_PS1=\$PS1",
                "            __csi_custom_PS1=\"\\[\$(__csi_prompt_start)\\]\$__csi_original_PS1\\[\$(__csi_prompt_end)\\]\"",
                "            PS1=\"\$__csi_custom_PS1\"",
                "        fi",
                "        if [[ \"\$__csi_custom_PS2\" == \"\" || \"\$__csi_custom_PS2\" != \"\$PS2\" ]]; then",
                "            __csi_original_PS2=\$PS2",
                "            __csi_custom_PS2=\"\\[\$(__csi_continuation_start)\\]\$__csi_original_PS2\\[\$(__csi_continuation_end)\\]\"",
                "            PS2=\"\$__csi_custom_PS2\"",
                "        fi",
                "        __csi_in_command_execution=\"0\"",
                "    fi",
                "}",
                "",
                "__csi_precmd() {",
                "    # VS Code parity: cwd update happens inside __csi_command_complete (both the",
                "    # pre-first-prompt and the normal path). Adding it here would double the",
                "    # Cwd mark every prompt — verified in simulation before shipping.",
                "    __csi_command_complete \"\$__csi_status\"",
                "    __csi_current_command=\"\"",
                "    __csi_first_prompt=1",
                "    __csi_update_prompt",
                "}",
                "",
                "__csi_preexec() {",
                "    __csi_initialized=1",
                "    if [[ ! \$BASH_COMMAND == __csi_prompt* ]]; then",
                "        # BASH_COMMAND arrives with aliases resolved; history 1 (when the user's",
                "        # HISTCONTROL allows verification) holds the raw command line.",
                "        if [ \"\$__csi_history_verify\" = \"1\" ]; then",
                "            __csi_current_command=\"\$(builtin history 1 | sed 's/ *[0-9]* *//')\"",
                "        else",
                "            __csi_current_command=\$BASH_COMMAND",
                "        fi",
                "    else",
                "        __csi_current_command=\"\"",
                "    fi",
                "    __csi_command_output_start",
                "}",
                "",
                "# Allow verifying \$BASH_COMMAND via history only when HISTCONTROL permits it",
                "# (mirrors VS Code's regex).",
                "__csi_regex_histcontrol=\".*(erasedups|ignoreboth|ignoredups|ignorespace).*\"",
                "if [[ \"\${HISTCONTROL:-}\" =~ \$__csi_regex_histcontrol ]]; then",
                "    __csi_history_verify=0",
                "else",
                "    __csi_history_verify=1",
                "fi",
                "builtin unset __csi_regex_histcontrol",
                "",
                "__csi_initialized=0",
                "__csi_original_PS1=\"\$PS1\"",
                "__csi_original_PS2=\"\$PS2\"",
                "__csi_custom_PS1=\"\"",
                "__csi_custom_PS2=\"\"",
                "__csi_in_command_execution=\"1\"",
                "__csi_current_command=\"\"",
                "",
                "# Debug trapping/preexec inspired by starship (ISC) — preserve any existing",
                "# DEBUG trap by chaining it after ours; interop with bash_preexec if present.",
                "if [[ -n \"\${bash_preexec_imported:-}\" ]]; then",
                "    __csi_preexec_only() {",
                "        if [ \"\$__csi_in_command_execution\" = \"0\" ]; then",
                "            __csi_in_command_execution=\"1\"",
                "            __csi_preexec",
                "        fi",
                "    }",
                "    precmd_functions+=(__csi_prompt_cmd)",
                "    preexec_functions+=(__csi_preexec_only)",
                "else",
                "    __csi_dbg_trap=\"\$(__csi_get_trap DEBUG)\"",
                "",
                "    if [[ -z \"\$__csi_dbg_trap\" ]]; then",
                "        __csi_preexec_only() {",
                "            if [ \"\$__csi_in_command_execution\" = \"0\" ]; then",
                "                __csi_in_command_execution=\"1\"",
                "                __csi_preexec",
                "            fi",
                "        }",
                "        trap '__csi_preexec_only \"\$_\"' DEBUG",
                "    elif [[ \"\$__csi_dbg_trap\" != '__csi_preexec \"\$_\"' && \"\$__csi_dbg_trap\" != '__csi_preexec_all \"\$_\"' ]]; then",
                "        __csi_preexec_all() {",
                "            if [ \"\$__csi_in_command_execution\" = \"0\" ]; then",
                "                __csi_in_command_execution=\"1\"",
                "                __csi_preexec",
                "                builtin eval \"\${__csi_dbg_trap}\"",
                "            fi",
                "        }",
                "        trap '__csi_preexec_all \"\$_\"' DEBUG",
                "    fi",
                "fi",
                "",
                "__csi_update_prompt",
                "",
                "__csi_restore_exit_code() {",
                "    return \"\$1\"",
                "}",
                "",
                "__csi_prompt_cmd_original() {",
                "    __csi_status=\"\$?\"",
                "    builtin local cmd",
                "    __csi_restore_exit_code \"\${__csi_status}\"",
                "    # Evaluate the original PROMPT_COMMAND (array or string) the way bash would",
                "    # (https://unix.stackexchange.com/a/672843), so the saved entries still see",
                "    # the REAL \$? — 02-bash-history.sh's \"history -a\" survives intact.",
                "    for cmd in \"\${__csi_original_prompt_command[@]}\"; do",
                "        eval \"\${cmd:-}\"",
                "    done",
                "    __csi_precmd",
                "}",
                "",
                "__csi_prompt_cmd() {",
                "    __csi_status=\"\$?\"",
                "    __csi_precmd",
                "}",
                "",
                "# PROMPT_COMMAND arrays and strings are handled the same (VS Code note: only",
                "# the first array entry is considered).",
                "__csi_original_prompt_command=\${PROMPT_COMMAND:-}",
                "",
                "if [[ -z \"\${bash_preexec_imported:-}\" ]]; then",
                "    if [[ -n \"\${__csi_original_prompt_command:-}\" && \"\${__csi_original_prompt_command:-}\" != \"__csi_prompt_cmd\" ]]; then",
                "        PROMPT_COMMAND=__csi_prompt_cmd_original",
                "    else",
                "        PROMPT_COMMAND=__csi_prompt_cmd",
                "    fi",
                "fi",
                ).joinToString("\n") + "\n"
        try {
            profileDDir.mkdirs()
            script.writeText(content)
            script.setExecutable(true, false)
            script.setReadable(true, false)
            Log.i(TAG, "writeShellIntegrationScript: wrote 99-shell-integration.sh (${content.length} chars)")
            com.codespace.ide.diagnostics.AppOutputLog.log("[proot] \u2713 99-shell-integration.sh ready in profile.d — OSC 633 marks will be emitted by new shells", "terminal")
        } catch (e: Exception) {
            Log.w(TAG, "writeShellIntegrationScript: failed: ${e.message}")
            com.codespace.ide.diagnostics.AppOutputLog.log("[proot] WARNING: Could not write 99-shell-integration.sh: ${e.message}", "terminal")
        }
    }

    fun ensureShimInstalled(context: Context) {
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val src = File(nativeLibDir, "libdpkg_android_fix.so")
        if (!src.exists()) {
            // aarch64-only shim — not present on other ABIs, that is expected
            Log.d(TAG, "ensureShimInstalled: libdpkg_android_fix.so not in nativeLibDir — non-arm64 ABI or not yet built, skipping")
            return
        }
        val rootfs = rootfsDir(context)
        val dst = File(rootfs, "usr/lib/libdpkg_android_fix.so")
        var copiedShim = false
        if (dst.exists() && dst.length() == src.length()) {
            Log.d(TAG, "ensureShimInstalled: shim already present and same size — skipping copy")
        } else {
            try {
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
                dst.setExecutable(true, false)
                dst.setReadable(true, false)
                Log.i(TAG, "ensureShimInstalled: copied libdpkg_android_fix.so into rootfs (was missing or stale)")
                com.codespace.ide.diagnostics.AppOutputLog.log("[proot] Self-healed: libdpkg_android_fix.so installed into rootfs (LD_PRELOAD shim for apt/dpkg)", "lsp")
                copiedShim = true
            } catch (e: Exception) {
                Log.w(TAG, "ensureShimInstalled: copy failed: ${e.message}")
            }
        }

        // P32-CRITICAL: Also ensure the profile.d script that EXPORTS LD_PRELOAD exists.
        // The .so file existing in /usr/lib/ is useless if no profile.d script sets
        // LD_PRELOAD — the shim won't be loaded. This was the root cause of the
        // recurring "unable to make backup link" error: ensureShimInstalled() copied
        // the .so but did NOT create the profile.d script. If the rootfs was extracted
        // from an older build (before 99-dpkg-fix.sh was added), the script was missing,
        // LD_PRELOAD was never set, and dpkg's link() calls hit the real Android kernel
        // which blocks hardlinks (EACCES).
        //
        // We write a SEPARATE minimal script (00-ld-preload-shim.sh) rather than
        // depending on 99-dpkg-fix.sh, because 99-dpkg-fix.sh is a complex script
        // written during rootfs extraction and may be missing from older rootfs builds.
        // This minimal script only sets LD_PRELOAD — it's idempotent and always safe.
        val profileDDir = File(rootfs, "etc/profile.d")
        val shimScript = File(profileDDir, "00-ld-preload-shim.sh")
        val scriptContent = "#!/bin/sh\n" +
            "# Auto-generated by ensureShimInstalled() — sets LD_PRELOAD for the dpkg shim.\n" +
            "# This is a minimal companion to 99-dpkg-fix.sh, ensuring LD_PRELOAD is set\n" +
            "# even if the rootfs was extracted before 99-dpkg-fix.sh existed.\n" +
            "if [ -f /usr/lib/libdpkg_android_fix.so ]; then\n" +
            "  export LD_PRELOAD=/usr/lib/libdpkg_android_fix.so\n" +
            "fi\n"
        try {
            profileDDir.mkdirs()
            // Always overwrite — the script is tiny and this guarantees it's current.
            // Don't skip if it exists (unlike the .so) because an old/corrupt version
            // would silently leave LD_PRELOAD unset.
            shimScript.writeText(scriptContent)
            shimScript.setExecutable(true, false)
            shimScript.setReadable(true, false)
            Log.i(TAG, "ensureShimInstalled: wrote 00-ld-preload-shim.sh to rootfs profile.d")
            // Always log to Output tab — the user needs to see this confirmation
            // regardless of whether the .so was freshly copied or already present.
            com.codespace.ide.diagnostics.AppOutputLog.log("[proot] ✓ 00-ld-preload-shim.sh ready in profile.d — LD_PRELOAD will be set for new shells", "lsp")
        } catch (e: Exception) {
            Log.w(TAG, "ensureShimInstalled: failed to write 00-ld-preload-shim.sh: ${e.message}")
            com.codespace.ide.diagnostics.AppOutputLog.log("[proot] WARNING: Could not write 00-ld-preload-shim.sh: ${e.message}", "lsp")
        }

        // Self-heal 01-essential-tools.sh: ensure the git auto-install script doesn't
        // have 'exit 0' (or any 'exit') that would kill the login shell when sourced.
        // Profile.d scripts are sourced by /etc/profile, so 'exit' in them exits the
        // parent bash process — this was the root cause of the terminal dying
        // immediately after locale-gen output (commit 10127208 added exit 0).
        // Always overwrite to guarantee the fixed version is on the device.
        val essentialScript = File(profileDDir, "01-essential-tools.sh")
        val essentialContent = "#!/bin/sh\n" +
            "# Auto-install essential dev tools if missing (self-healing)\n" +
            "# Suppress all errors — useradd/groupadd exit 9 for 'already exists' which is\n" +
            "# harmless. Never let apt-get exit codes propagate to the login shell.\n" +
            "# CRITICAL: never use 'exit' in a profile.d script — it kills the login shell.\n" +
            "if ! command -v git >/dev/null 2>&1; then\n" +
            "    (apt-get update -qq && apt-get install -y --no-install-recommends git curl) >/dev/null 2>&1 || true\n" +
            "fi\n"
        try {
            essentialScript.writeText(essentialContent)
            essentialScript.setExecutable(true, false)
            essentialScript.setReadable(true, false)
            Log.i(TAG, "ensureShimInstalled: wrote 01-essential-tools.sh (self-heal, no exit)")
        } catch (e: Exception) {
            Log.w(TAG, "ensureShimInstalled: failed to write 01-essential-tools.sh: ${e.message}")
        }

        // Fix Test 20: Write a profile.d script that flushes bash history after each
        // command. Without this, .bash_history is only written when the shell exits,
        // so the shell history search overlay never sees commands typed in the terminal.
        val histScript = File(profileDDir, "02-bash-history.sh")
        val histContent = "#!/bin/sh\n" +
            "# Auto-generated: flush bash history after each command so history search works.\n" +
            "export HISTFILE=~/.bash_history\n" +
            "export HISTSIZE=500\n" +
            "export HISTFILESIZE=500\n" +
            "export PROMPT_COMMAND='history -a'\n"
        try {
            histScript.writeText(histContent)
            histScript.setExecutable(true, false)
            histScript.setReadable(true, false)
            Log.i(TAG, "ensureShimInstalled: wrote 02-bash-history.sh (history flush)")
        } catch (e: Exception) {
            Log.w(TAG, "ensureShimInstalled: failed to write 02-bash-history.sh: ${e.message}")
        }

        // D15-a: self-heal the shell-integration emitter on every session start —
        // same always-overwrite guarantee as 00/01/02 above (script is a few KB).
        writeShellIntegrationScript(rootfs)
    }

    /** Download + unpack the Ubuntu rootfs tarball. */
    fun install(context: Context, onProgress: (String) -> Unit = {}) {
        val rootfs      = rootfsDir(context)
        val versionFile = File(context.filesDir, ".ubuntu_version")

        if (isInstalled(context)) {
            Log.d(TAG, "Ubuntu rootfs already installed")
            return
        }

        synchronized(installLock) {
            // FIXED 2026-07-03: this used to call onProgress() on every single 1s loop
            // iteration, spamming the exact same "waiting..." line into whatever tab
            // triggered the duplicate call, over and over, with zero real information —
            // this is the "fills the screen" / "progress bar doesn't show" complaint.
            // Announce it ONCE, then just wait quietly; the real % progress is already
            // visible in whichever tab actually owns the install (see installingTabId,
            // which TerminalPane now uses to jump straight to that tab instead of
            // spawning a duplicate one in the first place).
            var announced = false
            while (installJob != null && installJob!!.isAlive) {
                if (!announced) {
                    onProgress("Ubuntu setup already running in another tab — waiting for it to finish...")
                    announced = true
                }
                installLock.wait(1000)
            }
            if (isInstalled(context)) {
                Log.d(TAG, "Ubuntu rootfs finished installing while we were waiting")
                return
            }
            installJob = Thread.currentThread()
        }

        try {
            val tarXzFile = File(context.cacheDir, "ubuntu.tar.xz")
            // TP04 (P4e): the real pinned-asset size — the old 250 MB estimate was a lie.
            val expectedSize = EXPECTED_ROOTFS_BYTES
            var attempts = 0
            while (attempts < 3) {
                attempts++
                val existingBytes = if (tarXzFile.exists()) tarXzFile.length() else 0L
                if (existingBytes > 0) {
                    onProgress("Resuming download from ${existingBytes / (1024 * 1024)}MB...")
                } else {
                    onProgress("Downloading Ubuntu rootfs (~250 MB)...")
                }
                try {
                    val connection = java.net.URL(ROOTFS_URL).openConnection() as java.net.HttpURLConnection
                    connection.connectTimeout = 30000
                    connection.readTimeout = 60000
                    if (existingBytes > 0) connection.setRequestProperty("Range", "bytes=$existingBytes-")
                    connection.connect()
                    val responseCode = connection.responseCode
                    if (responseCode == 416) { tarXzFile.delete(); continue }
                    val totalSize = connection.contentLengthLong.let { if (it > 0) it + existingBytes else expectedSize }
                    val outStream = if (existingBytes > 0 && responseCode == 206) java.io.FileOutputStream(tarXzFile, true) else tarXzFile.outputStream()
                    connection.inputStream.use { input ->
                        outStream.use { output ->
                            // 64 KB buffer — smaller means less peak heap during download.
                            // The bottleneck is network I/O, not memcpy, so 64 KB vs 1 MB
                            // makes zero throughput difference on a mobile connection.
                            val buf = ByteArray(64 * 1024)
                            var downloaded = existingBytes
                            var n: Int
                            var lastPct = -1
                            while (input.read(buf).also { n = it } != -1) {
                                output.write(buf, 0, n)
                                downloaded += n
                                val pct = ((downloaded * 100) / totalSize).toInt()
                                if (pct != lastPct && pct % 5 == 0) {
                                    onProgress("Downloading... $pct% (${downloaded / (1024*1024)}MB)")
                                    lastPct = pct
                                }
                            }
                        }
                    }
                    // TP04 (P4e): verify the WHOLE file before extracting. This is what
                    // makes a lying resume honest — existing bytes were trusted blindly,
                    // so a corrupted prefix was extracted as a "successful" install.
                    if (tarXzFile.length() != EXPECTED_ROOTFS_BYTES) {
                        tarXzFile.delete()
                        if (attempts >= 3) throw IllegalStateException(
                            "Rootfs download failed integrity check: expected $EXPECTED_ROOTFS_BYTES bytes. The cached file was discarded; retrying the install will re-download.")
                        onProgress("Rootfs size check failed — discarding download and restarting from scratch...")
                        continue
                    }
                    onProgress("Verifying rootfs checksum...")
                    val actualSha = sha256OfFile(tarXzFile)
                    if (actualSha != EXPECTED_ROOTFS_SHA256) {
                        tarXzFile.delete()
                        if (attempts >= 3) throw IllegalStateException(
                            "Rootfs checksum mismatch (got $actualSha). The cached file was discarded; retrying the install will re-download.")
                        onProgress("Rootfs checksum failed — discarding download and restarting from scratch...")
                        continue
                    }
                    break
                } catch (e: Exception) {
                    if (attempts >= 3) throw e
                    onProgress("Download interrupted, retrying ($attempts/3)...")
                    Thread.sleep(2000)
                }
            }
            Log.d(TAG, "Downloaded ${tarXzFile.length()} bytes")

            onProgress("Extracting Ubuntu rootfs\u2026")
            // 2026-10-11 advisor A: symlink-safe wipe — deleteRecursively walks
            // THROUGH directory links (FileTreeWalk follows them) and its
            // bottom-up pass asserts on dangling links left by its own deletion.
            com.codespace.ide.terminal.ContainerSafety.deleteTreeSafe(rootfs)
            rootfs.mkdirs()

            // Force GC before opening the XZ decompressor — free any download-phase garbage.
            System.gc()
            Thread.sleep(300)

            var filesWritten = 0
            var totalBytes   = 0L
            // TP04 (P4e): symlink census — creation failures were Log.w-skipped with NO
            // fallback and NO census, so a half-broken rootfs was still marked installed
            // (version + bash check only). The install-end census pass below fixes that.
            var symlinksTotal = 0
            var symlinksCreated = 0
            val pendingSymlinks = mutableListOf<PendingSymlink>()
            // memoryLimitInKb caps XZ decoder RAM to 96 MB.
            // Without this, XZCompressorInputStream has no limit and can allocate up to
            // ~800 MB on large .xz files, causing OOM kills on devices with 3 GB RAM.
            // The ubuntu-questing-aarch64 tarball uses the LZMA2 preset 6 which peaks at
            // about 80 MB decoder RAM — 96 MB gives 16 MB headroom, safely within budget.
            XZCompressorInputStream(tarXzFile.inputStream(), false, XZ_MEMORY_LIMIT_KIB).use { xz ->
                TarArchiveInputStream(xz).use { tar ->
                    var entry = tar.nextEntry
                    while (entry != null) {
                        if (!entry.name.contains("/dev/") || entry.name.endsWith("/dev/")) {
                            val stripped = entry.name.split("/", limit = 2)
                                .let { if (it.size > 1) it[1] else entry.name }
                            // TP04 (P4e): install-time containment (the TP05/EX05 family
                            // boundary) — a tar entry can never escape the rootfs.
                            val outFile = com.codespace.ide.util.CanonicalPaths.safeEntryDestination(rootfs, stripped)
                            if (outFile == null) {
                                Log.w(TAG, "Rejected unsafe tar entry: ${entry.name}")
                                entry = tar.nextEntry
                                continue
                            }
                            when {
                                entry.isDirectory -> outFile.mkdirs()
                                entry.isSymbolicLink -> {
                                    symlinksTotal++
                                    var made = false
                                    runCatching {
                                        val link   = outFile.toPath()
                                        val target = java.nio.file.Paths.get(entry.linkName)
                                        if (java.nio.file.Files.exists(link))
                                            java.nio.file.Files.delete(link)
                                        java.nio.file.Files.createSymbolicLink(link, target)
                                        made = true
                                    }.onFailure { Log.w(TAG, "Symlink failed ${entry.name}: ${it.message}") }
                                    if (!made) pendingSymlinks.add(PendingSymlink(outFile, entry.name, entry.linkName))
                                }
                                else -> {
                                    outFile.parentFile?.mkdirs()
                                    runCatching {
                                        var bytes = 0L
                                        outFile.outputStream().use { out ->
                                            val buf = ByteArray(8192)
                                            var n: Int
                                            while (tar.read(buf).also { n = it } != -1) {
                                                out.write(buf, 0, n); bytes += n
                                            }
                                        }
                                        filesWritten++; totalBytes += bytes
                                        val mode = entry.mode
                                        if ((mode and 0b001_001_001) != 0 ||
                                            outFile.path.contains("/bin/") ||
                                            outFile.path.contains("/sbin/") ||
                                            outFile.path.contains("/lib/"))
                                            outFile.setExecutable(true, false)
                                        outFile.setReadable(true, false)
                                    }.onFailure { Log.w(TAG, "Skipped ${entry.name}: ${it.message}") }
                                }
                            }
                        }
                        entry = tar.nextEntry
                    }
                }
            }

            tarXzFile.delete()
            System.gc() // Free rootfs extraction memory before DNS config
            Thread.sleep(500) // Give GC time to run

            // TP04 (P4e): install-end symlink census + Termux-lesson copy fallbacks.
            // The recorded device lesson (AGENTS.md: kernels that block
            // symlinkat()/linkat() at extraction time, SYMLINKS.txt post-pass in
            // Termux bootstrap) says a failed link must become an explicit file copy,
            // not a Log.w line. A link whose target is still missing here means the
            // target itself never extracted — genuine corruption, not a syscall block.
            var symlinksCopied = 0
            val symlinksUnresolved = mutableListOf<String>()
            for (pLink in pendingSymlinks) {
                // Retry the real symlink once more — tar does not guarantee the target
                // was extracted before this link entry, so a first-pass failure may
                // simply have been ordering.
                var made = false
                runCatching {
                    val link = pLink.outFile.toPath()
                    val target = java.nio.file.Paths.get(pLink.linkName)
                    if (java.nio.file.Files.exists(link))
                        java.nio.file.Files.delete(link)
                    pLink.outFile.parentFile?.mkdirs()
                    java.nio.file.Files.createSymbolicLink(link, target)
                    made = true
                }.onFailure { Log.w(TAG, "Symlink retry failed ${pLink.name}: ${it.message}") }
                if (made) { symlinksCreated++; continue }
                // Copy fallback: resolve the target INSIDE the rootfs — absolute guest
                // path, or relative to the link's parent directory.
                val targetFile = if (pLink.linkName.startsWith("/"))
                    File(rootfs, pLink.linkName.removePrefix("/"))
                else
                    File(pLink.outFile.parentFile ?: rootfs, pLink.linkName)
                if (targetFile.isFile || targetFile.isDirectory) {
                    runCatching {
                        if (pLink.outFile.exists()) pLink.outFile.delete()
                        pLink.outFile.parentFile?.mkdirs()
                        if (targetFile.isFile) {
                            targetFile.copyTo(pLink.outFile, overwrite = true)
                            if (targetFile.canExecute() ||
                                pLink.outFile.path.contains("/bin/") ||
                                pLink.outFile.path.contains("/sbin/"))
                                pLink.outFile.setExecutable(true, false)
                            pLink.outFile.setReadable(true, false)
                        } else {
                            targetFile.copyRecursively(pLink.outFile, overwrite = true)
                        }
                        symlinksCopied++
                    }.onFailure {
                        symlinksUnresolved.add("${pLink.name} -> ${pLink.linkName}")
                        Log.w(TAG, "Symlink copy-fallback failed ${pLink.name}: ${it.message}")
                    }
                } else {
                    symlinksUnresolved.add("${pLink.name} -> ${pLink.linkName}")
                    Log.w(TAG, "Symlink target missing for ${pLink.name}: ${pLink.linkName}")
                }
            }

            // TP04 (P4e): install-end verdict. An install that cannot produce a working
            // rootfs must FAIL here — BEFORE the version marker is written — instead of
            // being marked installed on the strength of a version + bash check.
            if (filesWritten == 0) throw IllegalStateException(
                "Rootfs extraction wrote no files — install aborted instead of being marked installed")
            if (symlinksUnresolved.isNotEmpty()) throw IllegalStateException(
                "Rootfs extraction left ${symlinksUnresolved.size} unresolved symlink(s); first: ${symlinksUnresolved.first()}. Install aborted instead of being marked installed")
            onProgress("Rootfs verified: $filesWritten files, $symlinksTotal symlinks ($symlinksCreated created, $symlinksCopied file-copy fallbacks)")

            // TP04 (P4e): diagnostics report next to the version marker — the P5 device
            // checks for this gap read it after a real install.
            try {
                File(context.filesDir, ".ubuntu_install_report").writeText(
                    "timestamp=" + java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US).format(java.util.Date()) + "\n" +
                    "version=" + VERSION + "\n" +
                    "files_written=$filesWritten\n" +
                    "bytes_written=$totalBytes\n" +
                    "sha256=" + EXPECTED_ROOTFS_SHA256 + "\n" +
                    "symlinks_total=$symlinksTotal\n" +
                    "symlinks_created=$symlinksCreated\n" +
                    "symlinks_copied=$symlinksCopied\n" +
                    "symlinks_unresolved=0\n")
            } catch (_: Throwable) { /* report only — never blocks an install */ }

            // Install static busybox into rootfs for dpkg/tar support
            try {
                val busyboxDest = File(rootfs, "usr/local/bin/busybox")
                busyboxDest.parentFile?.mkdirs()
                context.assets.open("tools/busybox_arm64").use { input ->
                    busyboxDest.outputStream().use { output ->
                        val buf = ByteArray(8192)
                        var n: Int
                        while (input.read(buf).also { n = it } != -1) output.write(buf, 0, n)
                    }
                }
                busyboxDest.setExecutable(true, false)
                // Create symlinks for common tools
                listOf("tar", "ar", "xz", "gzip", "zstd", "unzstd", "sh").forEach { tool ->
                    val link = File(rootfs, "usr/local/bin/$tool")
                    if (!link.exists()) {
                        runCatching {
                            java.nio.file.Files.createSymbolicLink(link.toPath(), java.nio.file.Paths.get("/usr/local/bin/busybox"))
                        }.onFailure {
                            // TP04 (P4e): explicit copy fallback — the same Termux lesson;
                            // a blocked link was previously left as a MISSING tool silently.
                            runCatching {
                                busyboxDest.copyTo(link, overwrite = true)
                                link.setExecutable(true, false)
                            }.onFailure { f -> Log.w(TAG, "Busybox tool '$tool' unavailable: ${f.message}") }
                        }
                    }
                }
                Log.d(TAG, "Busybox installed to rootfs")
            } catch (e: Exception) {
                Log.w(TAG, "Busybox install failed: ${e.message}")
            }
            File(rootfs, "root").mkdirs()


            // Bake DNS + apt config permanently so they survive across proot sessions
            try {
                val resolvConf = File(rootfs, "etc/resolv.conf")
                resolvConf.parentFile?.mkdirs()
                resolvConf.writeText("nameserver 8.8.8.8\nnameserver 8.8.4.4\n")

                val aptConfDir = File(rootfs, "etc/apt/apt.conf.d")
                aptConfDir.mkdirs()
                File(aptConfDir, "00sandbox").writeText(
                    "APT::Sandbox::User \"root\";\n" +
                    "Acquire::AllowInsecureRepositories \"true\";\n" +
                    "APT::Get::AllowUnauthenticated \"true\";\n"
                )

                // CRITICAL: Write sources.list — the Ubuntu questing minimal image
                // ships with an empty or localhost-only sources.list, so apt update
                // finds zero packages. We write the full Ubuntu 25.04 (questing) sources.
                val sourcesDir = File(rootfs, "etc/apt")
                sourcesDir.mkdirs()
                File(sourcesDir, "sources.list").writeText(
                    "# Ubuntu 25.04 (Questing) — written by VN Code\n" +
                    "deb [trusted=yes] http://ports.ubuntu.com/ubuntu-ports questing main restricted universe multiverse\n" +
                    "deb [trusted=yes] http://ports.ubuntu.com/ubuntu-ports questing-updates main restricted universe multiverse\n" +
                    "deb [trusted=yes] http://ports.ubuntu.com/ubuntu-ports questing-security main restricted universe multiverse\n"
                )
                // Also remove any .sources files that may override sources.list
                File(rootfs, "etc/apt/sources.list.d").listFiles()?.forEach { f ->
                    if (f.name.endsWith(".sources") || f.name.endsWith(".list")) {
                        f.delete()
                    }
                }
                // Write /etc/dpkg/dpkg.cfg with the full option set device-verified in
                // ubuntu-proot-test (see AGENTS.md r6): force-unsafe-io alone got dpkg
                // running, but force-confnew/force-overwrite/no-debsig/no-triggers were
                // needed for clean multi-package upgrades and reinstalls without manual
                // prompts (which can't be answered — no controlling terminal in proot).
                val dpkgCfgDir = File(rootfs, "etc/dpkg")
                dpkgCfgDir.mkdirs()
                File(dpkgCfgDir, "dpkg.cfg").writeText(
                    "# Written by CodeSpace IDE — OEM kernel workaround\n" +
                    "force-unsafe-io\n" +
                    "force-confnew\n" +
                    "force-overwrite\n" +
                    "no-debsig\n" +
                    "no-triggers\n"
                )

                // Also write /etc/apt/apt.conf.d/01dpkg-options to pass the same flags
                // through apt automatically. DPkg::Lock::Timeout "0" skips the dpkg lock
                // wait entirely — flock() may itself be a blocked syscall on Samsung 5.15,
                // so waiting on it can hang rather than fail fast.
                File(aptConfDir, "01dpkg-options").writeText(
                    "DPkg::Options {\n" +
                    "   \"--force-unsafe-io\";\n" +
                    "   \"--force-confnew\";\n" +
                    "   \"--force-overwrite\";\n" +
                    "};\n" +
                    "DPkg::Lock::Timeout \"0\";\n" +
                    "DPkg::NoDebsig \"true\";\n"
                )

                // Fix dpkg database permissions. "Permission denied" creating
                // /var/lib/dpkg/status-old means dpkg can't write to its own database
                // directory — the rootfs was extracted by an Android process, so files
                // are owned by the Android app UID but proot's guest root has no write
                // permission on them. Force the whole dpkg database world-writable.
                val dpkgDbDir = File(rootfs, "var/lib/dpkg")
                dpkgDbDir.mkdirs()
                dpkgDbDir.setWritable(true, false)
                dpkgDbDir.setReadable(true, false)
                dpkgDbDir.setExecutable(true, false)
                val dpkgStatusFile = File(dpkgDbDir, "status")
                if (!dpkgStatusFile.exists()) dpkgStatusFile.createNewFile()
                dpkgStatusFile.setWritable(true, false)
                listOf("updates", "info", "parts", "triggers").forEach { sub ->
                    File(dpkgDbDir, sub).mkdirs()
                    File(dpkgDbDir, sub).setWritable(true, false)
                    File(dpkgDbDir, sub).setExecutable(true, false)
                }
                listOf("var/lib/apt/lists", "var/lib/apt/lists/partial",
                       "var/cache/apt/archives", "var/cache/apt/archives/partial").forEach { d ->
                    File(rootfs, d).mkdirs()
                    File(rootfs, d).setWritable(true, false)
                    File(rootfs, d).setExecutable(true, false)
                }

                // CRITICAL FIX (matches the exact bug reported live — dpkg-preconfigure
                // crashing with "cannot fetch initial working directory: Function not
                // implemented"): dpkg-preconfigure calls getcwd() via Perl at two points
                // during every package install. Samsung kernel 5.15 blocks SYS_getcwd
                // inside proot — binding /proc/self/cwd (see launchArgs below) helps the
                // top-level shell but does NOT cover getcwd() calls made by subprocesses
                // dpkg forks with a different real host cwd context, which is exactly
                // what dpkg-preconfigure's Perl runtime does. Making it a no-op skips the
                // entire Debconf pre-configuration stage — non-essential for package
                // installs in a headless proot environment. Same approach used by
                // proot-distro and UserLAnd for this exact class of kernel restriction.
                val dpkgPreconfigure = File(rootfs, "usr/sbin/dpkg-preconfigure")
                dpkgPreconfigure.parentFile?.mkdirs()
                dpkgPreconfigure.writeText("#!/bin/sh\n# no-op: getcwd() fails on Samsung 5.15 kernel inside proot\nexit 0\n")
                dpkgPreconfigure.setExecutable(true, false)

                // dpkg triggers call ldconfig, systemd-tmpfiles, invoke-rc.d after every
                // package install. These use syscalls blocked on Samsung 5.15 (unshare,
                // mount, pivot_root) and crash silently, leaving dpkg exit code 100 with
                // no error text. No-op them — same approach as proot-distro/UserLAnd/Andronix.
                // NOTE: dpkg-split, update-alternatives, and usr/sbin/service are
                // deliberately NOT in this list (see the comment further down this file) —
                // they are real, working binaries and stubbing them was previously the
                // actual root cause of silent install failures, not a fix.
                val noopScript = "#!/bin/sh\nexit 0\n"
                listOf(
                    "sbin/ldconfig",             // MOST CRITICAL — called after every lib install
                    "sbin/ldconfig.real",        // Ubuntu: ldconfig is a symlink to ldconfig.real
                    "usr/sbin/update-initramfs", // tries mount syscalls — crashes in proot
                    "usr/bin/systemd-tmpfiles",  // systemd — crashes immediately in proot
                    "usr/sbin/invoke-rc.d"       // tries to start daemons — always fails in proot
                ).forEach { rel ->
                    val f = File(rootfs, rel)
                    f.parentFile?.mkdirs()
                    f.writeText(noopScript)
                    f.setExecutable(true, false)
                }
                // policy-rc.d must return 101 ("action not allowed") so dpkg skips
                // attempting to start any bundled service during install.
                File(rootfs, "usr/sbin/policy-rc.d").let {
                    it.parentFile?.mkdirs()
                    it.writeText("#!/bin/sh\nexit 101\n")
                    it.setExecutable(true, false)
                }
                // Skip systemd/initramfs files entirely — their post-install triggers crash proot
                File(rootfs, "etc/dpkg/dpkg.cfg.d").mkdirs()
                File(rootfs, "etc/dpkg/dpkg.cfg.d/01-proot-excludes").writeText(
                    "path-exclude /lib/systemd/system/*\n" +
                    "path-exclude /etc/systemd/*\n" +
                    "path-exclude /usr/share/initramfs-tools/*\n" +
                    "path-exclude /etc/initramfs-tools/*\n"
                )

                // Back up the real dpkg-split/update-alternatives/service binaries right
                // after extraction (they are never stubbed — see above) so the self-heal
                // check in 99-dpkg-fix.sh can restore them if anything ever reverts one
                // to a stub again (a package reinstall, a future regression).
                val persistentFixes = File(rootfs, "root/persistent-fixes")
                persistentFixes.mkdirs()
                listOf(
                    "usr/bin/dpkg-split"          to "dpkg-split.real",
                    "usr/bin/update-alternatives" to "update-alternatives.real",
                    "usr/sbin/service"            to "service.real"
                ).forEach { (rel, backupName) ->
                    val src = File(rootfs, rel)
                    if (src.exists()) {
                        runCatching { src.copyTo(File(persistentFixes, backupName), overwrite = true) }
                            .onFailure { Log.w(TAG, "Backup $rel failed: ${it.message}") }
                    }
                }

                // ssh init-script fix, applied by 99-dpkg-fix.sh once openssh-server is
                // apt-installed (not present in the base rootfs). Patched against the
                // REAL openssh-server_10.0p1-5ubuntu5 init script pulled from the Ubuntu
                // questing archive (not guessed) — fixes a blank Default-Stop LSB header
                // (silently skips shutdown symlinks) and a missing post-start liveness
                // check (false "[ OK ]" reported even when sshd's bind() fails, since
                // start-stop-daemon's exit code only reflects a successful fork).
                runCatching {
                    context.assets.open("rootfs-fixes/ssh-initd.patched").use { input ->
                        File(persistentFixes, "ssh-initd.patched").outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }.onFailure { Log.w(TAG, "ssh-initd.patched asset copy failed: ${it.message}") }

                Log.d(TAG, "Baked DNS + apt config + dpkg fixes (preconfigure/permissions/triggers) into rootfs")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to bake DNS/apt config: ${e.message}")
            }

            // -- dpkg/apt fixes ported from ubuntu-proot-test after on-device verification --
            // (nano, a 29-package gcc toolchain, libc6-dev, and a 4-package postgresql chain
            // all installed cleanly with this exact combination -- see AGENTS.md for the full
            // debugging trail.) IMPORTANT: unlike the ubuntu-proot-test experiments, this code
            // deliberately does NOT stub out dpkg-split, update-alternatives, or service --
            // those no-op stubs (added defensively, never verified) turned out to be the
            // actual root cause of "apt install silently does nothing," not a real fix.
            // The freshly-extracted rootfs tarball already ships real versions of all three;
            // simply never touching them is the fix.
            try {
                // Copy the LD_PRELOAD shim into the guest rootfs. Fixes:
                //  1. link() -> EACCES on Android (dpkg's status/status-old hardlink backup)
                //     -> redirected to rename() instead.
                //  2. chown()/lchown()/fchown() -> EPERM in proot without real root
                //     -> no-op (returns success).
                val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
                val dpkgFixSrc = File(nativeLibDir, "libdpkg_android_fix.so")
                val dpkgFixDst = File(rootfs, "usr/lib/libdpkg_android_fix.so")
                dpkgFixDst.parentFile?.mkdirs()
                if (dpkgFixSrc.exists()) {
                    dpkgFixSrc.copyTo(dpkgFixDst, overwrite = true)
                    dpkgFixDst.setExecutable(true, false)
                    dpkgFixDst.setReadable(true, false)
                    Log.i(TAG, "dpkg_android_fix.so installed into rootfs")
                } else {
                    Log.w(TAG, "dpkg_android_fix.so not found at: ${dpkgFixSrc.absolutePath}")
                }

                // LD_PRELOAD must only be set INSIDE the guest (profile.d), never as a host
                // env var passed to proot itself, or libproot.so on the host fails to find it.
                val profileDDir = File(rootfs, "etc/profile.d")
                profileDDir.mkdirs()
                // ── LOCALE: C.UTF-8 switch (ported from ubuntu-proot-test, 2026-09-06) ──
                // PORT ORIGIN: wisdom131-max/ubuntu-proot-test commits 2c59a98 + b231c56,
                // device-CONFIRMED (build #139, TECNO KL4): no "Generating locales..."
                // during setup, locale shows C.UTF-8 everywhere, no repeated warning,
                // ls/apt/python3 normal, emoji display fine.
                // WHY: en_US.UTF-8 requires locale-gen -> localedef, which is
                // memory-intensive; an OS-level SIGKILL (signal 9, lmkd) was captured
                // on-device immediately after "Generating locales... en_US.UTF-8... done"
                // during setup. C.UTF-8 is compiled into glibc 2.35+ - ZERO generation
                // work, full UTF-8 support (emoji included). There is INTENTIONALLY NO
                // locale-gen branch: that is the fix. Audit found nothing depends on
                // en_US-specific behavior (sort usages are numeric -n; LSP already
                // launched with C.UTF-8; PERL_BADLANG=0 already set).
                // DEVICE-TEST FIX included: glibc lists the locale as C.utf8 (lowercase,
                // NO hyphen) - a naive 'C.utf-8' grep pattern never matches. Guard regex
                // is grep -qiE 'C[.]?utf-?8' (matches C.utf8 / C.UTF-8 / C.UTF8) and the
                // confirmation is ONE-TIME via the /var/log marker - profile.d stays
                // silent on later logins.
                File(profileDDir, "00-locale.sh").writeText(
                    "#!/bin/sh\n" +
                    "# C.UTF-8 locale - no locale-gen, no localedef, no memory spike.\n" +
                    "# (Ported from ubuntu-proot-test 2c59a98 + b231c56, device-confirmed.)\n" +
                    "export LANG=C.UTF-8\n" +
                    "export LC_ALL=C.UTF-8\n" +
                    "export PYTHONIOENCODING=utf-8\n" +
                    "stty iutf8 2>/dev/null || true\n" +
                    "# One-time confirmation only - profile.d must stay silent on later logins.\n" +
                    "# Guard regex matches glibc's C.utf8 spelling (lowercase, no hyphen).\n" +
                    "if [ ! -f /var/log/locale-c-utf8.ok ]; then\n" +
                    "    if locale -a 2>/dev/null | grep -qiE 'C[.]?utf-?8'; then\n" +
                    "        echo '[locale] C.UTF-8 active - no locale-gen needed.'\n" +
                    "        : > /var/log/locale-c-utf8.ok\n" +
                    "    else\n" +
                    "        echo '[locale] WARNING: C.UTF-8 not listed by locale -a'\n" +
                    "    fi\n" +
                    "fi\n"
                )
                File(profileDDir, "00-locale.sh").setExecutable(true, false)
                // 01-essential-tools: auto-install git if missing (self-healing).
                // The base Ubuntu rootfs tarball does NOT include git. Without it,
                // SourceControlPane returns "Exit code 128" and git blame/status
                // badge silently fail. This script checks on every shell start and
                // installs git (and curl) if absent. Uses --no-install-recommends
                // to keep the install small (~40MB).
                File(profileDDir, "01-essential-tools.sh").writeText(
                    "#!/bin/sh\n" +
                    "# Auto-install essential dev tools if missing (self-healing)\n" +
                    "# Suppress all errors — useradd/groupadd exit 9 for 'already exists' which is\n" +
                    "# harmless. Never let apt-get exit codes propagate to the login shell.\n" +
                    "if ! command -v git >/dev/null 2>&1; then\n" +
                    "    (apt-get update -qq && apt-get install -y --no-install-recommends git curl) >/dev/null 2>&1 || true\n" +
                    "fi\n"
                )
                File(profileDDir, "01-essential-tools.sh").setExecutable(true, false)
                File(profileDDir, "99-dpkg-fix.sh").writeText(
                    "#!/bin/sh\n" +
                    "# dpkg Android/Samsung-5.15 self-heal fix - persists across every shell.\n" +
                    "# Consolidates every device-verified fix from the ubuntu-proot-test debug\n" +
                    "# sessions (see AGENTS.md). Runs on every shell start so that if any of\n" +
                    "# these get reverted (a package reinstall, a manual mistake, a future\n" +
                    "# rootfs bug), the environment repairs itself without a full re-extraction.\n" +
                    "\n" +
                    "# Fixes link()->EACCES (status-old backup) and chown()->EPERM.\n" +
                    "# Guarded: the shim is arm64-v8a only (see cpp/CMakeLists.txt) - on\n" +
                    "# other ABIs the file won't exist, so skip rather than break every shell.\n" +
                    "if [ -f /usr/lib/libdpkg_android_fix.so ]; then\n" +
                    "  export LD_PRELOAD=/usr/lib/libdpkg_android_fix.so\n" +
                    "fi\n" +
                    "\n" +
                    "# dpkg-split, update-alternatives, service must NEVER be no-op stubs --\n" +
                    "# each is a real, working binary; stubbing any of them causes SILENT\n" +
                    "# no-op \"success\" that is extremely hard to diagnose. Restore from the\n" +
                    "# backup taken at extraction time if one is ever found stubbed.\n" +
                    "_restore_if_stub() {\n" +
                    "    live=\"\$1\"; backup=\"\$2\"\n" +
                    "    [ -f \"\$backup\" ] || return 0\n" +
                    "    if [ -f \"\$live\" ]; then\n" +
                    "        size=\$(wc -c < \"\$live\" 2>/dev/null || echo 0)\n" +
                    "        head2=\$(head -c 2 \"\$live\" 2>/dev/null)\n" +
                    "        if [ \"\$head2\" = \"#!\" ] && [ \"\$size\" -lt 200 ]; then\n" +
                    "            cp \"\$backup\" \"\$live\"; chmod 755 \"\$live\"\n" +
                    "        fi\n" +
                    "    else\n" +
                    "        cp \"\$backup\" \"\$live\"; chmod 755 \"\$live\"\n" +
                    "    fi\n" +
                    "}\n" +
                    "_restore_if_stub /usr/bin/dpkg-split          /root/persistent-fixes/dpkg-split.real\n" +
                    "_restore_if_stub /usr/bin/update-alternatives /root/persistent-fixes/update-alternatives.real\n" +
                    "_restore_if_stub /usr/sbin/service            /root/persistent-fixes/service.real\n" +
                    "\n" +
                    "# groupadd/useradd/usermod/groupdel/userdel must stay wrapped (not the raw\n" +
                    "# .real binary) so the lock-file EACCES fallback stays available. Each\n" +
                    "# wrapper's own script content was backed up at bake time.\n" +
                    "_restore_wrapper() {\n" +
                    "    name=\"\$1\"; live=\"/usr/sbin/\$name\"; backup=\"/root/persistent-fixes/\$name.wrapper\"\n" +
                    "    [ -f \"\$backup\" ] || return 0\n" +
                    "    if ! grep -q \"nlink lock-file workaround\" \"\$live\" 2>/dev/null; then\n" +
                    "        cp \"\$backup\" \"\$live\"; chmod 755 \"\$live\"\n" +
                    "    fi\n" +
                    "}\n" +
                    "for w in groupadd useradd usermod groupdel userdel; do\n" +
                    "    _restore_wrapper \"\$w\"\n" +
                    "done\n" +
                    "\n" +
                    "# ssh init-script self-heal: false \"[ OK ]\" on a failed bind + blank\n" +
                    "# Default-Stop LSB header (silently skips shutdown symlinks). Only\n" +
                    "# applies once openssh-server is apt-installed.\n" +
                    "if [ -f /etc/init.d/ssh ] && ! grep -q \"sshd exited immediately\" /etc/init.d/ssh 2>/dev/null; then\n" +
                    "    if [ -f /root/persistent-fixes/ssh-initd.patched ]; then\n" +
                    "        cp /root/persistent-fixes/ssh-initd.patched /etc/init.d/ssh\n" +
                    "        chmod 755 /etc/init.d/ssh\n" +
                    "    fi\n" +
                    "fi\n" +
                    "\n" +
                    "# Standalone Default-Stop check, independent of the marker check above.\n" +
                    "# No insserv on this platform -> update-rc.d reads the LSB header directly\n" +
                    "# and silently skips K-links (shutdown symlinks) if Default-Stop is blank --\n" +
                    "# this catches that case even if the file otherwise has the liveness-check\n" +
                    "# marker already (e.g. a future edit reintroduces just this one field).\n" +
                    "if [ -f /etc/init.d/ssh ] && grep -q \"^# Default-Stop:[[:space:]]*\$\" /etc/init.d/ssh 2>/dev/null; then\n" +
                    "    sed -i \"s/^# Default-Stop:.*\$/# Default-Stop:\\t\\t0 1 6/\" /etc/init.d/ssh\n" +
                    "fi\n"
                )
                File(profileDDir, "99-dpkg-fix.sh").setExecutable(true, false)

                // D15-a: bake the shell-integration emitter into FRESH extractions too
                // (ensureShimInstalled() self-heals existing rootfs every session start).
                writeShellIntegrationScript(rootfs)

                installShadowUtilsWrappers(rootfs)

                Log.d(TAG, "dpkg fixes + shadow-utils wrappers installed")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to install dpkg/shadow-utils fixes: ${e.message}")
            }

            // ── F6-c (2026-10-03): JVM debug driver bundle → /opt/jdap ─────────
            runCatching { provisionJdap(context, rootfs) }
                .onFailure { Log.w(TAG, "jdap provision failed: ${it.message}") }

            // ── JS-DEBUG-VENDOR: JS/TS DAP server bundle → /opt (npm 404 fix) ──
            runCatching { provisionJsDebug(context, rootfs) }
                .onFailure { Log.w(TAG, "js-debug provision failed: ${it.message}") }

            writeVersionMarker(context)  // bug 1a (owner 2026-10-14): the ONE marker writer
            onProgress("Ubuntu ready: $filesWritten files extracted \u2713")
            NotificationStore.add("Ubuntu ready", "Container started — $filesWritten files extracted", NotificationStore.Type.UBUNTU_STATUS)
            // ── Write CODEBASE_MAP.md into Ubuntu home ─────────────────────────────
            try {
                val rootHome = File(rootfs, "root")
                rootHome.mkdirs()


                // ── CODEBASE_MAP.md — injected into Ubuntu so any AI tool knows the layout ──
                File(rootHome, "CODEBASE_MAP.md").writeText("""# VN Code — Codebase Map
# Auto-generated by ProotInstaller. Read before touching source files.
# All paths are relative to: android/app/src/main/java/com/codespace/ide/

## Screens
- ui/screens/AuthScreen.kt — Google Sign-In + manual email entry
- ui/screens/HomeScreen.kt — Project list, create/delete, cloud sync (Railway backend)
- ui/screens/ProjectShellScreen.kt — Main IDE shell (editor/terminal/explorer/preview/git tabs)
- ui/screens/SettingsScreen.kt — Biometric toggle, theme, backup/restore container
- ui/screens/ConnectorsHubSheet.kt — OAuth connectors (Google Drive, Gmail, Calendar, Slack, GitHub)
- ui/screens/ChatRebuildPlaceholder.kt — "Chat is being rebuilt" placeholder while the chat is rebuilt from scratch (old chat archived + removed 2026-10-27).
- ui/screens/NotificationDrawerOverlay.kt — In-app notification drawer (bell icon)

## Panes
- ui/panes/EditorPane.kt — Code editor with syntax highlighting
- ui/panes/ExplorerPane.kt — File tree, full MT-Manager-parity file type routing
- ui/panes/TerminalPane.kt — Ubuntu proot terminal, Quick Actions row, PTY per project
- ui/panes/PreviewPane.kt — WebView localhost preview, pinch-zoom, address bar
- ui/panes/SourceControlPane.kt — Git status/commit/push/pull (runs git directly)
- ui/panes/PdfViewerDialog.kt — Native PDF viewer (Android PdfRenderer)
- ui/panes/MediaViewers.kt — Image viewer, audio player, video player
- ui/panes/ArchiveViewer.kt — ZIP/RAR/7Z/TAR archive browser and extractor
- ui/panes/HexViewerDialog.kt — Hex dump viewer for binaries (APK/DEX/SO/BIN etc.)
- ui/panes/SqliteViewerDialog.kt — SQLite table browser (.db/.sqlite/.sqlite3)
- ui/panes/ImageGenDialog.kt — AI image generation dialog
- ui/panes/SshManagerSheet.kt — SSH key management
- ui/panes/TextExpansionSheet.kt — Text snippet manager

## Terminal & Container
- terminal/ProotInstaller.kt — Ubuntu rootfs download, proot setup, writes all shell scripts (THIS FILE)
- terminal/TerminalService.kt — Foreground service keeping terminal alive in background
- terminal/BackupManager.kt — Backup/restore Ubuntu rootfs + SharedPreferences to /sdcard/CodespaceIDE/
- terminal/McpShellProfile.kt — Writes shell profile: agent() alias, MCP config, session bridge
- terminal/NativePty.kt — JNI bridge to native PTY
- terminal/TerminalModeManager.kt — Ubuntu vs Bash tab mode manager
- terminal/TerminalSession.kt — TP09 (2026-09-26): DELETED — the dead remote half-pair
  (never constructed; the pane uses the vendored com.termux.terminal session).
- terminal/RemoteTerminalSession.kt — TP09 (2026-09-26): DELETED with it (never sent the
  gateway ticket; the backend TerminalModule was already removed 57236a0).
- terminal/TermuxBootstrapInstaller.kt — TP10 (2026-09-26): DELETED (dead code, Ubuntu-only app).
- terminal/BusyboxInstaller.kt — LIVE (offline-shell menu actions in ProjectShellScreen);
  the unreachable busybox session branch in TerminalService was deleted (TP10).

## AI / Agent
- agent/AgentApiServer.kt — HTTP server port 8765 in Ubuntu; /tool/* endpoints for terminal AI
- agent/AgentTools.kt — read_file, write_file, run_command, git_* tool implementations
- agent/AgentMemory.kt — Reads/writes ~/AGENT_MEMORY.md, injects into AI context
- agent/AgentConnectorManager.kt — LIVE. Backs the 4 agent connector tools (list_connectors / connect_service / use_connector / request_connector) + the chat Connect card; shares ConnectorsApiClient + the Render backend with ConnectorsHubSheet.

## Git / Auth / Data
- data/GitHubAuth.kt — GitHub Device Flow OAuth for git push/pull. WORKING — do not touch.
- data/SecureTokenStore.kt — Encrypted token storage (GitHub PAT, JWT, biometric setting)
- data/SessionStateStore.kt — Active project path, open file, tab state. Source of truth.
- data/ApiService.kt — Railway backend API client (auth, projects, cloud sync)
- data/ConnectorsApiClient.kt — Railway connectors backend client

## Backend (NestJS on Railway)
- URL: https://codespace-ide-backend.onrender.com
- /api/v1/auth — JWT login/register
- /api/v1/projects — Project cloud sync
- /api/v1/connectors — OAuth token exchange (Google/Slack/GitHub)
- /api/v1/connectors/callback — OAuth redirect URI
- DB: PostgreSQL, synchronize:false, tables created manually
- Source: backend/src/ in this repo

## Ubuntu container key files
- ~/CODEBASE_MAP.md — This file
- ~/AGENT_MEMORY.md — Project context (written by AgentMemory.kt, injected into AI sessions)
- /etc/profile.d/00-locale.sh — C.UTF-8 locale (no locale-gen; OOM fix) + emoji fix (stty iutf8)
- /etc/profile.d/99-dpkg-fix.sh — dpkg/apt shims for Samsung/TECNO kernels
- /etc/profile.d/mcp-profile.sh — MCP shell aliases (agent(), agent_session_save(), etc.)
""")

                Log.d(TAG, "CODEBASE_MAP.md written to rootfs/root/")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to write codebase map: ${e.message}")
            }
            Log.d(TAG, "Rootfs installed. files=$filesWritten bytes=$totalBytes")

        } catch (e: Exception) {
            Log.e(TAG, "Rootfs install failed: ${e.message}", e)
            onProgress("Failed: ${e.message}")
            // TP04 (P4e): RE-THROW — callers (TerminalPane's install thread,
            // LspManager's auto-install) catch and surface this honestly.
            // Swallowing here made every caller's catch dead code and let a
            // failed install read as a quiet early return.
            throw e
        } finally {
            // Release the concurrent-install guard so any thread waiting on installLock
            // (see top of this function) wakes up and re-checks isInstalled().
            synchronized(installLock) {
                installJob = null
                installingTabId = null
                installLock.notifyAll()
            }
        }
    }

    /**
     * Installs 5 shadow-utils wrapper scripts (groupadd, useradd, usermod, groupdel,
     * userdel) that fall back to direct /etc/passwd|group|shadow edits when the real
     * binary fails on its lock-file check.
     *
     * Root cause: these tools lock /etc/passwd|group by link()-ing a temp file to a
     * .lock file, then explicitly check the resulting link count (nlink) to confirm
     * the lock is real. dpkg_android_fix.so's link()->rename() fallback makes the
     * call succeed, but rename() produces nlink=1, not the nlink=2 a genuine hardlink
     * would have -- so these tools correctly detect it's not a real lock and refuse.
     * No syscall-level shim can fix this; the lock semantics need bypassing at a
     * higher level, hence these wrapper scripts.
     *
     * Verified on-device (ubuntu-proot-test) against real postinst scripts:
     * openssh-client (groupadd), nginx-light (useradd/groupadd for www-data),
     * a 4-package postgresql chain (useradd with name-based GID, usermod -c/-a -G),
     * and direct groupdel/userdel calls -- plus a full install -> purge -> reinstall
     * cycle. See AGENTS.md for the full trail, including two bugs found IN these
     * wrappers themselves and fixed: (1) useradd's original fallback wrote a group
     * *name* straight into /etc/passwd's numeric GID field unresolved, corrupting the
     * line for glibc's NSS parser; (2) usermod/useradd/groupadd originally used
     * `args="$@"; set -- $args`, which POSIX-word-splits and silently truncates any
     * multi-word argument (e.g. -c "test comment" -> just "test"). Neither bug is
     * present below -- args are parsed directly from "$@"/"$1", never re-split.
     *
     * NOTE: constructed from the detailed ubuntu-proot-test session reports (the
     * scripts themselves were never committed to that repo -- they only existed live
     * on-device); not yet independently re-verified in this repo's own build. Treat
     * as code-verified, pending on-device confirmation here too.
     */
    private fun installShadowUtilsWrappers(rootfs: File) {
        fun installWrapper(binPath: String, script: String) {
            val original = File(rootfs, binPath)
            val real = File(rootfs, "$binPath.real")
            if (original.exists() && !real.exists()) {
                original.copyTo(real, overwrite = true)
                real.setExecutable(true, false)
            }
            original.parentFile?.mkdirs()
            original.writeText(script)
            // Back up the wrapper's own script content for 99-dpkg-fix.sh's self-heal
            // check -- without this, there's no way to reconstruct the wrapper if it's
            // ever overwritten (e.g. a package reinstall replacing it with .real).
            runCatching {
                val persistentFixes = File(rootfs, "root/persistent-fixes")
                persistentFixes.mkdirs()
                val backup = File(persistentFixes, "${original.name}.wrapper")
                backup.writeText(script)
            }
            original.setExecutable(true, false)
        }

        // Shared fallback trigger: only take the manual-edit path on a genuine
        // lock-file failure, never mask other real errors from the real binary.
        val lockCheck = """
case "${'$'}OUT" in
    *"lock"*|*"cannot lock"*) ;;
    *) echo "${'$'}OUT" >&2; exit ${'$'}STATUS ;;
esac
        """.trimIndent()

        installWrapper("usr/sbin/useradd", """
#!/bin/sh
# useradd wrapper - Android/proot nlink lock-file workaround (see AGENTS.md)
REAL=/usr/sbin/useradd.real
OUT=${'$'}("${'$'}REAL" "${'$'}@" 2>&1)
STATUS=${'$'}?
if [ ${'$'}STATUS -eq 0 ]; then echo "${'$'}OUT"; exit 0; fi
${lockCheck}

UID_VAL=""; GID_NAME=""; HOME_DIR=""; COMMENT=""; SHELL_PATH="/bin/sh"
GROUPS_LIST=""; USERNAME=""
while [ ${'$'}# -gt 0 ]; do
    case "${'$'}1" in
        -u|--uid) UID_VAL="${'$'}2"; shift 2 ;;
        -g|--gid) GID_NAME="${'$'}2"; shift 2 ;;
        -d|--home|--home-dir) HOME_DIR="${'$'}2"; shift 2 ;;
        -c|--comment) COMMENT="${'$'}2"; shift 2 ;;
        -s|--shell) SHELL_PATH="${'$'}2"; shift 2 ;;
        -G|--groups) GROUPS_LIST="${'$'}2"; shift 2 ;;
        -m|--create-home|-r|--system) shift ;;
        -*) shift ;;
        *) USERNAME="${'$'}1"; shift ;;
    esac
done

if [ -z "${'$'}USERNAME" ]; then echo "useradd: no username given" >&2; exit 1; fi
if grep -q "^${'$'}USERNAME:" /etc/passwd 2>/dev/null; then
    echo "useradd: user '${'$'}USERNAME' already exists" >&2; exit 9
fi

if [ -z "${'$'}UID_VAL" ]; then
    UID_VAL=${'$'}(awk -F: '${'$'}3>=1000 && ${'$'}3<60000 {print ${'$'}3}' /etc/passwd | sort -n | tail -1)
    UID_VAL=${'$'}((${'$'}UID_VAL + 1))
    [ "${'$'}UID_VAL" -lt 1000 ] && UID_VAL=1000
fi

if [ -n "${'$'}GID_NAME" ]; then
    case "${'$'}GID_NAME" in
        ''|*[!0-9]*)
            GID_VAL=${'$'}(awk -F: -v g="${'$'}GID_NAME" '${'$'}1==g {print ${'$'}3}' /etc/group)
            if [ -z "${'$'}GID_VAL" ]; then
                echo "useradd: group '${'$'}GID_NAME' does not exist" >&2; exit 6
            fi
            ;;
        *) GID_VAL="${'$'}GID_NAME" ;;
    esac
else
    GID_VAL=${'$'}(awk -F: -v g="${'$'}USERNAME" '${'$'}1==g {print ${'$'}3}' /etc/group)
    [ -z "${'$'}GID_VAL" ] && GID_VAL=100
fi

[ -z "${'$'}HOME_DIR" ] && HOME_DIR="/home/${'$'}USERNAME"

echo "${'$'}USERNAME:x:${'$'}UID_VAL:${'$'}GID_VAL:${'$'}COMMENT:${'$'}HOME_DIR:${'$'}SHELL_PATH" >> /etc/passwd
echo "${'$'}USERNAME:!:19000:0:99999:7:::" >> /etc/shadow

if [ -n "${'$'}GROUPS_LIST" ]; then
    OLDIFS="${'$'}IFS"; IFS=','
    for g in ${'$'}GROUPS_LIST; do
        IFS="${'$'}OLDIFS"
        awk -F: -v g="${'$'}g" -v u="${'$'}USERNAME" 'BEGIN{OFS=":"} ${'$'}1==g { if (${'$'}4=="") ${'$'}4=u; else ${'$'}4=${'$'}4","u } {print}' /etc/group > /etc/group.tmp && mv /etc/group.tmp /etc/group
        IFS=','
    done
    IFS="${'$'}OLDIFS"
fi
exit 0
        """.trimIndent())

        installWrapper("usr/sbin/usermod", """
#!/bin/sh
# usermod wrapper - Android/proot nlink lock-file workaround (see AGENTS.md)
# -g/--gid deliberately unhandled: needs the same group-name resolution as
# useradd, not yet added upstream either.
REAL=/usr/sbin/usermod.real
OUT=${'$'}("${'$'}REAL" "${'$'}@" 2>&1)
STATUS=${'$'}?
if [ ${'$'}STATUS -eq 0 ]; then echo "${'$'}OUT"; exit 0; fi
${lockCheck}

NEW_COMMENT=""; HAS_COMMENT=0
NEW_SHELL=""; HAS_SHELL=0
NEW_UID=""; HAS_UID=0
NEW_HOME=""; HAS_HOME=0
APPEND_GROUPS=""; APPEND_MODE=0
USERNAME=""
while [ ${'$'}# -gt 0 ]; do
    case "${'$'}1" in
        -c|--comment) NEW_COMMENT="${'$'}2"; HAS_COMMENT=1; shift 2 ;;
        -s|--shell) NEW_SHELL="${'$'}2"; HAS_SHELL=1; shift 2 ;;
        -u|--uid) NEW_UID="${'$'}2"; HAS_UID=1; shift 2 ;;
        -d|--home) NEW_HOME="${'$'}2"; HAS_HOME=1; shift 2 ;;
        -a|--append) APPEND_MODE=1; shift ;;
        -G|--groups) APPEND_GROUPS="${'$'}2"; shift 2 ;;
        -g|--gid) shift 2 ;;
        -*) shift ;;
        *) USERNAME="${'$'}1"; shift ;;
    esac
done

if [ -z "${'$'}USERNAME" ] || ! grep -q "^${'$'}USERNAME:" /etc/passwd 2>/dev/null; then
    echo "usermod: user '${'$'}USERNAME' does not exist" >&2; exit 6
fi
if [ "${'$'}HAS_UID" -eq 1 ]; then
    case "${'$'}NEW_UID" in ''|*[!0-9]*) echo "usermod: invalid uid '${'$'}NEW_UID'" >&2; exit 3 ;; esac
fi

awk -F: -v u="${'$'}USERNAME" -v newc="${'$'}NEW_COMMENT" -v hasc="${'$'}HAS_COMMENT" -v news="${'$'}NEW_SHELL" -v hass="${'$'}HAS_SHELL" -v newu="${'$'}NEW_UID" -v hasu="${'$'}HAS_UID" -v newh="${'$'}NEW_HOME" -v hash="${'$'}HAS_HOME" 'BEGIN{OFS=":"} ${'$'}1==u { if (hasu=="1") ${'$'}3=newu; if (hash=="1") ${'$'}6=newh; if (hass=="1") ${'$'}7=news; if (hasc=="1") ${'$'}5=newc; } {print}' /etc/passwd > /etc/passwd.tmp && mv /etc/passwd.tmp /etc/passwd

if [ -n "${'$'}APPEND_GROUPS" ] && [ "${'$'}APPEND_MODE" -eq 1 ]; then
    OLDIFS="${'$'}IFS"; IFS=','
    for g in ${'$'}APPEND_GROUPS; do
        IFS="${'$'}OLDIFS"
        awk -F: -v g="${'$'}g" -v u="${'$'}USERNAME" 'BEGIN{OFS=":"} ${'$'}1==g { already=0; n=split(${'$'}4, members, ","); for (i=1;i<=n;i++) if (members[i]==u) already=1; if (already==0) { if (${'$'}4=="") ${'$'}4=u; else ${'$'}4=${'$'}4","u } } {print}' /etc/group > /etc/group.tmp && mv /etc/group.tmp /etc/group
        IFS=','
    done
    IFS="${'$'}OLDIFS"
fi
exit 0
        """.trimIndent())

        installWrapper("usr/sbin/groupadd", """
#!/bin/sh
# groupadd wrapper - Android/proot nlink lock-file workaround (see AGENTS.md)
REAL=/usr/sbin/groupadd.real
OUT=${'$'}("${'$'}REAL" "${'$'}@" 2>&1)
STATUS=${'$'}?
if [ ${'$'}STATUS -eq 0 ]; then echo "${'$'}OUT"; exit 0; fi
${lockCheck}

GID_VAL=""; GROUPNAME=""
while [ ${'$'}# -gt 0 ]; do
    case "${'$'}1" in
        -g|--gid) GID_VAL="${'$'}2"; shift 2 ;;
        -*) shift ;;
        *) GROUPNAME="${'$'}1"; shift ;;
    esac
done
if [ -z "${'$'}GROUPNAME" ]; then echo "groupadd: no group name given" >&2; exit 1; fi
if grep -q "^${'$'}GROUPNAME:" /etc/group 2>/dev/null; then
    echo "groupadd: group '${'$'}GROUPNAME' already exists" >&2; exit 9
fi
if [ -z "${'$'}GID_VAL" ]; then
    GID_VAL=${'$'}(awk -F: '${'$'}3>=1000 && ${'$'}3<60000 {print ${'$'}3}' /etc/group | sort -n | tail -1)
    GID_VAL=${'$'}((${'$'}GID_VAL + 1))
    [ "${'$'}GID_VAL" -lt 1000 ] && GID_VAL=1000
fi
echo "${'$'}GROUPNAME:x:${'$'}GID_VAL:" >> /etc/group
exit 0
        """.trimIndent())

        installWrapper("usr/sbin/userdel", """
#!/bin/sh
# userdel wrapper - Android/proot nlink lock-file workaround (see AGENTS.md)
# Also fixes: real userdel's fallback path used to leave the deleted user
# as a permanent orphaned entry in every group's member list. This rebuilds
# /etc/group to drop them, same as the real binary would.
REAL=/usr/sbin/userdel.real
OUT=${'$'}("${'$'}REAL" "${'$'}@" 2>&1)
STATUS=${'$'}?
if [ ${'$'}STATUS -eq 0 ]; then echo "${'$'}OUT"; exit 0; fi
${lockCheck}

REMOVE_HOME=0; USERNAME=""
for arg in "${'$'}@"; do
    case "${'$'}arg" in
        -r|--remove) REMOVE_HOME=1 ;;
        -*) ;;
        *) USERNAME="${'$'}arg" ;;
    esac
done
if [ -z "${'$'}USERNAME" ] || ! grep -q "^${'$'}USERNAME:" /etc/passwd 2>/dev/null; then
    echo "userdel: user '${'$'}USERNAME' does not exist" >&2; exit 6
fi
HOME_DIR=${'$'}(awk -F: -v u="${'$'}USERNAME" '${'$'}1==u {print ${'$'}6}' /etc/passwd)

grep -v "^${'$'}USERNAME:" /etc/passwd > /etc/passwd.tmp && mv /etc/passwd.tmp /etc/passwd
grep -v "^${'$'}USERNAME:" /etc/shadow > /etc/shadow.tmp && mv /etc/shadow.tmp /etc/shadow

awk -F: -v u="${'$'}USERNAME" 'BEGIN{OFS=":"} { n=split(${'$'}4, members, ","); out=""; for (i=1;i<=n;i++) { if (members[i]!="" && members[i]!=u) out = (out=="") ? members[i] : out","members[i] } ${'$'}4=out; print }' /etc/group > /etc/group.tmp && mv /etc/group.tmp /etc/group

if [ "${'$'}REMOVE_HOME" -eq 1 ] && [ -n "${'$'}HOME_DIR" ] && [ -d "${'$'}HOME_DIR" ]; then
    find "${'$'}HOME_DIR" -mindepth 1 -delete 2>/dev/null
    rmdir "${'$'}HOME_DIR" 2>/dev/null
fi
exit 0
        """.trimIndent())

        installWrapper("usr/sbin/groupdel", """
#!/bin/sh
# groupdel wrapper - Android/proot nlink lock-file workaround (see AGENTS.md)
REAL=/usr/sbin/groupdel.real
OUT=${'$'}("${'$'}REAL" "${'$'}@" 2>&1)
STATUS=${'$'}?
if [ ${'$'}STATUS -eq 0 ]; then echo "${'$'}OUT"; exit 0; fi
${lockCheck}

GROUPNAME=""
for arg in "${'$'}@"; do
    case "${'$'}arg" in -*) ;; *) GROUPNAME="${'$'}arg" ;; esac
done
if [ -z "${'$'}GROUPNAME" ] || ! grep -q "^${'$'}GROUPNAME:" /etc/group 2>/dev/null; then
    echo "groupdel: group '${'$'}GROUPNAME' does not exist" >&2; exit 6
fi
GID_VAL=${'$'}(awk -F: -v g="${'$'}GROUPNAME" '${'$'}1==g {print ${'$'}3}' /etc/group)
if awk -F: -v gid="${'$'}GID_VAL" '${'$'}4==gid {found=1} END{exit !found}' /etc/passwd; then
    echo "groupdel: cannot remove the primary group of a user" >&2; exit 8
fi
grep -v "^${'$'}GROUPNAME:" /etc/group > /etc/group.tmp && mv /etc/group.tmp /etc/group
exit 0
        """.trimIndent())
    }

        /**
     * Returns (prootPath, args, envVars) ready to pass to TerminalSession.
     *
     * Uses nativeLibraryDir — Gradle packages all libXXX.so files there automatically,
     * and Android always marks nativeLibraryDir as executable (no W^X issue).
     *
     * argv[0] MUST be the program name ("proot") — execvp() convention.
     * The JNI code does: execvp(cmdStr, argv) where argv[0] is args[0].
     * Without this the args are shifted by 1 and proot fails immediately.
     */
    /**
     * F1: PURE arg-array builder (no Android Context) — the JVM suite proves here
     * that a null [initialGuestCwd] keeps the array byte-identical to the pre-F1
     * build (--cwd=/root, -w /root) and that a custom cwd only changes exactly
     * those two entries, verbatim, with no quoting or mangling (proot takes argv
     * elements, not a shell string — spaces, quotes and unicode pass through).
     */
    /**
     * MCP-FIX (2026-12-21, owner: "I saw this error while trying rea on mine so fix the error because I
     * think it might affect just more than only rea").
     *
     * THE BUG. [buildProotArgs] element 0 is the NAME "proot", because the interactive terminal's JNI
     * path calls execvp(cmdStr, argv) and needs argv[0] to be the program name. A ProcessBuilder
     * caller must NOT pass it: ProcessBuilder already supplies the executable. `execTyped` drops it.
     * `McpServerSession.start` did not, so every stdio MCP server was spawned as
     *   libproot.so "proot" --kill-on-exit ... --rootfs=... /bin/bash -c ...
     * and proot, whose option parsing stops at the first non-option argument, took "proot" as the
     * program to run and every real flag as an argument to that program. It then looked for a program
     * named "proot" with root = / and Android's PATH, and died:
     *   proot error: 'proot' not found (root = /, cwd = /, $PATH=/product/bin:...)
     * So no MCP server of any kind could ever start, not only rea.
     *
     * This is the one place that decides the shape, so the mistake cannot come back: it drops the
     * name placeholder when it is there, drops the executable path if a caller already put it there,
     * and leaves an already-clean array alone.
     */
    fun processArgv(prootPath: String, args: Array<String>): Array<String> {
        val head = args.firstOrNull() ?: return args
        return if (head == "proot" || head == prootPath) args.drop(1).toTypedArray() else args
    }

    /**
     * What is missing before a proot launch can possibly work. Codex reports a server that cannot be
     * spawned as a spawn failure with the program named (rmcp-client/src/stdio_server_launcher.rs:479
     * builds the Command and `local_stdio_io::spawn(command)?` returns the io::Error), never as a
     * shrug from the child. Same idea here: name the absent piece instead of letting proot print a
     * sentence about $PATH that says nothing about the real cause.
     */
    fun missingRuntimePieces(prootPath: String, loaderPath: String, bashPath: String): List<String> {
        val missing = ArrayList<String>()
        if (!File(prootPath).exists()) missing.add("proot launcher")
        if (!File(loaderPath).exists()) missing.add("proot loader")
        if (!File(bashPath).exists()) missing.add("Ubuntu shell")
        return missing
    }

    fun buildProotArgs(
        rootfs: String,
        tmpDir: String,
        hostFiles: String,
        selinuxDir: String,
        initialGuestCwd: String?,
    ): Array<String> {
        // F1: the single source of the proot working directory. null -> /root keeps
        // every byte of the array identical to the pre-F1 build (JVM-tested).
        val cwdValue = initialGuestCwd ?: "/root"
        return arrayOf(
            "proot",
            "--kill-on-exit",
            // --link2symlink REMOVED (r5): this flag makes proot queue all hardlinks as
            // deferred symlinks, resolved via symlinkat(). Samsung/TECNO Android 14 kernel
            // blocks symlinkat() inside unprivileged namespaces via seccomp -> SIGSYS crash.
            // This was fixed once already (r4, commit 70b415a) but got accidentally reverted
            // along with an unrelated bad experiment (commit 9de8534) and never came back.
            // The ubuntu-questing-aarch64 tarball uses real symlinks, not hardlinks, so
            // --link2symlink was never needed -- removing it stops the crash again.
            // --sysvipc removed: Samsung 5.15 kernel blocks SysV IPC syscalls inside
            // unprivileged namespaces (clone() seccomp). proot fails to start with it.
            "--kernel-release=5.15.0-android13-4",
            // -L (LDSO interception) removed: conflicts with our nativeLibraryDir .so layout
            // and is only needed for running guest executables that need a different linker.
            // Ubuntu 25.04 ships with a compatible linker — no interception needed.
            "--change-id=0:0",
            "--rootfs=$rootfs",
            "--cwd=$cwdValue",
            "--bind=/dev",
            "--bind=/proc",
            "--bind=/sys",
            "--bind=/dev/urandom:/dev/random",
            "--bind=/proc/self/fd:/dev/fd",
            "--bind=/proc/self/fd/0:/dev/stdin",
            "--bind=/proc/self/fd/1:/dev/stdout",
            "--bind=/proc/self/fd/2:/dev/stderr",
            "--bind=$selinuxDir:/sys/fs/selinux",
            "--bind=$rootfs/tmp:/dev/shm",
            "--bind=$hostFiles:/host-files",
            "--bind=/sdcard",
            // -w sets the initial working directory inside proot to /root.
            // Without this getcwd() fails — proot can't map the host cwd into guest space.
            "-w", cwdValue,
            // --bind=/proc/self/cwd:/proc/self/cwd — RESTORED (2026-07-03). This was
            // silently dropped in commit 8f0f5ba (2026-06-30, "Samsung fix" cleanup) even
            // though it's the actual fix for Samsung/TECNO kernel 5.15 blocking SYS_getcwd
            // via seccomp (see AGENTS.md — confirmed multiple times independently). -w /root
            // alone sets proot's OWN idea of cwd but does not fix the underlying blocked
            // getcwd() syscall every guest process (dpkg, debconf, perl, and apparently
            // proot's own chdir/chmod/execve bookkeeping) still hits directly. Losing this
            // bind is the direct cause of:
            //   proot error: execve("/usr/bin/env"): Function not implemented
            //   proot error: can't chmod '.../proot-tmp/proot-NNNNN-xxxxx': Function not implemented
            //   proot error: can't chdir to '/root': Function not implemented
            // reported after reopening the app (fresh proot invocation, cwd resolution
            // hits the blocked syscall again since the bind was gone).
            "--bind=/proc/self/cwd:/proc/self/cwd",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "USER=root",
            "LOGNAME=root",
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/usr/games",
            "MOZ_FAKE_NO_SANDBOX=1",
            "/bin/bash", "--login"
        )
    }

    /**
     * F1 (2026-10-09, owner-approved): [initialGuestCwd] threads the interactive
     * terminal's workspace folder into proot's working-directory option. NULL (the
     * default for every existing caller — MCP spawn, tool exec, IDE environment,
     * DAP, gradle test-debug) keeps the args BYTE-IDENTICAL to the pre-F1 build:
     * --cwd=/root and -w /root. Only IdeEnvironment.forTerminal (interactive
     * terminals) passes a value, after host-side validation (see
     * IdeEnvironment.checkGuestDirHostSide).
     */
    fun launchArgs(
        context: Context,
        initialGuestCwd: String? = null,
        // ADVISOR 2026-10-13 (item 2b): restore's pre-swap smoke test runs the
        // SAME proot against the TEMP rootfs; null = the live rootfs (default,
        // every existing call site unchanged).
        rootfsOverride: File? = null,
    ): Triple<String, Array<String>, Array<String>> {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val proot     = "$nativeDir/libproot.so"
        val loader    = "$nativeDir/libproot-loader.so"
        val rootfs    = (rootfsOverride ?: rootfsDir(context)).absolutePath
        val tmpDir    = File(context.cacheDir, "proot-tmp").apply { mkdirs() }.absolutePath
        val hostFiles = context.filesDir.absolutePath
        val selinuxDir = File(context.cacheDir, "fake-selinux").apply { mkdirs() }.absolutePath

        // Log for diagnosis — this is how v13 handoff confirmed PROOT_LOADER was empty
        Log.d(TAG, "launchArgs: nativeDir=$nativeDir")
        Log.d(TAG, "launchArgs: proot=$proot  exists=${File(proot).exists()}")
        Log.d(TAG, "launchArgs: loader=$loader  exists=${File(loader).exists()}")
        Log.d(TAG, "launchArgs: rootfs=$rootfs  bashExists=${File(rootfs, "usr/bin/bash").exists()}")

        val args = buildProotArgs(rootfs, tmpDir, hostFiles, selinuxDir, initialGuestCwd)

        val envVars = arrayOf(
            "PROOT_LOADER=$loader",
            "PROOT_TMP_DIR=$tmpDir",
            // PROOT_NO_SECCOMP=1 REMOVED — this was added early on (e30db19) when an
            // unrelated execve bug made it LOOK like the seccomp accelerator was at fault.
            // ubuntu-proot-bash-test (isolated bash-only harness, no dpkg/multi-tab/service
            // complexity) proved stable on this exact device WITHOUT this flag, matching
            // Termux's own proot-distro which never sets it either. Forcing PROOT_NO_SECCOMP
            // makes proot fall back to a different, far-less-tested internal ptrace code
            // path for every single syscall — a very plausible source of the "signal 11"
            // (SIGSEGV) crash reported in this app's Ubuntu terminal but NOT reproducible
            // in the isolated test app. Also swapped in the exact libproot.so/libtalloc.so
            // binaries validated by that test app (this app's own custom static proot build
            // differed in size/hash — one more variable removed).
            // LD_LIBRARY_PATH=$nativeDir REMOVED — this was injecting libandroid-support.so
            // (our app's AArch64 JNI .so) into the bash process inside proot, causing:
            // "CANNOT LINK EXECUTABLE: library libandroid-support.so not found"
            // proot itself finds its own libs via PROOT_LOADER. bash and Ubuntu binaries
            // use their own rpath — they must NOT see the host nativeLibraryDir at all.
            "TMPDIR=$tmpDir",
            "HOME=/root",  // inside proot chroot, home is /root (not host filesDir)
            // Prevent dpkg/debconf from trying to open a terminal frontend (dialog, readline).
            // Inside proot there's no controlling terminal for debconf — it crashes without this.
            "DEBIAN_FRONTEND=noninteractive",
            // Force dpkg to skip atomic rename (linkat/renameat2) which Samsung 5.15
            // kernel blocks inside proot. Uses direct write instead of rename-swap.
            // This is the same workaround Termux uses for OEM kernels.
            "DPKG_FORCE=unsafe-io",
            "DEBCONF_NONINTERACTIVE_SEEN=true",
            // Suppress perl locale warnings from dpkg post-install scripts
            "PERL_BADLANG=0",
            "LANG=C.UTF-8",
            // C.UTF-8 everywhere — the en_US.UTF-8 locale-gen upgrade was REMOVED
            // (OOM/SIGKILL on-device); 00-locale.sh now keeps C.UTF-8 as THE locale.
            "LC_ALL=C.UTF-8"
        )

        return Triple(proot, args, envVars)
    }

    /**
     * One-shot, non-interactive command execution inside the Ubuntu proot rootfs, using the
     * SAME proot binary/bind-mounts/env as the interactive terminal (launchArgs above) — just
     * swapping the final "/bin/bash --login" for "/bin/bash -lc <command>" and running it via
     * plain ProcessBuilder (pipes) instead of a PTY session, since we only need captured output.
     *
     * This exists because AgentTools and SourceControlPane historically ran bare ProcessBuilder
     * commands (e.g. "git", or leftover /data/data/com.termux/... paths) directly against the
     * Android host — which never had those binaries. Everything (git, npm, apt, etc.) only
     * exists inside the Ubuntu rootfs, so any command-execution tool must go through proot.
     * See AGENTS.md "AI tool access + Git wiring audit" entry.
     */

    /**
     * P25-1: Strip proot/shell startup noise from structured command output.
     *
     * The interactive PTY terminal (TerminalPane) shows raw proot output — that is correct,
     * proot bind warnings are visible in the Terminal tab and that is fine. NOTE (2026-09-06):
     * locale-gen text can NO LONGER occur — 00-locale.sh switched to C.UTF-8 with no
     * locale-gen branch (OOM/SIGKILL fix). The locale-gen patterns below are kept as DEAD
     * SAFETY NETS in case any other rootfs path ever emits them.
     * But execOnce is used for structured operations (git status, git blame, LSP checks,
     * apt queries, Extensions panel). In those contexts, this noise appears as garbage text
     * mixed in with real command output and breaks parsing in the Source Control panel,
     * Output panel, and any other structured consumer.
     *
     * Noise sources:
     *   - proot bind warnings: "proot: warning: can't sanitize binding '/proc/self/fd/0'"
     *   - locale-gen output from /etc/profile.d/00-locale.sh (runs on every -lc login shell):
     *       "Generating locales..."  /  "  en_US.UTF-8... done"  /  "Generation complete."
     *   - Any blank lines left behind after stripping the above
     *
     * The stripped noise is silently logged under the "proot-startup" channel in AppOutputLog
     * (which is not displayed in the Output panel UI) so debugging sessions can still find it.
     */
    private fun stripProotNoise(raw: String): String {
        val noisePatterns = listOf(
            Regex("""^proot:.*"""),                                // proot: warning: can't sanitize...
            Regex("""^Generating locales\.\.\."""),                // locale-gen header
            Regex("""^\s{2}[a-zA-Z_\-]+\.UTF-8\.\.\.\s*done$"""),// "  en_US.UTF-8... done"
            Regex("""^Generation complete\.$"""),                  // locale-gen footer
            // P32: [Agent] profile banner text from McpShellProfile.kt — same root cause
            // as the LSP initialize corruption. These echo statements print to stdout
            // during profile sourcing. Shouldn't appear now (bash -c with redirected
            // sourcing), but kept as a safety net in case any path still uses -lc.
            Regex("""^\[Agent\].*"""),                             // "[Agent] 30 tools ready..."
            Regex("""^\[setup\].*"""),                             // "[setup] Installing git..."
        )
        val lines = raw.lines()
        val noiseLines = lines.filter { line -> noisePatterns.any { it.containsMatchIn(line) } }
        val cleanLines = lines.filter { line -> noisePatterns.none { it.containsMatchIn(line) } }
        if (noiseLines.isNotEmpty()) {
            // Keep noise available internally for debugging — hidden from Output panel UI
            com.codespace.ide.diagnostics.AppOutputLog.logInternal(
                noiseLines.joinToString("\n"), "proot-startup"
            )
        }
        return cleanLines.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }.joinToString("\n")
    }

    /**
     * TP03 (P3a): the ONE real executor — returns a typed ProotResult.
     * execOnce/execOnceWithProcess are thin legacy wrappers over this.
     *
     * @param maxLines output capture cap; when hit, [ProotResult.truncated] is
     *        true (the legacy executors keep the old 2000 default; typed
     *        callers like BuildRunner raise it so status markers survive).
     * @param onLine optional live per-line callback — fires for EVERY line
     *        (even past the capture cap) so a UI can stream while running.
     * @param onProcess fires right after Process.start(), before output is
     *        read — lets the caller store the Process for cancellation.
     */
    /** TP11 (2026-09-26): POSIX single-quote escaping — safe for any user-controlled
     *  path fragment interpolated into a shell command string. */
    private fun shQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun execTyped(
        context: Context,
        command: String,
        workdir: String? = null,
        timeoutSeconds: Long = 60,
        logToOutput: Boolean = false,
        maxLines: Int = 2000,
        logTag: String = "proot",
        onLine: ((String) -> Unit)? = null,
        onProcess: ((Process) -> Unit)? = null,
        rootfsOverride: File? = null,
        // BATCH6-P3 (advisor D1): inactivity watchdog — kill the process when it
        // produced NO output for this many seconds (a stalled download/apt on
        // flaky mobile data), instead of letting it run silently to the hard cap.
        // null (default) = OFF: every existing caller keeps the exact behavior.
        inactivityTimeoutSeconds: Long? = null,
    ): ProotResult {
        val (proot, baseArgs, envVars) = launchArgs(context, rootfsOverride = rootfsOverride)
        // Drop fd/1 and fd/2 binds (same fix as the interactive terminal):
        // binding guest /dev/stdout|stderr to the JVM's unredirected pipes
        // produces "can't sanitize binding" warnings and breaks 2>/dev/null.
        val filteredArgs = baseArgs.filter {
            it != "--bind=/proc/self/fd/1:/dev/stdout" &&
            it != "--bind=/proc/self/fd/2:/dev/stderr"
        }
        val headArgs = filteredArgs.dropLast(2).toTypedArray()
        // TP11 (2026-09-26): single-quote escaped — the workdir is user-controlled
        // (project paths) and was interpolated inside double quotes, so a path
        // containing $() or backticks executed command substitution in the shell.
        val cd = if (workdir != null) "[ -d ${shQuote(workdir)} ] && cd ${shQuote(workdir)}; " else ""
        // P32: bash -c (non-login) with profile sourcing redirected to /dev/null —
        // prevents [Agent] banner text from polluting stdout.
        val shellCommand = "source /etc/profile >/dev/null 2>&1; source ~/.bashrc >/dev/null 2>&1; $cd$command"
        val fullCommand = arrayOf(*headArgs, "/bin/bash", "-c", shellCommand)
        return try {
            val pb = ProcessBuilder(proot, *processArgv(proot, fullCommand))
            pb.redirectErrorStream(true)
            // /dev/null stdin: proot must not inherit the JVM's live stdin —
            // it produces sanitize warnings and lets guest processes stall.
            pb.redirectInput(java.io.File("/dev/null"))
            val envMap = pb.environment()
            envVars.forEach { kv ->
                val idx = kv.indexOf('=')
                if (idx > 0) envMap[kv.substring(0, idx)] = kv.substring(idx + 1)
            }
            val startedAtMs = System.currentTimeMillis()
            val process = pb.start()
            onProcess?.invoke(process)

            // BATCH6-P3: inactivity bookkeeping — every output line refreshes the
            // clock; a monitor thread kills the process when it goes silent past
            // the caller's inactivity budget.
            val lastOutputAtMs = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
            val inactivityKilled = java.util.concurrent.atomic.AtomicBoolean(false)
            val inactSec = inactivityTimeoutSeconds

            // ── Concurrent stdout drain (CRITICAL — fixes pipe-buffer deadlock) ──────
            // waitFor() before draining deadlocks once the child exceeds the OS pipe
            // buffer (~64 KB): child blocks on write, we block on waitFor. Drain on a
            // background thread concurrently with waitFor().
            val outputLines = java.util.Collections.synchronizedList(mutableListOf<String>())
            var truncated = false
            val readerThread = Thread {
                try {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        lastOutputAtMs.set(System.currentTimeMillis())
                        if (outputLines.size < maxLines) outputLines.add(line) else truncated = true
                        // Live stream to typed callers (BuildRunner's output panel).
                        onLine?.invoke(line)
                        // Stream to Output tab ONLY for explicit calls (logToOutput=true);
                        // git/blame/check/status calls must NOT flood the Output tab.
                        if (logToOutput) com.codespace.ide.diagnostics.AppOutputLog.log(line, logTag)
                    }
                } catch (_: Exception) { /* stream closed on process exit */ }
            }
            readerThread.isDaemon = true
            readerThread.start()
            val monitorThread = if (inactSec != null) Thread {
                while (process.isAlive) {
                    try {
                        Thread.sleep(500)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                    if (System.currentTimeMillis() - lastOutputAtMs.get() > inactSec * 1000L) {
                        inactivityKilled.set(true)
                        process.destroyForcibly()
                        return@Thread
                    }
                }
            } else null
            monitorThread?.apply { isDaemon = true; start() }

            // B1 (2026-12-19, owner: "instead of closing the right process ... he tried killing the
            // terminal's process"). A cap of 0 means NO cap, which is what the agent's own command
            // path asks for: VS Code has no default command timeout and never kills a command for
            // taking long. Every existing caller passes a real number, so nothing else changes.
            val finished = if (timeoutSeconds <= 0L) {
                process.waitFor()
                true
            } else {
                process.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
            }
            readerThread.join(2000)  // let reader flush last lines (max 2s)
            monitorThread?.join(1000)
            if (!finished || inactivityKilled.get()) {
                if (inactivityKilled.get()) {
                    com.codespace.ide.diagnostics.AppOutputLog.log(
                        "[" + logTag + "] process killed: no output for " + inactSec + "s — " + command.take(120), logTag)
                }
                // B2: a timeout used to return stdout = "", so a command that had already printed
                // the error was reported as if it had said nothing. Whatever it printed is kept.
                val partial = stripProotNoise(outputLines.joinToString("\n"))
                process.destroyForcibly()
                return ProotResult(stdout = partial, exitCode = null, timedOut = true,
                    truncated = truncated, launchError = null,
                    durationMs = System.currentTimeMillis() - startedAtMs)
            }
            val output = stripProotNoise(outputLines.joinToString("\n"))
            val exit = process.exitValue()
            ProotResult(stdout = output, exitCode = exit, timedOut = false,
                truncated = truncated, launchError = null,
                durationMs = System.currentTimeMillis() - startedAtMs)
        } catch (e: Exception) {
            ProotResult(stdout = "", exitCode = null, timedOut = false,
                truncated = false, launchError = e.message)
        }
    }

    /**
     * Legacy String executor — byte-identical rendering of the pre-TP03
     * contract for the ~44 call sites that still expect a String.
     * Delegates to [execTyped].
     */
    fun execOnce(context: Context, command: String, workdir: String? = null, timeoutSeconds: Long = 60, logToOutput: Boolean = false, inactivityTimeoutSeconds: Long? = null): String {
        val r = execTyped(context, command, workdir, timeoutSeconds, logToOutput,
            maxLines = 2000, logTag = "lsp-install", inactivityTimeoutSeconds = inactivityTimeoutSeconds)
        return renderResult(command, r, timeoutSeconds)
    }

    /**
     * B3 (2026-12-19): ONE rendering of a finished command, so every path - the legacy String
     * callers and the agent's background runs - says the same thing about the same facts.
     *
     * A timeout keeps the output it had already produced, because "Timed out after 60s" with no
     * output is what made a failing build look like a silent hang.
     */
    fun renderResult(command: String, r: ProotResult, timeoutSeconds: Long): String =
        CommandReport.render(command, r, timeoutSeconds)

    /**
     * P25-3 legacy variant that exposes the underlying Process for cancellation.
     * Same String contract as before; delegates to [execTyped].
     */
    fun execOnceWithProcess(
        context: Context,
        command: String,
        workdir: String? = null,
        timeoutSeconds: Long = 60,
        logToOutput: Boolean = false,
        onProcess: (Process) -> Unit = {},
    ): String {
        val r = execTyped(context, command, workdir, timeoutSeconds, logToOutput,
            maxLines = 2000, logTag = "pkg-install", onProcess = onProcess)
        return when {
            r.launchError != null -> "Error: ${r.launchError}"
            // 2026-12-22 (owner, terminal parity): Codex never throws away what a command already
            // printed. This legacy path said "Timed out" and dropped it, which is what made a
            // failing build look like a silent hang.
            r.timedOut -> "Timed out after ${timeoutSeconds}s" +
                if (r.stdout.isBlank()) "" else "\n" + r.stdout.trim()
            r.exitCode == 0 -> r.stdout.trim().ifBlank { "(done)" }
            else -> "Exit code ${r.exitCode}\n${r.stdout.trim()}"
        }
    }

    // ── F6-c (2026-10-03): jdap — JVM DAP driver + java-debug-core jars ──────

    /** jdap jars shipped in assets/jdap (kept in sync with provisionJdap). */
    private val jdapJars = listOf(
        "com.microsoft.java.debug.core-0.53.1.jar",
        "gson-2.8.9.jar",
        "commons-io-2.14.0.jar",
        "commons-lang3-3.6.jar",
        "rxjava-2.2.21.jar",
        "reactive-streams-1.0.4.jar",
    )

    /**
     * Copy the jdap bundle (assets/jdap, ~4MB) into the rootfs: driver +
     * com.microsoft.java.debug.core-0.53.1 + runtime deps at /opt/jdap,
     * launcher at /usr/local/bin/jdap. Called from install()'s bake step;
     * idempotent, so ensureJdap() can call it again for already-installed
     * rootfs (version-marker refresh).
     */
    fun provisionJdap(ctx: Context, rootfs: File = rootfsDir(ctx)) {
        jdapJars.forEach { copyJdapAsset(ctx, rootfs, "jars/$it", "opt/jdap/jars/$it", exec = false) }
        copyJdapAsset(ctx, rootfs, "DapDriver.jar", "opt/jdap/DapDriver.jar", exec = false)
        copyJdapAsset(ctx, rootfs, "DapDriver.java", "opt/jdap/DapDriver.java", exec = false)
        copyJdapAsset(ctx, rootfs, "SourceProvider.java", "opt/jdap/SourceProvider.java", exec = false)
        copyJdapAsset(ctx, rootfs, "EvalEngine.java", "opt/jdap/EvalEngine.java", exec = false)
        copyJdapAsset(ctx, rootfs, "JdapEvalHost.java", "opt/jdap/JdapEvalHost.java", exec = false)
        copyJdapAsset(ctx, rootfs, "jdap-evalhost.jar", "opt/jdap/jdap-evalhost.jar", exec = false)
        copyJdapAsset(ctx, rootfs, "jdap_eval_test.py", "opt/jdap/jdap_eval_test.py", exec = false)
        copyJdapAsset(ctx, rootfs, "Hello.java", "opt/jdap/Hello.java", exec = false)
        copyJdapAsset(ctx, rootfs, "VERSION", "opt/jdap/VERSION", exec = false)
        copyJdapAsset(ctx, rootfs, "jdap.sh", "usr/local/bin/jdap", exec = true)
        Log.i(TAG, "jdap bundle provisioned (6 jars + driver + sources + evalhost + launcher)")
    }

    /**
     * Idempotent provisioning for an EXISTING rootfs (app update over an old
     * install, bundle version bump). Called by JvmDAPAdapter before spawning a
     * session — no rootfs → no-op, never blocks.
     */
    fun ensureJdap(ctx: Context) {
        val rootfs = rootfsDir(ctx)
        if (!File(rootfs, "usr/bin/bash").exists()) return // no rootfs installed yet
        if (jdapUpToDate(ctx, rootfs)) return
        runCatching { provisionJdap(ctx, rootfs) }
            .onFailure { Log.w(TAG, "ensureJdap: ${it.message}") }
    }

    /**
     * Version-marker check (not presence-only): refreshes when the shipped
     * bundle VERSION differs from the one on disk, when the marker is missing
     * (pre-version install), or when a core artifact is absent. All copies are
     * idempotent overwrites. (Ported from ubuntu-proot-test F6-b.)
     */
    // SELF-HEAL (2026-10-03, owner-approved): every file provisionJdap copies —
    // jdapUpToDate previously verified only 2 of 12; a half-deleted /opt/jdap
    // (e.g. manual cleanup or a failed copy) passed the check and every JVM debug
    // launch then failed with "reinstall the app" instead of repairing.
    private val jdapDestPaths = listOf(
        "opt/jdap/jars/com.microsoft.java.debug.core-0.53.1.jar",
        "opt/jdap/jars/gson-2.8.9.jar", "opt/jdap/jars/commons-io-2.14.0.jar",
        "opt/jdap/jars/commons-lang3-3.6.jar", "opt/jdap/jars/rxjava-2.2.21.jar",
        "opt/jdap/jars/reactive-streams-1.0.4.jar",
        "opt/jdap/DapDriver.jar", "opt/jdap/DapDriver.java", "opt/jdap/SourceProvider.java",
        "opt/jdap/EvalEngine.java", "opt/jdap/JdapEvalHost.java", "opt/jdap/jdap-evalhost.jar",
        "opt/jdap/jdap_eval_test.py", "opt/jdap/Hello.java", "opt/jdap/VERSION",
        "usr/local/bin/jdap",
    )

    private fun jdapUpToDate(ctx: Context, rootfs: File): Boolean {
        if (jdapDestPaths.any { !File(rootfs, it).exists() }) return false
        val shipped = runCatching {
            ctx.assets.open("jdap/VERSION").bufferedReader().use { it.readText().trim() }
        }.getOrNull() ?: return true // no version asset shipped: fall back to presence
        val installed = runCatching {
            File(rootfs, "opt/jdap/VERSION").readText().trim()
        }.getOrNull() ?: "" // missing VERSION = pre-version install -> refresh
        return shipped == installed
    }

    // ── JS-DEBUG-VENDOR (2026-10-03): @vscode/js-debug is NOT published on npm ──
    // (404: '@vscode/js-debug@*' is not in this registry — confirmed live on-device
    // twice). Microsoft ships the standalone DAP server only as a GitHub release
    // tarball (js-debug-dap-v1.140.0.tar.gz, 1.2MB, entry src/dapDebugServer.js).
    // Vendored APK-asset side like jdap: assets/js-debug → /opt, extracted
    // GUEST-side by tar (guest symlink creation is safe under proot; the
    // signal-31 symlinkat block only hit host-side extraction), then launched
    // with `node dapDebugServer.js <port>` — node itself still comes from the
    // apt stages, which is why installJsDebug keeps stages 1-2.

    /** Name of the vendored js-debug tarball inside assets/js-debug (keep in sync). */
    private const val JS_DEBUG_TARBALL = "js-debug-dap-v1.140.0.tar.gz"
    /** Staged into the rootfs under a FIXED name — the APK-side name varies with
     *  AGP's .gz decompression, the staged name must not. */
    private const val STAGED_TARBALL = "js-debug-bundle.tar"

    /**
     * Copy the vendored js-debug bundle (assets/js-debug, ~1.2MB) into the
     * rootfs at opt/jsdebug-bundle/ for guest-side extraction. Called from
     * install()'s bake step; idempotent, so ensureJsDebug() can call it again
     * for already-installed rootfs (version-marker refresh).
     */
    fun provisionJsDebug(ctx: Context, rootfs: File = rootfsDir(ctx)) {
        // JS-DEBUG-DIAG (2026-10-03, owner-directed): stage failures were invisible
        // (only Logcat) — the Output tab saw a bare "extraction did not yield" with
        // no cause. Staging now reports bytes-or-throwable to the debug channel.
        try {
            // PACKAGING TRUTH (verified in the built APK 2026-10-03, byte-exact):
            // AGP DECOMPRESSES .gz assets during packaging and strips the extension —
            // the APK contains "js-debug-dap-v1.140.0.tar" (plain tar, 2,621,440 bytes),
            // so assets.open("<name>.tar.gz") throws FileNotFoundException. Probe BOTH
            // names and magic-sniff at extraction time — the code works no matter
            // which form the packager produces.
            File(rootfs, "opt/jsdebug-bundle").mkdirs()
            val staged = File(rootfs, "opt/jsdebug-bundle/$STAGED_TARBALL")
            val gzStream = try {
                ctx.assets.open("js-debug/$JS_DEBUG_TARBALL")
            } catch (_: java.io.FileNotFoundException) {
                null
            }
            val plainStream = gzStream ?: try {
                ctx.assets.open("js-debug/${JS_DEBUG_TARBALL.removeSuffix(".gz")}")
            } catch (_: java.io.FileNotFoundException) {
                null
            }
            if (plainStream == null) {
                AppOutputLog.log("[JS-DEBUG] STAGING FAILED: neither js-debug/$JS_DEBUG_TARBALL nor the .tar form exists in this APK's assets - the asset is missing from the build itself.", "debug")
                throw java.io.FileNotFoundException("js-debug tarball missing from APK assets (both names)")
            }
            plainStream.use { inp ->
                staged.outputStream().use { out ->
                    val n = inp.copyTo(out)
                    AppOutputLog.log("[JS-DEBUG] staged tarball into rootfs: $n bytes -> opt/jsdebug-bundle/$STAGED_TARBALL (name in APK: ${if (gzStream != null) "tar.gz" else "tar — AGP-decompressed"})", "debug")
                }
            }
            ctx.assets.open("js-debug/VERSION").use { inp ->
                File(rootfs, "opt/js-debug").mkdirs()
                File(rootfs, "opt/js-debug/VERSION").outputStream().use { out -> inp.copyTo(out) }
            }
        } catch (t: Throwable) {
            AppOutputLog.log("[JS-DEBUG] STAGING FAILED: " + t.javaClass.simpleName + ": " + t.message, "debug")
            throw t
        }
        Log.i(TAG, "js-debug bundle staged at /opt/jsdebug-bundle (extraction at first use)")
    }

    /**
     * Idempotent provisioning + extraction for an EXISTING rootfs. Refreshes
     * the staged tarball when the shipped VERSION differs from the one on
     * disk, and (re)extracts /opt/js-debug when the entry point is missing or
     * the marker changed. Called by NodeDAPAdapter before use — no rootfs →
     * no-op, never blocks.
     */
    /**
     * JS-DEBUG-DIAG (2026-10-03, owner-directed): returns a diagnostic string so
     * callers can report the REAL failure. Extraction order: (1) HOST-side toybox
     * tar directly into the rootfs tree — deterministic, no proot/guest-tar in the
     * loop (the vendored tarball contains ZERO symlinks, verified, so host-side
     * extraction is safe — the symlink-deferral machinery is not needed here).
     * (2) guest-side tar fallback. Every step's outcome lands in the debug channel.
     */
    fun ensureJsDebug(ctx: Context): String {
        val rootfs = rootfsDir(ctx)
        if (!File(rootfs, "usr/bin/bash").exists()) return "no rootfs installed yet" // no rootfs yet
        if (jsDebugUpToDate(ctx, rootfs)) return "up-to-date"
        var diag = "unknown"
        try { provisionJsDebug(ctx, rootfs) } catch (t: Throwable) { return "provision failed: ${t.message}" }
        val tarball = File(rootfs, "opt/jsdebug-bundle/$STAGED_TARBALL")
        if (!tarball.exists()) return "staged tarball missing at ${tarball.path}"
        // Pure-JVM host-side extraction via commons-compress (already a dependency
        // here for the rootfs bootstrap) — no toybox/guest-tar assumption at all.
        AppOutputLog.log("[JS-DEBUG] extracting HOST-side (commons-compress) into rootfs/opt …", "debug")
        try {
            var files = 0; var skipped = 0
            // Magic-sniff: the staged file may be gzip (source .tar.gz form) or a
            // PLAIN tar (AGP already decompressed the .gz during packaging — verified).
            val pb = java.io.PushbackInputStream(tarball.inputStream().buffered(), 2)
            val magic = ByteArray(2)
            val mRead = runCatching { pb.read(magic) }.getOrDefault(0)
            if (mRead == 2) pb.unread(magic)
            val isGz = magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte()
            AppOutputLog.log("[JS-DEBUG] staged bundle format: ${if (isGz) "gzip" else "plain tar"}", "debug")
            val inStream = if (isGz) java.util.zip.GZIPInputStream(pb) else pb
            org.apache.commons.compress.archivers.tar.TarArchiveInputStream(inStream).use { tar ->
                    var e = tar.nextTarEntry
                    while (e != null) {
                        val dest = File(rootfs, "opt/" + e.name)
                        if (e.isDirectory) {
                            dest.mkdirs()
                        } else if (e.isLink || e.isSymbolicLink) {
                            skipped++ // none in this tarball (verified); count anyway
                        } else {
                            dest.parentFile?.mkdirs()
                            dest.outputStream().use { out -> tar.copyTo(out) }
                            dest.setReadable(true, false)
                            files++
                        }
                        e = tar.nextTarEntry
                    }
            }
            if (File(rootfs, "opt/js-debug/src/dapDebugServer.js").exists()) {
                AppOutputLog.log("[JS-DEBUG] host-side extraction OK ($files files, $skipped symlink entries skipped).", "debug")
                return "host-extract ok ($files files)"
            }
            diag = "host-extract wrote $files files but entry point absent"
            AppOutputLog.log("[JS-DEBUG] host-side extraction: $diag", "debug")
        } catch (t: Throwable) {
            diag = "host-extract threw: ${t.javaClass.simpleName}: ${t.message}"
            AppOutputLog.log("[JS-DEBUG] host-side extraction threw: $diag", "debug")
        }
        // Guest-side fallback (the previous primary). Output is now LOGGED, not swallowed.
        val guestOut = execOnce(ctx,
            "mkdir -p /opt && tar -xf /opt/jsdebug-bundle/$STAGED_TARBALL -C /opt/ 2>&1 | tail -3; " +
            "test -f /opt/js-debug/src/dapDebugServer.js && echo JS_DEBUG_EXTRACTED",
            timeoutSeconds = 60)
        AppOutputLog.log("[JS-DEBUG] guest-side extraction output: " + guestOut.trim().take(300), "debug")
        if (File(rootfs, "opt/js-debug/src/dapDebugServer.js").exists()) return "guest-extract ok"
        return "extraction failed — diag: $diag; guest: ${guestOut.trim().take(200)}"
    }

    /** Version-marker check: refreshes when the shipped VERSION differs, the
     *  marker is missing (pre-version install), or the entry point is absent. */
    private fun jsDebugUpToDate(ctx: Context, rootfs: File): Boolean {
        if (!File(rootfs, "opt/jsdebug-bundle/$STAGED_TARBALL").exists()) return false
        if (!File(rootfs, "opt/js-debug/src/dapDebugServer.js").exists()) return false
        val shipped = runCatching {
            ctx.assets.open("js-debug/VERSION").bufferedReader().use { it.readText().trim() }
        }.getOrNull() ?: return true // no version asset shipped: fall back to presence
        val installed = runCatching {
            File(rootfs, "opt/js-debug/VERSION").readText().trim()
        }.getOrNull() ?: "" // missing VERSION = pre-version install -> refresh
        return shipped == installed
    }

    /** Reads one file from assets/jdap/ into the rootfs (mkdir + perms). */
    private fun copyJdapAsset(ctx: Context, rootfs: File, assetName: String, destRel: String, exec: Boolean = false) {
        val dest = File(rootfs, destRel)
        dest.parentFile?.mkdirs()
        ctx.assets.open("jdap/$assetName").use { inp ->
            dest.outputStream().use { out -> inp.copyTo(out) }
        }
        dest.setReadable(true, false)
        if (exec) dest.setExecutable(true, false)
    }

}
