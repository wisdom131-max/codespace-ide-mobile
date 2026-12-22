package com.codespace.ide.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-23 (owner): "rea's skills install the way theirs do instead of me inventing a path."
 *
 * Every rule asserted here is Codex's, read in its source: the frontmatter delimiters, name falling
 * back to the folder name, the 64-character cap, description being REQUIRED, and the prose-with-a-
 * colon case that made them add a repair pass.
 */
class SkillDiscoveryTest {

    private fun ok(text: String, dir: String = "demo") =
        SkillDiscovery.parse(text, dir) as SkillDiscovery.Result.Ok

    private fun bad(text: String, dir: String = "demo") =
        SkillDiscovery.parse(text, dir) as SkillDiscovery.Result.Bad

    @Test
    fun `a well formed skill is read`() {
        val parsed = ok(
            """
            ---
            name: Deploy Helper
            description: Builds and ships the app
            ---
            # Steps
            1. build
            """.trimIndent(),
        )
        assertEquals("Deploy Helper", parsed.parsed.name)
        assertEquals("Builds and ships the app", parsed.parsed.description)
        assertTrue("the instructions are the body", parsed.parsed.body.contains("# Steps"))
    }

    @Test
    fun `the name falls back to the folder, as Codex does`() {
        val parsed = ok("---\ndescription: does a thing\n---\nbody", dir = "search")
        assertEquals("search", parsed.parsed.name)
    }

    @Test
    fun `a description is required, not optional`() {
        val reason = bad("---\nname: x\n---\nbody").reason
        assertTrue("names the missing field: " + reason, reason.contains("description"))
    }

    @Test
    fun `missing or unclosed frontmatter is refused`() {
        assertTrue(bad("no frontmatter here").reason.contains("frontmatter"))
        assertTrue(bad("---\nname: x\ndescription: y\n").reason.contains("frontmatter"))
        assertTrue(bad("---\n---\nbody").reason.contains("frontmatter"))
    }

    @Test
    fun `a name longer than 64 characters is refused`() {
        val long = "a".repeat(65)
        assertTrue(bad("---\nname: $long\ndescription: d\n---\n").reason.contains("name"))
    }

    @Test
    fun `prose with a colon in the description is kept whole`() {
        // The exact shape Codex added a repair pass for (parser.rs:53).
        val parsed = ok("---\ndescription: Build for AWS: ECS and Lambda\n---\nbody")
        assertEquals("Build for AWS: ECS and Lambda", parsed.parsed.description)
    }

    @Test
    fun `short description is read from metadata`() {
        val parsed = ok(
            "---\ndescription: full text\nmetadata:\n  short-description: tiny\n---\nbody",
        )
        assertEquals("tiny", parsed.parsed.shortDescription)
    }

    @Test
    fun `body of a file without frontmatter is the whole text`() {
        assertEquals("plain", SkillDiscovery.body("plain"))
        assertNull(SkillDiscovery.frontmatter("plain"))
    }
}
