package com.codespace.ide.chat.checkpoint

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Stage A: the checkpoint record must round-trip, stay bounded and survive a corrupt line. */
class CheckpointTest {

    private lateinit var root: File
    private val conversation = "conv-1"

    @Before fun setUp() {
        root = File.createTempFile("ckpt", "").let { it.delete(); it.mkdirs(); it }
    }

    @After fun tearDown() {
        root.deleteRecursively()
    }

    private fun sample(turn: String = "t1") = Checkpoint(
        turnId = turn,
        createdAtMs = 1_700_000_000_000,
        goal = "make tool output cheap",
        state = "archive written, recall missing",
        progress = "measured 1003 tokens per 4KB",
        nextSteps = listOf("add recall tool", "tell the model"),
        decisions = listOf("no model summarisation"),
        blockers = listOf("none"),
    )

    @Test fun roundTripsEveryField() {
        val back = Checkpoint.decode(sample().encode())
        assertEquals(sample(), back)
    }

    @Test fun separatorsInTextCannotBreakTheRecord() {
        val nasty = sample().copy(goal = "line one\nline two\u001Fend", nextSteps = listOf("a\u001Eb"))
        val back = Checkpoint.decode(nasty.encode())!!
        // The property is that text can never forge structure: the record still parses, the field
        // count is intact, and a separator inside an item does not invent a second item.
        assertEquals("t1", back.turnId)
        assertEquals(1, back.nextSteps.size)
        assertFalse(back.goal.contains("\n"))
        assertFalse(back.goal.contains(Checkpoint.FIELD))
    }

    @Test fun aCorruptLineIsSkippedNotThrown() {
        val f = CheckpointStore.file(root, conversation)
        f.parentFile?.mkdirs()
        f.writeText("not a checkpoint\n" + sample().encode() + "\n")
        val loaded = CheckpointStore.load(root, conversation)
        assertEquals(1, loaded.size)
        assertEquals("t1", loaded.first().turnId)
    }

    @Test fun appendKeepsOrderAndLatestWins() {
        CheckpointStore.append(root, conversation, sample("t1"))
        CheckpointStore.append(root, conversation, sample("t2"))
        assertEquals(listOf("t1", "t2"), CheckpointStore.load(root, conversation).map { it.turnId })
        assertEquals("t2", CheckpointStore.latest(root, conversation)?.turnId)
    }

    @Test fun anEmptyCheckpointIsNeverWritten() {
        val wrote = CheckpointStore.append(root, conversation, Checkpoint(turnId = "t1", createdAtMs = 1))
        assertFalse(wrote)
        assertNull(CheckpointStore.latest(root, conversation))
    }

    @Test fun theLogStaysBounded() {
        repeat(60) { i -> CheckpointStore.append(root, conversation, sample("t$i")) }
        val loaded = CheckpointStore.load(root, conversation, limit = 100)
        assertEquals(40, loaded.size)
        assertEquals("t59", loaded.last().turnId)
    }

    @Test fun digestCarriesGoalStateNextAndBlockers() {
        val d = sample().digest()
        assertTrue(d.contains("goal="))
        assertTrue(d.contains("next="))
        assertTrue(d.contains("blocked="))
    }

    @Test fun conversationsDoNotShareALog() {
        CheckpointStore.append(root, "a", sample("t1"))
        CheckpointStore.append(root, "b", sample("t2"))
        assertEquals("t1", CheckpointStore.latest(root, "a")?.turnId)
        assertEquals("t2", CheckpointStore.latest(root, "b")?.turnId)
    }

    @Test
    fun loadAllReadsEveryConversationNewestFirst() {
        val root = kotlin.io.path.createTempDirectory("cp-all").toFile()
        CheckpointStore.append(root, "conv-a", sample().copy(turnId = "a1", createdAtMs = 1_000L))
        CheckpointStore.append(root, "conv-b", sample().copy(turnId = "b1", createdAtMs = 3_000L))
        CheckpointStore.append(root, "conv-a", sample().copy(turnId = "a2", createdAtMs = 2_000L))
        val all = CheckpointStore.loadAll(root, 10)
        assertEquals(listOf("b1", "a2", "a1"), all.map { it.turnId })
    }

    @Test
    fun loadAllOnAMissingRootIsEmpty() {
        val root = kotlin.io.path.createTempDirectory("cp-none").toFile()
        assertTrue(CheckpointStore.loadAll(root, 10).isEmpty())
    }
}
