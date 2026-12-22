package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 2026-12-22 (owner): "it followed me to a new session and all I did was just send hi".
 *
 * The plan board was one file per project, so a new chat opened showing the previous chat's plan.
 * These pin the rule that fixes it: the path is derived from the chat, two chats never share a file,
 * and a missing chat id falls back to the old file rather than inventing one.
 */
class PlanScopeTest {

    @Test
    fun twoChatsGetTwoBoards() {
        val a = PlanContext.relativePath("conv-a")
        val b = PlanContext.relativePath("conv-b")
        assertNotEquals("a new chat must not read another chat's plan", a, b)
        assertEquals(".codespace/todos/conv-a.json", a)
        assertEquals(".codespace/todos/conv-b.json", b)
    }

    @Test
    fun noChatKeepsTheLegacyFile() {
        assertEquals(PlanContext.BOARD_PATH, PlanContext.relativePath(null))
        assertEquals(PlanContext.BOARD_PATH, PlanContext.relativePath(""))
        assertEquals(PlanContext.BOARD_PATH, PlanContext.relativePath("   "))
    }

    @Test
    fun anIdCannotEscapeTheDirectory() {
        val p = PlanContext.relativePath("../../etc/passwd")
        assertEquals(".codespace/todos/______etc_passwd.json", p)
        assertEquals("no traversal survives", false, p.contains(".."))
    }

    @Test
    fun theScopeIsBlankOutsideATurn() {
        AgentScope.leave()
        assertEquals("", AgentScope.conversationId())
        AgentScope.enter("conv-a")
        assertEquals("conv-a", AgentScope.conversationId())
        AgentScope.leave()
        assertEquals("", AgentScope.conversationId())
    }
}
