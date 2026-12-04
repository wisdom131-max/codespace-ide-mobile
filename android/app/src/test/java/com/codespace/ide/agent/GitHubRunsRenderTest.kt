package com.codespace.ide.agent

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OWNER REQUEST (2026-12-04): CI visible through the GitHub token Source Control already holds.
 *
 * The renderer is pure so the wording is pinned here instead of eyeballed on a device.
 */
class GitHubRunsRenderTest {

    private fun run(
        name: String = "Android CI",
        sha: String = "abcdef1234567",
        branch: String = "main",
        status: String = "completed",
        conclusion: String = "success",
        id: Long = 42L,
    ) = """{"name":"$name","head_sha":"$sha","head_branch":"$branch",
        "status":"$status","conclusion":"$conclusion","id":$id}"""

    @Test
    fun aFinishedRunShowsItsConclusion() {
        val out = GitHubRepoSupport.renderRuns("""{"workflow_runs":[${run()}]}""")
        assertTrue(out, out.contains("Android CI"))
        assertTrue(out, out.contains("abcdef1"))
        assertTrue(out, out.contains("main"))
        assertTrue(out, out.contains("success"))
        assertTrue("the run id is useful for a follow-up", out.contains("run 42"))
    }

    @Test
    fun aRunningJobShowsItsStatusNotAFakeConclusion() {
        val out = GitHubRepoSupport.renderRuns(
            """{"workflow_runs":[${run(status = "in_progress", conclusion = "")}]}""",
        )
        assertTrue(out, out.contains("in_progress"))
        assertTrue("never invent a verdict", !out.contains("success"))
    }

    @Test
    fun anEmptyListSaysSoInsteadOfLookingBroken() {
        assertTrue(
            GitHubRepoSupport.renderRuns("""{"workflow_runs":[]}""").contains("No workflow runs"),
        )
    }

    @Test
    fun somethingThatIsNotARunListIsNamedAsSuch() {
        assertTrue(
            GitHubRepoSupport.renderRuns("""{"message":"Not Found"}""").contains("not a run list"),
        )
    }
}
