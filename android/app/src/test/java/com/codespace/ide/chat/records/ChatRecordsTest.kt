package com.codespace.ide.chat.records

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 2026-12-18 (owner): the local chat record replaces the remote ledger, and the reason he asked for
 * it is CONTENT. So the tests that matter are the ones that would make the record untrustworthy
 * rather than merely absent: a secret surviving into the file, a huge command output silently
 * swallowing the disk, a cap that does not say it truncated, and a day that never rotates.
 *
 * Only the Context-free half is tested here (json and fileFor). The write path itself is one
 * appendText call and a mkdirs, and its failure mode is "returns false", which the device proves.
 */
class ChatRecordsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun parse(line: String) = JSONObject(line)

    @Test
    fun `a record carries the words, not just their length`() {
        val line = ChatRecords.json(
            kind = ChatRecords.Kind.REPLY,
            text = "the answer as delivered",
            name = "NATURAL",
            ok = true,
            durationMs = 1234L,
            fields = mapOf("turn" to "t123", "finish" to "NATURAL"),
            atMs = 1_700_000_000_000L,
        )
        val o = parse(line)
        assertEquals("reply", o.getString("kind"))
        assertEquals("the answer as delivered", o.getString("text"))
        assertEquals("NATURAL", o.getString("name"))
        assertEquals(1234L, o.getLong("ms"))
        assertEquals("t123", o.getJSONObject("fields").getString("turn"))
    }

    @Test
    fun `a pasted key never reaches the file`() {
        val line = ChatRecords.json(
            kind = ChatRecords.Kind.USER,
            text = "my key is sk-abcdefghijklmnopqrstuvwx and it fails",
            name = "",
            ok = true,
            durationMs = 0L,
            fields = mapOf("args" to "{\"token\":\"ghp_abcdefghijklmnop\"}"),
            atMs = 1L,
        )
        assertFalse("the raw key must not survive", line.contains("sk-abcdefghijklmnopqrstuvwx"))
        assertFalse("nor inside a tool argument", line.contains("ghp_abcdefghijklmnop"))
    }

    @Test
    fun `a huge output is capped and says so`() {
        val line = ChatRecords.json(
            kind = ChatRecords.Kind.TOOL,
            text = "z".repeat(ChatRecords.MAX_FIELD + 500),
            name = "run_command",
            ok = true,
            durationMs = 5L,
            fields = emptyMap(),
            atMs = 1L,
        )
        val text = parse(line).getString("text")
        assertEquals(ChatRecords.MAX_FIELD + "[truncated]".length, text.length)
        assertTrue("a cap must be visible in the record", text.endsWith("[truncated]"))
    }

    @Test
    fun `a day continues in a numbered part once it is full`() {
        val dir = tmp.newFolder("conv")
        val at = System.currentTimeMillis()
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(at))
        val first = java.io.File(dir, "$day.jsonl")
        first.writeText("x")
        RandomAccessFile(first, "rw").use { it.setLength(ChatRecords.MAX_DAY_BYTES + 1) }

        assertEquals("$day-2.jsonl", ChatRecords.fileFor(dir, at).name)
    }

    @Test
    fun `an empty day uses the plain date file`() {
        val dir = tmp.newFolder("conv2")
        val at = System.currentTimeMillis()
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(at))
        assertEquals("$day.jsonl", ChatRecords.fileFor(dir, at).name)
    }
}
