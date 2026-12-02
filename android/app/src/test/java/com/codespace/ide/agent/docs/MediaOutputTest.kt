package com.codespace.ide.agent.docs

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * OWNER DEFECT (2026-12-02): failed media writes left truncated files that the gallery showed as
 * unplayable images. These tests pin the rule that a partial output never survives.
 */
class MediaOutputTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("media-out").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `a successful write keeps the file`() {
        val target = File(dir, "frame.jpg")
        val failure = MediaOutput.attempt(target) { target.writeBytes(ByteArray(64) { 1 }) }

        assertNull(failure)
        assertTrue(target.isFile)
        assertTrue(target.length() == 64L)
    }

    @Test
    fun `a failed write deletes the partial file`() {
        val target = File(dir, "frame.jpg")
        val failure = MediaOutput.attempt(target) {
            target.writeBytes(ByteArray(8))
            throw IllegalStateException("compress failed")
        }

        assertNotNull(failure)
        assertFalse("a half-written media file must not survive", target.exists())
    }

    @Test
    fun `a failure that never created the file is harmless`() {
        val target = File(dir, "never.jpg")
        val failure = MediaOutput.attempt(target) { throw IllegalStateException("decode failed") }

        assertNotNull(failure)
        assertFalse(target.exists())
    }
}
