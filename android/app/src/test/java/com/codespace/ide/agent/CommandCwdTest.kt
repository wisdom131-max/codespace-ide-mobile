package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-18 (owner, the "bridge" folder): "he tried running rm -rf bridge but the output was nothing
 * 'no output' ... he said the results showed that the folder had been deleted but he checked and it
 * still existed".
 *
 * Commands run in the proot guest while the panel advertises host paths, so an unmapped working
 * directory used to fall back to guest HOME in silence. Each case below is one way that can happen.
 */
class CommandCwdTest {

    @Test
    fun noWorkdirMeansTheGuestHome() {
        val d = CommandCwd.decide(null, null)
        assertTrue(d is CommandCwd.Decision.Guest)
        assertEquals("", (d as CommandCwd.Decision.Guest).path)
    }

    @Test
    fun aMappedHostPathRunsAtItsGuestEquivalent() {
        val d = CommandCwd.decide("/storage/emulated/0/projects", "/sdcard/projects")
        assertEquals("/sdcard/projects", (d as CommandCwd.Decision.Guest).path)
    }

    @Test
    fun aPathAlreadyInGuestFormRunsAsGiven() {
        val d = CommandCwd.decide("/root/bridge", null)
        assertEquals("/root/bridge", (d as CommandCwd.Decision.Guest).path)
    }

    @Test
    fun anUnmappedHostPathIsRefusedRatherThanRunSomewhereElse() {
        val d = CommandCwd.decide("/data/user/0/com.codespace.ide/files/bridge", null)
        assertTrue("a host path with no guest mount must not run", d is CommandCwd.Decision.Refuse)
    }

    @Test
    fun theRefusalSaysWhatIsMountedAndWhatToDoInstead() {
        val message = (CommandCwd.decide("/data/user/0/com.codespace.ide/files/bridge", null)
            as CommandCwd.Decision.Refuse).message
        assertTrue("it must name the path that was refused", message.contains("/data/user/0/com.codespace.ide/files/bridge"))
        assertTrue("it must say the guest is where commands run", message.contains("Ubuntu guest"))
        assertTrue("it must list a real mount", message.contains("/host-files"))
        assertTrue("it must forbid the repeat", message.contains("Do not repeat this exact call"))
        assertTrue("it must not claim the command failed", !message.contains("FAILED"))
    }

    /**
     * C4/C5 (2026-12-19). Owner: "it always uses slash root ... It doesn't even look up the location
     * of the terminal before it starts working". A result that does not say where it ran is what let
     * that happen silently.
     */
    @Test
    fun aCommandWithNoWorkdirSaysItRanInTheGuestHome() {
        val line = CommandCwd.whereLine(null, "/data/app/workspace", "/host-files/workspace")
        assertTrue(line.contains("/root"))
        assertTrue(line.contains("no workdir"))
        assertTrue(line.contains("/host-files/workspace"))
    }

    @Test
    fun aCommandWithAWorkdirNamesItAndTheProject() {
        val line = CommandCwd.whereLine("/root/project", "/data/app/workspace", "/host-files/workspace")
        assertTrue(line.contains("Where this ran: /root/project"))
        assertTrue(line.contains("Active project: /data/app/workspace (in the guest: /host-files/workspace)"))
    }

    @Test
    fun noOpenProjectIsStatedRatherThanLeftBlank() {
        val line = CommandCwd.whereLine("/root", null, null)
        assertTrue(line.contains("no project folder is open"))
    }

    @Test
    fun anUnmappedProjectStillNamesItsHostPath() {
        val line = CommandCwd.whereLine("/root", "/sdcard/thing", null)
        assertTrue(line.contains("/sdcard/thing"))
        assertFalse(line.contains("in the guest: null"))
    }
}
