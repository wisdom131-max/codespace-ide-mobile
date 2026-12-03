package com.codespace.ide.chat

import java.io.File
import com.codespace.ide.util.CanonicalPaths
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * R6-PENDING-EDITS: per-session staging buffer for AGENT-mode `write_file`.
 *
 * The agent's file edits NEVER touch disk directly — `write_file` stages into
 * this store (UNGATED at every permission level: content that cannot reach
 * disk does not need an approval gate; run_command keeps its level gating).
 * Only the user-initiated Apply writes to disk. Reads overlay staged content
 * so the model keeps iterating on its own edits (read-through overlay).
 *
 * Locked decisions (R6_PREPLAN.md v2, 2026-09-12):
 *  1. Staging ungated at all levels.
 *  2. ONE SnapshotUndoManager entry per apply (VS Code SingleModelEditStackElement
 *     precedent) + checkpoint restore for disk-level undo.
 *  3. Buffer-centric, dialog-free when the file is open. Drift check applies
 *     ONLY to disk-staged entries (§4.5 acknowledged divergence from VS Code).
 *  4. Per-session in-memory buffer; loss on session close/kill is BY DESIGN.
 *  5. 1MB checkpoint cap + diff budget (~2M LCS cells) on the review UI.
 *
 * FAIL-CLOSED DRIFT RULE (owner-mandated): if the drift verification itself
 * errors or cannot determine whether disk changed (unreadable file, IO error,
 * ambiguous state), the apply is BLOCKED and surfaced for a manual decision —
 * it NEVER falls through to a silent write. Only two outcomes can proceed:
 * verified-no-drift and verified-drift (which shows the conflict UI).
 */
object PendingChangesStore {

    enum class Status { PENDING, DRIFT, BLOCKED }

    data class PendingChange(
        val path: String,
        val newContent: String,
        val baseContent: String,
        val baseWasOpenBuffer: Boolean,
        val baseDiskExisted: Boolean,
        val stagedAt: Long,
        val sessionId: String,
        val status: Status = Status.PENDING,
        val statusNote: String = "",
        /**
         * OWNER REQUEST (2026-12-03): "approval cards that carry a sentence naming the change".
         *
         * The card used to say only that a file had a proposal. This is one written line, built when
         * the change is staged, saying what will happen to which file and how much of it moves. It
         * is derived from the two contents already held here, so it cannot disagree with them.
         */
        val summary: String = "",
    ) {
        val isNewFile: Boolean get() = !baseDiskExisted
    }

    /** Result of an apply attempt — the card renders each variant. */
    sealed interface ApplyOutcome {
        data class Applied(val path: String, val checkpointFile: String?) : ApplyOutcome
        data class Drift(val path: String, val currentDiskContent: String) : ApplyOutcome
        data class Blocked(val path: String, val reason: String) : ApplyOutcome
        data class NotFound(val path: String) : ApplyOutcome
        data class Failed(val path: String, val message: String) : ApplyOutcome
    }

    // ── Session scope (set by the chat panel; staging is a no-op without one) ──
    @Volatile var activeSessionId: String? = null
    @Volatile var activeProjectRoot: String? = null

    @Volatile private var appContext: android.content.Context? = null

    /**
     * Item 17b fix 1 (2026-10-31): proposals were keyed by PATH ALONE, so two sessions that
     * staged the SAME file overwrote each other and one session's work silently became the
     * other's. The key is now (session, canonical path), which is what the review card has
     * always displayed: a proposal belongs to the session that made it.
     */
    private fun keyOf(session: String?, path: String): String =
        (session ?: "default") + "|" + CanonicalPaths.canonicalKey(path)

    private fun entriesFor(path: String): List<PendingChange> {
        val canonical = CanonicalPaths.canonicalKey(path)
        return pending.values.filter { CanonicalPaths.canonicalKey(it.path) == canonical }
    }

    /** Active session's entry for a path, else the most recently staged one. */
    private fun entryFor(path: String): PendingChange? {
        val all = entriesFor(path)
        if (all.isEmpty()) return null
        val active = activeSessionId
        return all.firstOrNull { it.sessionId == active } ?: all.maxByOrNull { it.stagedAt }
    }

    private fun removeAllFor(path: String) {
        val canonical = CanonicalPaths.canonicalKey(path)
        pending.entries.removeAll { CanonicalPaths.canonicalKey(it.value.path) == canonical }
    }

    /**
     * Bind the store to a project: set the scope AND reload whatever survived the last run.
     * Fix 2 (2026-10-31): proposals lived only in memory, so a restart lost every staged
     * edit and "attribution survives restart" could not be true.
     */
    fun activate(context: android.content.Context, projectRoot: String?) {
        appContext = context.applicationContext
        activeProjectRoot = projectRoot
        loadFrom(pendingDir(context), projectRoot)
    }

    private fun pendingDir(context: android.content.Context): File =
        File(File(context.applicationContext.filesDir, "chat"), "pending")

    private fun persistNow() {
        val ctx = appContext ?: return
        val root = activeProjectRoot ?: return
        saveTo(pendingDir(ctx), root)
    }

    /** Root tag used for the file name, so two projects never share a proposal file. */
    private fun rootTag(root: String): String =
        Integer.toHexString(root.hashCode()) + "-" + root.substringAfterLast('/').take(24)
            .replace(Regex("[^A-Za-z0-9._-]"), "_")

    /** Hard cap: proposals carry full file bodies, so a runaway session must not fill the disk. */
    private const val PERSIST_CAP_BYTES = 2 * 1024 * 1024

    fun saveTo(dir: File, projectRoot: String?) {
        val root = projectRoot ?: return
        val target = File(dir, rootTag(root) + ".json")
        val snapshot = synchronized(pending) { pending.values.toList() }
        if (snapshot.isEmpty()) {
            target.delete()
            return
        }
        val arr = org.json.JSONArray()
        for (e in snapshot) {
            val o = org.json.JSONObject()
            o.put("sessionId", e.sessionId)
            o.put("path", e.path)
            o.put("newContent", e.newContent)
            o.put("baseContent", e.baseContent)
            o.put("baseWasOpenBuffer", e.baseWasOpenBuffer)
            o.put("baseDiskExisted", e.baseDiskExisted)
            o.put("stagedAt", e.stagedAt)
            o.put("status", e.status.name)
            o.put("statusNote", e.statusNote)
            arr.put(o)
        }
        val text = arr.toString()
        if (text.toByteArray(Charsets.UTF_8).size > PERSIST_CAP_BYTES) {
            // Refusing to write a truncated proposal beats writing one that would apply
            // half a file: the review card would show content that is not what lands.
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "[chat] pending proposals too large to persist (" + text.length + " chars); kept in memory only",
                "chat",
            )
            return
        }
        try {
            dir.mkdirs()
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        } catch (t: Throwable) {
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "[chat] could not persist pending proposals: " + (t.message ?: "error"), "chat")
        }
    }

    fun loadFrom(dir: File, projectRoot: String?) {
        val root = projectRoot ?: return
        val source = File(dir, rootTag(root) + ".json")
        if (!source.exists()) return
        val text = try { source.readText() } catch (_: Throwable) { return }
        val restored: List<PendingChange> = try {
            val arr = org.json.JSONArray(text)
            val out = ArrayList<PendingChange>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("path")
                if (path.isBlank()) continue
                out.add(
                    PendingChange(
                        path = path,
                        newContent = o.optString("newContent"),
                        baseContent = o.optString("baseContent"),
                        baseWasOpenBuffer = o.optBoolean("baseWasOpenBuffer"),
                        baseDiskExisted = o.optBoolean("baseDiskExisted"),
                        stagedAt = o.optLong("stagedAt"),
                        sessionId = o.optString("sessionId").ifBlank { "default" },
                        status = runCatching { Status.valueOf(o.optString("status")) }
                            .getOrDefault(Status.PENDING),
                        statusNote = o.optString("statusNote"),
                    )
                )
            }
            out
        } catch (_: Throwable) {
            // A damaged proposal file is dropped whole rather than half-read: applying an
            // entry whose base we cannot trust is worse than re-staging the edit.
            com.codespace.ide.diagnostics.AppOutputLog.log(
                "[chat] pending proposals unreadable; starting with none", "chat")
            return
        }
        if (restored.isEmpty()) return
        synchronized(pending) {
            for (e in restored) pending[keyOf(e.sessionId, e.path)] = e
        }
        bumpRevision()
    }

    /** Bumped on every store mutation — the panel reads it in composition. */
    val revision = androidx.compose.runtime.mutableStateOf(0)

    /**
     * Bumped after every apply batch / checkpoint restore — EditorPane observes
     * it to refresh open tabs of applied paths (content-param change drives the
     * existing externalContentSync cursor-mapped replacement path).
     */
    val appliedTick = androidx.compose.runtime.mutableStateOf(0)

    /**
     * Paths whose NEXT content-param sync must push ONE undo snapshot (decision #2).
     * CodeEditor consumes via consumeUndoGate() in its content LaunchedEffect.
     */
    private val undoGatePaths = mutableSetOf<String>()

    /** (path, checkpointFile) of the most recent apply batch — one-tap restore. */
    val lastApplied = androidx.compose.runtime.mutableStateOf<List<Pair<String, String?>>>(emptyList())
    // G02 (P4b): RESTORED-paths channel. undoLastApply() sets lastApplied to the
    // FAILED pairs only (retry semantics), and bumpExternalRestore() never touched
    // lastApplied at all — both ticked appliedTick, so EditorPane's refresh loop
    // filtered on lastAppliedPaths() and the SUCCESSFULLY restored files never
    // refreshed; open tabs kept stale buffers over restored disk content.
    val restoredTick = androidx.compose.runtime.mutableStateOf(0)
    val restoredPaths = androidx.compose.runtime.mutableStateOf<List<String>>(emptyList())

    private val pending = linkedMapOf<String, PendingChange>()

    // ── Staging (called from the agentic tool loop, IO thread) ──────────────

    /**
     * Stage a write_file proposal. Base = the open editor buffer when the file
     * is open (decision #3 buffer-centric), else current disk content.
     * Returns the tool result string for the model.
     */
    fun stage(rawPath: String, newContent: String, context: android.content.Context, projectRoot: String? = activeProjectRoot): String {
        val path = com.codespace.ide.agent.ToolPathResolver.resolve(context, rawPath, projectRoot)
        // GATE 1 (2026-11-15): the proposal is checked when it is STAGED, not only when it is
        // applied. Dispatch containment never ran for it, so an Edit-mode call could stage a
        // path outside the project and Apply would have written it.
        if (!com.codespace.ide.agent.WriteBoundary.insideProject(projectRoot, path)) {
            val refusal = com.codespace.ide.agent.WriteBoundary.proposalRefusal(path, projectRoot ?: "")
            com.codespace.ide.diagnostics.AppOutputLog.log("[chat] Stage REFUSED (outside project): " + path, "chat")
            return refusal
        }
        val session = activeSessionId ?: "default"
        val diskExisted = File(path).exists()
        val (base, wasOpen) = try {
            val buf = com.codespace.ide.editor.EditorBufferStore.contentOf(path)
            if (buf != null) buf to true
            else (if (File(path).exists()) File(path).readText() else "") to false
        } catch (_: Exception) {
            // Unreadable base: stage with a note rather than failing — the
            // apply-time drift check will still fail closed before any write.
            "" to false
        }
        synchronized(pending) {
            pending[keyOf(session, path)] = PendingChange(
                path = path,
                newContent = newContent,
                baseContent = base,
                baseWasOpenBuffer = wasOpen,
                baseDiskExisted = diskExisted,
                stagedAt = System.currentTimeMillis(),
                sessionId = session,
                summary = describeChange(path, base, newContent, diskExisted, projectRoot),
            )
        }
        bumpRevision()
        persistNow()
        // FsNotify probe (item 9): the STAGED path in the log answers the
        // path-dialect fork directly — project root vs rootfs guest landing.
        com.codespace.ide.diagnostics.AppOutputLog.log("[FsNotify] STAGED (not on disk — Apply required): " + path, "terminal")
        // V0-GATE FIX (2026-10-05): the AI write pipeline was INVISIBLE in the
        // chat channel — a failed Apply left no log trace anywhere (only the
        // success path ever logged). The chat channel now records every stage
        // and every Apply outcome so a broken send/stage/apply chain is
        // diagnosable end to end from one export.
        com.codespace.ide.diagnostics.AppOutputLog.log(
            "[chat] write_file STAGED by AI: path=" + path + " raw=" + rawPath +
            " (" + newContent.length + " chars, session=" + session + ")", "chat")
        return "staged: $path (${newContent.length} chars, pending review — the user must Apply before it reaches disk; later reads of this file return your staged version)"
    }

    /**
     * The written sentence a person reads before approving. Counts are real line counts from the two
     * contents, and the path is shown relative to the project so it is recognisable rather than
     * absolute. Nothing is guessed: an unchanged file says so.
     */
    fun describeChange(
        path: String,
        base: String,
        newContent: String,
        existed: Boolean,
        projectRoot: String?,
    ): String {
        val shown = projectRoot?.takeIf { it.isNotBlank() }
            ?.let { root -> path.removePrefix(root.trimEnd('/')).trimStart('/') }
            ?.takeIf { it.isNotBlank() && it != path } ?: File(path).name
        val before = base.lines().size
        val after = newContent.lines().size
        val delta = after - before
        val size = if (newContent.length < 1024) newContent.length.toString() + " chars"
                   else (newContent.length / 1024).toString() + " KB"
        return when {
            !existed -> "Create " + shown + " with " + after + " lines (" + size + ")."
            base == newContent -> "Rewrite " + shown + " with identical content; nothing would change."
            delta > 0 -> "Edit " + shown + ": " + before + " to " + after + " lines, " + delta + " added."
            delta < 0 -> "Edit " + shown + ": " + before + " to " + after + " lines, " + (-delta) + " removed."
            else -> "Edit " + shown + ": " + after + " lines replaced in place."
        }
    }

    /** Read-through overlay: the staged version of a path, or null. */
    fun overlayFor(path: String): String? =
        synchronized(pending) { entryFor(path)?.newContent }

    /** True when the path has a staged entry (searchFiles overlay uses this). */
    fun hasPending(path: String): Boolean =
        synchronized(pending) { entriesFor(path).isNotEmpty() }

    fun pendingFor(sessionId: String): List<PendingChange> =
        synchronized(pending) { pending.values.filter { it.sessionId == sessionId } }

    fun pendingCount(sessionId: String): Int =
        synchronized(pending) { pending.values.count { it.sessionId == sessionId } }

    fun discard(rawPath: String) {
        val path = CanonicalPaths.canonicalKey(rawPath)
        synchronized(pending) { removeAllFor(path) }
        bumpRevision()
        persistNow()
    }

    fun discardAll(sessionId: String) {
        synchronized(pending) { pending.values.removeAll { it.sessionId == sessionId } }
        bumpRevision()
        persistNow()
    }

    // ── Apply (user-initiated, from the review card) ─────────────────────────

    /**
     * Apply one staged entry to disk. FAIL CLOSED: any error while verifying
     * or writing blocks the apply and returns Blocked/Failed — never a silent
     * partial write. Only verified-no-drift and verified-drift-conflict are
     * distinguishable states; everything indeterminate is Blocked.
     */
    fun apply(rawPath: String): ApplyOutcome {
        // V0-GATE FIX (2026-10-05): every Apply outcome — including the silent
        // failure paths — is now recorded in the chat channel. Previously only
        // the success path logged; a Blocked/Drift/Failed/NotFound Apply was
        // indistinguishable from "the user never tapped Apply".
        val outcome = applyInternal(rawPath)
        com.codespace.ide.diagnostics.AppOutputLog.log(
            "[chat] Apply outcome: " + describeOutcome(outcome) + " raw=" + rawPath, "chat")
        return outcome
    }

    /** V0-GATE FIX: one-line outcome summary for the chat channel. */
    private fun describeOutcome(o: ApplyOutcome): String = when (o) {
        is ApplyOutcome.Applied -> "APPLIED (on disk, checkpoint=" + (o.checkpointFile != null) + ") path=" + o.path
        is ApplyOutcome.Blocked -> "BLOCKED (" + o.reason + ") path=" + o.path
        is ApplyOutcome.Drift -> "DRIFT (disk changed since staging — disk content captured in entry) path=" + o.path
        is ApplyOutcome.NotFound -> "NOT_FOUND (no pending entry for this path) path=" + o.path
        is ApplyOutcome.Failed -> "FAILED (" + o.message + ") path=" + o.path
    }

    private fun applyInternal(rawPath: String): ApplyOutcome {
        val path = CanonicalPaths.canonicalKey(rawPath)
        val entry = synchronized(pending) { entryFor(path) } ?: return ApplyOutcome.NotFound(path)
        // GATE 1 (2026-11-15): checked AGAIN here, because the open project can change between
        // staging and Apply (or the entry can be restored from a different workspace). Fail closed.
        val root = activeProjectRoot
        if (!com.codespace.ide.agent.WriteBoundary.insideProject(root, path)) {
            return ApplyOutcome.Blocked(path, com.codespace.ide.agent.WriteBoundary.applyRefusal(path, root ?: ""))
        }
        return try {
            // ── Drift verification (disk-staged entries ONLY — decision #3) ──
            if (!entry.baseDiskExisted) {
                // Absent is the verified baseline for a NEW file, not a read error.
                if (File(path).exists()) {
                    val appeared = try { File(path).readText() } catch (e: Exception) {
                        markBlocked(path, "Could not verify newly appeared file: " + (e.message ?: "IO error"))
                        return ApplyOutcome.Blocked(path, e.message ?: "IO error")
                    }
                    markDrift(path, appeared)
                    return ApplyOutcome.Drift(path, appeared)
                }
            } else if (!entry.baseWasOpenBuffer) {
                val diskNow = try {
                    File(path).readText()
                } catch (e: Exception) {
                    // FAIL CLOSED: cannot verify -> block, surface, no write.
                    markBlocked(path, "Could not read the file on disk to verify changes (${e.message})")
                    return ApplyOutcome.Blocked(path, "Could not read the file on disk to verify changes: ${e.message}")
                }
                if (diskNow != entry.baseContent) {
                    markDrift(path, diskNow)
                    return ApplyOutcome.Drift(path, diskNow)
                }
            }
            // ── Checkpoint the pre-apply disk content (decision #5, 1MB cap) ──
            val checkpointFile = try { writeCheckpoint(path) } catch (_: Exception) { null }
            // ── Write to disk: temp file + atomic-ish rename ────────────────
            val target = File(path)
            target.parentFile?.mkdirs()
            val tmp = File(path + ".chatapply.tmp")
            try {
                tmp.writeText(entry.newContent)
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    return ApplyOutcome.Failed(path, "Could not replace the file on disk (rename failed)")
                }
            } catch (e: Exception) {
                tmp.delete()
                return ApplyOutcome.Failed(path, "Write failed: ${e.message}")
            }
            // ── Success bookkeeping ──────────────────────────────────────────
            // G07 (P4b): FileCache is lastModified-based; a rename within the same
            // mtime second could serve PRE-apply content to non-editor readers.
            // Invalidate explicitly on every verified disk write (both apply paths).
            com.codespace.ide.editor.FileCache.invalidate(path)
            synchronized(pending) { removeAllFor(path) }
            synchronized(undoGatePaths) { undoGatePaths.add(path) }
            lastApplied.value = lastApplied.value + (path to checkpointFile)
            appliedTick.value++
            bumpRevision()
            // REFRESH-FAMILY (2026-10-03): a verified disk write changed the
            // workspace — tell the Explorer's reactive channel (AI-created files
            // used to miss the tree re-scan entirely; debounced, so applyAll
            // still costs ONE re-scan).
            com.codespace.ide.util.FsChangeNotifier.notifyChanged()
            com.codespace.ide.diagnostics.AppOutputLog.log("[FsNotify] apply OK — on disk: " + path, "terminal")
            ApplyOutcome.Applied(path, checkpointFile)
        } catch (e: Exception) {
            // FAIL CLOSED catch-all: indeterminate state never writes silently.
            ApplyOutcome.Failed(path, "Apply blocked — verification error: ${e.message}")
        }
    }

    /** Apply all pending for a session; STOPS at the first Drift/Blocked/Failed. */
    fun applyAll(sessionId: String): List<ApplyOutcome> {
        val entries = pendingFor(sessionId)
        val outcomes = mutableListOf<ApplyOutcome>()
        for (e in entries) {
            val out = apply(e.path)
            outcomes.add(out)
            if (out !is ApplyOutcome.Applied) break
        }
        bumpRevision()
        return outcomes
    }

    /** After a DRIFT conflict: rebase the entry's base to current disk and re-diff. */
    fun rediff(rawPath: String) {
        val path = CanonicalPaths.canonicalKey(rawPath)
        synchronized(pending) {
            val all = entriesFor(path)
            if (all.isEmpty()) return
            val fresh = try { File(path).readText() } catch (_: Exception) { null }
            for (e in all) {
                pending.remove(keyOf(e.sessionId, e.path))
                pending[keyOf(e.sessionId, e.path)] = e.copy(
                    baseContent = fresh ?: e.baseContent,
                    status = Status.PENDING,
                    statusNote = "",
                )
            }
        }
        bumpRevision()
        persistNow()
    }

    /**
     * Owner forced an apply past a Blocked/Drift state — explicit manual decision.
     * Bypasses the drift verification entirely (that is the point: the user
     * CHOSE to overwrite whatever is on disk). Still checkpoints first.
     */
    fun forceApply(rawPath: String): ApplyOutcome {
        val outcome = forceApplyInternal(rawPath)
        com.codespace.ide.diagnostics.AppOutputLog.log(
            "[chat] Force-apply outcome: " + describeOutcome(outcome) + " raw=" + rawPath, "chat")
        return outcome
    }

    private fun forceApplyInternal(rawPath: String): ApplyOutcome {
        val path = CanonicalPaths.canonicalKey(rawPath)
        val entry = synchronized(pending) { entryFor(path) } ?: return ApplyOutcome.NotFound(path)
        return try {
            val checkpointFile = try { writeCheckpoint(path) } catch (_: Exception) { null }
            val target = File(path)
            target.parentFile?.mkdirs()
            val tmp = File(path + ".chatapply.tmp")
            try {
                tmp.writeText(entry.newContent)
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    return ApplyOutcome.Failed(path, "Could not replace the file on disk (rename failed)")
                }
            } catch (e: Exception) {
                tmp.delete()
                return ApplyOutcome.Failed(path, "Write failed: ${e.message}")
            }
            // G07 (P4b): FileCache is lastModified-based; a rename within the same
            // mtime second could serve PRE-apply content to non-editor readers.
            // Invalidate explicitly on every verified disk write (both apply paths).
            com.codespace.ide.editor.FileCache.invalidate(path)
            synchronized(pending) { removeAllFor(path) }
            synchronized(undoGatePaths) { undoGatePaths.add(path) }
            lastApplied.value = lastApplied.value + (path to checkpointFile)
            appliedTick.value++
            bumpRevision()
            // REFRESH-FAMILY (2026-10-03): a verified disk write changed the
            // workspace — tell the Explorer's reactive channel (AI-created files
            // used to miss the tree re-scan entirely; debounced, so applyAll
            // still costs ONE re-scan).
            com.codespace.ide.util.FsChangeNotifier.notifyChanged()
            com.codespace.ide.diagnostics.AppOutputLog.log("[FsNotify] apply OK — on disk: " + path, "terminal")
            ApplyOutcome.Applied(path, checkpointFile)
        } catch (e: Exception) {
            ApplyOutcome.Failed(path, "Force apply failed: ${e.message}")
        }
    }

    // ── Checkpoints (reuses the existing .versionhistory infra format) ───────

    private fun writeCheckpoint(path: String): String? {
        val f = File(path)
        if (!f.exists()) return null
        if (f.length() > 1_048_576L) return null // decision #5: 1MB cap
        val root = activeProjectRoot ?: return null
        // V2 (plan v3): canonical rel-path dir under .versionhistory/v2/ — same-named
        // files never share a dir. Out-of-root or unsafe path = NO checkpoint (fail
        // closed); Apply still proceeds (unchanged null-checkpoint behavior, Q2
        // reported to Wisdom) and Undo then has nothing to restore for this file.
        val vhDir = com.codespace.ide.util.VersionHistoryV2.v2DirFor(java.io.File(root), path) ?: return null
        vhDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val bak = File(vhDir, "${stamp}_prechat.bak")
        f.copyTo(bak, overwrite = true)
        // Grouped retention (Q1 fix): .bak captures and _prechat.bak checkpoints are
        // trimmed as SEPARATE newest-20 groups — autosave captures can no longer
        // evict this file's own AI Undo checkpoint.
        com.codespace.ide.util.VersionHistoryV2.trimGrouped(vhDir)
        return bak.absolutePath
    }

    // ---------------------------------------------------------------- M3 accessors

    /** Is there an applied batch that the unified "Undo Last Edit" can restore? */
    fun hasAppliedBatch(): Boolean = lastApplied.value.isNotEmpty()

    /** The applied batch as (path, checkpoint path) pairs, newest first, for the redo snapshot. */
    fun appliedBatch(): List<Pair<String, String?>> = lastApplied.value.toList()

    /**
     * One-tap restore of the most recent apply batch (disk-level undo, decision #2).
     * Copies each checkpoint back over the file and bumps appliedTick so open
     * editors refresh through the same externalContentSync path.
     */
    fun undoLastApply(): String {
        val batch = lastApplied.value
        if (batch.isEmpty()) return "Nothing to undo"
        var restored = 0
        val notRestored = mutableListOf<Pair<String, String>>() // path to reason
        val remaining = mutableListOf<Pair<String, String?>>()  // failed pairs kept for retry
        val restoredList = mutableListOf<String>()              // G02: paths restored OK (refresh channel)
        for ((path, bakPath) in batch) {
            val bak = bakPath?.let { File(it) }
            when {
                bak == null ->
                    notRestored.add(path to "no checkpoint (file was >1MB or outside the project at Apply time)")
                !bak.exists() ->
                    notRestored.add(path to "checkpoint file missing")
                else -> {
                    try {
                        File(path).parentFile?.mkdirs()
                        bak.copyTo(File(path), overwrite = true)
                        com.codespace.ide.editor.FileCache.invalidate(path)  // G07
                        restored++
                        restoredList.add(path)  // G02
                    } catch (e: Exception) {
                        notRestored.add(path to (e.message ?: "copy failed"))
                        // CH01 (P1): keep failed pairs so Undo can be RETRIED — the old
                        // code cleared the whole batch unconditionally and then reported
                        // "No checkpoints found to restore" while checkpoints existed.
                        remaining.add(path to bakPath)
                    }
                }
            }
        }
        lastApplied.value = remaining
        restoredPaths.value = restoredList
        restoredTick.value++
        appliedTick.value++
        bumpRevision()
        return buildString {
            append(
                if (restored > 0) "Restored $restored file(s) to pre-chat state"
                else "Undo FAILED — nothing was restored"
            )
            notRestored.forEach { (path, reason) ->
                append("\n• NOT restored: ${File(path).name} ($reason)")
            }
            if (remaining.isNotEmpty()) append("\nFailed entries kept — Undo can be retried.")
        }
    }

    // ── Editor integration ──────────────────────────────────────────────────

    /**
     * I1: bumped when a .versionhistory snapshot is restored from OUTSIDE the
     * store (TimelinePanel) — open editors refresh via the same appliedTick path.
     */
    fun bumpExternalRestore(restoredPath: String? = null) {
        // G02: an externally restored .versionhistory snapshot is now RECORDED so
        // the refresh loop can see it — bumping appliedTick alone left the restored
        // file absent from lastAppliedPaths() and its open tab stale.
        if (restoredPath != null) {
            com.codespace.ide.editor.FileCache.invalidate(restoredPath)  // G07
            restoredPaths.value = listOf(restoredPath)
            restoredTick.value++
        }
        appliedTick.value++
        bumpRevision()
    }

    /** EditorPane reads this on every appliedTick bump to refresh open tabs. */
    fun lastAppliedPaths(): List<String> = lastApplied.value.map { it.first }

    /**
     * Decision #2: CodeEditor calls this when the content param changes; when it
     * returns true the editor pushes ONE force undo snapshot (pre-apply state)
     * before externalContentSync replaces the text — one toolbar-undo steps
     * back the whole chat apply (VS Code SingleModelEditStackElement precedent).
     */
    fun consumeUndoGate(path: String?): Boolean {
        if (path == null) return false
        val wasGated = synchronized(undoGatePaths) { undoGatePaths.remove(CanonicalPaths.canonicalKey(path)) }
        if (wasGated) bumpRevision()
        return wasGated
    }

    private fun markBlocked(path: String, note: String) {
        synchronized(pending) {
            for (e in entriesFor(path)) {
                pending[keyOf(e.sessionId, e.path)] =
                    e.copy(status = Status.BLOCKED, statusNote = note)
            }
        }
        bumpRevision()
        persistNow()
    }

    private fun markDrift(path: String, currentDisk: String) {
        synchronized(pending) {
            for (e in entriesFor(path)) {
                pending[keyOf(e.sessionId, e.path)] = e.copy(
                    status = Status.DRIFT,
                    statusNote = "File changed on disk after this edit was staged",
                    baseContent = currentDisk,
                    baseDiskExisted = true,
                )
            }
        }
        bumpRevision()
        persistNow()
    }

    /**
     * Test seam (no production caller): stage an entry without an Android Context. The real
     * stage() needs a Context only to resolve the path and read the base; the JVM tests are
     * about keying and persistence, so they supply both directly.
     */
    internal fun stageForTest(sessionId: String, path: String, newContent: String, base: String = "") {
        synchronized(pending) {
            pending[keyOf(sessionId, path)] = PendingChange(
                path = path,
                newContent = newContent,
                baseContent = base,
                baseWasOpenBuffer = false,
                baseDiskExisted = true,
                stagedAt = System.currentTimeMillis(),
                sessionId = sessionId,
            )
        }
        bumpRevision()
    }

    internal fun clearForTest() {
        synchronized(pending) { pending.clear() }
        appContext = null
        activeProjectRoot = null
        activeSessionId = null
        bumpRevision()
    }

    private fun bumpRevision() { revision.value++ }
}
