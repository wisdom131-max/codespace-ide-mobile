package com.codespace.ide.util

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.os.Environment
import androidx.core.content.FileProvider
import com.codespace.ide.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Phase 7 — Recovery & Reliability utilities.
 *
 * P7-1  Workspace Snapshots  — zip project dir → external storage
 * P7-2  Diagnostics Report   — device info + crash logs + terminal output
 * P7-3  Safe Mode            — crash counter; getters/setters for MainActivity
 * P7-4  Workspace Trash      — move-to-trash / list / restore / purge
 */
object WorkspaceManager {

    // ─────────────────────────────────────────────────────────────────────────
    // P7-3  SAFE MODE / CRASH COUNTER
    // ─────────────────────────────────────────────────────────────────────────

    private const val PREFS_SAFETY   = "ws_safety"
    private const val KEY_CRASH_CNT  = "crash_count"
    private const val KEY_LAST_START = "last_start_ms"
    private const val SAFE_THRESHOLD = 3        // crashes before safe mode
    private const val STABLE_MS      = 60_000L  // 60s uptime = stable launch

    /** Call from MainActivity.onCreate() BEFORE loading any project or terminal. */
    fun recordLaunch(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS_SAFETY, Context.MODE_PRIVATE)
        val prev  = prefs.getLong(KEY_LAST_START, 0L)
        val now   = System.currentTimeMillis()
        val count = prefs.getInt(KEY_CRASH_CNT, 0)

        // If last launch ended within 60s, it likely crashed
        val prevCrashed = prev > 0 && (now - prev) < STABLE_MS
        val newCount    = if (prevCrashed) count + 1 else 0

        prefs.edit()
            .putInt(KEY_CRASH_CNT, newCount)
            .putLong(KEY_LAST_START, now)
            .apply()
    }

    /** Call when the app has been stable for 60s+ to reset the counter. */
    fun recordStable(ctx: Context) {
        ctx.getSharedPreferences(PREFS_SAFETY, Context.MODE_PRIVATE)
            .edit().putInt(KEY_CRASH_CNT, 0).apply()
    }

    fun isSafeMode(ctx: Context): Boolean {
        val count = ctx.getSharedPreferences(PREFS_SAFETY, Context.MODE_PRIVATE)
            .getInt(KEY_CRASH_CNT, 0)
        return count >= SAFE_THRESHOLD
    }

    fun resetSafeMode(ctx: Context) {
        ctx.getSharedPreferences(PREFS_SAFETY, Context.MODE_PRIVATE)
            .edit().putInt(KEY_CRASH_CNT, 0).apply()
    }

    fun crashCount(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS_SAFETY, Context.MODE_PRIVATE)
            .getInt(KEY_CRASH_CNT, 0)

    // ─────────────────────────────────────────────────────────────────────────
    // P7-1  WORKSPACE SNAPSHOTS
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Zips [projectDir] into a timestamped .zip in the user's Downloads folder.
     * Returns the output File on success, throws on error.
     * Must be called from a coroutine (does IO on Dispatchers.IO).
     */
    /** Where a snapshot went, so the caller can say so honestly instead of guessing a path. */
    data class SnapshotOut(val name: String, val savedTo: String)

    /**
     * 2026-12-17 (owner): "when the app or chat panel or whatever tries saving snapshots it always
     * failed I need it diagnosed and fixed".
     *
     * DIAGNOSIS. This built a File under the PUBLIC Downloads folder and wrote to it with a plain
     * FileOutputStream. That is exactly what Android 10 and later forbid: a direct file write into
     * Downloads needs all-files access, which the app declares but is not granted by default, so the
     * open threw EACCES every single time. The comment claiming "no MANAGE_EXTERNAL_STORAGE needed"
     * was the bug: it is needed, precisely because a raw File was being used.
     *
     * FIX. On Android 10 and later the archive is published through MediaStore, which is the
     * supported way to place a file in Downloads, needs no permission of its own, and gives a real
     * error when it refuses. Older releases keep the direct write they can still perform. The zip
     * layout is unchanged: entries are still relative to the project's parent, so an archive made
     * before this fix restores the same way as one made after.
     */
    suspend fun createSnapshot(ctx: Context, projectDir: File): SnapshotOut = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val name  = "${projectDir.name}_snapshot_$stamp.zip"

        fun writeZip(out: java.io.OutputStream) {
            ZipOutputStream(out).use { zos ->
                projectDir.walkTopDown()
                    .filter { it.isFile }
                    .filter { !it.path.contains("/.ide-trash/") }   // exclude trash
                    .filter { !it.path.contains("/.autosave/") }    // exclude autosave
                    .forEach { file ->
                        // relativeToOrNull, not parentFile!!: a project at a filesystem root used to
                        // crash here with a null-pointer that read as "Snapshot failed: null".
                        val entryName = projectDir.parentFile
                            ?.let { file.relativeToOrNull(it)?.path }
                            ?: file.name
                        zos.putNextEntry(ZipEntry(entryName))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
            }
        }

        val folder = Environment.DIRECTORY_DOWNLOADS + "/CodespaceIDE"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, folder)
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val uri = resolver.insert(collection, values)
                ?: throw java.io.IOException("the Downloads folder refused a new entry")
            try {
                resolver.openOutputStream(uri)?.use { writeZip(it) }
                    ?: throw java.io.IOException("the new Downloads entry could not be opened")
                val done = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                // A half-written entry must not be left behind looking like a usable snapshot.
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return@withContext SnapshotOut(name, folder)
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "CodespaceIDE",
        ).apply { mkdirs() }
        if (!dir.isDirectory) throw java.io.IOException("the Downloads folder could not be created")
        val outFile = File(dir, name)
        FileOutputStream(outFile).use { writeZip(it) }
        SnapshotOut(name, folder)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // P7-2  DIAGNOSTICS REPORT
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Generates a plain-text diagnostics report and returns a shareable Intent.
     * [recentTerminalOutput] is the last N lines from AppOutputLog / terminal ring buffer.
     */
    suspend fun generateDiagnosticsReport(
        ctx: Context,
        recentTerminalOutput: String = "",
    ): Pair<File, Intent> = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val sb    = StringBuilder()

        sb.appendLine("=== VN Code Diagnostics Report ===")
        sb.appendLine("Generated : $stamp")
        sb.appendLine()
        sb.appendLine("--- Device ---")
        sb.appendLine("Model        : ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("Android      : ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABI          : ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}")
        sb.appendLine()
        sb.appendLine("--- App ---")
        sb.appendLine("Package      : ${ctx.packageName}")
        sb.appendLine("Version      : ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("Safe mode    : ${isSafeMode(ctx)} (crash count: ${crashCount(ctx)})")
        sb.appendLine()

        // Crash logs
        val crashDir = File(ctx.filesDir, "crash_logs")
        val crashFiles = crashDir.listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

        sb.appendLine("--- Crash Logs (${crashFiles.size} file(s)) ---")
        if (crashFiles.isEmpty()) {
            sb.appendLine("No crash logs found.")
        } else {
            crashFiles.take(3).forEach { f ->
                sb.appendLine()
                sb.appendLine(">>> ${f.name}")
                sb.appendLine(f.readText().take(4000))
            }
        }

        // Recent terminal output
        if (recentTerminalOutput.isNotBlank()) {
            sb.appendLine()
            sb.appendLine("--- Recent Terminal Output ---")
            sb.appendLine(recentTerminalOutput.takeLast(6000))
        }

        // Write to cache dir
        val outDir  = File(ctx.cacheDir, "diagnostics").apply { mkdirs() }
        val outFile = File(outDir, "diagnostics_$stamp.txt")
        outFile.writeText(sb.toString())

        // Build share intent
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.provider", outFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type     = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "VN Code Diagnostics $stamp")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Pair(outFile, intent)
    }

    /**
     * 2026-12-18 (owner): the chat record lives in app-private storage, which no file manager can
     * open. This zips the whole folder into the cache (the path the FileProvider already exposes for
     * diagnostics) and hands back a share intent, so the record can leave the phone when he wants it
     * to and only then. Returns null when there is nothing recorded yet.
     */
    suspend fun shareChatRecords(ctx: Context): Pair<File, Intent>? = withContext(Dispatchers.IO) {
        runCatching {
            val src = com.codespace.ide.chat.records.ChatRecords.root(ctx)
            if (!src.isDirectory) return@runCatching null
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
            val outDir = File(ctx.cacheDir, "diagnostics").apply { mkdirs() }
            val outFile = File(outDir, "chat-records_$stamp.zip")
            ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                src.walkTopDown().filter { it.isFile }.forEach { f ->
                    val name = f.relativeTo(src).path
                    zos.putNextEntry(ZipEntry(name))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.provider", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "VN Code chat records $stamp")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            outFile to intent
        }.getOrNull()
    }

    // ─────────────────────────────────────────────────────────────────────────
    // P7-4  WORKSPACE TRASH
    // ─────────────────────────────────────────────────────────────────────────

    private fun trashDir(projectDir: File) = File(projectDir, ".ide-trash").apply { mkdirs() }

    data class TrashEntry(
        val originalPath: String,   // relative to projectDir
        val trashedName: String,    // timestamped name inside .ide-trash/
        val deletedAtMs: Long,
    )

    /**
     * Moves [target] into `.ide-trash/<timestamp>-<name>` inside [projectDir].
     * Returns the trash entry on success.
     */
    fun moveToTrash(projectDir: File, target: File): TrashEntry? {
        val stamp      = System.currentTimeMillis()
        val trashedName = "${stamp}-${target.name}"
        val dest       = File(trashDir(projectDir), trashedName)
        // EX01 (P3a): the old code returned a TrashEntry without checking
        // renameTo — a failed move (cross-filesystem, read-only parent,
        // EBUSY) still counted as trashed and the caller reported success.
        // null = the item was NOT moved; the caller must say so.
        if (!target.renameTo(dest)) return null
        // EX02: persist the FULL original relative path in a trash index so
        // nested files restore into their original folder, not the project
        // root. (listTrash reconstructs this when the entry is re-listed.)
        writeTrashIndexEntry(projectDir, trashedName, target.relativeTo(projectDir).path)
        return TrashEntry(
            originalPath = target.relativeTo(projectDir).path,
            trashedName  = trashedName,
            deletedAtMs  = stamp,
        )
    }

    /** Lists all items currently in the trash for [projectDir]. */
    fun listTrash(projectDir: File): List<TrashEntry> {
        val td = trashDir(projectDir)
        // EX02: prefer the persisted full-path index; entries trashed before
        // the index existed fall back to the basename.
        val index = readTrashIndex(projectDir)
        return td.listFiles()
            ?.filter { it.exists() && it.name != "index.json" }
            ?.map { f ->
                val dashIdx = f.name.indexOf('-')
                val stamp   = if (dashIdx > 0) f.name.substring(0, dashIdx).toLongOrNull() ?: 0L else 0L
                val basename = if (dashIdx > 0) f.name.substring(dashIdx + 1) else f.name
                TrashEntry(
                    originalPath = index[f.name] ?: basename,
                    trashedName  = f.name,
                    deletedAtMs  = stamp,
                )
            }
            ?.sortedByDescending { it.deletedAtMs }
            ?: emptyList()
    }

    /**
     * Restores a trash entry back to [projectDir]/<original name>.
     * If the destination already exists, the file is restored with a `_restored` suffix.
     */
    fun restoreFromTrash(projectDir: File, entry: TrashEntry): Boolean {
        val src  = File(trashDir(projectDir), entry.trashedName)
        if (!src.exists()) return false
        // EX02 (P3a): entry.originalPath is the FULL relative path (the trash
        // index supplies it for nested items); restore INTO the original
        // folder, creating it if the trash browser lists a path with dirs.
        // The old `_restored` fallback landed in the project ROOT because it
        // rebuilt the destination from dest.nameWithoutExtension relative to
        // projectDir — and only tried ONE collision suffix before giving up.
        var dest = File(projectDir, entry.originalPath)
        if (dest.exists()) {
            val parent = dest.parentFile ?: projectDir
            var candidate = File(parent, "${dest.nameWithoutExtension}_restored${if (dest.extension.isNotEmpty()) "." + dest.extension else ""}")
            var n = 2
            while (candidate.exists() && n < 100) {
                candidate = File(parent, "${dest.nameWithoutExtension}_restored${n}${if (dest.extension.isNotEmpty()) "." + dest.extension else ""}")
                n++
            }
            dest = candidate
        }
        dest.parentFile?.mkdirs()
        val moved = src.renameTo(dest)
        if (moved) removeTrashIndexEntry(projectDir, entry.trashedName)
        return moved
    }

    /**
     * EX02: the trash index maps trashedName -> full original relative path.
     * A single JSON file (index.json) inside .ide-trash/ — corrupt or missing
     * entries fall back to the legacy basename behavior, never crash.
     */
    private fun trashIndexFile(projectDir: File) = File(trashDir(projectDir), "index.json")

    private fun readTrashIndex(projectDir: File): MutableMap<String, String> {
        val map = mutableMapOf<String, String>()
        val f = trashIndexFile(projectDir)
        if (!f.exists()) return map
        try {
            val obj = org.json.JSONObject(f.readText())
            obj.keys().forEach { k -> map[k] = obj.optString(k, "") }
        } catch (_: Exception) { /* corrupt index — fall back to basename */ }
        return map
    }

    private fun writeTrashIndexEntry(projectDir: File, trashedName: String, originalPath: String) {
        try {
            val f = trashIndexFile(projectDir)
            val map = readTrashIndex(projectDir)
            map[trashedName] = originalPath
            f.writeText(org.json.JSONObject(map as Map<*, *>).toString())
        } catch (_: Exception) { /* best-effort — restore falls back to basename */ }
    }

    private fun removeTrashIndexEntry(projectDir: File, trashedName: String) {
        try {
            val f = trashIndexFile(projectDir)
            if (!f.exists()) return
            val map = readTrashIndex(projectDir)
            map.remove(trashedName)
            f.writeText(org.json.JSONObject(map as Map<*, *>).toString())
        } catch (_: Exception) { /* best-effort */ }
    }

    /** Permanently deletes a single trash entry. */
    fun purgeTrashEntry(projectDir: File, entry: TrashEntry) {
        com.codespace.ide.terminal.ContainerSafety.deleteTreeSafe(File(trashDir(projectDir), entry.trashedName))
        removeTrashIndexEntry(projectDir, entry.trashedName)
    }

    /** Empties the entire trash for [projectDir]. */
    fun emptyTrash(projectDir: File) {
        trashDir(projectDir).listFiles()?.forEach { com.codespace.ide.terminal.ContainerSafety.deleteTreeSafe(it) }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // P29  PROJECT-LEVEL TRASH — recycle bin for whole deleted projects
    // ─────────────────────────────────────────────────────────────────────────

    private fun projectsTrashDir(context: Context): File =
        File(context.filesDir, "projects/.trash").apply { mkdirs() }

    /** Data class for a trashed project. */
    data class TrashedProject(
        val name: String,
        val trashedDir: File,
        val deletedAtMs: Long,
        val sizeBytes: Long,
    )

    /**
     * Moves an entire project directory to the project-level trash bin.
     * The project is NOT permanently deleted — call [purTrashedProject] for that.
     * Returns true on success.
     */
    fun moveProjectToTrash(context: Context, projectDir: File): Boolean {
        if (!projectDir.exists()) return false
        val trash = projectsTrashDir(context)
        val stamp = System.currentTimeMillis()
        val destName = "${stamp}-${projectDir.name}"
        val dest = File(trash, destName)
        val ok = projectDir.renameTo(dest)
        if (ok) Log.d("WorkspaceManager", "Project moved to trash: ${projectDir.name} -> $destName")
        return ok
    }

    /** Lists all projects currently in the trash bin. */
    fun listTrashedProjects(context: Context): List<TrashedProject> {
        val trash = projectsTrashDir(context)
        return trash.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { 
                val dashIdx = it.name.indexOf('-')
                if (dashIdx > 0) it.name.substring(0, dashIdx).toLongOrNull() ?: 0L else 0L
            }
            ?.map { dir ->
                val dashIdx = dir.name.indexOf('-')
                val stamp = if (dashIdx > 0) dir.name.substring(0, dashIdx).toLongOrNull() ?: 0L else 0L
                val origName = if (dashIdx > 0) dir.name.substring(dashIdx + 1) else dir.name
                TrashedProject(
                    name = origName,
                    trashedDir = dir,
                    deletedAtMs = stamp,
                    sizeBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                )
            }
            ?: emptyList()
    }

    /**
     * Restores a trashed project back to the projects directory.
     * If a project with the same name already exists, appends _restored suffix.
     * Returns the restored File on success, null on failure.
     *
     * V1 FIX (2026-08-10): Also re-adds the project to the SharedPreferences "list" so
     * HomeScreen's loadProjectsLocal() picks it up. Previously, restore only moved
     * the directory back but never updated the project list, so the project was
     * invisible after leaving Settings.
     */
    fun restoreTrashedProject(context: Context, entry: TrashedProject): File? {
        val projectsRoot = File(context.filesDir, "projects")
        projectsRoot.mkdirs()
        var dest = File(projectsRoot, entry.name)
        if (dest.exists()) dest = File(projectsRoot, "${entry.name}_restored")
        val ok = entry.trashedDir.renameTo(dest)
        if (!ok) return null

        // V1 FIX: Re-register the restored project in SharedPreferences
        val restoredName = dest.name
        val prefs = context.getSharedPreferences("projects", Context.MODE_PRIVATE)
        val existing = prefs.getString("list", null)
        val arr = try {
            if (existing != null) org.json.JSONArray(existing) else org.json.JSONArray()
        } catch (_: Exception) { org.json.JSONArray() }

        // Avoid duplicates — check if already in list
        val alreadyExists = (0 until arr.length()).any { i ->
            arr.optJSONObject(i)?.optString("name") == restoredName
        }
        if (!alreadyExists) {
            arr.put(
                org.json.JSONObject()
                    .put("id", restoredName)
                    .put("name", restoredName)
                    .put("kind", "LOCAL")
                    .put("pathOrUrl", "local")
                    .put("defaultBranch", "")
            )
            prefs.edit().putString("list", arr.toString()).apply()
            Log.d("WorkspaceManager", "Project restored and re-registered: $restoredName")
        }
        return dest
    }

    /** Permanently deletes a trashed project. Cannot be undone. */
    fun purgeTrashedProject(context: Context, entry: TrashedProject): Boolean {
        return com.codespace.ide.terminal.ContainerSafety.deleteTreeSafe(entry.trashedDir).ok
    }

    /** Empties the entire project trash bin. */
    fun emptyProjectTrash(context: Context) {
        projectsTrashDir(context).listFiles()?.forEach { com.codespace.ide.terminal.ContainerSafety.deleteTreeSafe(it) }
    }

    /** Formats a byte count into a human-readable string. */
    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "${bytes} B"
        if (bytes < 1024 * 1024) return "${bytes / 1024} KB"
        if (bytes < 1024 * 1024 * 1024) return "${bytes / (1024 * 1024)} MB"
        return "${bytes / (1024 * 1024 * 1024)} GB"
    }
}
