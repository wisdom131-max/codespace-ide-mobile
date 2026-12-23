package com.codespace.ide.agent

import com.codespace.ide.data.SkillStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-23 (owner): "I don't want any limitations so close the gaps", after the catalog landed.
 * The gap was Codex's second path: a command that touches a skill's folder invokes that skill with
 * no decision by the model (core/src/skills.rs maybe_emit_implicit_skill_invocation).
 */
class SkillInvocationTest {

    private fun skill(slug: String, name: String = slug, body: String = "steps") = SkillStore.Skill(
        slug = slug,
        name = name,
        description = "does $slug",
        body = body,
    )

    private val known = listOf(skill("pdf-tools"), skill("deploy"))

    @Test
    fun workingInsideASkillFolderInvokesIt() {
        val hit = SkillInvocation.detect(
            "run_command",
            """{"command":"python3 .vncode/skills/pdf-tools/fill.py form.pdf"}""",
            known,
            emptySet(),
        )
        assertEquals(listOf("pdf-tools"), hit.map { it.slug })
    }

    @Test
    fun readingItsSkillFileCountsToo() {
        val hit = SkillInvocation.detect(
            "read_file",
            """{"path":"/project/.vncode/skills/deploy/SKILL.md"}""",
            known,
            emptySet(),
        )
        assertEquals(listOf("deploy"), hit.map { it.slug })
    }

    @Test
    fun aSkillAlreadyInjectedThisTurnIsNotInjectedAgain() {
        val hit = SkillInvocation.detect(
            "run_command",
            """{"command":"ls .vncode/skills/deploy"}""",
            known,
            setOf("deploy"),
        )
        assertTrue(hit.isEmpty())
    }

    @Test
    fun unrelatedWorkInjectsNothing() {
        assertTrue(
            SkillInvocation.detect("write_file", """{"path":"src/main.kt"}""", known, emptySet()).isEmpty(),
        )
        assertTrue(SkillInvocation.detect("read_skill", """{"name":"deploy"}""", known, emptySet()).isEmpty())
        assertTrue(SkillInvocation.detect("run_command", "", known, emptySet()).isEmpty())
    }

    @Test
    fun theInjectionCarriesTheNameTheReasonAndTheBody() {
        val text = SkillInvocation.injection(skill("deploy", name = "Deploy Helper", body = "1. build"))
        assertTrue(text.contains("SKILL: Deploy Helper"))
        assertTrue(text.contains("inside this skill's folder"))
        assertTrue(text.contains("1. build"))
    }

    @Test
    fun aHugeBodyIsCutWithAPointerInsteadOfDropped() {
        val big = SkillInvocation.injection(skill("x", body = "a".repeat(SkillInvocation.MAX_BODY_CHARS + 500)))
        assertTrue(big.contains("read it with read_skill"))
    }
}
