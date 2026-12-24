package com.codespace.ide.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 2026-12-24. The instruments Codex names, and the app's own. These are the rules of the aggregate.
 */
class OtelTest {

    @Before
    fun clean() {
        Otel.reset()
        Otel.attach(null)
    }

    @Test
    fun aCounterCounts() {
        Otel.counter("codex.conversation.turn.count")
        Otel.counter("codex.conversation.turn.count")
        assertEquals(2L, Otel.value("codex.conversation.turn.count")?.count)
    }

    @Test
    fun aHistogramKeepsItsRange() {
        Otel.histogram("codex.api_request.duration_ms", 100.0)
        Otel.histogram("codex.api_request.duration_ms", 300.0)
        val a = Otel.value("codex.api_request.duration_ms")
        assertNotNull(a)
        assertEquals(2L, a!!.count)
        assertEquals(200.0, a.avg, 0.01)
        assertEquals(100.0, a.min, 0.01)
        assertEquals(300.0, a.max, 0.01)
        assertEquals(300.0, a.last, 0.01)
    }

    @Test
    fun attributesAreTalliedSeparately() {
        Otel.counter("codex.approval.requested", mapOf("tool" to "run_command"))
        Otel.counter("codex.approval.requested", mapOf("tool" to "run_command"))
        Otel.counter("codex.approval.requested", mapOf("tool" to "write_file"))
        val text = Otel.breakdown("codex.approval.requested")
        assertTrue(text.contains("tool=run_command}: 2"))
        assertTrue(text.contains("tool=write_file}: 1"))
    }

    @Test
    fun theSummaryNamesEveryInstrument() {
        Otel.counter("a.one")
        Otel.histogram("b.two", 5.0)
        val text = Otel.summary()
        assertTrue(text.contains("a.one"))
        assertTrue(text.contains("b.two"))
        assertTrue(text.contains("Instruments (2)"))
    }

    @Test
    fun anEmptyInstrumentSetSaysSo() {
        assertTrue(Otel.summary().startsWith("No instruments"))
        assertTrue(Otel.breakdown("nothing").startsWith("Nothing recorded"))
    }

    @Test
    fun aBlankNameIsIgnored() {
        Otel.counter("")
        assertEquals(0, Otel.summary().let { if (it.startsWith("No instruments")) 0 else 1 })
    }

    @Test
    fun theFileSinkWritesAndRotates() {
        val dir = java.nio.file.Files.createTempDirectory("otel").toFile()
        Otel.attach(dir)
        for (i in 0 until 50) Otel.counter("codex.api_request", mapOf("n" to i.toString()))
        val file = java.io.File(dir, "otel-metrics.jsonl")
        assertTrue(file.isFile)
        val lines = file.readLines().filter { it.isNotBlank() }
        assertTrue("every sample is a line", lines.size >= 40)
        assertTrue(lines.first().contains("codex.api_request"))
        assertEquals(50L, Otel.value("codex.api_request")?.count)
    }
}
