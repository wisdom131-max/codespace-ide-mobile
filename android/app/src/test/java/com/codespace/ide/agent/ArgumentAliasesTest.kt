package com.codespace.ide.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Argument tolerance at the gate (2026-12-04).
 *
 * The failure this closes is not a confused model: it is a model that means the right thing and
 * spells it the way another tool family spells it. Before this, `write_file` with `file_path`
 * threw on a missing `path` and the call was reported as a failure with a correct intent behind it.
 *
 * Every case below is a name or type that appears in the wild: camelCase from JS-shaped tools,
 * `file_path` from Python-shaped ones, `cmd`/`cwd` from shell-shaped ones, and stringified
 * booleans and numbers from models that emit everything as a string.
 */
class ArgumentAliasesTest {

    private fun args(vararg pairs: Pair<String, Any>): JSONObject {
        val o = JSONObject()
        pairs.forEach { (k, v) -> o.put(k, v) }
        return o
    }

    @Test
    fun `file_path becomes path for write_file`() {
        val out = ArgumentAliases.normalise("write_file", args("file_path" to "a.txt", "content" to "x"))
        assertEquals("a.txt", out.getString("path"))
        assertEquals("x", out.getString("content"))
    }

    @Test
    fun `camelCase filePath becomes path`() {
        val out = ArgumentAliases.normalise("read_file", args("filePath" to "src/Main.kt"))
        assertEquals("src/Main.kt", out.getString("path"))
    }

    @Test
    fun `camelCase old and new string become snake case`() {
        val out = ArgumentAliases.normalise(
            "insert_edit_into_file",
            args("path" to "a.kt", "oldString" to "before", "newString" to "after"),
        )
        assertEquals("before", out.getString("old_string"))
        assertEquals("after", out.getString("new_string"))
    }

    @Test
    fun `a canonical value is never overwritten by an alias`() {
        val out = ArgumentAliases.normalise(
            "write_file",
            args("path" to "canonical.txt", "file_path" to "alias.txt", "content" to "x"),
        )
        assertEquals("canonical.txt", out.getString("path"))
    }

    @Test
    fun `a blank canonical value is filled from the alias`() {
        val out = ArgumentAliases.normalise("read_file", args("path" to "   ", "file_path" to "real.txt"))
        assertEquals("real.txt", out.getString("path"))
    }

    @Test
    fun `an alias is not applied to a tool that does not declare it`() {
        val out = ArgumentAliases.normalise("git_status", args("file_path" to "a.txt"))
        assertFalse(out.has("path"))
        assertEquals("a.txt", out.getString("file_path"))
    }

    @Test
    fun `cmd and cwd become command and workdir`() {
        val out = ArgumentAliases.normalise("run_in_terminal", args("cmd" to "ls -la", "cwd" to "/tmp"))
        assertEquals("ls -la", out.getString("command"))
        assertEquals("/tmp", out.getString("workdir"))
    }

    @Test
    fun `a stringified boolean becomes a boolean`() {
        // insert_edit_into_file declares replace_all as a string but reads it with optBoolean,
        // so a model following the schema was guaranteed to have it ignored.
        val out = ArgumentAliases.normalise("insert_edit_into_file", args("replace_all" to "true"))
        assertTrue(out.get("replace_all") is Boolean)
        assertTrue(out.getBoolean("replace_all"))
    }

    @Test
    fun `a stringified integer becomes an integer`() {
        val out = ArgumentAliases.normalise("run_vncode_command", args("line" to "42"))
        assertTrue(out.get("line") is Int)
        assertTrue(out.getInt("line") == 42)
    }

    @Test
    fun `a non numeric string for an integer key is left alone rather than thrown on`() {
        val out = ArgumentAliases.normalise("run_vncode_command", args("line" to "the last line"))
        assertEquals("the last line", out.getString("line"))
    }

    @Test
    fun `an already typed value is not re-coerced`() {
        val out = ArgumentAliases.normalise("zip_create", args("overwrite" to true))
        assertTrue(out.get("overwrite") is Boolean)
        assertTrue(out.getBoolean("overwrite"))
    }

    @Test
    fun `unknown keys pass through untouched`() {
        val out = ArgumentAliases.normalise("write_file", args("path" to "a.txt", "mystery" to "keep me"))
        assertEquals("keep me", out.getString("mystery"))
    }

    @Test
    fun `the caller's object is not mutated`() {
        val original = args("file_path" to "a.txt", "content" to "x")
        ArgumentAliases.normalise("write_file", original)
        assertFalse(original.has("path"))
        assertEquals("a.txt", original.getString("file_path"))
    }

    @Test
    fun `every key survives normalisation`() {
        val original = args("file_path" to "a.txt", "content" to "x", "extra" to 1, "flag" to false)
        val out = ArgumentAliases.normalise("write_file", original)
        val keys = original.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            assertTrue("key $key was dropped", out.has(key))
        }
        // The alias adds exactly one canonical key and removes nothing.
        assertTrue(out.has("path"))
        assertTrue(out.length() == original.length() + 1)
    }
}
