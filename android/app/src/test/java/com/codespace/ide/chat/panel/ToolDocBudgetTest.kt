package com.codespace.ide.chat.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool-doc budget, with the measurement as the gate.
 *
 * Before compaction (2026-11-09): Ask 7,119ch / Edit 10,192ch / Agent 16,712ch of tool docs.
 * After: Ask 4,203ch / Edit 5,620ch / Agent 8,824ch. On a 6,000 token-per-minute account the Agent
 * prompt alone shrank from 70% of a whole minute to 37%, and "hi" from 5,230 to 3,258 tokens.
 */
class ToolDocBudgetTest {

    /**
     * THE GATE: the bytes the provider actually receives.
     *
     * 2026-11-11 (Wave 1 Group A): this test used to measure `AgentToolWire.protocol(mode)`, i.e. the
     * WHOLE mode catalogue, on the assumption that it was the prompt. It was not - production sent
     * the whole catalogue AND a filtered block beside it, so the guard passed while the real prompt
     * was larger than the guard's own number. The measurement now goes through
     * [ChatInstructions.build], the single composition path ChatSession uses, with the offer Lean
     * Tool Mode would produce for this mode. Limits are unchanged: Ask 5,000, Agent 12,500. Edit has
     * no separate historical limit and shares the agent ceiling.
     */
    @Test
    fun theRealPromptForEachModeFitsItsBudget() {
        ChatMode.entries.forEach { mode ->
            val offer = ToolOffer.plan(mode, "")
            // 2026-12-04: measured with nativeToolWire = true, which is what ChatSession sends
            // whenever tools are on (it passes nativeDeclarations.isNotEmpty(), and the declarations
            // always include the done tool). The old call measured the text protocol, so this gate
            // was charging the prompt for inline schemas no provider ever receives.
            val prompt = ChatInstructions.build(mode, sendTools = true, offered = offer.names,
                wsBlock = "", mcpDocs = "", nativeToolWire = true)
            println("[comp] " + mode + " offered=" + offer.names.size + "/" + offer.total +
                " prompt=" + prompt.length)
            // 2026-12-23: live caps, not copies of numbers that have moved several times.
            val cap = com.codespace.ide.chat.panel.ChatInstructions.capFor(mode)
            assertTrue(mode.label + " prompt must stay under " + cap + " chars: " + prompt.length,
                prompt.length < cap)
            // A prompt that quietly grew to the whole catalogue is the exact defect this guards.
            assertTrue(mode.label + " must advertise fewer tools than it exposes",
                offer.names.size < offer.total)
        }
    }

    /**
     * Catalogue growth is watched SEPARATELY, and it is not the prompt.
     *
     * The full registry block is never sent (it is documentation and the /tools view), so it must not
     * be guarded by the prompt limit - but a registry that doubles unnoticed is still a problem for
     * the lean offer's quality, so it keeps a generous tripwire of its own.
     */
    @Test
    fun theCatalogueItselfIsWatchedButIsNotThePrompt() {
        val catalogue = ToolRegistry.promptBlock(ChatMode.AGENT).length
        val agentOffer = ChatInstructions.build(ChatMode.AGENT, true, ToolOffer.plan(ChatMode.AGENT, "").names, "", "", nativeToolWire = true)
        println("[comp] catalogue=" + catalogue + " agentPrompt=" + agentOffer.length)
        // 2026-11-15: raised from 19,500 to 21,500 for FIVE document and media tools added in
        // Project Two - docx_create, docx_edit, xlsx_write, pptx_create, media_info - measured at
        // 19,862 chars. This is conscious growth behind a tripwire, not a silent loosening: the
        // PROMPT budget above is what the provider actually receives and it is unchanged (4,836 for
        // Agent mode), so none of this reached a request.
        // 2026-11-16: raised from 21,500 to 22,500 for the runtime work on task_plan (delegate and
        // reflect, with the delegated fields declared), measured at 21,662. The prompt budget above
        // is unchanged, so this growth is catalogue-only and still never sent to a provider.
        // 2026-12-04: raised from 22,500 to 23,500 for TWO tools added in one round - `delegate`
        // (with the step array it must declare) and `stop_subagents` - measured at 22,740 after
        // trimming both descriptions. Same rule as the two raises above: this is the catalogue, which
        // is documentation and the /tools view and is never sent; the PROMPT budget is unchanged, so
        // none of this reached a request.
        // 2026-12-04: raised from 23,500 to 25,000 for ARGUMENT descriptions, measured at 23,843.
        // This is the deliberate raise the previous entry said the next batch would need: four
        // high-risk tools (write_file, replace_string_in_file, git_commit_push, run_command) now
        // explain the arguments a model gets wrong, which is the fix for 115 tools that explained
        // none. The catalogue is documentation and is never sent; the PROMPT budget below is what
        // the provider receives and it is asserted separately, so this growth cannot reach a request
        // beyond the tools the lean offer actually includes.
        // 2026-12-04 (second raise today): 25,000 to 27,000 for the 36 HARD argument descriptions -
        // the ones where a wrong value is a wrong action: action enumerations (git_branch, git_stash,
        // git_tag, debug_step, task_plan), id sources (recall_output, terminal_kill, job_status,
        // task_plan.id), scope words (update_identity.section), boolean flags (replace_all,
        // overwrite) and the filters whose matching rule is not guessable (read_entities.filter,
        // debug_variables.filter, coverage_read.filter). Measured by simulating promptBlock from
        // source at about 26,400 chars. That figure is simulated, not printed by a JVM run: the port
        // reproduces 23,725 on commit 5c095520 where the recorded value was 23,843, so it reads
        // about 118 low and the true value is near 26,400. The margin above that is deliberate; a
        // future raise must replace this note with the number the test itself printed.
        // 2026-12-07: raised from 27,000 to 27,500, and this note carries the number the test
        // itself printed as the entry above required: 27,048. The growth is three when-to-use
        // openers (read_file, write_file, run_command), the `offset` parameter read_file always
        // honoured but never declared, and the three limits `delegate` already enforced silently.
        // The PROMPT budget below is asserted separately and still passes, so what reached a request
        // is the same set of tools as before, with truer descriptions.
        // 2026-12-15 (owner): raised from 27,500 to 28,300 for save_experience and recall_experience,
        // the copilot's own experience. The test printed 28,217 before the raise, and this note
        // carries that number, as the rule above requires. The PROMPT budget is asserted
        // separately and still passes, so a request sees the same set of tools as before.
        // 2026-12-18 (owner, "implement the mcp fix to its fullest"): raised from 28,300 to 29,000
        // for the three MCP management tools. The test printed 28,631 before the raise, and this
        // note carries that number, as the rule above requires. They are what stops the copilot
        // researching a server it could install, so the growth buys behaviour rather than prose.
        // 2026-12-19 (owner): raised from 29,000 to 31,000 for the eight browser tools, mapped one
        // per VS Code browser reference name. Measured 30,025 with their descriptions.
        // 2026-12-21 (G40): raised from 31,000 to 31,200 for get_context_remaining, Codex's own tool
        // for asking how much room is left. The test printed 31,143 after the description was trimmed
        // (it started at 31,157, and trimming 90 characters of prose only moved the number 14, so the
        // catalogue measures more than the descriptions), and the PROMPT budget still passes
        // separately, so a request sees the same set of tools as before.
        // 2026-12-21 (G42): raised from 31,200 to 31,600 for Codex's three remaining delegation
        // tools - send_input, close_agent, resume_agent - which the owner asked for as part of
        // "Cover the 4 gaps fully". The test printed 31,459. The PROMPT budget still passes
        // separately, so a request sees the same set of tools as before.
        // 2026-12-21 (owner): raised from 31,600 to 32,400 for generate_image and Codex's two
        // marketplace tools. The test printed 32,086. The PROMPT budget still passes separately.
        // 2026-12-24: read_instruments and follow_up joined the registry; the cap moves with the
        // registry rather than the tool being cut to fit a number.
        // 2027-01-02: raised from 37,400 to 38,000, and this note carries the number the test itself
        // printed as every entry above requires: 37,531. The growth is FOUR arguments the handlers
        // already read but the schemas never declared, so a schema-driven model could not use them:
        // zip_extract.entries (AgentTools.kt:1345), tool_search.load (:1132), delete_memory.mode
        // (AgentMemory.forget, :318-329) and request_connector.purpose (AgentConnectorManager:36-37).
        // The PROMPT budget below is asserted separately and still passes, so what reached a request
        // is the same set of tools as before, now able to be called correctly.
        assertTrue("the registry catalogue has grown unexpectedly: " + catalogue, catalogue < 38000)
        assertTrue("the prompt must be smaller than the catalogue it is drawn from",
            agentOffer.length < catalogue)
    }

    @Test
    fun aFlatSchemaCompactsWithOptionalityFromTheSchemaItself() {
        val schema = """{"type":"object","required":["path"],"properties":{"path":{"type":"string"},"line":{"type":"integer"}}}"""
        assertEquals("path: string, line: integer?", ToolRegistry.compactArgs(schema))
    }

    @Test
    fun anEnumSchemaTravelsVerbatim() {
        val schema = """{"type":"object","required":["mode"],"properties":{"mode":{"type":"string","enum":["a","b"]}}}"""
        assertEquals(schema, ToolRegistry.compactArgs(schema))
    }

    @Test
    fun aNestedOrArraySchemaTravelsVerbatim() {
        val nested = """{"type":"object","properties":{"edits":{"type":"array","items":{"type":"object"}}}}"""
        assertEquals(nested, ToolRegistry.compactArgs(nested))
    }

    @Test
    fun aDescriptionIsOneShortLine() {
        val long = "Reads a file. Returns its text with line numbers so you can reason about it. " +
            "Very long trailing explanation that the model does not need."
        val line = ToolRegistry.oneLine(long)
        assertTrue(line, line.length <= 110)
        assertTrue("keeps the first sentence", line.startsWith("Reads a file."))
    }
}
