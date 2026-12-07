package com.codespace.ide.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-07 (context-window gap 2): the sectioned summary, and the rule that matters most about it,
 * which is that a section is never invented. Every heading below is earned by a line the classifier
 * labelled from the conversation's own wording.
 */
class SummarySkeletonTest {

    private fun line(text: String, kind: SummaryKind, seq: Int = 0) = SummaryLine(
        seq = seq, text = text, sourceIds = listOf("m" + seq), role = "assistant", kind = kind,
    )

    @Test
    fun sectionsAppearInTheFixedOrder() {
        val s = ConversationSummary(
            listOf(
                line("TODO: wire the retry", SummaryKind.OPEN_TASK, 0),
                line("decided to keep the ledger", SummaryKind.DECISION, 1),
                line("write_file -> FAILED: no such path", SummaryKind.FAILURE, 2),
                line("you must never force-push", SummaryKind.INSTRUCTION, 3),
            ),
            listOf("m0", "m1", "m2", "m3"),
        )
        val out = s.renderSections()
        val obeyed = out.indexOf("## WHAT MUST BE OBEYED")
        val decisions = out.indexOf("## DECISIONS")
        val blocked = out.indexOf("## BLOCKED OR FAILED")
        val open = out.indexOf("## STILL OPEN")
        assertTrue("all four sections are earned", obeyed >= 0 && decisions > obeyed &&
            blocked > decisions && open > blocked)
    }

    @Test
    fun anAbsentSectionIsOmittedRatherThanLeftEmpty() {
        val s = ConversationSummary(
            listOf(line("you must never force-push", SummaryKind.INSTRUCTION)),
            listOf("m0"),
        )
        val out = s.renderSections()
        assertTrue(out.contains("## WHAT MUST BE OBEYED"))
        assertFalse("no decision was labelled, so no decision heading", out.contains("## DECISIONS"))
        assertFalse(out.contains("## BLOCKED OR FAILED"))
        assertFalse(out.contains("## UNRESOLVED"))
    }

    @Test
    fun theHeaderSaysTheSectionsComeFromLabels() {
        val s = ConversationSummary(listOf(line("a fact", SummaryKind.FACT)), listOf("m0"))
        val out = s.renderSections()
        assertTrue(out.contains("excerpts, not verbatim"))
        assertTrue("the header must not imply a second opinion", out.contains("labels"))
    }

    @Test
    fun theBoundIsStillRespected() {
        val many = (1..40).map { line("line " + it + " ".repeat(120), SummaryKind.OTHER, it) }
        val s = ConversationSummary(many, many.map { "m" + it.seq })
        val out = s.renderSections(600)
        assertTrue("the render is bounded", out.length <= 600 + 200)
        assertTrue("and it says it was cut", out.contains("omitted from this summary"))
    }

    @Test
    fun statusMarkersSurviveTheSectioning() {
        val s = ConversationSummary(
            listOf(
                SummaryLine(0, "the endpoint is unverified", listOf("m0"), "assistant",
                    SummaryKind.UNCERTAINTY, ClaimStatus.UNRESOLVED),
            ),
            listOf("m0"),
        )
        val out = s.renderSections()
        assertTrue(out.contains("## UNRESOLVED"))
        assertTrue("an unresolved claim is still marked", out.contains("[unresolved]"))
    }
}
