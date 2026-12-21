package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * G39 (2026-12-21, owner: "Cover all the gaps").
 *
 * The gap: a fresh install started at Auto All, so the copilot wrote files with no diff while the
 * Edit instruction told the owner "show edits as diffs - nothing is applied until the user accepts".
 * One of the two had to move, and the promise is the thing the owner reads, so the default moved.
 *
 * Codex's own default is the evidence for where it moved to: AskForApproval::OnRequest for a trusted
 * project and UnlessTrusted for an untrusted one (core/src/config/mod.rs:4299-4304), which asks
 * before an escalation rather than running everything. Auto Safe is this app's equivalent: read-only
 * tools run, a change is proposed as a diff and waits.
 */
class ApprovalDefaultTest {

    @Test
    fun `a fresh install starts at Auto Safe, not Auto All`() {
        assertEquals(ChatFlowLevel.AUTO_SAFE, ChatPermissionStore.freshInstallLevel(null))
    }

    @Test
    fun `the old AUTO pref migrates to Auto Safe`() {
        // The pre-R5 pref meant "run everything", and migrating it to Auto All would carry the very
        // contradiction forward for anyone upgrading.
        assertEquals(ChatFlowLevel.AUTO_SAFE, ChatPermissionStore.freshInstallLevel("AUTO"))
    }

    @Test
    fun `an explicit old MANUAL pref is still honoured`() {
        // An owner who had chosen to approve every call must not be quietly loosened on upgrade.
        assertEquals(ChatFlowLevel.MANUAL, ChatPermissionStore.freshInstallLevel("MANUAL"))
    }

    @Test
    fun `an unrecognised old pref falls back to the safe default`() {
        assertEquals(ChatFlowLevel.AUTO_SAFE, ChatPermissionStore.freshInstallLevel("SOMETHING_ELSE"))
    }

    @Test
    fun `the safe default still runs the tools that cannot damage anything`() {
        // Auto Safe is not "ask for everything": reads and other safe tools run without a card, so
        // the default costs the owner no taps for ordinary work.
        assertEquals(
            true,
            ChatPermissionStore.decideAutoApproved(ChatFlowLevel.AUTO_SAFE, "read_file", emptySet()),
        )
        assertEquals(
            false,
            ChatPermissionStore.decideAutoApproved(ChatFlowLevel.AUTO_SAFE, "write_file", emptySet()),
        )
    }
}
