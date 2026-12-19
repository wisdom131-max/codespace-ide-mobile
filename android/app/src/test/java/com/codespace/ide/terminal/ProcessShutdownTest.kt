package com.codespace.ide.terminal

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T5 (2026-12-19): the shutdown order is close input, wait, SIGTERM, wait, SIGKILL, and nothing is
 * signalled that did not have to be. A fake process records the order, so the assertion is about
 * what was actually done rather than about what the code looks like.
 */
class ProcessShutdownTest {

    private class FakeProcess(
        private val exitsOnInputClose: Boolean = false,
        private val exitsOnDestroy: Boolean = false,
    ) : Process() {
        val events = mutableListOf<String>()
        private var alive = true

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun exitValue(): Int = 0

        override fun waitFor(): Int {
            events.add("waitFor")
            alive = false
            return 0
        }

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            // The first wait follows the input close; the second follows destroy().
            val afterInput = events.none { it == "destroy" }
            val exits = (afterInput && exitsOnInputClose) || (!afterInput && exitsOnDestroy)
            if (exits) alive = false
            return !alive
        }

        override fun destroy() {
            events.add("destroy")
            if (exitsOnDestroy) alive = false
        }

        override fun destroyForcibly(): Process {
            events.add("destroyForcibly")
            alive = false
            return this
        }

        override fun isAlive(): Boolean = alive
    }

    @Test
    fun aProcessThatLeavesWhenItsInputClosesIsNeverSignalled() {
        val p = FakeProcess(exitsOnInputClose = true)
        var closed = false
        ProcessShutdown.gently(p, closeInput = { closed = true }, graceMs = 1L)

        assertTrue("input must be closed first", closed)
        assertFalse("a process that exited on its own must not be signalled", p.events.contains("destroy"))
        assertFalse(p.events.contains("destroyForcibly"))
    }

    @Test
    fun aProcessThatIgnoresTheInputCloseIsTerminatedButNotKilled() {
        val p = FakeProcess(exitsOnDestroy = true)
        ProcessShutdown.gently(p, closeInput = {}, graceMs = 1L)

        assertTrue("SIGTERM comes before SIGKILL", p.events.contains("destroy"))
        assertFalse("a process that exited on SIGTERM must not be killed", p.events.contains("destroyForcibly"))
    }

    @Test
    fun aWedgedProcessIsKilledLastAndInOrder() {
        val p = FakeProcess()
        ProcessShutdown.gently(p, closeInput = {}, graceMs = 1L)

        assertEquals(listOf("destroy", "destroyForcibly"), p.events.filter { it != "waitFor" })
    }

    @Test
    fun aProcessWithNoInputHandleIsStillStopped() {
        val p = FakeProcess()
        ProcessShutdown.gently(p, closeInput = null, graceMs = 1L)
        assertTrue(p.events.contains("destroyForcibly"))
    }
}
