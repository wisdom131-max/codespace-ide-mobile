package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-07 (stage E): the cached block must contain only bytes that do not change between turns.
 * The adapter already sent a cache breakpoint; it was on a block carrying the tool offer, the
 * workspace, the checkpoint and the facts, so it missed almost every turn.
 */
class PromptPrefixTest {

    @Test
    fun theHeadIsIdenticalAcrossDifferentTurns() {
        // Two composed prompts that differ exactly the way two real turns differ.
        val head = PromptPrefix.head(ChatMode.ASK)
        val turnOne = head + "\n\nTOOLS: read_file, list_files\n\nFACTS:\n- the owner is on a TECNO"
        val turnTwo = head + "\n\nTOOLS: read_file, grep_search, web_search\n\nFACTS:\n- nothing relevant"
        assertEquals(PromptPrefix.head(ChatMode.ASK), PromptPrefix.head(ChatMode.ASK))
        assertEquals(head, PromptPrefix.split(ChatMode.ASK, turnOne).first)
        assertEquals(head, PromptPrefix.split(ChatMode.ASK, turnTwo).first)
    }

    @Test
    fun theSplitLosesNothing() {
        val head = PromptPrefix.head(ChatMode.EDIT)
        val composed = head + "\n\nWORKSPACE\nsrc/Main.kt\n\nFACTS:\n- x"
        val (cached, rest) = PromptPrefix.split(ChatMode.EDIT, composed)
        assertEquals("head + rest must be the original text", composed, cached + rest)
    }

    @Test
    fun aComposedPromptThatDoesNotStartWithTheHeadCachesNothing() {
        // The boundary is never guessed: a wrong split would cache the wrong bytes.
        val (cached, rest) = PromptPrefix.split(ChatMode.ASK, "something else entirely")
        assertEquals("", cached)
        assertEquals("something else entirely", rest)
    }

    @Test
    fun theHeadIsTheModeInstructionAndNothingElse() {
        for (mode in ChatMode.values()) {
            assertEquals(ChatModePrompts.instruction(mode), PromptPrefix.head(mode))
            assertFalse(mode.name + " head must not carry a clock", PromptPrefix.head(mode).contains("20:0"))
            assertFalse(mode.name + " head must not carry a tool offer", PromptPrefix.head(mode).contains("TOOLS:"))
        }
    }

    @Test
    fun eligibilityIsTheRealArithmeticAndNothingIsPadded() {
        for (mode in ChatMode.values()) {
            val measured = ChatModePrompts.instruction(mode).length
            assertEquals(
                mode.name + ": eligibility must be the measured head against the minimum",
                measured >= PromptPrefix.CACHE_MIN_CHARS,
                PromptPrefix.cacheEligible(mode),
            )
        }
    }

    @Test
    fun theTailJoinsWithoutDoublingASeparator() {
        assertEquals("clock", PromptPrefix.tail("", "clock"))
        assertEquals("rest", PromptPrefix.tail("rest", ""))
        assertEquals("rest\n\nclock", PromptPrefix.tail("rest", "clock"))
    }
}
