package com.codespace.ide.chat.snapshot

import com.codespace.ide.chat.StoredMessage
import com.codespace.ide.util.VersionHistoryV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The conversation half of a revert, and the applier that puts files back. Both are pure enough
 *  to prove on the JVM: no Context, no Compose. */
class TurnTruncateTest {

    private fun root(): File = Files.createTempDirectory("truncate-test").toFile()

    private fun msg(role: String, text: String, turn: String) =
        StoredMessage(role = role, text = text, turnId = turn)

    private fun conversation() = listOf(
        msg("user", "first ask", "t1"),
        msg("assistant", "first answer", "t1"),
        msg("user", "second ask", "t2"),
        msg("assistant", "second answer", "t2"),
        msg("user", "third ask", "t3"),
    )

    @Test
    fun theBoundaryAskSurvivesAndEverythingAfterItGoes() {
        val kept = TurnTruncate.survivors(conversation(), "t2")
        // Everything before the ask, the ask itself, and nothing of the turn being reverted: the
        // answer it produced is exactly what a revert removes (Cline's slice(0, index + 1)).
        assertEquals(3, kept.size)
        assertEquals("the ask that started the turn is kept", "second ask", kept.last().text)
        assertTrue("the reverted turn's answer must be gone", kept.none { it.text == "second answer" })
    }

    @Test
    fun anUnknownTurnKeepsEverythingRatherThanGuessing() {
        val all = conversation()
        assertEquals(all.size, TurnTruncate.survivors(all, "not-a-turn").size)
        assertEquals(-1, TurnTruncate.keepCount(all, "not-a-turn"))
        assertEquals(-1, TurnTruncate.keepCount(all, ""))
    }

    @Test
    fun onlySurvivingTurnsKeepTheirTreeSteps() {
        val surviving = TurnTruncate.survivingTurns(TurnTruncate.survivors(conversation(), "t2"))
        assertEquals(setOf("t1", "t2"), surviving)
        val indices = TurnTruncate.keptStepIndices(listOf("t1", "t2", "t3", null, ""), surviving)
        assertEquals("t3 is gone, orphans stay", listOf(0, 1, 3, 4), indices)
    }

    @Test
    fun boundariesAfterTheRevertedTurnAreDropped() {
        val snaps = listOf(
            TurnSnapshot("t1", 100L), TurnSnapshot("t2", 200L), TurnSnapshot("t3", 300L),
        )
        assertEquals(listOf("t1", "t2"), TurnTruncate.survivingSnapshots(snaps, 200L).map { it.turnId })
        assertEquals("an unknown boundary drops nothing", 3, TurnTruncate.survivingSnapshots(snaps, 0L).size)
    }

    // ── the applier ───────────────────────────────────────────────────

    private fun savedCopy(root: File, path: String, content: String, atMs: Long): File {
        val dir = VersionHistoryV2.v2DirFor(root, File(root, path).absolutePath)
            ?: error("no v2 dir for " + path)
        dir.mkdirs()
        val f = File(dir, "copy" + atMs + ".bak")
        f.writeText(content)
        f.setLastModified(atMs)
        return f
    }

    private fun plan(root: File, path: String, atMs: Long = 1_000_000L): RevertPlan {
        val snapshot = TurnSnapshot(turnId = "t1", atMs = atMs, files = listOf(path))
        return TurnRevert.plan(snapshot, root, listOf("t1"), busy = false)
    }

    @Test
    fun theSavedCopyIsWhatEndsUpOnDisk() {
        val root = root()
        savedCopy(root, "src/a.kt", "old content", 900_000L)
        File(root, "src").mkdirs()
        File(root, "src/a.kt").writeText("content the turn wrote")
        val result = TurnRevert.apply(plan(root, "src/a.kt"), root)
        assertTrue(result.describe(), result.ok)
        assertEquals("old content", File(root, "src/a.kt").readText())
    }

    @Test
    fun theContentBeingReplacedIsSavedFirstSoTheRevertCanBeUndone() {
        val root = root()
        savedCopy(root, "src/a.kt", "old content", 900_000L)
        File(root, "src").mkdirs()
        File(root, "src/a.kt").writeText("content the turn wrote")
        val result = TurnRevert.apply(plan(root, "src/a.kt"), root)
        assertTrue(result.ok)
        val safety = result.restored.single().safetyCopy
        assertTrue("a safety copy must exist", safety != null && safety.isFile)
        assertEquals("content the turn wrote", safety!!.readText())
    }

    @Test
    fun aRefusedPlanChangesNothing() {
        val root = root()
        File(root, "src").mkdirs()
        File(root, "src/a.kt").writeText("untouched")
        val refused = TurnRevert.plan(TurnSnapshot("t1", 1L, files = listOf("src/a.kt")), root, listOf("t1"), busy = true)
        val result = TurnRevert.apply(refused, root)
        assertFalse(result.ok)
        assertEquals("untouched", File(root, "src/a.kt").readText())
    }

    @Test
    fun aMissingSavedCopyIsReportedNotFaked() {
        val root = root()
        File(root, "src").mkdirs()
        File(root, "src/a.kt").writeText("current")
        val copy = savedCopy(root, "src/a.kt", "old", 900_000L)
        val prepared = plan(root, "src/a.kt")
        copy.delete()
        val result = TurnRevert.apply(prepared, root)
        assertFalse(result.ok)
        assertTrue(result.describe().contains("saved copy is gone"))
        assertEquals("current", File(root, "src/a.kt").readText())
    }

    @Test
    fun aMissingParentFolderIsCreatedRatherThanFailing() {
        val root = root()
        savedCopy(root, "deep/nested/a.kt", "old", 900_000L)
        val result = TurnRevert.apply(plan(root, "deep/nested/a.kt"), root)
        assertTrue(result.describe(), result.ok)
        assertEquals("old", File(root, "deep/nested/a.kt").readText())
    }

    @Test
    fun aPlanWithNoFilesStillApplies() {
        val root = root()
        val snapshot = TurnSnapshot("t1", 1L, files = emptyList())
        val p = TurnRevert.plan(snapshot, root, listOf("t1"), busy = false)
        val result = TurnRevert.apply(p, root)
        assertTrue(result.ok)
        assertTrue(result.restored.isEmpty())
    }
}
