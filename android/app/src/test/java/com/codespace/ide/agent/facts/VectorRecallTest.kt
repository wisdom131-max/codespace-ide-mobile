package com.codespace.ide.agent.facts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * V19 (2026-12-20): the vector addition to memory recall.
 *
 * Verified first, in source, that the two products differ: Codex's memory search is a literal text
 * matcher (ext/memories/src/local/search.rs - queries, match_mode, context_lines, sorted by path
 * and line, no embeddings anywhere), while Antigravity ships embeddings, a FAISS index in SQLite,
 * markdown chunking, a knowledge base and a CortexStepRetrieveMemory agent step.
 *
 * These tests pin what this local version actually does, including what it does NOT do.
 */
class VectorRecallTest {

    private fun dir(): File = Files.createTempDirectory("vr").toFile()

    // ── the embedding itself ─────────────────────────────────────────────────

    @Test
    fun aTextIsMostSimilarToItself() {
        assertEquals(1.0, VectorRecall.similarity("gradle offline failure", "gradle offline failure"), 1e-6)
    }

    @Test
    fun morphologyIsSeen() {
        val s = VectorRecall.similarity(
            "checksums mismatching archives",
            "checksum mismatch on archive",
        )
        assertTrue("suffixes must not hide the same memory, got $s", s >= VectorRecall.SEMANTIC_FLOOR)
    }

    @Test
    fun wordOrderIsSeen() {
        val same = VectorRecall.similarity("daemon crash", "daemon crash")
        val moved = VectorRecall.similarity("daemon crash", "crash daemon")
        assertEquals(1.0, same, 1e-6)
        assertTrue("bigrams must survive a swap, got $moved", moved > 0.0)
        assertTrue("but the swap must be visible, got $moved", moved < same)
    }

    @Test
    fun unrelatedTextsStayFarApart() {
        val s = VectorRecall.similarity("gradle offline failure", "unrelated words entirely")
        assertTrue("unrelated must not clear the floor, got $s", s < VectorRecall.SEMANTIC_FLOOR)
    }

    @Test
    fun theSameTextAlwaysEmbedsTheSameWay() {
        val a = VectorRecall.embed("detached head on commit")
        val b = VectorRecall.embed("detached head on commit")
        assertEquals(a.size, VectorRecall.DIMS)
        for (i in a.indices) assertEquals(a[i], b[i], 0f)
    }

    @Test
    fun anEmptyTextIsZeroNotNaN() {
        assertEquals(0.0, VectorRecall.similarity("", "anything"), 1e-9)
        val v = VectorRecall.embed("")
        assertTrue(v.all { it == 0f })
    }

    @Test
    fun hybridKeepsLexicalAheadOfAPureVectorMatch() {
        assertTrue(VectorRecall.hybrid(1.0, 0.0) > VectorRecall.hybrid(0.0, 1.0))
        assertEquals(1.0, VectorRecall.hybrid(1.0, 1.0), 1e-9)
    }

    // ── the recall path ──────────────────────────────────────────────────────

    @Test
    fun aLessonWordOverlapMissesIsStillFoundByTheVectorPass() {
        val d = dir()
        ExperienceStore.add(d, "t", "run_command", "checksum mismatch on archive", "re-downloaded the zip", "", 1_000L)
        // No shared token with the lesson: plural/gerund forms only, so pass 1 scores zero.
        val hit = ExperienceStore.recall(d, "checksums mismatching archives")
        assertEquals(1, hit.size)
        assertTrue(hit.single().route.contains("re-downloaded"))
    }

    @Test
    fun aLexicalHitStillLeadsASemanticOne() {
        val d = dir()
        ExperienceStore.add(d, "build", "run_command", "gradle offline failure", "set --offline", "", 1_000L)
        ExperienceStore.add(d, "t", "run_command", "checksum mismatch on archive", "re-downloaded the zip", "", 2_000L)
        val hit = ExperienceStore.recall(d, "gradle offline failure and checksums mismatching archives")
        assertTrue("the exact overlap leads", hit.first().problem.contains("gradle"))
    }

    @Test
    fun nothingIsReturnedTwice() {
        val d = dir()
        ExperienceStore.add(d, "build", "run_command", "gradle offline failure", "set --offline", "", 1_000L)
        val hit = ExperienceStore.recall(d, "gradle offline failures")
        assertEquals(hit.distinctBy { it.key }.size, hit.size)
    }

    @Test
    fun theLimitStillBindsAcrossBothPasses() {
        val d = dir()
        for (i in 0 until 6) {
            ExperienceStore.add(d, "t", "run_command", "checksum mismatch number $i", "route $i", "", 1_000L + i)
        }
        val hit = ExperienceStore.recall(d, "checksums mismatching archives", limit = 2)
        assertEquals(2, hit.size)
    }

    @Test
    fun recallStillRefusesAnEmptyQuery() {
        val d = dir()
        ExperienceStore.add(d, "t", "run_command", "gradle offline failure", "set --offline", "", 1L)
        assertTrue(ExperienceStore.recall(d, "").isEmpty())
        assertTrue("no searchable words is not a search", ExperienceStore.recall(d, "  ").isEmpty())
    }

    @Test
    fun aGenuinelyUnrelatedQueryReturnsNothingEvenWithTheVectorPass() {
        val d = dir()
        ExperienceStore.add(d, "t", "run_command", "gradle offline failure", "set --offline", "", 1L)
        assertTrue(ExperienceStore.recall(d, "unrelated words entirely").isEmpty())
    }
}
