package com.codespace.ide.chat.panel

import com.codespace.ide.chat.ui.ChatRowGuard
import com.codespace.ide.chat.ui.ChatRowModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2026-12-07 (owner video, grey box): "The model returned an empty reply for that step. Asking once
 * more." stayed in the transcript as a grey card after the retry had already worked. It is process,
 * so it is a work step and lives in the tree. The twice-in-a-row message is an outcome, so it stays
 * a card the owner can see without expanding anything.
 */
class EmptyReplyNoticeTest {

    private fun source(): String {
        val candidates = listOf(
            "src/main/java/com/codespace/ide/chat/panel/ChatSession.kt",
            "app/src/main/java/com/codespace/ide/chat/panel/ChatSession.kt",
        )
        return candidates.map(::File).first { it.exists() }.readText()
    }

    @Test
    fun theRetryNoticeIsAWorkStepSoItLivesInTheTree() {
        val note = ChatRowModel.InfoNote(
            "The model returned an empty reply for that step. Asking once more.",
            ChatRowModel.NoticeKind.WORK_STEP,
        )
        assertFalse("a work step is not drawn as a standalone card", ChatRowGuard.isDrawnAsCard(note))
    }

    @Test
    fun theSourceMarksThatNoticeAsAWorkStep() {
        val text = source()
        val at = text.indexOf("Asking once more.")
        assertTrue("the notice must exist", at > 0)
        val window = text.substring(at, minOf(text.length, at + 200))
        assertTrue("it must be marked WORK_STEP", window.contains("NoticeKind.WORK_STEP"))
    }

    @Test
    fun theTwiceInARowOutcomeIsLoggedNotDrawn() {
        // 2026-12-28 (owner): the grey box is gone from every mode. The outcome is still recorded -
        // appendRow writes every non-work notice to CopilotDiag - but it is no longer a bubble over
        // the owner's work.
        val outcome = ChatRowModel.InfoNote(
            "The model returned an empty reply twice in a row, so the turn stopped without an answer.",
        )
        assertFalse("the outcome is recorded, not drawn", ChatRowGuard.isDrawnAsCard(outcome))
    }

    @Test
    fun theTreeTurnIdIsTheMessageStampNotTheToolRound() {
        // 2026-12-07 (owner): a round in the id split one message into several stored turns.
        val text = source()
        // 2026-12-14: the id is captured at send time now, not by whichever tool ran last, so the
        // guard follows the assignment to its new home and additionally pins that the stale
        // session-wide variable is gone.
        val at = text.indexOf("turnTreeId = \"t\" + turnStamp")
        assertTrue("the turn id must be captured when the message is sent", at > 0)
        val line = text.substring(at, text.indexOf('\n', at))
        assertFalse("the tree turn id must not carry the tool round: " + line, line.contains("toolRound"))
        assertFalse("no step may be attributed by a session-wide variable", text.contains("lastTreeTurnId"))
    }
}
