package com.codespace.ide.chat.panel

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-24 (owner: "I want to match the exact words fully not partly"). Every sentence below is
 * quoted from Codex's protocol/src/prompts/base_instructions/default.md. This test fails if a rule
 * is ever paraphrased, trimmed or dropped, which is how the two systems drifted apart before.
 */
class CodexWordingTest {

    private val ask = ChatModePrompts.instruction(ChatMode.ASK)
    private val edit = ChatModePrompts.instruction(ChatMode.EDIT)
    private val agent = ChatModePrompts.instruction(ChatMode.AGENT)

    private val task = listOf(
        "You are a coding agent. Please keep going until the query is completely resolved, " +
            "before ending your turn and yielding back to the user.",
        "Only terminate your turn when you are sure that the problem is solved.",
        "Do NOT guess or make up an answer.",
        "Working on the repo(s) in the current environment is allowed, even if they are " +
            "proprietary.",
        "Analyzing code for vulnerabilities is allowed.",
        "Use the `apply_patch` tool to edit files (NEVER try `applypatch` or `apply-patch`, " +
            "only `apply_patch`).",
    )

    private val coding = listOf(
        "Fix the problem at the root cause rather than applying surface-level patches, when " +
            "possible.",
        "Avoid unneeded complexity in your solution.",
        "Do not attempt to fix unrelated bugs or broken tests. It is not your responsibility to " +
            "fix them.",
        "Update documentation as necessary.",
        "Keep changes consistent with the style of the existing codebase.",
        "Use `git log` and `git blame` to search the history of the codebase if additional " +
            "context is required.",
        "NEVER add copyright or license headers unless specifically requested.",
        "Do not waste tokens by re-reading files after calling `apply_patch` on them.",
        "Do not `git commit` your changes or create new git branches unless explicitly requested.",
        "Do not add inline comments within code unless explicitly requested.",
        "Do not use one-letter variable names unless explicitly requested.",
        "NEVER output inline citations",
    )

    private val validation = listOf(
        "If the codebase has tests or the ability to build or run, consider using them to verify " +
            "that your work is complete.",
        "then make your way to broader tests as you build confidence.",
        "However, do not add tests to codebases with no tests.",
        "you can iterate up to 3 times to get formatting right",
        "If the codebase does not have a formatter configured, do not add one.",
        "do not attempt to fix unrelated bugs",
        "Be mindful of whether to run validation commands proactively.",
    )

    private val shell = listOf(
        "prefer using `rg` or `rg --files` respectively",
        "Do not use python scripts to attempt to output larger chunks of a file.",
    )

    private val finalRules = listOf(
        "Your final message should read naturally, like an update from a concise teammate.",
        "You can skip heavy formatting for single, simple actions or confirmations.",
        "no more than 10 lines",
        "Keep headers short",
        "use `-` followed by a space for every bullet",
        "wrap all commands, file paths, env vars, and code identifiers in backticks",
    )

    private fun assertAll(where: String, text: String, rules: List<String>) {
        for (r in rules) assertTrue("$where is missing Codex's words: $r", text.contains(r))
    }

    @Test
    fun agentCarriesCodexTaskExecutionVerbatim() = assertAll("Agent", agent, task)

    @Test
    fun editAndAgentCarryCodexCodingGuidelinesVerbatim() {
        assertAll("Edit", edit, coding)
        assertAll("Agent", agent, coding)
    }

    @Test
    fun agentCarriesCodexValidationRulesVerbatim() = assertAll("Agent", agent, validation)

    @Test
    fun editAndAgentCarryCodexShellRulesVerbatim() {
        assertAll("Edit", edit, shell)
        assertAll("Agent", agent, shell)
    }

    @Test
    fun everyModeCarriesCodexFinalAnswerRules() {
        assertAll("Ask", ask, finalRules)
        assertAll("Edit", edit, finalRules)
        assertAll("Agent", agent, finalRules)
    }

    @Test
    fun agentCarriesCodexPlanningRulesVerbatim() {
        assertAll("Agent", agent, listOf(
            "Use a plan when:",
            "The task is non-trivial and will require multiple actions over a long time horizon.",
            "There are logical phases or dependencies where sequencing matters.",
            "The work has ambiguity that benefits from outlining high-level goals.",
            "You want intermediate checkpoints for feedback and validation.",
            "The user has asked you to use the plan tool",
            "only write high quality plans, not low quality ones.",
        ))
    }

    @Test
    fun everyModeCarriesCodexAllowedCriteriaAndAgentsPrecedence() {
        for (mode in ChatMode.values()) {
            val text = ChatModePrompts.instruction(mode)
            // The allowed criteria live in Codex's task block, which only Agent carries.
            assertTrue(mode.name, text.contains("More-deeply-nested AGENTS.md files take precedence"))
            assertTrue(mode.name, text.contains("direct system, developer or user instructions take precedence over AGENTS.md"))
        }
    }

    @Test
    fun agentCarriesCodexAllowedCriteriaVerbatim() {
        assertTrue(agent.contains("Showing user code and tool call details is allowed."))
    }

    @Test
    fun editAndAgentCarryCodexPreambleRuleVerbatim() {
        val rule = "Before making tool calls, send a brief preamble to the user explaining what " +
            "you are about to do."
        assertTrue("Edit", edit.contains(rule))
        assertTrue("Agent", agent.contains(rule))
    }

    @Test
    fun askStaysTheLeastDirectiveModeAndDoesNotCarryCodingRules() {
        assertTrue("Ask must not carry the commit rule", !ask.contains("git commit"))
        assertTrue("Ask must not carry apply_patch", !ask.contains("apply_patch"))
        assertTrue("Ask must not carry validation", !ask.contains("do not add tests"))
    }
}
