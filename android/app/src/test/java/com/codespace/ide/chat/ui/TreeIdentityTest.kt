package com.codespace.ide.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-28 (owner: "the thinking tree doesn't stay to what belongs to it"). The section for a turn
 * now finds its message by IDENTITY, not by counting, so a turn that produced no reply - or a trimmed
 * transcript - can no longer shift every later section onto the wrong message.
 */
class TreeIdentityTest {

    private fun user(text: String, turn: String) = ChatRowModel.User(text, turn)
    private fun answer(text: String, turn: String) =
        ChatRowModel.AssistantStream(text, false, turnId = turn)
    private fun work(text: String) =
        ChatRowModel.InfoNote(text, ChatRowModel.NoticeKind.WORK_STEP)
    private fun step(id: String, turn: String, label: String) =
        TreeStep(id = id, turnId = turn, label = label, ok = true)

    @Test
    fun aTurnFindsItsOwnMessageEvenWhenAnEarlierTurnHasNoReply() {
        // Turn A ran work and never answered; turn B answered. Counting would give A's tree to B.
        val rows = listOf(
            user("first", "tA"), work("ran one"), user("second", "tB"), answer("done", "tB"),
        )
        val stored = listOf(step("n1", "tA", "ran one"), step("n2", "tB", "ran two"))
        val plan = ThinkingPlacement.plan(rows, stored, running = false)
        val a = plan.first { it.tree.any { s -> s.turnId == "tA" } }
        val b = plan.first { it.tree.any { s -> s.turnId == "tB" } }
        assertEquals("turn B's section sits on turn B's own answer", 3, b.anchor)
        // Codex has no anchor step at all, so this part is ours: a turn with NO reply sits directly
        // after its OWN message and work (index 2), never on the next message. Identity is what makes
        // that unambiguous - the section is known to belong to turn A, so its position cannot be read
        // as part of turn B.
        assertEquals("turn A's section sits after turn A's own work", 2, a.anchor)
    }

    @Test
    fun eachTurnSitsOnItsOwnAnswer() {
        val rows = listOf(
            user("one", "t1"), work("ran one"), answer("a1", "t1"),
            user("two", "t2"), work("ran two"), answer("a2", "t2"),
        )
        val stored = listOf(step("n1", "t1", "ran one"), step("n2", "t2", "ran two"))
        val plan = ThinkingPlacement.plan(rows, stored, running = false)
        assertEquals(2, plan.first { it.tree.any { s -> s.turnId == "t1" } }.anchor)
        assertEquals(5, plan.first { it.tree.any { s -> s.turnId == "t2" } }.anchor)
    }
}
