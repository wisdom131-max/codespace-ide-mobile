package com.codespace.ide.agent

import com.codespace.ide.agent.facts.MemoryCitation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-23 (owner: "Build it fully"). Codex's citation protocol: the reply carries one
 * `<oai-mem-citation>` block last, the app strips it before the owner reads it and counts the
 * memories it names. The cases that matter are the ugly ones: a tag the model forgot to close, a
 * tag inside a code fence, and a tag that arrives half-written while the answer streams.
 */
class MemoryCitationTest {

    private val id1 = "919fb114f93030c85fa231c8"
    private val id2 = "985f2d0404b861467d2aa3d5"

    @Test
    fun aReplyWithNoBlockIsUntouched() {
        val p = MemoryCitation.parse("Gradle 8 is installed.")
        assertEquals("Gradle 8 is installed.", p.text)
        assertFalse(p.used)
    }

    @Test
    fun theBlockIsRemovedAndItsMemoriesCounted() {
        val reply = "You prefer Gradle 8.\n\n<oai-mem-citation>\n<citation_entries>\n" +
            "memory/$id1|note=[the toolchain preference]\n" +
            "memory/$id2|note=[the connector decision]\n" +
            "</citation_entries>\n<conversation_ids>\n6b01af4f88305ab18074a3b6\n</conversation_ids>\n" +
            "</oai-mem-citation>"
        val p = MemoryCitation.parse(reply)
        assertEquals("You prefer Gradle 8.", p.text)
        assertEquals(listOf(id1, id2), p.factIds)
        assertEquals(listOf("6b01af4f88305ab18074a3b6"), p.conversationIds)
        assertTrue(p.used)
    }

    @Test
    fun aForgottenClosingTagCannotLeak() {
        val reply = "Answer.\n<oai-mem-citation>\n<citation_entries>\nmemory/$id1|note=[x]\n"
        val p = MemoryCitation.parse(reply)
        assertEquals("Answer.", p.text)
        assertEquals(listOf(id1), p.factIds)
    }

    @Test
    fun aBlockInsideACodeFenceIsLeftAlone() {
        // Codex tells the model never to fence the block; a fenced one is example text, not usage.
        val reply = "Here is the format:\n```\n<oai-mem-citation>\nmemory/$id1|note=[x]\n" +
            "</oai-mem-citation>\n```\nThat is all."
        val p = MemoryCitation.parse(reply)
        assertTrue("the example must survive", p.text.contains("<oai-mem-citation>"))
        assertTrue(p.text.endsWith("That is all."))
        assertFalse("and it must not count as usage", p.used)
    }

    @Test
    fun aHalfWrittenTagIsHiddenWhileStreaming() {
        assertEquals("Answer", MemoryCitation.display("Answer<oai-mem"))
        assertEquals("Answer", MemoryCitation.display("Answer<oai-mem-citation>"))
        assertEquals("Answer", MemoryCitation.display("Answer\n<oai-mem-citation>\n<citation_entries>"))
        // Ordinary text is never trimmed, even when it ends in a '<'.
        assertEquals("if a < b then", MemoryCitation.display("if a < b then"))
    }

    @Test
    fun aCompleteBlockIsHiddenWhileStreamingToo() {
        val raw = "Answer.\n<oai-mem-citation>\n<citation_entries>\nmemory/$id1|note=[x]\n" +
            "</citation_entries>\n</oai-mem-citation>"
        assertEquals("Answer.", MemoryCitation.display(raw))
    }

    @Test
    fun aBareIdOrCodexFileShapeStillCountsOnlyOurMemories() {
        val reply = "x\n<oai-mem-citation>\n<citation_entries>\n$id1|note=[bare]\n" +
            "MEMORY.md:12-14|note=[a file, not a record]\n</citation_entries>\n</oai-mem-citation>"
        val p = MemoryCitation.parse(reply)
        assertEquals(listOf(id1), p.factIds)
    }
}
