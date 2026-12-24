package com.codespace.ide.agent.guards

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24 (owner): "the exec policy matches prefix words only, no globs, and reads one file".
 * Both halves are closed here.
 */
class ExecPolicyGlobTest {

    @Test
    fun aStarMatchesAnyRunOfCharactersInAToken() {
        assertTrue(ExecPolicy.matches("*", "anything"))
        assertTrue(ExecPolicy.matches("npm*", "npm"))
        assertTrue(ExecPolicy.matches("npm*", "npmlocal"))
        assertFalse(ExecPolicy.matches("npm*", "yarn"))
        assertTrue(ExecPolicy.matches("py*", "python3"))
    }

    @Test
    fun aPlainTokenIsStillLiteral() {
        assertTrue(ExecPolicy.matches("git", "git"))
        assertFalse(ExecPolicy.matches("git", "github"))
        assertFalse("a dot is literal, not a wildcard", ExecPolicy.matches("a.b", "axb"))
    }

    @Test
    fun aGlobRuleDecidesTheCommandsItCovers() {
        val f = File.createTempFile("policy", ".json")
        f.writeText("""{"exec":{"default":"allow","rules":[
            {"prefix":["git","*"],"decision":"prompt","justification":"any git subcommand"},
            {"prefix":["git","push","--force*"],"decision":"forbidden","justification":"rewrites history"}
        ]}}""")
        val p = ExecPolicy.parse(f)
        assertEquals(ExecPolicy.Decision.PROMPT, ExecPolicy.decide(p, "git status")!!.first)
        assertEquals(ExecPolicy.Decision.FORBIDDEN, ExecPolicy.decide(p, "git push --force origin main")!!.first)
        assertNull(ExecPolicy.decide(p, "ls"))
    }

    @Test
    fun theProjectFileIsReadTooAndManagedWinsATie() {
        val managedDir = File.createTempFile("managed", "").apply { delete(); mkdirs() }
        val project = File.createTempFile("project", "").apply { delete(); mkdirs() }
        File(managedDir, "managed_policy.json").writeText(
            """{"exec":{"default":"allow","rules":[{"prefix":["rm"],"decision":"prompt","justification":"managed"}]}}"""
        )
        File(project, ".vncode").mkdirs()
        File(project, ".vncode/policy.json").writeText(
            """{"exec":{"default":"allow","rules":[{"prefix":["rm"],"decision":"forbidden","justification":"local"}]}}"""
        )
        ExecPolicy.attach(managedDir, project)
        val d = ExecPolicy.decide("rm -rf build")!!
        assertEquals(ExecPolicy.Decision.PROMPT, d.first)
        assertEquals("managed wins the tie", "managed", d.second)
        ExecPolicy.attach(File.createTempFile("empty", "").apply { delete(); mkdirs() }, null)
    }
}
