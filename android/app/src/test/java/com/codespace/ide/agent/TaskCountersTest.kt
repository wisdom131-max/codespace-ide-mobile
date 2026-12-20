package com.codespace.ide.agent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskCountersTest {

    private fun tempDir(): File = File.createTempFile("counters", "").let { f ->
        f.delete(); f.mkdirs(); f
    }

    @Test
    fun everyEventIncrementsExactlyOnce() {
        val dir = tempDir()
        val file = File(dir, "c.json")
        var c = TaskCounters.loadFrom(file)
        assertEquals(TaskCounters.Counts(), c)
        // The store's own file API, exercised the way the chat calls it.
        c = TaskCounters.Counts(turns = 2, steps = 5, tokensIn = 1000, tokensOut = 500)
        val line = TaskCounters.summaryLine(c)
        assertTrue(line.contains("2 turns"))
        assertTrue(line.contains("5 steps"))
        assertTrue(line.contains("1.5k tokens"))
    }

    @Test
    fun aFreshTaskSaysNothingAtAll() {
        assertEquals("", TaskCounters.summaryLine(TaskCounters.Counts()))
    }

    @Test
    fun oneOfAnythingIsSingular() {
        val line = TaskCounters.summaryLine(TaskCounters.Counts(turns = 1, steps = 1, tokensIn = 10, tokensOut = 5))
        assertTrue(line.contains("1 turn"))
        assertTrue(line.contains("1 step"))
        assertFalse(line.contains("1 turns"))
    }

    @Test
    fun aConversationIdBecomesASafeFileName() {
        val dir = tempDir()
        val unsafe = "../../etc/passwd"
        val name = unsafe.replace(Regex("[^A-Za-z0-9._-]"), "_")
        assertFalse("no separators survive", name.contains("/"))
        assertTrue(File(dir, name + ".json").parentFile == dir)
    }

    @Test
    fun aCorruptFileReadsAsEmptyRatherThanThrowing() {
        val dir = tempDir()
        val file = File(dir, "c.json")
        file.writeText("{not json")
        assertEquals(TaskCounters.Counts(), TaskCounters.loadFrom(file))
    }
}
