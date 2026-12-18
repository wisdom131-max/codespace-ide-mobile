package com.codespace.ide.chat.snapshot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * STAGE 4 — the snapshot per turn boundary.
 *
 * Source of the behaviour being matched: OpenCode binds a snapshot to the assistant message
 * (`packages/core/src/session/message-updater.ts:275`) and can revert to that boundary
 * (`packages/core/src/session/revert.ts:27`); Cline keeps a checkpoint per user run with a restore
 * plan carrying files AND messages (`sdk/packages/core/src/session/checkpoint-restore.ts:23`).
 * VN Code records the boundary and CHECKS it; it does not copy a workspace per turn, and no test
 * here may imply that it can restore files.
 */
class TurnSnapshotTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var root: File

    @Test
    fun aBoundarySurvivesARoundTrip() {
        root = tmp.newFolder("chat-turns")
        val snapshot = TurnBoundary.record(
            turnId = "t1", atMs = 1000L, finish = "DONE", state = "completed (DONE)",
            tools = listOf("read_file", "write_file", "read_file"), outcomeChars = 42,
            checkpointDigest = "goal=fix; state=done",
        )
        assertTrue(TurnSnapshotStore.append(root, "c1", snapshot))
        val back = TurnSnapshotStore.forTurn(root, "c1", "t1")
        assertNotNull(back)
        back!!
        assertEquals("t1", back.turnId)
        assertEquals(1000L, back.atMs)
        assertEquals("DONE", back.finish)
        assertEquals("completed (DONE)", back.state)
        assertEquals("tool names are deduplicated, not repeated", listOf("read_file", "write_file"), back.steps)
        assertEquals(42, back.outcomeChars)
        assertTrue("the checkpoint fingerprint must survive", back.checkpointHash.isNotBlank())
    }

    @Test
    fun theRecordCarriesNoTextOfItsOwn() {
        root = tmp.newFolder("chat-turns")
        val secretish = "my api key is sk-test-DO-NOT-STORE"
        val snapshot = TurnBoundary.record(
            turnId = "t1", atMs = 1L, state = "completed", tools = listOf("read_file"),
            outcomeChars = secretish.length, checkpointDigest = secretish,
        )
        TurnSnapshotStore.append(root, "c1", snapshot)
        val raw = TurnSnapshotStore.file(root, "c1").readText()
        assertFalse("the answer's text must never be stored", raw.contains(secretish))
        assertFalse("the checkpoint's words must never be copied", raw.contains("api key"))
        assertTrue("only a fingerprint is kept", snapshot.checkpointHash.length == 16)
    }

    @Test
    fun anEmptyTurnIsRefused() {
        root = tmp.newFolder("chat-turns")
        val empty = TurnBoundary.record(turnId = "", atMs = 1L)
        assertFalse(TurnSnapshotStore.append(root, "c1", empty))
        assertTrue(TurnSnapshotStore.load(root, "c1").isEmpty())
    }

    @Test
    fun theSameTurnIsNeverRecordedTwice() {
        root = tmp.newFolder("chat-turns")
        val s = TurnBoundary.record(turnId = "t1", atMs = 5L, tools = listOf("read_file"))
        TurnSnapshotStore.append(root, "c1", s)
        TurnSnapshotStore.append(root, "c1", s)
        assertEquals(1, TurnSnapshotStore.load(root, "c1").size)
    }

    @Test
    fun aCorruptLineIsSkippedNotThrown() {
        root = tmp.newFolder("chat-turns")
        val s = TurnBoundary.record(turnId = "t1", atMs = 5L, tools = listOf("read_file"))
        TurnSnapshotStore.append(root, "c1", s)
        val f = TurnSnapshotStore.file(root, "c1")
        f.appendText("this is not a snapshot\n\u001F\u001F\u001F\n")
        assertEquals("one good line must still read", 1, TurnSnapshotStore.load(root, "c1").size)
    }

    @Test
    fun aFutureVersionIsIgnoredRatherThanGuessed() {
        assertNull(TurnSnapshot.decode("ts9\u001Ft1\u001F5"))
        assertNull(TurnSnapshot.decode(""))
        assertNull(TurnSnapshot.decode("ts1\u001F\u001F5"))
    }

    @Test
    fun theStoreIsBounded() {
        root = tmp.newFolder("chat-turns")
        for (i in 1..70) {
            TurnSnapshotStore.append(root, "c1", TurnBoundary.record(turnId = "t$i", atMs = i.toLong()))
        }
        val kept = TurnSnapshotStore.load(root, "c1", limit = 500)
        assertEquals("a long conversation must not grow an unbounded file", 60, kept.size)
        assertEquals("the newest boundary is the one kept", "t70", kept.last().turnId)
    }

    @Test
    fun theLatestIsTheNewestBoundary() {
        root = tmp.newFolder("chat-turns")
        TurnSnapshotStore.append(root, "c1", TurnBoundary.record(turnId = "t1", atMs = 10L))
        TurnSnapshotStore.append(root, "c1", TurnBoundary.record(turnId = "t2", atMs = 20L))
        assertEquals("t2", TurnSnapshotStore.latest(root, "c1")?.turnId)
    }

    @Test
    fun conversationsDoNotShareAFile() {
        root = tmp.newFolder("chat-turns")
        TurnSnapshotStore.append(root, "c1", TurnBoundary.record(turnId = "t1", atMs = 1L))
        TurnSnapshotStore.append(root, "c2", TurnBoundary.record(turnId = "t9", atMs = 1L))
        assertEquals(1, TurnSnapshotStore.load(root, "c1").size)
        assertEquals("t9", TurnSnapshotStore.load(root, "c2").single().turnId)
    }

    // ── the grouping the restore path depends on ──────────────────────

    private fun msg(role: String, text: String, turn: String) =
        com.codespace.ide.chat.StoredMessage(role = role, text = text, turnId = turn)

    @Test
    fun onlyAnAssistantReplyCountsAsAnAnswer() {
        val turns = TurnBoundary.groupRestoredTurns(
            messages = listOf(
                msg("assistant", "12345", "t1"),
                msg("user", "ignored", "t1"),
                msg("note", "also ignored", "t1"),
            ),
            steps = emptyList(),
        )
        assertEquals("a note or a user row must never be counted as the answer", 5, turns.getValue("t1").outcomeChars)
    }

    @Test
    fun `the last reply of a turn is its answer, not every attempt added up`() {
        // 2026-12-18 (owner): this used to assert the SUM (5). A retry or a continuation inside one
        // turn leaves more than one assistant message carrying that turn id, so the sum exceeded the
        // length recorded when the turn finished and the restore check reported drift that was never
        // loss. The turn's answer is the reply it ended with.
        val turns = TurnBoundary.groupRestoredTurns(
            messages = listOf(msg("assistant", "abc", "t1"), msg("assistant", "de", "t1")),
            steps = emptyList(),
        )
        assertEquals(2, turns.getValue("t1").outcomeChars)
    }

    @Test
    fun aRowWithNoTurnIsNotAttributedToAnything() {
        val turns = TurnBoundary.groupRestoredTurns(
            messages = listOf(msg("assistant", "abc", ""), msg("assistant", "de", "  ")),
            steps = emptyList(),
        )
        assertTrue("a legacy row without a turn id must not invent one", turns.isEmpty())
    }

    @Test
    fun stepsAreGroupedByTheirOwnTurnAndTheirBookkeepingIsNotWork() {
        val turns = TurnBoundary.groupRestoredTurns(
            messages = emptyList(),
            steps = listOf(
                "t1" to "Read file",
                "t1" to "Write file",
                "t1" to CHECKPOINT_LABEL,
                "t1" to SNAPSHOT_LABEL,
                "t2" to "Build",
                null to "orphan",
            ),
        )
        assertEquals(4, turns.getValue("t1").toolLabels.size)
        assertEquals("the checkpoint and snapshot nodes are not steps of work", 2, turns.getValue("t1").workSteps)
        assertEquals(1, turns.getValue("t2").workSteps)
        assertEquals("an orphan step belongs to no turn", 2, turns.size)
    }

    @Test
    fun aTurnWithStepsAndNoAnswerIsStillPresent() {
        val turns = TurnBoundary.groupRestoredTurns(
            messages = emptyList(), steps = listOf("t1" to "Read file"),
        )
        assertEquals(0, turns.getValue("t1").outcomeChars)
    }

    // ── the integrity half ────────────────────────────────────────────

    @Test
    fun aRestoredTurnThatAgreesReportsNothing() {
        val s = TurnBoundary.record(
            turnId = "t1", atMs = 1L, tools = listOf("read_file", "write_file"),
            outcomeChars = 10, checkpointDigest = "goal=x",
        )
        assertTrue(TurnBoundary.reconcile(s, listOf("read_file", "write_file"), 10, "goal=x").isEmpty())
    }

    @Test
    fun aLostStepIsNamedNotIgnored() {
        val s = TurnBoundary.record(
            turnId = "t1", atMs = 1L, tools = listOf("read_file", "write_file"), outcomeChars = 10,
            stepCount = 3,
        )
        val notes = TurnBoundary.reconcile(s, listOf("Read file", "Write file"), 10, "", restoredStepCount = 2)
        assertEquals(1, notes.size)
        val note = notes.first()
        assertTrue(note, note.contains("ran 3 steps"))
        assertTrue(note, note.contains("1 is missing"))
        assertTrue("the tools it ran are still named", note.contains("read_file"))
    }

    @Test
    fun aTurnThatKeptItsStepsIsNotAccused() {
        val s = TurnBoundary.record(
            turnId = "t1", atMs = 1L, tools = listOf("read_file"), stepCount = 4,
        )
        // The tree stores human labels, not tool names: a count is what can honestly be compared.
        assertTrue(TurnBoundary.reconcile(s, listOf("Read a", "Read b", "Write c", "Build"), 0, "", 4).isEmpty())
    }

    @Test
    fun anUncountedRestoreIsNotTreatedAsLoss() {
        val s = TurnBoundary.record(turnId = "t1", atMs = 1L, tools = listOf("read_file"), stepCount = 5)
        assertTrue(TurnBoundary.reconcile(s, emptyList(), 0, "").isEmpty())
    }

    @Test
    fun theCheckpointIsFoundByFingerprintNotById() {
        // A turn that ran tools takes the tree's id; a turn that ran none takes the checkpoint's own,
        // so the same checkpoint must still be recognised when the two ids differ.
        val digest = "goal=fix the bug; state=completed"
        val s = TurnBoundary.record(turnId = "t1r2", atMs = 1L, checkpointDigest = digest)
        val notes = TurnBoundary.checkRestoredTurn(
            snapshot = s, restoredToolLabels = emptyList(), restoredOutcomeChars = 0,
            checkpointDigests = listOf("goal=something else", digest), restoredStepCount = 0,
        )
        assertTrue("a checkpoint that is present must never be called missing: $notes", notes.isEmpty())
    }

    @Test
    fun aShortenedAnswerIsReported() {
        val s = TurnBoundary.record(turnId = "t1", atMs = 1L, outcomeChars = 500)
        val notes = TurnBoundary.reconcile(s, emptyList(), 120, "")
        assertTrue(notes.any { it.contains("answer length differs") })
    }

    @Test
    fun aMissingCheckpointIsSaidOutLoud() {
        val s = TurnBoundary.record(turnId = "t1", atMs = 1L, checkpointDigest = "goal=x; state=done")
        val notes = TurnBoundary.reconcile(s, emptyList(), 0, "")
        assertTrue(notes.any { it.contains("was not found") })
    }

    @Test
    fun aChangedCheckpointIsReported() {
        val s = TurnBoundary.record(turnId = "t1", atMs = 1L, checkpointDigest = "goal=x")
        val notes = TurnBoundary.reconcile(s, emptyList(), 0, "goal=different")
        assertTrue(notes.any { it.contains("no longer matches") })
    }

    @Test
    fun anUnrecordedLengthIsNotTreatedAsDrift() {
        // A turn recorded before the length was known must not be accused of losing its answer.
        val s = TurnBoundary.record(turnId = "t1", atMs = 1L, outcomeChars = 0)
        assertTrue(TurnBoundary.reconcile(s, emptyList(), 900, "").isEmpty())
    }

    /**
     * 2026-12-17 (owner): "the snapshot error showed when I expanded the thinking tree", and he was
     * right that I had fixed the wrong one. The tree store keeps the newest 120 steps and prunes the
     * rest, so an old turn losing its steps is the store working as designed. Counting that as a
     * failure made every restore of a long conversation report "Snapshot check", which is what he
     * saw. Both directions are pinned: pruned means no verdict, unpruned still reports real loss.
     */
    @Test
    fun `a pruned tree is not evidence that work was lost`() {
        val snapshot = TurnBoundary.record(
            turnId = "t1", atMs = 1L, tools = listOf("read_file"), stepCount = 9,
        )
        val pruned = TurnBoundary.reconcile(
            snapshot = snapshot,
            restoredTools = emptyList(),
            restoredOutcomeChars = 0,
            restoredCheckpointDigest = "",
            restoredStepCount = 0,
            storePruned = true,
        )
        assertEquals("pruning is the store's own bound, not a loss", emptyList<String>(), pruned)
    }

    @Test
    fun `without pruning a missing step is still reported`() {
        val snapshot = TurnBoundary.record(
            turnId = "t1", atMs = 1L, tools = listOf("read_file"), stepCount = 9,
        )
        val notes = TurnBoundary.reconcile(
            snapshot = snapshot,
            restoredTools = emptyList(),
            restoredOutcomeChars = 0,
            restoredCheckpointDigest = "",
            restoredStepCount = 0,
            storePruned = false,
        )
        assertTrue("real loss must still be visible", notes.isNotEmpty())
    }
}

/**
 * 2026-12-18 (owner): "the snapshot issues I think it worsened". Both rules below were reporting
 * drift that was never loss, which is why the check fired on turns that had lost nothing.
 */
class TurnSnapshotNoiseTest {

    private fun msg(role: String, text: String, turn: String) =
        com.codespace.ide.chat.StoredMessage(role = role, text = text, turnId = turn)

    @Test
    fun `a retried reply is the last one, not the sum of every attempt`() {
        // A retry inside one turn leaves more than one assistant message carrying that turn id.
        // Summing them made the restored length exceed the recorded one on every retried turn.
        val turns = TurnBoundary.groupRestoredTurns(
            messages = listOf(
                msg("assistant", "first attempt", "t1"),
                msg("assistant", "the real answer", "t1"),
            ),
            steps = emptyList(),
        )
        assertEquals(
            "the restored answer is the last reply for the turn",
            "the real answer".length,
            turns["t1"]?.outcomeChars,
        )
    }

    @Test
    fun `a pruned checkpoint store is not a missing checkpoint`() {
        val snapshot = TurnBoundary.record(
            turnId = "t1", atMs = 1L, checkpointDigest = "goal=fix; state=done",
        )
        val notes = TurnBoundary.checkRestoredTurn(
            snapshot = snapshot,
            restoredToolLabels = emptyList(),
            restoredOutcomeChars = 0,
            checkpointDigests = emptyList(),
            restoredStepCount = -1,
            checkpointStorePruned = true,
        )
        assertEquals("pruning is the store's own bound, not a loss", emptyList<String>(), notes)
    }

    @Test
    fun `an unpruned store still reports a checkpoint that is genuinely gone`() {
        val snapshot = TurnBoundary.record(
            turnId = "t1", atMs = 1L, checkpointDigest = "goal=fix; state=done",
        )
        val notes = TurnBoundary.checkRestoredTurn(
            snapshot = snapshot,
            restoredToolLabels = emptyList(),
            restoredOutcomeChars = 0,
            checkpointDigests = listOf("goal=something else"),
            restoredStepCount = -1,
            checkpointStorePruned = false,
        )
        assertTrue("a missing checkpoint in an unpruned store is real: $notes", notes.isNotEmpty())
    }
}
