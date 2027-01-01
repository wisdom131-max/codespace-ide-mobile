package com.codespace.ide.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REPORT (2026-12-01): tool results drew as loose grey boxes outside the tree, and old turns'
 * trees vanished once a new message was sent. Each finished turn now keeps its own section, in place.
 */
class ThinkingPlacementTest {

    private fun user(t: String) = ChatRowModel.User(t)
    private fun reply(t: String) = ChatRowModel.AssistantStream(t, cursorOn = false)
    private fun work(t: String) = ChatRowModel.InfoNote(t, ChatRowModel.NoticeKind.WORK_STEP)
    private fun note(t: String) = ChatRowModel.InfoNote(t, ChatRowModel.NoticeKind.APP_NOTICE)
    private fun step(id: String, turn: String, label: String) = TreeStep(id, turn, label)

    private fun twoTurns() = listOf(
        user("unzip 1.zip"),
        work("Done - zip_list 1.zip"),
        work("Done - zip_extract 1.zip"),
        reply("Extracted."),
        user("now list files"),
        work("Done - list_files"),
        reply("Listed."),
    )

    @Test
    fun `each finished turn gets its own section before its reply`() {
        val stored = listOf(step("a", "t1", "zip_list"), step("b", "t2", "list_files"))
        val rows = ThinkingPlacement.apply(twoTurns(), stored, running = false)
        val thinking = rows.filterIsInstance<ChatRowModel.Thinking>()
        assertEquals("one section per finished turn", 2, thinking.size)
        assertEquals(listOf("a"), thinking[0].tree.map { it.id })
        assertEquals(listOf("b"), thinking[1].tree.map { it.id })
        // Each section sits directly before the reply it describes.
        val firstSection = rows.indexOfFirst { it is ChatRowModel.Thinking }
        assertTrue(rows[firstSection + 1] is ChatRowModel.AssistantStream)
    }

    @Test
    fun `the work notes are not drawn as loose rows any more`() {
        val stored = listOf(step("a", "t1", "zip_list"), step("b", "t2", "list_files"))
        val rows = ThinkingPlacement.apply(twoTurns(), stored, running = false)
        assertTrue(
            "no work note may survive as a standalone row",
            rows.none { it is ChatRowModel.InfoNote && it.kind == ChatRowModel.NoticeKind.WORK_STEP },
        )
    }

    @Test
    fun `app notices still show`() {
        val rows = ThinkingPlacement.apply(
            listOf(user("hi"), note("Key switched"), reply("ok")),
            listOf(step("a", "t1", "x")),
            running = false,
        )
        assertTrue(rows.any { it is ChatRowModel.InfoNote && it.kind == ChatRowModel.NoticeKind.APP_NOTICE })
    }

    @Test
    fun `the running turn is left to the live section`() {
        val stored = listOf(step("a", "t1", "zip_list"), step("b", "t2", "list_files"))
        val rows = ThinkingPlacement.apply(twoTurns(), stored, running = true)
        val thinking = rows.filterIsInstance<ChatRowModel.Thinking>()
        assertEquals("only the finished turn gets a permanent section", 1, thinking.size)
        assertEquals(listOf("a"), thinking[0].tree.map { it.id })
    }

    @Test
    fun `a mismatch pairs what it can and never merges every turn into one block`() {
        // 2026-12-14 (owner): "the tree from the chat before the recent disappears and merges to the
        // new tree". A count mismatch used to return ONE section holding all stored turns, which is
        // exactly that merge. Now the pairs it can make stay separate.
        val rows = listOf(user("a"), work("ran one"), reply("one"), user("b"), work("ran two"), reply("two"))
        val stored = listOf(step("n1", "t1", "one"))   // one group against two runs
        val plan = ThinkingPlacement.plan(rows, stored, running = false)
        assertTrue("a mismatch must not collapse to a single merged section", plan.size <= 1)
        assertEquals("the paired turn keeps its own tree", "t1", plan[0].tree[0].turnId)
    }

    @Test
    fun `work whose run has no section stays visible instead of vanishing`() {
        // The run for "b" cannot be paired above, so its notes must survive as ordinary rows.
        val rows = listOf(user("a"), work("ran one"), reply("one"), user("b"), work("ran two"), reply("two"))
        val stored = listOf(step("n1", "t1", "one"))
        val drawn = ThinkingPlacement.apply(rows, stored, running = false)
        val keptWork = drawn.filterIsInstance<ChatRowModel.InfoNote>()
            .count { it.kind == ChatRowModel.NoticeKind.WORK_STEP }
        assertEquals("unpaired work must be drawn, not dropped", 1, keptWork)
    }

    @Test
    fun `no stored steps means no section and the rows are untouched apart from the notes`() {
        val rows = ThinkingPlacement.apply(twoTurns(), emptyList(), running = false)
        assertTrue(rows.none { it is ChatRowModel.Thinking })
    }

    @Test
    fun `stored ids are preserved exactly`() {
        val stored = listOf(step("r1c1", "t1", "zip_list"))
        val rows = ThinkingPlacement.apply(listOf(user("a"), work("w"), reply("r")), stored, running = false)
        val tree = rows.filterIsInstance<ChatRowModel.Thinking>().single().tree
        assertEquals("r1c1", tree.single().id)
    }

    @Test
    fun `each tree carries its own turn key so it can collapse on its own`() {
        val stored = listOf(step("a", "t1", "zip_list"), step("b", "t2", "list_files"))
        val thinking = ThinkingPlacement.apply(twoTurns(), stored, running = false)
            .filterIsInstance<ChatRowModel.Thinking>()
        assertEquals(listOf("t1", "t2"), thinking.map { it.turnKey })
        assertTrue("turn keys must be distinct, or one tap opens both", thinking[0].turnKey != thinking[1].turnKey)
    }

    @Test
    fun `a tree with no turn id falls back to the shared key rather than colliding`() {
        val stored = listOf(TreeStep("a", "", "zip_list"))
        val thinking = ThinkingPlacement.apply(twoTurns(), stored, running = false)
            .filterIsInstance<ChatRowModel.Thinking>()
        assertTrue(thinking.all { it.turnKey.isEmpty() })
    }

    // 2026-12-07 (owner video): five turns, the first only a Checkpoint, drew as ONE block
    // ("13 steps . Turn 1 ... Turn 5") because the lone-checkpoint turn made the run count and the
    // group count disagree and the planner gave up.
    @Test
    fun `a turn that ran no tool does not break the pairing of the others`() {
        val rows = listOf(
            user("hi"), reply("a1"),
            user("research"), work("Searching the web"), reply("a2"),
            user("again"), work("Fetching a URL"), reply("a3"),
        )
        val stored = listOf(
            step("c1", "t1", "Checkpoint"),
            step("s2", "t2", "Searching the web"), step("c2", "t2", "Checkpoint"),
            step("s3", "t3", "Fetching a URL"), step("c3", "t3", "Checkpoint"),
        )
        val sections = ThinkingPlacement.plan(rows, stored, running = false)
        assertEquals("one section per turn that did work, not one merged block", 2, sections.size)
        assertEquals("t2", sections[0].tree.first().turnId)
        assertEquals("t3", sections[1].tree.first().turnId)
    }

    @Test
    fun `a lone checkpoint turn is not given a work run it does not have`() {
        val rows = listOf(user("hi"), reply("a1"))
        val stored = listOf(step("c1", "t1", "Checkpoint"))
        // No work notes anywhere, so there is nothing to anchor: the rows are untouched.
        assertEquals(emptyList<ThinkingPlacement.Section>(), ThinkingPlacement.plan(rows, stored, running = false))
    }

    @Test
    fun `a real mismatch still falls back to one section`() {
        // The safety net is kept: two tool turns stored, one run in the transcript.
        val rows = listOf(user("x"), work("Searching the web"), reply("a"))
        val stored = listOf(
            step("s1", "t1", "Searching the web"),
            step("s2", "t2", "Fetching a URL"),
        )
        assertEquals(1, ThinkingPlacement.plan(rows, stored, running = false).size)
    }

    // 2026-12-07 (owner): "the thinking tree from the old messages moves downward to the new one".
    // The tree's turn id used to carry the tool ROUND, so one message that ran three tool batches
    // was stored as three turns while the transcript held ONE run of work notes for it.
    @Test
    fun `several tool rounds inside one message stay one section`() {
        val rows = listOf(
            user("research A"), work("Searching the web"), work("Fetching a URL"), work("Fetching a URL"), reply("answer A"),
            user("research B"), work("Searching the web"), reply("answer B"),
        )
        // The stored steps of message A all carry ONE turn id, however many rounds it ran.
        val stored = listOf(
            step("a1", "tA", "Searching the web"), step("a2", "tA", "Fetching a URL"),
            step("a3", "tA", "Fetching a URL"), step("aC", "tA", "Checkpoint"),
            step("b1", "tB", "Searching the web"), step("bC", "tB", "Checkpoint"),
        )
        val sections = ThinkingPlacement.plan(rows, stored, running = false)
        assertEquals("one section per message, not one merged block", 2, sections.size)
        assertEquals(4, sections[0].tree.size)
        assertEquals("tA", sections[0].tree.first().turnId)
        assertEquals("tB", sections[1].tree.first().turnId)
    }

    @Test
    fun `an older section keeps its anchor when a new message starts running`() {
        val rows = listOf(
            user("research A"), work("Searching the web"), reply("answer A"),
            user("research B"), work("Searching the web"),
        )
        val stored = listOf(
            step("a1", "tA", "Searching the web"), step("aC", "tA", "Checkpoint"),
            step("b1", "tB", "Searching the web"),
        )
        val finished = ThinkingPlacement.plan(rows.take(3), stored.take(2), running = false)
        val whileRunning = ThinkingPlacement.plan(rows, stored, running = true)
        assertEquals("the finished turn must not move when the next one starts", finished, whileRunning)
    }

    @Test
    fun `the turn in flight renders from the same steps as a finished one`() {
        val stored = listOf(
            step("a1", "tA", "Searching"), step("a2", "tA", "Checkpoint"),
            step("b1", "tB", "Fetching"),
        )
        val live = ThinkingPlacement.liveTurn(stored, "tB")
        assertEquals("only the live turn's steps are live", listOf("b1"), live.map { it.id })
        assertEquals("no stored steps means no live tree", emptyList<TreeStep>(),
            ThinkingPlacement.liveTurn(emptyList(), "tB"))
        assertEquals("a step with no turn id is not drawn as live", emptyList<TreeStep>(),
            ThinkingPlacement.liveTurn(listOf(step("x", "", "Working")), ""))
        // 2026-12-17 (owner): the reported bug, pinned. A new turn that has recorded no step yet
        // must show nothing - not the previous turn's work dressed up as live. Taking the id from
        // the newest stored step is what made an old, collapsed tree open itself mid-task.
        assertEquals("a new turn with no steps does not inherit the last turn's work",
            emptyList<TreeStep>(), ThinkingPlacement.liveTurn(stored, "tC"))
    }

    @Test
    fun `a message sent mid-turn does not steal the tree`() {
        // 2026-12-14 (owner): "are you done" was sent while the turn was still working, and the tree
        // went back to the message before it. The section belongs to the reply, not to whichever user
        // row happens to sit in the middle of the work.
        val rows = listOf(
            user("get my latest mail"),
            work("ran one"),
            user("are you done"),
            work("ran two"),
            reply("I could not finish that"),
        )
        val plan = ThinkingPlacement.plan(rows, listOf(step("n1", "t1", "ran one")), running = false)
        assertEquals(1, plan.size)
        assertEquals("the section anchors above the reply, not above the mid-turn message",
            4, plan[0].anchor)
    }

    @Test
    fun `a turn with no reply never anchors to the next message`() {
        // G95 (owner 2026-12-27, screenshot): a turn that froze at "2 steps . Reading a file" produced
        // no reply, and its tree was drawn at the NEXT message - "the thinking tree left its position
        // to stay with what's my name". Work with no reply of its own belongs at the end of the
        // transcript, where it is the newest work, and never under a message that is not its own.
        val rows = listOf(user("first"), work("ran one"), user("second"))
        val plan = ThinkingPlacement.plan(rows, listOf(step("n1", "t1", "ran one")), running = false)
        assertEquals(1, plan.size)
        // 2027-01-01 (owner: "the thinking tree it doesn't stay with the message that triggered it",
        // then "Do your recommended"): OPTION TWO. This used to assert the end of the transcript, which
        // is the rule from 27 December. A tree that jumps to the bottom detaches from its own message
        // and, once a later message arrives, reads as though it belonged to that one. It now sits after
        // its own work and before the next message, which is the only position that belongs to turn 1.
        assertEquals("anchored after its own work, above the next message", 2, plan[0].anchor)
    }

    @Test
    fun `a reply-less turn's work is moved, not drawn twice`() {
        // The run now ends at the end of the transcript, so its notes must count as covered or the
        // reader would see the step as a loose row AND inside the section.
        val rows = listOf(user("first"), work("ran one"), user("second"))
        val out = ThinkingPlacement.apply(rows, listOf(step("n1", "t1", "ran one")), running = false)
        val workRows = out.count { it is ChatRowModel.InfoNote }
        assertEquals("the note moved into the section", 0, workRows)
        assertTrue("the section is still drawn", out.any { it is ChatRowModel.Thinking })
    }

    /**
     * 2026-12-31 (owner: "Do it", "eliminate all limitations"). PER GROUP, NOT ALL OR NOTHING.
     * One transcript written before rows carried ids used to drag the WHOLE plan back to counting,
     * losing the identity of every turn that did have one. Each group now resolves on its own.
     */
    @Test
    fun oneLegacyTurnNoLongerDragsTheWholePlanBackToCounting() {
        val rows = listOf(
            user("first").copy(turnId = "t1"),
            work("Done - a"),
            reply("done").copy(turnId = "t1", replyId = "r1"),
            user("second"),
            work("Done - b"),
            reply("done too"),
        )
        val stored = listOf(
            step("a1", "t1", "zip_list"),
            step("b1", "", "list_files"),
        )
        val plan = ThinkingPlacement.plan(rows, stored, running = false)
        assertEquals(2, plan.size)
        // The turn that carries an id sits on its OWN answer, never on a counted run.
        assertEquals(2, plan[0].anchor)
        // The legacy turn still lands, after its own work, rather than costing the other its id.
        assertTrue(plan[1].anchor > 2)
    }

    /**
     * 2027-01-01: the LIVE tree had the same fault in a different place. It was inserted before the
     * last reply in the transcript, which mid-turn is the PREVIOUS turn's reply, so a running tree
     * jumped up into older history.
     */
    @Test
    fun `the live tree anchors after the message that started the turn`() {
        assertEquals("after its own work", 3, ThinkingPlacement.liveAnchor(
            listOf(user("do it"), work("ran one"), work("ran two"), reply("done")),
        ))
        assertEquals("after the second message, not the first", 5, ThinkingPlacement.liveAnchor(
            listOf(user("first"), reply("one"), user("second"), work("a"), work("b")),
        ))
        assertEquals("nothing to anchor to", 0, ThinkingPlacement.liveAnchor(emptyList()))
    }
}
