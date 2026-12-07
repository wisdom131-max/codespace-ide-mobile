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
    fun theTwiceInARowOutcomeKeepsItsCard() {
        val outcome = ChatRowModel.InfoNote(
            "The model returned an empty reply twice in a row, so the turn stopped without an answer.",
        )
        assertTrue("an outcome the owner must act on stays visible", ChatRowGuard.isDrawnAsCard(outcome))
    }

    @Test
    fun theTreeTurnIdIsTheMessageStampNotTheToolRound() {
        // 2026-12-07 (owner): a round in the id split one message into several stored turns.
        val text = source()
        val at = text.indexOf("lastTreeTurnId = \"t\"")
        assertTrue("the assignment must exist", at > 0)
        val line = text.substring(at, text.indexOf('\n', at))
        assertFalse("the tree turn id must not carry the tool round: " + line, line.contains("toolRound"))
    }
}
