package com.codespace.ide.agent.patches

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** E10: the patch format, its atomicity, and the refusals. */
class CodexPatchTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun root(): File = tmp.newFolder("proj")

    @Test
    fun onePatchUpdatesTwoFilesAndAddsOne() {
        val root = root()
        val caller = File(root, "Caller.kt").apply { writeText("val a = 1\nval b = 2\n") }
        val test = File(root, "CallerTest.kt").apply { writeText("assertEquals(1, a)\n") }
        val patch = """
            *** Begin Patch
            *** Update File: Caller.kt
            -val a = 1
            +val a = 10
            *** Update File: CallerTest.kt
            -assertEquals(1, a)
            +assertEquals(10, a)
            *** Add File: notes.md
            +changed a
            *** End Patch
        """.trimIndent()
        val out = CodexPatch.apply(root, patch)
        assertTrue(out.toString(), out is CodexPatch.Outcome.Ok)
        assertTrue(caller.readText().contains("val a = 10"))
        assertTrue(test.readText().contains("assertEquals(10, a)"))
        assertEquals("changed a\n", File(root, "notes.md").readText())
    }

    @Test
    fun aMismatchInTheSecondFileLeavesTheFirstUntouched() {
        val root = root()
        val caller = File(root, "Caller.kt").apply { writeText("val a = 1\n") }
        File(root, "Other.kt").writeText("something else\n")
        val patch = """
            *** Begin Patch
            *** Update File: Caller.kt
            -val a = 1
            +val a = 2
            *** Update File: Other.kt
            -this line does not exist
            +whatever
            *** End Patch
        """.trimIndent()
        val out = CodexPatch.apply(root, patch)
        assertTrue(out.toString(), out is CodexPatch.Outcome.Refused)
        assertEquals("the first file must be untouched", "val a = 1\n", caller.readText())
    }

    @Test
    fun deletingAFileRemovesIt() {
        val root = root()
        val dead = File(root, "Dead.kt").apply { writeText("gone\n") }
        val out = CodexPatch.apply(root, "*** Begin Patch\n*** Delete File: Dead.kt\n*** End Patch")
        assertTrue(out.toString(), out is CodexPatch.Outcome.Ok)
        assertFalse(dead.exists())
    }

    @Test
    fun addingAFileThatExistsIsRefused() {
        val root = root()
        File(root, "here.md").writeText("already\n")
        val out = CodexPatch.apply(root, "*** Begin Patch\n*** Add File: here.md\n+x\n*** End Patch")
        assertTrue(out.toString(), out is CodexPatch.Outcome.Refused)
        assertEquals("already\n", File(root, "here.md").readText())
    }

    @Test
    fun aPathOutsideTheProjectIsRefused() {
        val root = root()
        val out = CodexPatch.apply(
            root,
            "*** Begin Patch\n*** Add File: ../escape.txt\n+no\n*** End Patch",
        )
        assertTrue(out.toString(), out is CodexPatch.Outcome.Refused)
        assertFalse(File(root.parentFile, "escape.txt").exists())
    }

    @Test
    fun aPatchWithNoEndMarkerIsRefusedRatherThanGuessed() {
        val out = CodexPatch.apply(root(), "*** Begin Patch\n*** Add File: a.md\n+x\n")
        assertTrue(out.toString(), out is CodexPatch.Outcome.Refused)
    }

    @Test
    fun textThatIsNotAPatchIsNotParsedAsOne() {
        assertEquals(null, CodexPatch.parse("just a normal string"))
    }

    @Test
    fun contextLinesAnchorTheHunkSoTheRightLineChanges() {
        val root = root()
        val file = File(root, "f.txt").apply { writeText("a\nTARGET\nb\n") }
        val patch = "*** Begin Patch\n*** Update File: f.txt\n@@\n TARGET\n-x\n+y\n*** End Patch"
        // The hunk names a context line plus a change that is not adjacent: it must refuse.
        assertTrue(CodexPatch.apply(root, patch) is CodexPatch.Outcome.Refused)
        assertEquals("a\nTARGET\nb\n", file.readText())
    }

    @Test
    fun theCountsAreReportedForTheModelToQuote() {
        val root = root()
        File(root, "c.txt").writeText("one\ntwo\n")
        val patch = "*** Begin Patch\n*** Update File: c.txt\n-one\n+1\n-two\n+2\n*** End Patch"
        val out = CodexPatch.apply(root, patch) as CodexPatch.Outcome.Ok
        assertEquals(2, out.added)
        assertEquals(2, out.removed)
    }

    // ---- E10 fix-up (2026-12-20): the three claims audited against their source ----

    @Test
    fun aHunkIndentedDifferentlyStillLandsTheWayTheirThreePassSeekAllows() {
        val root = tmp.newFolder()
        val f = File(root, "a.txt")
        // The file uses 8-space indentation; the patch uses 4. Their second and third passes exist
        // for exactly this, and an exact-only match would refuse a patch that is obviously right.
        f.writeText("fun main() {\n        val x = 1\n        val y = 2\n}\n")
        val patch = """
            *** Begin Patch
            *** Update File: a.txt
            @@ fun main() {
                 val x = 1
            -    val y = 2
            +    val y = 3
            *** End Patch
        """.trimIndent()
        val out = CodexPatch.apply(root, patch)
        assertTrue("applied: " + out, out is CodexPatch.Outcome.Ok)
        assertTrue("value replaced", f.readText().contains("val y = 3"))
    }

    @Test
    fun twoIdenticalBlocksArePatchedInOrderRatherThanBothHittingTheFirst() {
        val root = tmp.newFolder()
        val f = File(root, "a.txt")
        f.writeText("start\nold\nmid\nold\nend\n")
        val patch = """
            *** Begin Patch
            *** Update File: a.txt
            @@
             start
            -old
            +first
            @@
             mid
            -old
            +second
            *** End Patch
        """.trimIndent()
        val out = CodexPatch.apply(root, patch)
        assertTrue("applied: " + out, out is CodexPatch.Outcome.Ok)
        assertEquals("start\nfirst\nmid\nsecond\nend\n", f.readText())
    }

    @Test
    fun anAbsolutePathInsideTheProjectIsAcceptedAsItIsInTheirTests() {
        val root = tmp.newFolder()
        val f = File(root, "abs.txt")
        f.writeText("one\n")
        val patch = "*** Begin Patch\n*** Update File: " + f.absolutePath + "\n@@\n-one\n+two\n*** End Patch\n"
        val out = CodexPatch.apply(root, patch)
        assertTrue("applied: " + out, out is CodexPatch.Outcome.Ok)
        assertEquals("two\n", f.readText())
    }

    @Test
    fun anAbsolutePathOutsideTheProjectIsStillRefusedAndNothingIsWritten() {
        val root = tmp.newFolder()
        val outside = File(root.parentFile, "escaped-" + System.nanoTime() + ".txt")
        val patch = "*** Begin Patch\n*** Add File: " + outside.absolutePath + "\n+x\n*** End Patch\n"
        val out = CodexPatch.apply(root, patch)
        assertTrue("refused: " + out, out is CodexPatch.Outcome.Refused)
        assertFalse("nothing written outside the project", outside.exists())
    }
}
