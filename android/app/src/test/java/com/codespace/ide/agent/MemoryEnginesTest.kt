package com.codespace.ide.agent

import com.codespace.ide.agent.facts.Fact
import com.codespace.ide.agent.facts.FactKind
import com.codespace.ide.agent.facts.FactScope
import com.codespace.ide.agent.facts.MemoryLabels
import com.codespace.ide.agent.facts.MemorySummary
import com.codespace.ide.agent.facts.SecretScan
import com.codespace.ide.agent.facts.StructureIndex
import com.codespace.ide.agent.facts.WorkingOn
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 2026-12-15 (owner): the four engines the comparison called for, tested on the local engine. */
class MemoryEnginesTest {

    @get:Rule val tmp = TemporaryFolder()

    // ---- secrets ----

    @Test fun aRealTokenIsNamedNotEchoed() {
        val why = SecretScan.detect("here is sk-ant-api03-abcdefghijklmnopqrstuvwxyz123456")
        assertEquals("an Anthropic API key", why)
        val refusal = SecretScan.refusal("ghp_" + "a".repeat(40))
        assertNotNull(refusal)
        assertTrue("the refusal names the kind", refusal!!.contains("a GitHub token"))
        assertFalse("the refusal never repeats the secret", refusal.contains("ghp_"))
    }

    @Test fun ordinaryTextIsNotASecret() {
        assertTrue(SecretScan.clean("the build command is ./gradlew :app:assembleDevDebug"))
        assertNull(SecretScan.detect("the release keystore lives in the drive folder"))
    }

    // ---- labels ----

    private fun f(content: String, kind: FactKind = FactKind.OBSERVATION) =
        Fact(id = "i", content = content, scope = FactScope.USER, kind = kind)

    @Test fun theRowLabelSeparatesDecisionInstructionAndFact() {
        assertEquals("Decision", MemoryLabels.of(f("We decided to keep the gate single")))
        assertEquals("Instruction", MemoryLabels.of(f("Always stage explicit paths")))
        assertEquals("Fact", MemoryLabels.of(f("The repo lives under codespace-ide-mobile")))
        assertEquals("Summary", MemoryLabels.of(f("Worked on: x. Outcome: y", FactKind.SUMMARY)))
    }

    @Test fun countsSayWhatTheStoreHolds() {
        val c = MemoryLabels.counts(listOf(
            f("We decided to ship"), f("Never force-push"), f("The target SDK is 28"),
        ))
        assertEquals(1, c["Decision"]); assertEquals(1, c["Instruction"]); assertEquals(1, c["Fact"])
    }

    // ---- session summary ----

    @Test fun aThinTurnWritesNoSummary() {
        assertNull(MemorySummary.compose("", "", emptyList(), emptyList()))
        assertNull(MemorySummary.compose("ok", "", emptyList(), emptyList()))
    }

    @Test fun aSummaryNamesGoalOutcomeToolsAndBlockers() {
        val s = MemorySummary.compose(
            "wire the summary writer",
            "tests pass and the build is pushed",
            listOf("write_file", "run_command", "write_file"),
            listOf("CI verdict unknown"),
        )
        assertNotNull(s)
        assertTrue(s!!.startsWith("Worked on: wire the summary writer"))
        assertTrue(s.contains("Outcome: tests pass"))
        assertTrue("a tool is named once", s.contains("Ran: write_file, run_command"))
        assertTrue(s.contains("Blocked on: CI verdict unknown"))
        assertTrue(s.length <= MemorySummary.MAX_CHARS)
    }

    @Test fun theSameSessionCorrectsItsSummaryInsteadOfAppending() {
        val d = tmp.newFolder("mem")
        val first = MemorySummary.write(d, "s1", "goal one here", "outcome one is long enough", listOf("write_file"))
        val second = MemorySummary.write(d, "s1", "goal two here", "outcome two is long enough", listOf("read_file"))
        assertNotNull(first); assertEquals(first, second)
        val facts = com.codespace.ide.agent.facts.FactsStore.loadFrom(d)
        assertEquals("one summary, not two", 1, facts.count { it.kind == FactKind.SUMMARY })
        assertTrue(facts.first().content.contains("goal two"))
        assertEquals("session:s1", facts.first().topic)
    }

    // ---- structure cache ----

    @Test fun theStructureIsReusedUntilTheTreeChanges() {
        val root = tmp.newFolder("proj")
        File(root, "a.kt").writeText("x")
        var computed = 0
        val first = StructureIndex.get(root) { computed++; "a.kt" }
        val second = StructureIndex.get(root) { computed++; "a.kt" }
        assertEquals("a.kt", first); assertEquals(first, second)
        assertEquals("the walk ran once", 1, computed)
        File(root, "b.kt").writeText("y")
        val third = StructureIndex.get(root) { computed++; "a.kt\nb.kt" }
        assertTrue(third.contains("b.kt"))
        assertEquals("a changed tree recomputes", 2, computed)
    }

    @Test fun invalidateForcesTheNextRead() {
        val root = tmp.newFolder("proj2")
        StructureIndex.get(root) { "one" }
        StructureIndex.invalidate(root)
        assertEquals("two", StructureIndex.get(root) { "two" })
    }

    // ---- working on ----

    @Test fun progressIsSplitByDayAndDeduplicated() {
        val today = 1_000_000L
        val sections = WorkingOn.progressByDay(
            entries = listOf(
                today + 500 to "wired the card",
                today - 5_000 to "pushed 6a83a519",
                today + 900 to "wired the card",
                today - 9_000 to "pushed 04995fdf",
            ),
            todayStartMs = today,
        )
        assertEquals(listOf("Progress today", "Progress on earlier days"), sections.map { it.title })
        assertEquals(listOf("wired the card"), sections[0].lines)
        assertEquals(listOf("pushed 6a83a519", "pushed 04995fdf"), sections[1].lines)
    }

    @Test fun eachDayIsCapped() {
        val today = 2_000_000L
        val many = (1..8).map { today + it * 10L to "step " + it }
        val sections = WorkingOn.progressByDay(entries = many, todayStartMs = today, capPerDay = 3)
        assertEquals(3, sections[0].lines.size)
        assertEquals("newest first", "step 8", sections[0].lines[0])
    }

    @Test fun noCheckpointsMeansEmptySections() {
        val sections = WorkingOn.progressByDay(entries = emptyList(), todayStartMs = 0L)
        assertTrue(sections.all { it.isEmpty })
    }

    @Test fun thePanelCarriesTheSixSectionsBase44Shows() {
        val s = WorkingOn.sections(
            goal = "improve memory", state = "wiring", progress = "three engines landed",
            nextSteps = listOf("card in the panel"), decisions = listOf("adopt only additions"),
            blockers = listOf("CI verdict unknown"),
        )
        assertEquals(listOf("Goal", "Where it stands", "Progress", "Next steps", "Decisions", "Blockers"),
            s.map { it.title })
        assertFalse(WorkingOn.empty(s))
        assertTrue(WorkingOn.empty(WorkingOn.sections()))
    }
}
