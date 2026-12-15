package com.codespace.ide.agent

import com.codespace.ide.agent.facts.Fact
import com.codespace.ide.agent.facts.FactScope
import com.codespace.ide.agent.facts.FactsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * MEMORY HISTORY AND SCOPED DELETE (2026-12-05).
 *
 * Source: mem0 `mem0/memory/main.py:1904` `delete_all` (refuses with no filter) and `:1960`
 * `history()` (the past values of one memory). VN Code already wrote the timeline events; what was
 * missing was (a) the key inside the event, so history survived a delete, (b) any way for the model
 * to read it, and (c) a delete that could not pick the wrong fact when two share a key.
 */
class MemoryHistoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = tmp.newFolder("agent_memory")
    }

    private fun history(key: String = "", limit: Int = 20): String =
        AgentMemory.historyIn(dir, key = key, limit = limit, projectId = null)

    // ── the record ────────────────────────────────────────────────────

    @Test
    fun aSaveAppearsAsCreated() {
        AgentMemory.saveIn(dir, "build_flavour", "debug")
        val h = history("build_flavour")
        assertTrue("history must name the event: $h", h.contains("CREATED"))
        assertTrue("history must name the key: $h", h.contains("build_flavour"))
        assertTrue("history must show the value: $h", h.contains("debug"))
    }

    @Test
    fun anOverwriteShowsWhatItReplaced() {
        AgentMemory.saveIn(dir, "build_flavour", "debug")
        AgentMemory.saveIn(dir, "build_flavour", "release")
        val h = history("build_flavour")
        assertTrue("an update must be visible as one: $h", h.contains("UPDATED"))
        assertTrue("the previous value is the whole point: $h", h.contains("\"debug\" -> \"release\""))
    }

    @Test
    fun aDeletedMemoryStillHasItsHistory() {
        // The failure this exists for: the fact is gone, so nothing could say it was ever there.
        AgentMemory.saveIn(dir, "build_flavour", "debug")
        AgentMemory.deleteIn(dir, "build_flavour")
        val h = history("build_flavour")
        assertTrue("a delete must be recorded: $h", h.contains("DELETED"))
        assertFalse("the delete is the newest event, so it must be listed first",
            h.indexOf("DELETED") > h.indexOf("CREATED"))
    }

    @Test
    fun historyIsNewestFirst() {
        AgentMemory.saveIn(dir, "k", "one")
        AgentMemory.saveIn(dir, "k", "two")
        val h = history("k")
        assertTrue("newest first: $h", h.indexOf("UPDATED") < h.indexOf("CREATED"))
    }

    @Test
    fun anUnknownKeySaysItWasNeverHere() {
        AgentMemory.saveIn(dir, "real", "value")
        val h = history("imaginary")
        assertTrue(h.contains("No history for 'imaginary'"))
        assertTrue("the wording must settle the question, not hedge: $h", h.contains("never here"))
    }

    @Test
    fun anEmptyTimelineSaysSo() {
        val h = history()
        assertTrue(h.contains("No memory events recorded yet"))
    }

    @Test
    fun theKeyLookupIgnoresCase() {
        AgentMemory.saveIn(dir, "Build_Flavour", "debug")
        assertTrue(history("build_flavour").contains("Build_Flavour"))
    }

    @Test
    fun theWholeTimelineCoversEveryKey() {
        AgentMemory.saveIn(dir, "one", "a")
        AgentMemory.saveIn(dir, "two", "b")
        val h = history()
        assertTrue(h.contains("one"))
        assertTrue(h.contains("two"))
    }

    @Test
    fun theLimitIsHonouredAndSaidOutLoud() {
        // Three different keys, because events are idempotent per (type, subject, millisecond):
        // six saves of ONE key inside the same millisecond collapse by design, and a test that
        // assumed otherwise would be asserting that history can be duplicated.
        AgentMemory.saveIn(dir, "k1", "a")
        AgentMemory.saveIn(dir, "k2", "b")
        AgentMemory.saveIn(dir, "k3", "c")
        val h = history("", limit = 2)
        assertTrue("the note must admit truncation: $h", h.contains("Showing the newest 2"))
        assertTrue("the cap must be stated: $h", h.contains("of 3 events"))
    }

    @Test
    fun anAbsurdLimitIsClampedNotObeyed() {
        AgentMemory.saveIn(dir, "k", "v")
        // 0 would otherwise show nothing at all and read as "no history".
        assertTrue(history("k", limit = 0).contains("CREATED"))
        assertTrue(history("k", limit = 999).contains("CREATED"))
    }

    @Test
    fun theHistoryNeverInventsADate() {
        AgentMemory.saveIn(dir, "k", "v")
        // The event time is real, so a real date is printed; an unknown one says so instead.
        assertTrue(history("k").contains("-"))
        assertFalse("no fabricated 'unknown' when a real time exists", history("k").contains("date unknown"))
    }

    // ── scoped delete ─────────────────────────────────────────────────

    private fun twoFactsSharingAKey(): Pair<String, String> {
        val user = Fact(
            id = "f_user0000000000000001",
            content = "user scope value",
            scope = FactScope.USER,
            legacyKey = "shared_key",
        )
        val project = Fact(
            id = "f_proj0000000000000002",
            content = "project scope value",
            scope = FactScope.PROJECT,
            projectId = "p1",
            legacyKey = "shared_key",
        )
        FactsStore.writeTo(dir, listOf(user, project))
        return user.id to project.id
    }

    @Test
    fun anAmbiguousKeyDeletesNothingAndNamesTheIds() {
        val (a, b) = twoFactsSharingAKey()
        val out = AgentMemory.deleteIn(dir, "shared_key")
        assertTrue("an arbitrary choice must not be made: $out", out.contains("nothing was deleted"))
        assertTrue(out.contains(a))
        assertTrue(out.contains(b))
        assertEquals("both facts must survive", 2, FactsStore.loadFrom(dir).size)
    }

    @Test
    fun anExactIdStillDeletesOneFact() {
        val (a, _) = twoFactsSharingAKey()
        val out = AgentMemory.deleteIn(dir, a)
        assertTrue(out, out.contains("Deleted 1 and verified 0 remain"))
        assertEquals(1, FactsStore.loadFrom(dir).size)
    }

    @Test
    fun aSingleMatchDeletesNormally() {
        AgentMemory.saveIn(dir, "only_one", "value")
        val out = AgentMemory.deleteIn(dir, "only_one")
        assertTrue(out, out.contains("Deleted 1 and verified 0 remain"))
        assertEquals(0, FactsStore.loadFrom(dir).size)
    }

    @Test
    fun aKeyThatIsNotThereSaysSo() {
        AgentMemory.saveIn(dir, "present", "value")
        assertTrue(AgentMemory.deleteIn(dir, "absent").contains("No memory found"))
    }
}
