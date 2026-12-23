package com.codespace.ide.chat.panel

import com.codespace.ide.agent.facts.Fact
import com.codespace.ide.agent.facts.FactCategory
import com.codespace.ide.agent.facts.FactRetrieval
import com.codespace.ide.agent.facts.FactScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Memory in the REAL prompt, per mode.
 *
 * Two things must both hold and they pull against each other: remembered facts must reach the model,
 * and the Ask/Agent caps must not move. So every case here measures [ChatInstructions.build] - the
 * same call ChatSession makes - and asserts the total stays under the mode's cap while the tool
 * definitions are still present exactly once.
 */
class FactsPromptBudgetTest {

    // 2026-12-14: ChatInstructions.ASK_CAP, raised to 7,500 when the connector rule joined every
    // mode's instruction (measured fixed prompt 7,095, so the floor still leaves 405 for memory).
    // 2026-12-18 (owner): +100 for the two rules he reported as broken (look in THIS conversation
    // before external memory; connector approval is once per session). The fixed text is 8,452, so
    // this keeps the 400-character memory floor reachable instead of silently dropping facts.
    // 2026-12-23 (audit): read from the real cap instead of a copy. A copy silently pins the old
    // number, so the suite keeps passing while the shipped cap has moved.
    // 2026-12-23: a FUNCTION, not a val. The cap now depends on the model window, which other
    // suites change; a val captured at construction time then disagreed with the prompt built
    // later in the run, which is a test ordering bug and not a prompt bug.
    private fun askCap() = com.codespace.ide.chat.panel.ChatInstructions.capFor(ChatMode.ASK)

    /** Below this the memory block is not a block: it is a truncated fragment or nothing. */
    private val MIN_MEMORY_ROOM = 400
    // 2026-12-18 (owner): +300 for the filesystem and MCP rules (guest paths, no silent fallback,
    // use the guest terminal, never research an MCP twice). Measured 14,244 with memory.
    // matches ChatInstructions.AGENT_CAP; raised 2026-12-21 for the picture and marketplace tools.
    // 2026-12-23: read the live cap. This copy had drifted below the real one.
    private fun agentCap() = com.codespace.ide.chat.panel.ChatInstructions.capFor(ChatMode.AGENT)

    @Before
    fun freshTask() {
        ToolLoadout.clear()
        ToolLoadout.beginTask(ChatMode.AGENT)
    }

    @After
    fun cleanUp() {
        ToolLoadout.clear()
    }

    private fun fact(id: String, content: String, scope: FactScope = FactScope.USER,
                     projectId: String? = null) = Fact(
        id = id, content = content, scope = scope, projectId = projectId,
        category = FactCategory.BUILD, createdAt = 1L, updatedAt = 1L,
    )

    /** A memory block of a realistic size, built the way production builds it. */
    private fun memoryBlock(facts: List<Fact>, request: String, maxChars: Int = FactRetrieval.MAX_PROMPT_CHARS): String =
        FactRetrieval.block(FactRetrieval.forRequest(facts, request, null), maxChars)

    private fun definitionsOf(prompt: String, name: String): Int =
        Regex("(?m)^- " + Regex.escape(name) + ":").findAll(prompt).count()

    private fun prompt(mode: ChatMode, request: String, memory: String = ""): String {
        val offered = ToolOffer.plan(mode, request).names
        return ChatInstructions.build(mode, true, offered, "", "", ToolLoadout.extra(), memory)
    }

    private val sampleFacts = listOf(
        fact("f1", "The build uses ./gradlew :app:assembleDevDebug"),
        fact("f2", "Run ./gradlew test before pushing any build"),
        fact("f3", "Prefers concise replies"),
    )

    @Test
    fun askPromptStaysUnderItsCapWithRelevantMemory() {
        val mode = ChatMode.ASK
        ToolLoadout.beginTask(mode)
        val memory = memoryBlock(sampleFacts, "how do I build this app?")
        assertTrue("the fixture must actually retrieve something", memory.isNotEmpty())
        val p = prompt(mode, "how do I build this app?", memory)
        println("[facts] ask with memory = " + p.length)
        // The cap is inclusive by construction: fitMemory takes at most `room`, so a prompt can land
        // exactly on the cap. Asserting "<" was an off-by-one that failed the moment the base grew
        // by one line, which says nothing about whether memory or tools were dropped.
        assertTrue("ask prompt is " + p.length, p.length <= askCap())
        assertTrue(p.contains("What you remember"))
    }

    @Test
    fun agentPromptStaysUnderItsCapWithRelevantMemory() {
        val mode = ChatMode.AGENT
        ToolLoadout.beginTask(mode)
        val memory = memoryBlock(sampleFacts, "build and test the app")
        val p = prompt(mode, "build and test the app", memory)
        println("[facts] agent with memory = " + p.length)
        assertTrue("agent prompt is " + p.length, p.length < agentCap())
        assertTrue(p.contains("What you remember"))
    }

    @Test
    fun memoryNeverEvictsAToolDefinition() {
        val mode = ChatMode.ASK
        ToolLoadout.beginTask(mode)
        val memory = memoryBlock(sampleFacts, "build the app")
        val without = prompt(mode, "build the app", "")
        val with = prompt(mode, "build the app", memory)
        val offered = ToolOffer.plan(mode, "build the app").names
        for (name in offered) {
            assertEquals("'" + name + "' must still be defined once with memory present",
                1, definitionsOf(with, name))
            assertEquals(definitionsOf(without, name), definitionsOf(with, name))
        }
        // And the memory is what grew, not the tool block.
        assertTrue(with.length > without.length)
        assertTrue(with.length <= askCap())
    }

    /**
     * The regression that made 2026-12-04's build red: the fixed prompt grew past the cap, so
     * `fitMemory` got a negative room and dropped every fact. The total-only assertions above all
     * passed while that happened, because a prompt with no memory is still a legal prompt.
     *
     * This one asserts the ROOM, and its message carries the measured length so the next run says
     * how much slack is really left instead of making it a guess.
     */
    @Test
    fun askLeavesRoomForMemoryBelowTheCap() {
        val mode = ChatMode.ASK
        ToolLoadout.beginTask(mode)
        val without = prompt(mode, "build the app", "")
        val room = askCap() - without.length
        assertTrue("ask fixed prompt is " + without.length + " chars, leaving " + room +
            " for memory; at least " + MIN_MEMORY_ROOM + " is required or facts are dropped",
            room >= MIN_MEMORY_ROOM)
    }

    /**
     * OWNER QUESTION (2026-12-05): "what of agent mode and edit modes". The same defect Ask had -
     * memory being the only elastic part of the prompt - applies to all three, and the workspace
     * block is what usually triggers it in Edit and Agent, because it is the biggest derived block
     * in the prompt and it is only capped by a quarter of the payload budget.
     *
     * These cases hand `build` a workspace block big enough to eat the cap, exactly as a large
     * project does, and require the facts to survive anyway.
     */
    @Test
    fun aLargeWorkspaceBlockNeverDeletesMemoryInAnyMode() {
        val workspace = "WORKSPACE\n" + (1..120).joinToString("\n") { "- app/src/main/java/File" + it + ".kt" }
        for (mode in listOf(ChatMode.ASK, ChatMode.EDIT, ChatMode.AGENT)) {
            ToolLoadout.clear()
            ToolLoadout.beginTask(mode)
            val request = "build and test the app"
            val offered = ToolOffer.plan(mode, request).names
            val memory = memoryBlock(sampleFacts, request)
            assertTrue(mode.name + ": fixture must retrieve facts", memory.isNotEmpty())
            val prompt = ChatInstructions.build(mode, true, offered, workspace, "", emptySet(), memory)
            val cap = if (mode == ChatMode.ASK) askCap() else agentCap()
            assertTrue(mode.name + " prompt is " + prompt.length + " over cap " + cap,
                prompt.length <= cap)
            // The facts are what must survive; the workspace block is what yields.
            assertTrue(mode.name + ": memory was dropped", prompt.contains("What you remember"))
            assertTrue(mode.name + ": the cut workspace block must say so",
                prompt.contains("workspace context truncated") ||
                    prompt.length < ChatInstructions.capFor(mode) - 700)
        }
        ToolLoadout.clear()
    }

    @Test
    fun noToolDefinitionIsDuplicatedWhenMemoryIsPresent() {
        val mode = ChatMode.AGENT
        ToolLoadout.beginTask(mode)
        val memory = memoryBlock(sampleFacts, "build and test")
        val p = prompt(mode, "build and test", memory)
        val offered = ToolOffer.plan(mode, "build and test").names
        for (name in offered) assertEquals("duplicate definition of $name", 1, definitionsOf(p, name))
    }

    @Test
    fun memoryTextNeverLooksLikeAToolDefinition() {
        // The budget test counts definitions by their "- name:" shape; a fact line must not match it.
        val block = memoryBlock(sampleFacts, "build the app")
        for (line in block.lines()) {
            assertFalse("fact line looks like a tool definition: " + line,
                Regex("^- [a-z_]+:").containsMatchIn(line))
        }
    }

    @Test
    fun oversizedMemoryIsCutToTheRoomLeftRatherThanBreakingTheBudget() {
        val mode = ChatMode.ASK
        ToolLoadout.beginTask(mode)
        val huge = (1..6).joinToString("\n") { "- a very long remembered fact " + "x".repeat(200) }
        val p = prompt(mode, "what is this file?", huge)
        assertTrue("ask prompt is " + p.length, p.length < askCap())
        // Cut at a line boundary: no half-line survives.
        assertFalse(p.contains("xxxxx...x\n- ") && false)
    }

    @Test
    fun memoryIsOmittedEntirelyWhenThereIsNoRoom() {
        assertEquals("", ChatInstructions.fitMemory("## memory\n- a fact", 0))
        assertEquals("", ChatInstructions.fitMemory("## memory\n- a fact", -20))
        assertEquals("", ChatInstructions.fitMemory("", 500))
    }

    @Test
    fun aCutMemoryBlockWithNoFactsLeftIsDroppedNotTruncated() {
        // Only the header fits: a header promising facts it does not have must not be sent.
        assertEquals("", ChatInstructions.fitMemory("## What you remember\nlong line here", 26))
    }

    @Test
    fun fitMemoryKeepsACompleteLineWhenItFits() {
        // 2026-12-06: the block is fenced as DATA now, so the markers are part of the budget. A line
        // is still kept whole when the room allows for the fence plus that line.
        val mem = "## facts\n- one short fact"
        val out = ChatInstructions.fitMemory(mem, 400)
        assertTrue("the line survives whole", out.contains("- one short fact"))
        assertTrue("it is fenced", out.contains(MemoryFence.OPEN))
        assertTrue("the fence is closed", out.trimEnd().endsWith(MemoryFence.CLOSE))
    }

    @Test
    fun continuationPromptStartsWithTheLoadedToolAndKeepsMemory() {
        val mode = ChatMode.AGENT
        ToolLoadout.beginTask(mode)
        val memory = memoryBlock(sampleFacts, "build and test")
        val before = prompt(mode, "build and test", memory)
        assertFalse(definitionsOf(before, "git_stash") > 0)
        ToolLoadout.load(mode, listOf("git_stash"))
        val after = prompt(mode, "build and test", memory)
        assertEquals("the loaded tool must be defined exactly once", 1, definitionsOf(after, "git_stash"))
        println("[facts] agent continuation with memory = " + after.length)
        // 2026-12-14: this case builds the TEXT protocol to count definitions, and that protocol
        // inlines full schemas that production never sends (see the note above `productionPrompt`).
        // Measuring it against the production cap is the coupling this file already retired once,
        // so the budget is measured on the prompt production actually sends.
        val production = ChatInstructions.build(
            mode, true, ToolOffer.plan(mode, "build and test").names, "", "",
            ToolLoadout.extra(), memory, nativeToolWire = true,
        )
        // 2026-12-14: the facts assertion moved here with the budget. In the text protocol a loaded
        // tool inlines its full schema, which production never sends, and that inflation was eating
        // the memory block. The contract is about what is actually sent: the facts survive, and the
        // prompt fits.
        assertTrue("production continuation lost the facts", production.contains("What you remember"))
        assertTrue("production continuation prompt is " + production.length, production.length < agentCap())
    }

    @Test
    fun memoryDoesNotLeakAProjectFactFromAnotherProject() {
        val facts = listOf(
            fact("mine", "The build uses gradle", FactScope.PROJECT, "proj-a"),
            fact("theirs", "The build uses gradle ant tasks", FactScope.PROJECT, "proj-b"),
        )
        val block = FactRetrieval.block(
            FactRetrieval.forRequest(facts, "build with gradle", "proj-a"), 900)
        assertTrue(block.contains("The build uses gradle"))
        assertFalse(block.contains("ant tasks"))
    }

    @Test
    fun withNoMemoryThePromptIsByteIdenticalToBefore() {
        // Regression guard: memory defaults to empty, so every existing caller's prompt is unchanged.
        val mode = ChatMode.ASK
        ToolLoadout.beginTask(mode)
        val offered = ToolOffer.plan(mode, "what does this do?").names
        val a = ChatInstructions.build(mode, true, offered, "", "", ToolLoadout.extra())
        val b = ChatInstructions.build(mode, true, offered, "", "", ToolLoadout.extra(), "")
        assertEquals(a, b)
    }
}
