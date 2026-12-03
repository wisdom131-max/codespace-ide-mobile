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
    fun `a mismatch falls back to one section instead of mislabelling turns`() {
        val stored = listOf(step("a", "t1", "zip_list"))
        val rows = ThinkingPlacement.apply(twoTurns(), stored, running = false)
        val thinking = rows.filterIsInstance<ChatRowModel.Thinking>()
        assertEquals("never guess which turn owns which work", 1, thinking.size)
        assertEquals(1, thinking[0].tree.size)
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
}
