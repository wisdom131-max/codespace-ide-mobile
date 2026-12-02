package com.codespace.ide.terminal

import java.io.File

/**
 * OWNER REPORT (2026-12-02): app_prefs.xml, session_state.xml, workspace_prefs.xml, projects.xml,
 * custom_endpoint.xml, notification_settings.xml, settings_migration.xml, terminal_session_store.xml
 * and the Firebase/Play-services prefs kept appearing in the device file manager's Recents.
 *
 * Cause: [BackupManager.backupPrefs] copied EVERY shared_prefs XML into
 * File(backupDir(), "prefs-backup"), and backupDir() is Environment.getExternalStorageDirectory()
 * / "CodespaceIDE". Public storage is world-readable on this device class and is indexed by
 * MediaStore, so each launch published a readable copy of every preference file, including
 * third-party SDK prefs (com.google.android.gms, com.google.firebase.auth) that live in our
 * shared_prefs because those SDKs run in our process.
 *
 * The fix is a location rule with no Android dependency, so it can be tested: preference backups
 * live under filesDir, which is private to the app, is never indexed by MediaStore, and is removed
 * on uninstall. The public folder keeps only the container tarball, which is a user-facing artifact.
 */
internal object PrefsBackupLocation {

    const val DIR = "prefs-backup"

    /** The only place preference copies may live from now on. */
    fun dir(filesDir: File): File = File(filesDir, DIR)

    /**
     * True when an old public copy exists and the private one has nothing yet, so the first launch
     * after the fix migrates instead of losing the data. A private copy that already has files wins:
     * the public one is then stale and is deleted, not merged.
     */
    fun needsMigration(legacyPublic: File, privateDir: File): Boolean {
        if (!legacyPublic.isDirectory) return false
        val legacyFiles = legacyPublic.listFiles()?.filter { it.isFile }.orEmpty()
        if (legacyFiles.isEmpty()) return false
        val privateFiles = privateDir.listFiles()?.filter { it.isFile }.orEmpty()
        return privateFiles.isEmpty()
    }
}
