package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G13 (2026-12-20): truncation per kind of result, ported from Codex's TruncationPolicy and its
 * middle cut. The test that matters most is the log one: a failure in the last lines must survive.
 */
class ResultTruncationTest {

    @Test
    fun aCommandLogKeepsItsLastLinesWhereTheFailureIs() {
        val log = buildString {
            repeat(4_000) { append("step ").append(it).append(" ok\n") }
            append("ERROR: cannot find symbol\n")
            append("BUILD FAILED in 12s\n")
        }
        val out = ResultTruncation.apply(log, ResultTruncation.policyFor("run_command"))
        assertTrue("the error line must survive", out.contains("ERROR: cannot find symbol"))
        assertTrue("and the verdict", out.contains("BUILD FAILED in 12s"))
        assertTrue("with the start still visible", out.contains("step 0 ok"))
        assertTrue("and a marker saying something was cut", out.contains("TRUNCATED"))
        assertTrue("and the result is bounded", out.length <= ResultTruncation.COMMAND.chars)
    }

    @Test
    fun aSourceFileKeepsItsStart() {
        val src = buildString {
            repeat(9_000) { append("val line").append(it).append(" = ").append(it).append("\n") }
        }
        val out = ResultTruncation.apply(src, ResultTruncation.policyFor("read_file"))
        assertTrue(out.startsWith("val line0 = 0"))
        assertTrue(out.contains("TRUNCATED"))
        assertTrue(out.length <= ResultTruncation.SOURCE.chars)
    }

    @Test
    fun aSearchListingKeepsBothEndsAndItsBudget() {
        val hits = buildString { repeat(2_000) { append("src/f").append(it).append(".kt:").append(it).append("\n") } }
        val out = ResultTruncation.apply(hits, ResultTruncation.policyFor("grep_search"))
        assertTrue(out.contains("src/f0.kt:0"))
        assertTrue(out.contains("src/f1999.kt:1999"))
        assertTrue(out.length <= ResultTruncation.SEARCH.chars)
    }

    @Test
    fun textThatFitsIsReturnedUntouchedCharacterForCharacter() {
        val small = "exit code 0\nall good\n"
        assertEquals(small, ResultTruncation.apply(small, ResultTruncation.COMMAND))
        assertEquals(small, ResultTruncation.apply(small, ResultTruncation.SOURCE))
    }

    @Test
    fun theMarkerIsChargedToTheBudgetSoTheResultCannotGrow() {
        val long = "x".repeat(100_000)
        val out = ResultTruncation.middle(long, 1_000)
        assertTrue(out.length <= 1_000)
    }

    @Test
    fun aLogDigestKeepsItsTailAndOtherResultsKeepTheirHead() {
        val log = buildString {
            repeat(2_000) { append("noise ").append(it).append("\n") }
            append("fatal: merge conflict in app.kt\n")
        }
        val digest = ToolOutputArchive.inline("run_command", log)
        assertTrue("a log's digest must reach the error", digest.contains("fatal: merge conflict in app.kt"))
        assertTrue(digest.length <= 3_000 + 120)

        val source = buildString { repeat(2_000) { append("line ").append(it).append("\n") } }
        val srcDigest = ToolOutputArchive.inline("read_file", source)
        assertTrue(srcDigest.startsWith("line 0"))
        assertTrue(srcDigest.contains("more characters"))
    }

    @Test
    fun everyToolNameInTheTaxonomyMapsToAPolicy() {
        // Unknown tools must still be bounded, never unbounded.
        assertEquals(
            "an unknown tool gets the middle cut, never a head-only one",
            ResultTruncation.DEFAULT,
            ResultTruncation.policyFor("some_future_command_tool"),
        )
        assertEquals(ResultTruncation.SOURCE, ResultTruncation.policyFor("read_file"))
        assertEquals(ResultTruncation.SEARCH, ResultTruncation.policyFor("grep_search"))
        assertEquals(ResultTruncation.DOCUMENT, ResultTruncation.policyFor("read_document"))
        assertEquals(ResultTruncation.DATA, ResultTruncation.policyFor("read_entity_records"))
    }
}
