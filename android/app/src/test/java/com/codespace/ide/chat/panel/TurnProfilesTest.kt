package com.codespace.ide.chat.panel

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * G35 (2026-12-21). The per-turn timing profile, which Codex records and this app did not
 * (core/src/tasks/mod.rs:900-960: started_at, duration_ms, time_to_first_token_ms, and a
 * ThreadIdleCause of Completed / Interrupted / Failed).
 */
class TurnProfilesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun completed(
        id: String = "turn-1",
        error: String? = null,
        durationMs: Long = 4_000L,
        ttft: Long? = 250L,
    ) = TurnEvent.Completed(
        turnId = id,
        clientTurnId = "gen-3",
        startedAtMs = 1_000L,
        completedAtMs = 1_000L + durationMs,
        durationMs = durationMs,
        timeToFirstTokenMs = ttft,
        lastAgentMessage = "done",
        error = error,
    )

    @Test
    fun aStartedEventHasNoProfile() {
        assertNull(TurnProfiles.of(TurnEvent.Started("t", "gen-1", 5L)))
    }

    @Test
    fun aCompletedTurnRecordsCompletedOrFailedFromItsError() {
        assertEquals(TurnIdleCause.COMPLETED, TurnProfiles.of(completed())!!.idleCause)
        assertEquals(TurnIdleCause.FAILED, TurnProfiles.of(completed(error = "429"))!!.idleCause)
    }

    @Test
    fun aStopRecordsInterruptedWithItsReason() {
        val aborted = TurnEvent.Aborted(
            turnId = "t", clientTurnId = "gen-2", startedAtMs = 0L, completedAtMs = 900L,
            durationMs = 900L, reason = TurnAbortReason.INTERRUPTED, error = null,
        )
        val profile = TurnProfiles.of(aborted)!!
        assertEquals(TurnIdleCause.INTERRUPTED, profile.idleCause)
        assertEquals("aborted:interrupted", profile.outcome)
    }

    @Test
    fun theLineSurvivesQuotesNewlinesAndNulls() {
        val profile = TurnProfiles.of(
            completed(error = "provider said \"no\"\nthen closed"),
        )!!
        val line = TurnProfiles.encode(profile)
        assertTrue("one row must stay one line", !line.contains("\n"))
        val back = TurnProfiles.parse(line)!!
        assertEquals("provider said \"no\"\nthen closed", back.error)
        assertEquals(profile, back)
    }

    @Test
    fun aProfileWithoutOptionalFieldsRoundTrips() {
        val profile = TurnProfiles.of(completed(ttft = null))!!
        val back = TurnProfiles.parse(TurnProfiles.encode(profile))!!
        assertNull(back.timeToFirstTokenMs)
        assertEquals(profile, back)
    }

    @Test
    fun anUnreadableRowIsSkippedNotFatal() {
        val file = temp.newFile(TurnProfiles.FILE)
        file.writeText("not json\n{\"turnId\":\"ok\",\"durationMs\":10}\n")
        val rows = TurnProfiles.recent(file)
        assertEquals(1, rows.size)
        assertEquals("ok", rows.single().turnId)
        assertEquals(10L, rows.single().durationMs)
    }

    @Test
    fun appendingKeepsTheNewestAndRotatesTheFile() {
        val file = File(temp.root, TurnProfiles.FILE)
        repeat(TurnProfiles.MAX_ROWS * 2 + 5) { i ->
            TurnProfiles.append(file, TurnProfiles.of(completed(id = "t" + i))!!)
        }
        val lines = file.readLines().filter { it.isNotBlank() }
        assertTrue("the file must be capped, was " + lines.size, lines.size <= TurnProfiles.MAX_ROWS)
        val rows = TurnProfiles.recent(file, 5)
        assertEquals("t" + (TurnProfiles.MAX_ROWS * 2 + 4), rows.last().turnId)
    }

    @Test
    fun theSummarySaysHowTurnsEnded() {
        val file = File(temp.root, TurnProfiles.FILE)
        assertTrue(TurnProfiles.summary(file).contains("No turns recorded"))
        TurnProfiles.append(file, TurnProfiles.of(completed(id = "a", durationMs = 2_000L))!!)
        TurnProfiles.append(file, TurnProfiles.of(completed(id = "b", error = "x", durationMs = 4_000L))!!)
        val summary = TurnProfiles.summary(file)
        assertTrue("summary must count completions: " + summary, summary.contains("1 completed"))
        assertTrue("summary must count failures: " + summary, summary.contains("1 failed"))
    }
}
