package com.codespace.ide.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MCP-FIX (2026-12-21, owner: "I saw this error while trying rea on mine so fix the error because I
 * think it might affect just more than only rea").
 *
 * The device error was: `proot error: 'proot' not found (root = /, cwd = /, $PATH=/product/bin:...)`.
 * Cause: the MCP session passed buildProotArgs() element 0, the argv[0] NAME "proot", to
 * ProcessBuilder. proot stops parsing options at the first non-option argument, so "proot" became the
 * program to run and --rootfs and everything after it became arguments to that program. Every stdio
 * MCP server failed this way.
 */
class McpSpawnArgvTest {

    private fun realArgs() = ProotInstaller.buildProotArgs(
        rootfs = "/data/user/0/app/files/ubuntu-rootfs",
        tmpDir = "/data/user/0/app/cache/proot-tmp",
        hostFiles = "/data/user/0/app/files",
        selinuxDir = "/data/user/0/app/cache/fake-selinux",
        initialGuestCwd = null,
    )

    @Test
    fun `the name placeholder is dropped for a ProcessBuilder launch`() {
        val args = realArgs()
        assertEquals("proot", args[0])
        val argv = ProotInstaller.processArgv("/native/libproot.so", args)
        assertFalse("argv[0] must not be the name placeholder", argv[0] == "proot")
        assertEquals("--kill-on-exit", argv[0])
    }

    @Test
    fun `the real proot options survive and still come before the command`() {
        val argv = ProotInstaller.processArgv("/native/libproot.so", realArgs())
        val rootfs = argv.indexOfFirst { it.startsWith("--rootfs=") }
        val bash = argv.indexOf("/bin/bash")
        assertTrue("--rootfs must be present", rootfs >= 0)
        assertTrue("the command must come after proot's own options", rootfs < bash)
        // the old failing shape: proot would have seen "proot" first and never read --rootfs
        assertTrue("the guest shell is the last thing proot is asked to run", bash > 0)
    }

    @Test
    fun `an executable path in element zero is dropped too`() {
        val argv = ProotInstaller.processArgv(
            "/native/libproot.so",
            arrayOf("/native/libproot.so", "--kill-on-exit", "/bin/bash"),
        )
        assertEquals("--kill-on-exit", argv[0])
    }

    @Test
    fun `an already clean array is left exactly as it was`() {
        val clean = arrayOf("--kill-on-exit", "--rootfs=/r", "/bin/bash", "-c", "npx x")
        assertEquals(clean.toList(), ProotInstaller.processArgv("/native/libproot.so", clean).toList())
    }

    @Test
    fun `a missing runtime names what is absent instead of printing a PATH complaint`() {
        val missing = ProotInstaller.missingRuntimePieces(
            prootPath = "/nonexistent/libproot.so",
            loaderPath = "/nonexistent/libproot-loader.so",
            bashPath = "/nonexistent/usr/bin/bash",
        )
        assertEquals(listOf("proot launcher", "proot loader", "Ubuntu shell"), missing)
    }

    @Test
    fun `a present runtime reports nothing missing`() {
        val dir = createTempDir()
        val a = java.io.File(dir, "libproot.so").apply { writeText("x") }
        val b = java.io.File(dir, "libproot-loader.so").apply { writeText("x") }
        val c = java.io.File(dir, "bash").apply { writeText("x") }
        assertTrue(
            ProotInstaller.missingRuntimePieces(a.absolutePath, b.absolutePath, c.absolutePath).isEmpty(),
        )
    }
}
