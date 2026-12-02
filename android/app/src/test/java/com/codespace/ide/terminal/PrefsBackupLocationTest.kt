package com.codespace.ide.terminal

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * OWNER DEFECT (2026-12-02): preference files were being published into public storage on every
 * launch. These tests pin the location rule that replaced it.
 */
class PrefsBackupLocationTest {

    private lateinit var root: File
    private lateinit var filesDir: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("prefs-loc").toFile()
        filesDir = File(root, "files").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `prefs backup lives under the app private files directory`() {
        val dir = PrefsBackupLocation.dir(filesDir)
        assertTrue(
            "prefs backup must be inside filesDir, never external storage",
            dir.absolutePath.startsWith(filesDir.absolutePath + File.separator),
        )
        assertEquals("prefs-backup", dir.name)
    }

    @Test
    fun `a legacy public copy is migrated when the private copy is empty`() {
        val legacy = File(root, "CodespaceIDE/prefs-backup").apply { mkdirs() }
        File(legacy, "app_prefs.xml").writeText("<map/>")
        val privateDir = PrefsBackupLocation.dir(filesDir)

        assertTrue(PrefsBackupLocation.needsMigration(legacy, privateDir))
    }

    @Test
    fun `a private copy that already has files wins over the legacy one`() {
        val legacy = File(root, "CodespaceIDE/prefs-backup").apply { mkdirs() }
        File(legacy, "app_prefs.xml").writeText("<map/>")
        val privateDir = PrefsBackupLocation.dir(filesDir).apply { mkdirs() }
        File(privateDir, "app_prefs.xml").writeText("<map/>")

        assertFalse(
            "an existing private backup must not be overwritten by a stale public one",
            PrefsBackupLocation.needsMigration(legacy, privateDir),
        )
    }

    @Test
    fun `an absent legacy directory never triggers a migration`() {
        assertFalse(PrefsBackupLocation.needsMigration(File(root, "nope"), PrefsBackupLocation.dir(filesDir)))
    }

    @Test
    fun `an empty legacy directory never triggers a migration`() {
        val legacy = File(root, "CodespaceIDE/prefs-backup").apply { mkdirs() }
        assertFalse(PrefsBackupLocation.needsMigration(legacy, PrefsBackupLocation.dir(filesDir)))
    }
}
