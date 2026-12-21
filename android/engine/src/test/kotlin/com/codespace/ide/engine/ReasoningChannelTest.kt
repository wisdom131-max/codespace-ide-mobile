package com.codespace.ide.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * G38 (2026-12-21). Owner: "the main idea is for me to be able to see in the thinking tree what the
 * copilot is doing like it's steps, correct me if I'm wrong."
 *
 * All three adapters already knew the model's reasoning existed and threw it away by design
 * (AnthropicAdapter: "thinking_delta events are NOT visible content"; GeminiAdapter: parts with
 * "thought":true are skipped). Antigravity keeps that text and shows it in the step stream, so this
 * pins the new reasoning channel for each provider, and pins that the REPLY is unchanged: reasoning
 * must never leak into extractDelta, because that would put words in the model's answer.
 */
class ReasoningChannelTest {

    private val anthropic = AnthropicAdapter()
    private val gemini = GeminiAdapter()
    private val openai = OpenAIAdapter()

    @Test
    fun anthropicThinkingDeltaIsReasoningAndNotReplyText() {
        val frame = """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"weighing the options"}}"""
        assertEquals("weighing the options", anthropic.extractReasoning(frame))
        assertNull("reasoning must never join the reply", anthropic.extractDelta(frame))
    }

    @Test
    fun anthropicTextDeltaStaysReplyText() {
        val frame = """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Here it is"}}"""
        assertEquals("Here it is", anthropic.extractDelta(frame))
        assertNull(anthropic.extractReasoning(frame))
    }

    @Test
    fun geminiThoughtPartIsReasoningAndNotReplyText() {
        val frame = """{"candidates":[{"content":{"parts":[{"text":"checking the file first","thought":true}]}}]}"""
        assertEquals("checking the file first", gemini.extractReasoning(frame))
        assertNull("a thought part is not answer prose", gemini.extractDelta(frame))
    }

    @Test
    fun geminiAnswerPartStaysReplyText() {
        val frame = """{"candidates":[{"content":{"parts":[{"text":"Done."}]}}]}"""
        assertEquals("Done.", gemini.extractDelta(frame))
        assertNull(gemini.extractReasoning(frame))
    }

    @Test
    fun geminiMixedFrameSplitsTheTwoChannels() {
        val frame = """{"candidates":[{"content":{"parts":[
            {"text":"thinking it through","thought":true},{"text":"here you go"}]}}]}"""
        assertEquals("thinking it through", gemini.extractReasoning(frame))
        assertEquals("here you go", gemini.extractDelta(frame))
    }

    @Test
    fun openAiCompatibleReasoningContentIsReasoning() {
        val frame = """{"choices":[{"delta":{"reasoning_content":"planning the edit"}}]}"""
        assertEquals("planning the edit", openai.extractReasoning(frame))
        assertNull(openai.extractDelta(frame))
    }

    @Test
    fun openAiSummaryTextIsReasoning() {
        val frame = """{"choices":[{"delta":{"reasoning":{"summary":[{"type":"summary_text","text":"two files to touch"}]}}}]}"""
        assertEquals("two files to touch", openai.extractReasoning(frame))
    }

    @Test
    fun openAiContentStaysReplyText() {
        val frame = """{"choices":[{"delta":{"content":"All done."}}]}"""
        assertEquals("All done.", openai.extractDelta(frame))
        assertNull(openai.extractReasoning(frame))
    }

    @Test
    fun aProviderThatSendsNoReasoningReportsNone() {
        // The default on the interface: an adapter that has not opted in says nothing at all.
        assertNull(openai.extractReasoning(""))
        assertNull(anthropic.extractReasoning("not json"))
        assertNull(gemini.extractReasoning("{}"))
    }
}
