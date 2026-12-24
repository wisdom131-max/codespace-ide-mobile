package com.codespace.ide.chat.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24. Codex forks a thread at a point and replays a turn. These are the rules of ours: a
 * fork copies up to the cut and leaves the original alone, a replay re-runs the user's own words.
 */
class ThreadForkTest {

    @Test
    fun theCutIsInclusiveAndClamps() {
        assertEquals(4, ThreadFork.cutIndex(5, null))
        assertEquals(2, ThreadFork.cutIndex(5, 2))
        assertEquals(4, ThreadFork.cutIndex(5, 99))
        assertEquals(0, ThreadFork.cutIndex(5, -7))
        assertEquals(-1, ThreadFork.cutIndex(0, null))
    }

    @Test
    fun aForkCopiesUpToAndIncludingTheCut() {
        val all = listOf("u1", "a1", "u2", "a2")
        assertEquals(listOf("u1", "a1"), ThreadFork.messagesToCopy(all, 1))
        assertEquals(all, ThreadFork.messagesToCopy(all, null))
        assertEquals(listOf("u1"), ThreadFork.messagesToCopy(all, 0))
        assertEquals(emptyList<String>(), ThreadFork.messagesToCopy(emptyList<String>(), 3))
    }

    @Test
    fun theOriginalListIsNotModified() {
        val all = mutableListOf("u1", "a1", "u2")
        ThreadFork.messagesToCopy(all, 0)
        assertEquals(3, all.size)
    }

    @Test
    fun aForkIsNamedSoTheListShowsTwoChats() {
        assertEquals("Plan the release (fork)", ThreadFork.titleFor("Plan the release"))
        assertEquals("Forked chat", ThreadFork.titleFor(null))
        assertEquals("Forked chat", ThreadFork.titleFor("   "))
        assertTrue(ThreadFork.titleFor("x".repeat(200)).length <= ThreadFork.MAX_TITLE)
    }

    @Test
    fun aReplayFindsTheUsersOwnMessage() {
        // u, a, u, a  -> asking for row 3 (an answer) replays row 2
        val isUser = { i: Int -> i % 2 == 0 }
        assertEquals(2, ThreadFork.replayTarget(4, 3, isUser))
        assertEquals(2, ThreadFork.replayTarget(4, null, isUser))
        assertEquals(0, ThreadFork.replayTarget(4, 0, isUser))
        assertEquals(-1, ThreadFork.replayTarget(0, null, isUser))
    }

    @Test
    fun aChatWithNoUserMessageHasNothingToReplay() {
        assertEquals(-1, ThreadFork.replayTarget(2, null) { false })
    }
}
