package com.codespace.ide.chat.snapshot

import com.codespace.ide.util.VersionHistoryV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The revert planner copies nothing and deletes nothing, so it can be proved on the JVM.
 * These tests pin the two rules that matter: a plan is all-or-nothing, and the conversation keeps
 * the boundary ask (Cline's `slice(0, index + 1)`).
 */
class TurnRevertTest {

    private fun tempRoot(): File = Files.createTempDirectory("revert-test").toFile()

    private fun snapshot(
        turnId: String = "t100r1",
        atMs: Long = 1_000_000L,
        files: List<String> = listOf("src/a.kt"),
    ) = TurnSnapshot(turnId = turnId, atMs = atMs, files = files)

    /** A saved copy of [path], stamped [atMs], in the canonical v2 group directory. */
    private fun copyOf(root: File, path: String, atMs: Long, name: String): File {
        val dir = VersionHistoryV2.v2DirFor(root, File(root, path).absolutePath)
            ?: error("no v2 dir for " + path + " under " + root)
        dir.mkdirs()
        val f = File(dir, name)
        f.writeText("content " + name)
        f.setLastModified(atMs)
        return f
    }

    @Test
    fun aRunningTurnIsNeverReverted() {
        val plan = TurnRevert.plan(snapshot(), tempRoot(), listOf("t100r1"), busy = true)
        assertFalse(plan.canApply)
        assertTrue("the reason must say a turn is running", plan.describe().contains("still running"))
    }

    @Test
    fun aTurnThatLeftTheConversationIsRefusedRatherThanHalfDone() {
        val plan = TurnRevert.plan(snapshot(), tempRoot(), listOf("other-turn"), busy = false)
        assertFalse(plan.canApply)
        assertEquals(-1, plan.keepMessages)
        assertTrue(plan.describe().contains("no longer in this conversation"))
    }

    @Test
    fun theBoundaryAskIsKept() {
        val root = tempRoot()
        copyOf(root, "src/a.kt", 999_000L, "a.kt.1.bak")
        val ids = listOf("t1r1", "t2r1", "t100r1", "t101r1")
        val plan = TurnRevert.plan(snapshot(), root, ids, busy = false)
        assertTrue(plan.canApply)
        // The ask that started the turn survives, and everything after it goes.
        assertEquals(3, plan.keepMessages)
    }

    @Test
    fun theCopyChosenIsTheNewestOneTakenBeforeTheTurn() {
        val root = tempRoot()
        val old = copyOf(root, "src/a.kt", 100_000L, "a.kt.1.bak")
        val before = copyOf(root, "src/a.kt", 900_000L, "a.kt.2.bak")
        copyOf(root, "src/a.kt", 2_000_000L, "a.kt.3.bak") // after the turn: must not be chosen
        val plan = TurnRevert.plan(snapshot(atMs = 1_000_000L), root, listOf("t100r1"), busy = false)
        assertEquals(1, plan.restores.size)
        assertEquals(before.name, plan.restores[0].snapshot.name)
        assertFalse("the older copy is not the one", plan.restores[0].snapshot.name == old.name)
    }

    @Test
    fun oneMissingCopyRefusesTheWholePlan() {
        val root = tempRoot()
        copyOf(root, "src/a.kt", 900_000L, "a.kt.1.bak")
        // src/b.kt has no saved copy at all.
        val plan = TurnRevert.plan(
            snapshot(files = listOf("src/a.kt", "src/b.kt")), root, listOf("t100r1"), busy = false,
        )
        assertFalse("a half-restored workspace is worse than an untouched one", plan.canApply)
        assertEquals(1, plan.restores.size)
        assertEquals(1, plan.refusals.size)
        assertTrue(plan.refusals[0].contains("src/b.kt"))
    }

    @Test
    fun aTurnThatWroteNothingStillRevertsTheConversation() {
        val plan = TurnRevert.plan(snapshot(files = emptyList()), tempRoot(), listOf("t1r1", "t100r1"), busy = false)
        assertTrue(plan.canApply)
        assertTrue(plan.restores.isEmpty())
        assertEquals(2, plan.keepMessages)
        assertTrue(plan.describe().contains("no files to restore"))
    }

    @Test
    fun noRootAndNoBoundaryTimeFindNoCopyInsteadOfGuessing() {
        assertNull(TurnRevert.newestCopyBefore(null, "src/a.kt", 1_000_000L))
        val root = tempRoot()
        copyOf(root, "src/a.kt", 900_000L, "a.kt.1.bak")
        assertNull(TurnRevert.newestCopyBefore(root, "src/a.kt", 0L))
    }

    @Test
    fun theDescriptionNamesWhatWillHappen() {
        val root = tempRoot()
        copyOf(root, "src/a.kt", 900_000L, "a.kt.1.bak")
        val plan = TurnRevert.plan(snapshot(), root, listOf("t100r1"), busy = false)
        val text = plan.describe()
        assertTrue(text, text.contains("restores 1 file"))
        assertTrue(text, text.contains("keeps 1 messages"))
    }

    @Test
    fun theFileSetSurvivesTheRecordRoundTrip() {
        val back = TurnSnapshot.decode(snapshot(files = listOf("src/a.kt", "src/b.kt")).encode())!!
        assertEquals(listOf("src/a.kt", "src/b.kt"), back.files)
    }

    @Test
    fun anOversizedFileSetIsBoundedOnWrite() {
        val many = (1..40).map { "src/f" + it + ".kt" }
        val back = TurnSnapshot.decode(snapshot(files = many).encode())!!
        assertEquals(TurnSnapshot.MAX_FILES, back.files.size)
    }
}
