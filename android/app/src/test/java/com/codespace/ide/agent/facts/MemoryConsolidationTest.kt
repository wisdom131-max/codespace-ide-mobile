package com.codespace.ide.agent.facts

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * C2: the consolidation pass. Codex's phase 2, read from codex-rs/memories (README + phase2.rs +
 * templates/memories/consolidation.md) and matched in shape, not in mechanism.
 *
 * Facts are written straight into the store here on purpose. The save path already merges a SAME
 * fact at save time, so a duplicate that survives a save can only come from a store written some
 * other way - legacy import, an older build, or a hand-edited file - and that is exactly the case
 * consolidation exists for.
 */
class MemoryConsolidationTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = File.createTempFile("consolidation", "").let { f ->
            f.delete()
            f.mkdirs()
            f
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun fact(
        id: String,
        content: String,
        at: Long,
        scope: FactScope = FactScope.USER,
        projectId: String? = null,
        category: FactCategory = FactCategory.GENERAL,
        usedAt: Long = 0L,
    ) = Fact(
        id = id,
        content = content,
        scope = scope,
        projectId = projectId,
        category = category,
        source = FactSource.EXPLICIT_USER,
        createdAt = at,
        updatedAt = at,
        lastUsedAt = usedAt,
    )

    private fun write(vararg facts: Fact) {
        assertTrue(FactsStore.writeTo(dir, facts.toList()))
    }

    @Test
    fun twoStatementsOfTheSameFactBecomeOne() {
        write(
            fact("old", "the owner wants dark mode as the default theme", at = 1_000L),
            fact("new", "the owner wants dark mode as the default theme", at = 2_000L),
        )
        val receipt = MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        assertFalse(receipt.noOp)
        assertEquals(1, receipt.merged)
        assertEquals(listOf("old"), receipt.supersededIds)
        val all = FactsStore.loadFrom(dir)
        val loser = all.first { it.id == "old" }
        assertEquals(FactStatus.SUPERSEDED, loser.status)
        assertEquals("new", loser.supersededBy)
        // The loser keeps its own words: consolidation points at the replacement, never rewrites.
        assertEquals("the owner wants dark mode as the default theme", loser.content)
        assertEquals(FactStatus.ACTIVE, all.first { it.id == "new" }.status)
    }

    @Test
    fun theNewestSurvivesEvenWhenItIsTheOneAddedLast() {
        write(
            fact("a", "the build command is gradlew assembleDebug", at = 5_000L),
            fact("b", "the build command is gradlew assembleDebug", at = 9_000L),
        )
        MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        val all = FactsStore.loadFrom(dir).associateBy { it.id }
        assertEquals(FactStatus.SUPERSEDED, all.getValue("a").status)
        assertEquals(FactStatus.ACTIVE, all.getValue("b").status)
    }

    @Test
    fun aContradictionIsNeverMerged() {
        write(
            fact("likes", "the owner likes the dark theme", at = 1_000L),
            fact("hates", "the owner does not like the dark theme", at = 2_000L),
        )
        val receipt = MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        assertTrue(receipt.noOp)
        assertEquals(0, receipt.merged)
        val all = FactsStore.loadFrom(dir)
        assertTrue(all.all { it.status == FactStatus.ACTIVE })
    }

    @Test
    fun nothingToMergeWritesNothingAtAll() {
        write(
            fact("a", "the project uses kotlin and compose", at = 1_000L),
            fact("b", "the owner prefers short answers", at = 2_000L),
        )
        val before = File(dir, FactsStore.FACTS_FILE).readBytes().toList()
        val receipt = MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        assertTrue(receipt.noOp)
        assertEquals(0, receipt.merged)
        val after = File(dir, FactsStore.FACTS_FILE).readBytes().toList()
        assertEquals("a no-op must not rewrite the store", before, after)
        assertFalse("a no-op must not log", File(dir, MemoryConsolidationPass.LOG_FILE).exists())
        assertNull(MemoryConsolidationPass.lastReceipt(dir))
    }

    @Test
    fun factsFromDifferentProjectsAreNeverCompared() {
        write(
            fact("p1", "the tests run with gradlew test", at = 1_000L, scope = FactScope.PROJECT, projectId = "one"),
            fact("p2", "the tests run with gradlew test", at = 2_000L, scope = FactScope.PROJECT, projectId = "two"),
        )
        val receipt = MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        assertTrue(receipt.noOp)
        assertTrue(FactsStore.loadFrom(dir).all { it.status == FactStatus.ACTIVE })
    }

    @Test
    fun aFactOutsideTheAgeWindowIsNotConsidered() {
        val ancient = 1_000L
        val now = ancient + (MemoryConsolidationPass.MAX_UNUSED_DAYS + 10L) * 24L * 60L * 60L * 1000L
        write(
            fact("old", "the owner wants dark mode as the default theme", at = ancient),
            fact("new", "the owner wants dark mode as the default theme", at = now - 1_000L),
        )
        val receipt = MemoryConsolidationPass.consolidateIn(dir, now = now)
        assertTrue("an untouched fact past the window is not merged", receipt.noOp)
        assertTrue(FactsStore.loadFrom(dir).all { it.status == FactStatus.ACTIVE })
    }

    @Test
    fun aHeldLockSkipsTheRunAndChangesNothing() {
        write(
            fact("old", "the owner wants dark mode as the default theme", at = 1_000L),
            fact("new", "the owner wants dark mode as the default theme", at = 2_000L),
        )
        File(dir, MemoryConsolidationPass.LOCK_FILE).writeText("9000")
        val receipt = MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        assertTrue(receipt.skipped)
        assertEquals(0, receipt.merged)
        assertTrue(FactsStore.loadFrom(dir).all { it.status == FactStatus.ACTIVE })
    }

    @Test
    fun aStaleLockIsTakenOver() {
        write(
            fact("old", "the owner wants dark mode as the default theme", at = 1_000L),
            fact("new", "the owner wants dark mode as the default theme", at = 2_000L),
        )
        val stale = 10_000L - MemoryConsolidationPass.LOCK_STALE_MS - 1L
        File(dir, MemoryConsolidationPass.LOCK_FILE).writeText(stale.toString())
        val receipt = MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        assertFalse(receipt.skipped)
        assertEquals(1, receipt.merged)
        assertFalse("the lock is released", File(dir, MemoryConsolidationPass.LOCK_FILE).exists())
    }

    @Test
    fun aSecondRunIsANoOpAndTheFirstRunIsRemembered() {
        write(
            fact("old", "the owner wants dark mode as the default theme", at = 1_000L),
            fact("new", "the owner wants dark mode as the default theme", at = 2_000L),
        )
        val first = MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        assertEquals(1, first.merged)
        val second = MemoryConsolidationPass.consolidateIn(dir, now = 11_000L)
        assertTrue(second.noOp)
        assertEquals(0, second.merged)
        val receipt = MemoryConsolidationPass.lastReceipt(dir)
        assertNotNull(receipt)
        assertEquals(1, receipt!!.merged)
        assertEquals(listOf("old"), receipt.supersededIds)
    }

    @Test
    fun anEmptyStoreIsANoOpNotAnError() {
        val receipt = MemoryConsolidationPass.consolidateIn(dir, now = 10_000L)
        assertTrue(receipt.noOp)
        assertEquals(0, receipt.considered)
    }
}
