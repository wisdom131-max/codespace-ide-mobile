package com.codespace.ide.agent.guards

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24, batch three. Codex's exec policy: prefix rules with allow / prompt / forbidden and a
 * justification, longest match wins.
 */
class ExecPolicyTest {

    private fun policy(json: String): ExecPolicy.Policy? {
        val f = File.createTempFile("policy", ".json")
        f.writeText(json)
        return ExecPolicy.parse(f)
    }

    private val sample = """
        {"exec":{"default":"allow","rules":[
          {"prefix":["git","push"],"decision":"prompt","justification":"publishing history"},
          {"prefix":["git"],"decision":"allow"},
          {"prefix":["rm","-rf"],"decision":"forbidden","justification":"unrecoverable"}
        ]}}
    """.trimIndent()

    @Test
    fun aForbiddenPrefixIsForbiddenAndCarriesItsReason() {
        val d = ExecPolicy.decide(policy(sample), "rm -rf build")
        assertEquals(ExecPolicy.Decision.FORBIDDEN, d!!.first)
        assertEquals("unrecoverable", d.second)
    }

    @Test
    fun theLongestPrefixWinsSoASpecificRuleBeatsAGeneralOne() {
        // git is allowed, git push is not: the specific rule must win.
        assertEquals(ExecPolicy.Decision.PROMPT, ExecPolicy.decide(policy(sample), "git push origin main")!!.first)
        assertNull("a bare git command is allowed by its own rule", ExecPolicy.decide(policy(sample), "git status"))
    }

    @Test
    fun anUnmatchedCommandFallsToTheDefault() {
        assertNull("default allow means no decision to report", ExecPolicy.decide(policy(sample), "ls -la"))
        val strict = policy("""{"exec":{"default":"prompt","rules":[]}}""")
        assertEquals(ExecPolicy.Decision.PROMPT, ExecPolicy.decide(strict, "ls -la")!!.first)
    }

    @Test
    fun noFileOrNoExecTableChangesNothing() {
        assertNull(ExecPolicy.parse(File("/nonexistent/managed_policy.json")))
        assertNull(policy("""{"defaultApprovalMode":"review"}"""))
        assertNull(ExecPolicy.decide(null, "rm -rf /"))
    }

    @Test
    fun codexVocabularyIsAccepted() {
        val p = policy("""{"exec":{"default":"never","rules":[{"prefix":["npm"],"decision":"on-request"}]}}""")
        assertEquals(ExecPolicy.Decision.PROMPT, ExecPolicy.decide(p, "npm install")!!.first)
        assertEquals(ExecPolicy.Decision.FORBIDDEN, ExecPolicy.decide(p, "anything else")!!.first)
    }

    @Test
    fun tokensSplitOnWhitespace() {
        assertEquals(listOf("git", "commit", "-m", "x"), ExecPolicy.tokens("  git  commit -m x "))
        assertTrue(ExecPolicy.tokens("").isEmpty())
    }
}
