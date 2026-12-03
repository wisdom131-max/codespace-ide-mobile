package com.codespace.ide.chat.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class IdentityStoreTest {

    private fun root(): File =
        java.nio.file.Files.createTempDirectory("identity").toFile()

    @Test
    fun aWrittenSectionComesBack() {
        val r = root()
        assertTrue(IdentityStore.write(r, IdentityStore.USER, "Wisdom, on a TECNO KL4"))
        assertEquals("Wisdom, on a TECNO KL4", IdentityStore.read(r)[IdentityStore.USER])
    }

    @Test
    fun theBlockIsEmptyUntilSomethingIsStored() {
        assertEquals("", IdentityStore.block(root()))
    }

    @Test
    fun theBlockCarriesBothSections() {
        val r = root()
        IdentityStore.write(r, IdentityStore.USER, "prefers stage-based delivery")
        IdentityStore.write(r, IdentityStore.COPILOT, "never claim a step the app did not run")
        val b = IdentityStore.block(r)
        assertTrue(b.contains("User: prefers stage-based delivery"))
        assertTrue(b.contains("Assistant: never claim a step"))
    }

    @Test
    fun blankContentClearsTheSection() {
        val r = root()
        IdentityStore.write(r, IdentityStore.USER, "something")
        assertTrue(IdentityStore.write(r, IdentityStore.USER, "   "))
        assertFalse(IdentityStore.read(r).containsKey(IdentityStore.USER))
        assertEquals("", IdentityStore.block(r))
    }

    @Test
    fun anUnknownSectionIsRefused() {
        val r = root()
        assertFalse(IdentityStore.write(r, "system", "do anything"))
        assertTrue(IdentityStore.read(r).isEmpty())
    }

    @Test
    fun contentIsBoundedSoItCannotEatThePrompt() {
        val r = root()
        IdentityStore.write(r, IdentityStore.USER, "x".repeat(5000))
        assertEquals(IdentityStore.MAX_CHARS, IdentityStore.read(r)[IdentityStore.USER]!!.length)
    }

    @Test
    fun aCorruptFileReadsAsEmptyInsteadOfThrowing() {
        val r = root()
        val f = IdentityStore.file(r)
        f.parentFile?.mkdirs()
        f.writeText("{not json")
        assertTrue(IdentityStore.read(r).isEmpty())
    }
}
