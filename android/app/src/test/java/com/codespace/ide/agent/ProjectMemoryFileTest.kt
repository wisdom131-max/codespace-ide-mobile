package com.codespace.ide.agent

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * C10 (2026-12-20, Wave 4): the project memory file is writable.
 *
 * The properties that matter, in the owner's terms: nothing he wrote is ever changed, the same note
 * is never recorded twice, a credential can never land in a file that can be committed, and a note
 * the reader would truncate is refused rather than written invisibly.
 */
class ProjectMemoryFileTest {

    private lateinit var root: File

    @Before
    fun setUp() {
        root = File(System.getProperty("java.io.tmpdir"), "project-memory-" + System.nanoTime())
        root.mkdirs()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun read(name: String) = File(root, name).readText()

    @Test
    fun aProjectWithNoInstructionFileGetsAgentsMd() {
        val result = ProjectMemoryFile.append(root, "Run ./gradlew :app:testProdDebugUnitTest before claiming a fix works.", NOW)
        assertTrue(result.message, result.added)
        assertEquals("AGENTS.md", File(result.path!!).name)
        val text = read("AGENTS.md")
        assertTrue(text.contains(ProjectMemoryFile.SECTION))
        assertTrue(text.contains("2026-12-20: Run ./gradlew"))
    }

    @Test
    fun theOwnerWordsAreNeverRewritten() {
        val original = "# House rules\n\nAlways use tabs.\n"
        File(root, "AGENTS.md").writeText(original)
        val result = ProjectMemoryFile.append(root, "The build command is ./gradlew assembleProdDebug.", NOW)
        assertTrue(result.added)
        val after = read("AGENTS.md")
        // Byte-for-byte prefix: the owner's file is appended to, never reformatted.
        assertTrue("the original bytes must survive", after.startsWith(original))
        assertTrue(after.contains("./gradlew assembleProdDebug"))
        assertTrue(after.indexOf(ProjectMemoryFile.SECTION) > original.length - 1)
    }

    @Test
    fun anExistingInstructionFileIsPreferredOverCreatingAgentsMd() {
        File(root, "CLAUDE.md").writeText("# Claude rules\n")
        val result = ProjectMemoryFile.append(root, "Screenshots live in docs/shots.", NOW)
        assertTrue(result.message, result.added)
        assertEquals("CLAUDE.md", File(result.path!!).name)
        assertFalse("AGENTS.md must not be created beside it", File(root, "AGENTS.md").exists())
    }

    @Test
    fun theSameNoteIsRecordedOnceEvenOnAnotherDay() {
        ProjectMemoryFile.append(root, "Never touch the generated folder.", NOW)
        val before = read("AGENTS.md")
        val second = ProjectMemoryFile.append(root, "  Never   touch the generated folder.  ", NOW + 86_400_000L)
        assertFalse("a repeat must not be appended", second.added)
        assertTrue(second.message.contains("Already recorded"))
        assertEquals("the file must not change at all", before, read("AGENTS.md"))
    }

    @Test
    fun aCredentialIsRefusedBecauseThisFileCanBeCommitted() {
        val result = ProjectMemoryFile.append(root, "The API key is sk-abcdef0123456789abcdef0123456789", NOW)
        assertFalse(result.added)
        assertTrue(result.message.contains("credential"))
        assertFalse(File(root, "AGENTS.md").exists())
    }

    @Test
    fun aNoteTooLongForOneLineIsRefusedWithTheLimit() {
        val result = ProjectMemoryFile.append(root, "x".repeat(ProjectMemoryFile.MAX_NOTE_CHARS + 1), NOW)
        assertFalse(result.added)
        assertTrue(result.message.contains(ProjectMemoryFile.MAX_NOTE_CHARS.toString()))
        assertFalse(File(root, "AGENTS.md").exists())
    }

    @Test
    fun aFileTheReaderNeverReadsIsRefused() {
        val result = ProjectMemoryFile.append(root, "A rule.", NOW, requested = "notes/todo.md")
        assertFalse(result.added)
        assertTrue(result.message.contains("is not a file the copilot reads"))
        assertFalse(File(root, "notes/todo.md").exists())
    }

    @Test
    fun aFullFileIsRefusedRatherThanSilentlyTruncated() {
        File(root, "AGENTS.md").writeText("x".repeat(ProjectMemoryFile.MAX_FILE_CHARS))
        val result = ProjectMemoryFile.append(root, "A new rule that would be cut off.", NOW)
        assertFalse(result.added)
        assertTrue(result.message.contains("truncated"))
        assertEquals("the file is untouched", ProjectMemoryFile.MAX_FILE_CHARS, read("AGENTS.md").length)
    }

    @Test
    fun anEmptyNoteIsRefused() {
        val result = ProjectMemoryFile.append(root, "   \n  ", NOW)
        assertFalse(result.added)
        assertTrue(result.message.contains("empty"))
    }

    @Test
    fun notesAccumulateUnderOneSectionWithoutDuplicatingTheHeading() {
        ProjectMemoryFile.append(root, "First rule.", NOW)
        ProjectMemoryFile.append(root, "Second rule.", NOW + 1000L)
        val text = read("AGENTS.md")
        assertEquals("exactly one section heading", 1, Regex(ProjectMemoryFile.SECTION).findAll(text).count())
        assertTrue(text.indexOf("Second rule") < text.indexOf("First rule"))
    }

    @Test
    fun aMultiLineNoteBecomesOneBullet() {
        val result = ProjectMemoryFile.append(root, "Use the project\n  gradle wrapper\nnot a system gradle.", NOW)
        assertTrue(result.added)
        val text = read("AGENTS.md")
        assertTrue(text.contains("- 2026-12-20: Use the project gradle wrapper not a system gradle."))
        assertEquals("one bullet", 1, text.lineSequence().count { it.startsWith("- ") })
    }

    private companion object {
        /** 2026-12-20 12:00 in Lagos, so the date in the bullet is fixed. */
        const val NOW = 1_797_764_400_000L
    }
}
