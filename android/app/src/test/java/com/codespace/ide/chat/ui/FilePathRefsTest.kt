package com.codespace.ide.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-25 (owner: "Do codex's shape"). Codex's instruction tells the model to write valid file
 * paths so the user can click them; this is the half that decides what counts as one.
 */
class FilePathRefsTest {

    /** Only these exist on the pretend disk. */
    private val disk = setOf(
        "ChatSession.kt",
        "app/src/main/java/com/codespace/ide/chat/panel/ChatSession.kt",
        "android/app/build.gradle.kts",
    )
    private val exists: (String) -> Boolean = { it in disk }

    @Test
    fun aRealPathBecomesALink() {
        val refs = FilePathRefs.find("the fix is in ChatSession.kt", exists)
        assertEquals(1, refs.size)
        assertEquals("ChatSession.kt", refs[0].path)
        assertNull(refs[0].line)
    }

    @Test
    fun aPathWithALineKeepsTheLine() {
        val refs = FilePathRefs.find("see ChatSession.kt:1200 for the gate", exists)
        assertEquals(1200, refs[0].line)
        assertEquals("ChatSession.kt:1200", refs[0].shown)
    }

    @Test
    fun aPathThatDoesNotExistIsNotALink() {
        assertTrue(FilePathRefs.find("Missing.kt is not there", exists).isEmpty())
    }

    @Test
    fun proseWithADotIsNotAPath() {
        // "e.g." and "Node.js" are the shapes that would otherwise become links.
        assertTrue(FilePathRefs.find("use a tool, e.g. one that works in Node.js", exists).isEmpty())
    }

    @Test
    fun aUrlIsNotTreatedAsAFile() {
        val text = "read https://example.com/app/src/main/java/X.kt now"
        val refs = FilePathRefs.find(text, { true }, listOf(5 until 45))
        assertTrue(refs.isEmpty())
    }

    @Test
    fun aBacktickedPathIsRecognisedOnItsOwn() {
        val ref = FilePathRefs.asSinglePath("`ChatSession.kt:42`", exists)
        assertEquals("ChatSession.kt", ref?.path)
        assertEquals(42, ref?.line)
    }

    @Test
    fun aCodeSnippetIsNotAPath() {
        assertNull(FilePathRefs.asSinglePath("val x = File(root, p)", exists))
    }
}
