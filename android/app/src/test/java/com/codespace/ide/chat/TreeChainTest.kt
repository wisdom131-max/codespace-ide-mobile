package com.codespace.ide.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeChainTest {

    private fun step(id: String, turn: String, uuid: String, parent: String? = null) =
        ThinkingTreeStore.Step(nodeId = id, turnId = turn, uuid = uuid, parentUuid = parent, label = id)

    @Test
    fun aLinkedTurnComesBackInItsOwnOrder() {
        val steps = listOf(
            step("a", "t1", "u-a"),
            step("b", "t1", "u-b", "u-a"),
            step("c", "t1", "u-c", "u-b"),
        )
        val placed = TreeChain.order(steps)
        assertEquals(listOf("a", "b", "c"), placed.steps.map { it.nodeId })
        assertTrue(placed.cutEdges.isEmpty())
    }

    @Test
    fun aMissingParentKeepsTheStepAndNamesTheCut() {
        val steps = listOf(step("a", "t1", "u-a", "gone"), step("b", "t1", "u-b"))
        val placed = TreeChain.order(steps)
        assertEquals(2, placed.steps.size)
        assertEquals(1, placed.cutEdges.size)
        assertTrue(placed.cutEdges.first().contains("missing"))
    }

    @Test
    fun aCycleKeepsEveryStepInsteadOfHanging() {
        val steps = listOf(
            step("a", "t1", "u-a", "u-b"),
            step("b", "t1", "u-b", "u-a"),
        )
        val placed = TreeChain.order(steps)
        assertEquals("no step may be lost to a cycle", 2, placed.steps.size)
        assertTrue("the cycle must be reported", placed.cutEdges.isNotEmpty())
    }

    @Test
    fun aSelfLinkIsCutNotFollowed() {
        val placed = TreeChain.order(listOf(step("a", "t1", "u-a", "u-a")))
        assertEquals(1, placed.steps.size)
        assertTrue(placed.cutEdges.first().contains("self"))
    }

    @Test
    fun aLegacyFileWithNoLinksKeepsEveryStep() {
        val steps = listOf(
            ThinkingTreeStore.Step(nodeId = "old1", turnId = "t1", label = "old1"),
            ThinkingTreeStore.Step(nodeId = "old2", turnId = "t1", label = "old2"),
        )
        val placed = TreeChain.order(steps)
        assertEquals(listOf("old1", "old2"), placed.steps.map { it.nodeId })
        assertEquals(2, placed.unlinked)
    }

    @Test
    fun twoTurnsKeepTheirOwnChains() {
        val steps = listOf(
            step("a1", "t1", "u-a1"),
            step("a2", "t1", "u-a2", "u-a1"),
            step("b1", "t2", "u-b1"),
            step("b2", "t2", "u-b2", "u-b1"),
        )
        val ids = TreeChain.order(steps).steps.map { it.nodeId }
        assertTrue(ids.indexOf("a2") > ids.indexOf("a1"))
        assertTrue(ids.indexOf("b2") > ids.indexOf("b1"))
    }
}
