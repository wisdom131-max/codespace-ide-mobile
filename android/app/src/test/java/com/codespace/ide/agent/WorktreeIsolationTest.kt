package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-24. Codex isolates parallel work in a git worktree; these are the rules of ours. */
class WorktreeIsolationTest {

    @Test
    fun aNameBecomesSomethingGitAccepts() {
        assertEquals("fix-login", WorktreeIsolation.slug("Fix Login"))
        assertEquals("a-b", WorktreeIsolation.slug("  a/b  "))
        assertEquals("task", WorktreeIsolation.slug("!!!"))
        assertTrue(WorktreeIsolation.slug("x".repeat(80)).length <= 40)
    }

    @Test
    fun theWorktreeLivesUnderTheProjectAndItsOwnBranch() {
        assertEquals("/p/.vncode/worktrees/fix-login", WorktreeIsolation.pathFor("/p", "Fix Login"))
        assertEquals("/p/.vncode/worktrees/fix-login", WorktreeIsolation.pathFor("/p/", "Fix Login"))
        assertEquals("vncode/wt-fix-login", WorktreeIsolation.branchFor("Fix Login"))
    }

    @Test
    fun createCutsFromHeadOnItsOwnBranch() {
        val c = WorktreeIsolation.createCommand("/p", "one")
        assertTrue(c.startsWith("git -C '/p' worktree add -b 'vncode/wt-one'"))
        assertTrue(c.endsWith(" HEAD"))
    }

    @Test
    fun removeNeverDeletesTheBranch() {
        val c = WorktreeIsolation.removeCommand("/p", "one")
        assertTrue(c.contains("worktree remove"))
        assertFalse("the branch holds the work", c.contains("branch -D"))
    }

    @Test
    fun aRefusalIsReadRatherThanClaimedAsSuccess() {
        assertTrue(WorktreeIsolation.looksRefused("fatal: not a git repository"))
        assertTrue(WorktreeIsolation.looksRefused("error: '/p/.vncode/worktrees/one' already exists"))
        assertFalse(WorktreeIsolation.looksRefused("/p/.vncode/worktrees/one  abc123 [vncode/wt-one]"))
    }

    @Test
    fun aQuoteInThePathCannotBreakTheCommand() {
        val c = WorktreeIsolation.createCommand("/p/it's here", "one")
        assertTrue(c.contains("'/p/it'\\''s here'"))
    }
}
