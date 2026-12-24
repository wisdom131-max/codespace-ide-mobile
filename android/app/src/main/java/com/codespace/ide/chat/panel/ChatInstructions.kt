package com.codespace.ide.chat.panel

/**
 * The system instruction for one turn, as production assembles it.
 *
 * WHY THIS IS ITS OWN OBJECT (2026-11-11, Wave 1 Group A): the tool section used to be built inline
 * in ChatSession, which meant the prompt-budget tests could only measure a HELPER
 * ([AgentToolWire.protocol]) and had to assume that was what the provider received. It was not:
 * ChatSession appended a second, filtered block next to the unfiltered one, so the real prompt was
 * 13,170 characters while the guard was measuring a different string. A budget test that measures
 * anything other than the bytes sent is decoration.
 *
 * This object is the single place the instruction is composed. ChatSession calls it; the tests call
 * it; there is no second path to drift.
 *
 * FACTS (2026-11-11): remembered facts enter HERE too, as a fourth budgeted block. They are placed
 * BEFORE the workspace block and fitted to whatever the mode's cap has left, so memory can never be
 * the thing that pushes a request over budget - it shrinks to fit, and says nothing when there is
 * no room, instead of silently evicting a tool definition the turn actually needs.
 */
internal object ChatInstructions {

    /** The measured caps the budget tests assert. Ask is tight; everything else is generous. */
    /**
     * 2026-12-07: raised from 5,600 with the floor. Ask now carries the memory rule and the
     * save_memory definition that makes it reachable, so its measured fixed text is 5,543 chars;
     * at the old cap that left 57 chars for facts and every remembered fact was silently dropped.
     * This is the fallback used while the model window is unknown, which is why the floor alone
     * was not enough to fix it.
     */
    // 2026-12-07 (delete_memory in every mode): 6,400 -> 6,700. Ask's fixed prompt measured 6,212
    // after delete_memory became core and the memory rule named it, which left 188 for memory
    // against the 400 the floor requires. The cap is raised rather than the rule trimmed because the
    // rule is what makes the tool reachable at all.
    // 2026-12-14 (owner): raised from 7,500 by 200 to carry the connector approval rule in
    // CONNECTOR_RULE. Measured, not guessed: the Ask fixed prompt is 7,234 chars with the rule,
    // so 7,700 leaves 466 for memory, above the 400 the facts block needs.
    // 2026-12-18 (owner): +100 for the two rules he reported (look in THIS conversation before
    // external memory; connector approval once per session). Fixed text is 8,452, so the cap must
    // leave the 400-character memory reserve reachable rather than dropping saved facts.
    // 2026-12-23 (audit): 8,900 -> 9,750. The memory decision boundary (skip when self-contained,
    // read this conversation first, label other-chat facts, treat memory as evidence) is a rule the
    // copilot needs in every mode, and in Ask it pushed the fixed text past the cap, which would
    // have silently dropped the saved facts the rule exists to govern. The cap moves, the reserve
    // does not: memory still gets its 400 characters first.
    // 2026-12-24: 10,600 -> 12,400. Codex's final-answer rules are now in Ask verbatim, so the
    // fixed text grew and the cap moves with it rather than the rule being trimmed.
    const val ASK_CAP = 12_400 // see PromptBudget.ASK_FLOOR: the floor must leave room for memory
    // 2026-12-14: measured, not assumed. With the connector rule in every mode the Agent fixed
    // prompt is 12,173 chars, which left 327 for memory, below the 400 a block needs. Raised to
    // 12,600 so the floor leaves 427. Edit measured 10,903 and Ask 6,691, both with room.
    // 2026-12-14 (owner): raised from 12,600 by 300 for the connector approval rule in
    // CONNECTOR_RULE, which the Agent prompt also carries.
    // 2026-12-18 (owner): +400 for the filesystem and MCP rules (guest paths and no silent
    // fallback, use the guest terminal, never research an MCP twice). Measured 14,244 with memory.
    // 2026-12-18 (owner): 15,200 = the measured fixed text (13,794) plus the 600-character memory
    // reserve and room for the workspace listing. At 14,400 the workspace block and memory competed
    // and memory lost, which is the silent fact-drop the floor exists to prevent.
    // 2026-12-19 (owner): +400 for FORWARD_RULE (plan ahead, check before installing, follow the
    // failure class, save what worked). Measured: the fixed text without memory went to 14,966 with
    // the rule, so at 15,200 the 600-character memory reserve was squeezed out and the saved facts
    // were silently dropped, which FactsPromptBudgetTest caught. 15,600 restores the reserve.
    // 2026-12-21 (owner): +800 for generate_image and Codex's two marketplace tools, which the
    // Agent prompt must carry to be usable. Without it the fixed text squeezed the 600-character
    // memory reserve out again and the saved facts were silently dropped, which
    // FactsPromptBudgetTest caught - the same failure this constant was raised for in December.
    // 2026-12-23: 16,400 -> 17,600. The memory citation protocol is a rule in every mode and put
    // the Agent prompt at 16,466, past the cap; the reserve is reachable again with the cap moved
    // rather than the rule trimmed.
    // 2026-12-24: 17,600 -> 25,400. Codex's task, preamble, planning, coding, validation, shell
    // and final-answer sections are now in Edit and Agent verbatim; measured Agent text is about
    // 23,200, so the cap and the memory reserve both fit.
    const val AGENT_CAP = 25_400

    fun capFor(mode: ChatMode): Int =
        PromptBudget.capFor(mode, if (mode == ChatMode.ASK) ASK_CAP else AGENT_CAP)

    /**
     * P3-B: how long a prompt must be before the tail reminder is worth its tokens. Explicit and
     * testable; Ask is tight, so its threshold is lower than the other modes.
     */
    // 2026-12-23: 3,500 -> 4,600. The memory boundary lengthened Ask's fixed text past the old
    // threshold, which appended the tail reminder to every short Ask prompt - a constraint stated
    // twice for the same reason. The threshold is a baseline, so it moves with the baseline.
    // 2026-12-24: the absolute 4,600/6,000 were written when the fixed prompts were 5k. Codex's
    // sections took Ask to 10,651 and Agent to 23,065, so the tail reminder fired on every prompt
    // and the "short prompt carries the constraint once" rule became meaningless. The threshold now
    // means what it always meant: repeat the constraint when the prompt has grown past its own cap.
    const val ASK_REMINDER_THRESHOLD = ASK_CAP
    const val REMINDER_THRESHOLD = AGENT_CAP

    fun reminderThresholdFor(mode: ChatMode): Int =
        if (mode == ChatMode.ASK) ASK_REMINDER_THRESHOLD else REMINDER_THRESHOLD

    /**
     * The model is told that its list is partial, so "I have no tool for that" becomes "I can look
     * for one". Only emitted when something was actually withheld.
     */
    fun toolsetLine(sendTools: Boolean, visible: Int, total: Int, loaded: Int = 0): String {
        if (!sendTools) return ""
        // 2026-12-14 (owner): "when I asked the copilot how many tools are available he told me the
        // full one... I need the copilot to tell you the tools already loaded when asked, not the
        // full one, because the full one is the cap". The line carries the offer, how many of those
        // the model loaded itself, and the mode total, and names the offer as the answer.
        val loadedPart = if (loaded > 0) " (" + loaded + " loaded with tool_search)" else ""
        return "\nTool set for this task: " + visible + " tools are described below" + loadedPart +
            ", out of " + total + " the mode allows. The rest load with tool_search. When asked how " +
            "many you have, answer from this line, never with the mode total."
    }

    /**
     * Mode rules + tool protocol (offered definitions only) + toolset line + loaded MCP docs +
     * workspace block, then whatever memory fits. [loaded] is a parameter rather than read from
     * ToolLoadout so the tests can pin it; production passes nothing and gets the live loadout.
     *
     * [memory] is the raw remembered-facts block for this request. It is NOT concatenated blindly:
     * [fitMemory] measures the assembled prompt against [capFor] and hands back only what fits.
     */
    fun build(
        mode: ChatMode,
        sendTools: Boolean,
        offered: List<String>,
        wsBlock: String,
        mcpDocs: String,
        loaded: Set<String> = ToolLoadout.extra(),
        memory: String = "",
        nativeToolWire: Boolean = false,
        /** Plan/ledger/rules block. Empty = byte-identical to before. */
        blocks: String = "",
        persona: String = "",
        /** 2026-12-24: the selected model's family rules. Empty = byte-identical to before. */
        modelFamily: String = "",
    ): String {
        // 2026-12-14: a loaded tool is named and described here, and ChatSession now declares every
        // loaded name on the wire, so "described but not callable" cannot happen. Fixing it on the
        // declaration side rather than here keeps the prompt the model already relies on.
        val visible = offered.toSet() + loaded
        val total = ToolRegistry.exposedNames(mode).size
        // Everything that cannot be re-derived. The workspace block is appended below, after the
        // room for memory has been reserved.
        val essentials = ChatModePrompts.instruction(mode, modelFamily) +
            // OWNER REPORT (2026-11-24): where everything is, so orientation costs no search.
            (if (mode == ChatMode.ASK) "" else com.codespace.ide.agent.Orientation.block()) +
            // ...and what is actually being asked, pinned last in the block below.
            (if (mode == ChatMode.ASK) "" else com.codespace.ide.agent.RequestAnchor.block()) +
            // C2: commands that finished after the model stopped waiting. Drained here, so each
            // notification is delivered exactly once, on the first request that follows it.
            (if (mode == ChatMode.ASK) "" else com.codespace.ide.agent.CommandNotifications.block()) +
            // catalog 13: the completion signal is only meaningful when tools are on, because it is
            // a tool call. In Ask mode there is nothing to finish.
            (if (!sendTools) "" else
                (if (nativeToolWire) AgentToolWire.compactNames(visible)
                 else AgentToolWire.protocol(mode, visible)) +
                "\n\n" + AgentToolWire.doneInstruction()) +
            toolsetLine(sendTools, visible.size, total, loaded.size) +
            // OWNER REPORT (2026-11-23): "the copilot might think he doesn't have it and don't ever
            // use it without me asking". Recovery is not a tool and never was - it is an automatic
            // wrapper around EVERY tool call (AgentTools.withRecovery), so it cannot be missing from
            // the loadout. What the model did not know is that a failure is already being handled, so
            // it apologised and stopped instead of pressing on. One line of context fixes that.
            (if (!sendTools) "" else
                "\n\n## CONNECTORS\n" +
                "A connector is reached with its connector tool, never by reading files. When the owner " +
                "asks you to use, check or set up a connector (Gmail, Drive, Slack, GitHub, Notion, a " +
                "database), call that connector's tool. The call opens the connector card in the app so " +
                "the owner can connect or pick the account. Do not search the project for it, do not " +
                "read files to find it, and do not report a backend timeout before you have called the " +
                "tool at least once. If a connector tool is not in your list, say which connector you " +
                "would use and that it needs connecting, and offer to open the Connectors Hub.\n" +
                "\n\n## WHEN A TOOL FAILS\n" +
                    // 2026-12-22 (owner): "I found a prompt/guard telling the copilot to stop using
                    // a tool after using it twice and it doesn't work". It was this line, and it is
                    // gone: Codex's default.md has no such rule (checked in codex-rs/protocol/src/
                    // prompts/base_instructions/default.md) and instead tells the agent to keep
                    // going until the query is resolved. The automatic repair-and-retry stays, and
                    // the model is told to READ the failure and fix the cause, which is what the
                    // error text now carries (the missing argument, the shape to resend).
                    "A failed call is auto-repaired and retried once. Read its error: it names the " +
                    "missing argument or the shape the tool wants, so fix that cause. A failure never " +
                    "means the capability is missing. If the cause is not yours to fix, reach the same " +
                    "result another way. If that fails too, stop and say what blocked you, what you " +
                    "tried, and what the owner can do. Never invent success.\n") +
            (if (mcpDocs.isBlank()) "" else "\n\n## EXTERNAL MCP TOOLS (loaded for this task)\n" + mcpDocs)
        // The reminder answers "is this prompt long enough that a rule could be buried", so it is
        // measured on the WHOLE prompt as the model receives it, workspace block included - not on
        // the part that cannot be cut. Measuring `essentials` alone silently switched the tail
        // constraint off for every prompt whose length came from the workspace (PromptReminderTest,
        // builds 0d0982de / 95cda24d / 3806d85f).
        val promptLength = essentials.length + if (wsBlock.isEmpty()) 0 else wsBlock.length + 2
        val reminder = if (promptLength >= reminderThresholdFor(mode)) {
            "\n\n" + ChatModePrompts.constraints(mode)
        } else ""
        // OWNER REPORT (2026-12-04): "doesn't save stuff unless I ask him to". Memory was the ONLY
        // elastic part of the prompt, so any growth anywhere else silently deleted every remembered
        // fact - which is exactly what happened in Ask (build 61dd6be9) and could happen in Edit and
        // Agent whenever the workspace block grew. The workspace block is derived and already says
        // when it was cut; a remembered fact is curated and cannot be re-derived. So the workspace
        // block yields first and memory keeps a floor of its own.
        // 2026-12-14: the branch below used to return "" when the workspace block could not be kept
        // at all, so the model received a prompt with no project listing and no statement that one
        // had been withheld (FactsPromptBudgetTest caught it once the connector rule grew the Agent
        // prompt). The marker is now reserved alongside the memory floor, so the drop can say so
        // without eating the facts, and the cut branch stops double-counting the marker.
        val reserve = MEMORY_RESERVE + if (wsBlock.isEmpty()) 0 else WS_CUT.length
        val spare = capFor(mode) - essentials.length - reminder.length - blocks.length
        val wsKept = when {
            wsBlock.isEmpty() -> ""
            wsBlock.length + 2 <= spare - reserve -> "\n\n" + wsBlock
            spare - reserve - 2 <= 0 ->
                if (spare >= WS_CUT.length + 2) "\n\n" + WS_CUT.trimStart() else ""
            else -> "\n\n" + wsBlock.take(spare - reserve - 2).trimEnd() + WS_CUT
        }
        // 2026-12-15 (owner): the copilot's personality is part of the prompt, so a change takes
        // effect on the next turn instead of only being visible in a panel.
        val personaBlock = if (persona.isBlank()) "" else "\n\n" + persona
        val base = essentials + wsKept + personaBlock
        val room = capFor(mode) - base.length - reminder.length - blocks.length
        return base + (if (blocks.isBlank()) "" else "\n\n" + blocks) + fitMemory(memory, room) + reminder
    }

    /** Room kept for the facts block in every mode, before the workspace block may take any. */
    const val MEMORY_RESERVE = 600

    /** A cut workspace block says so, in the same shape [WorkspaceContext.fit] uses. */
    const val WS_CUT = "\n[... workspace context truncated to leave room for memory]"

    /**
     * Memory gets the leftover budget, never a fixed slice. A negative or tiny leftover means the
     * turn is already at its cap, and no memory block is emitted at all - a truncated fact list is
     * worse than none, because half a fact reads as a whole one.
     *
     * The separator counts against the budget, so the returned string is exactly what may be added.
     */
    fun fitMemory(memory: String, remaining: Int): String {
        if (memory.isBlank() || remaining <= 0) return ""
        // 2026-12-06 (item 8): memory enters the prompt fenced as DATA, and the fence is part of the
        // budget rather than added on top, so the markers can never be the part that gets cut off.
        val head = MemoryFence.head()
        val tail = MemoryFence.tail()
        val withSeparator = "\n\n" + head + memory.trim() + tail
        if (withSeparator.length <= remaining) return withSeparator
        // Too big: keep the markers, cut the body. An unterminated fence would let memory text run
        // into the instructions that follow it, which is exactly what the fence exists to prevent.
        val bodyRoom = remaining - 2 - head.length - tail.length
        if (bodyRoom <= 0) return ""
        val sb0 = StringBuilder()
        for (line in memory.trim().lines()) {
            if (sb0.length + line.length + 1 > bodyRoom) break
            if (sb0.isNotEmpty()) sb0.append('\n')
            sb0.append(line)
        }
        if (sb0.isEmpty()) return ""
        return "\n\n" + head + sb0 + tail
        // Too big for the room left: cut at the last complete line that still fits.
        val budget = remaining - 2
        if (budget <= 0) return ""
        val lines = memory.trim().lines()
        val sb = StringBuilder()
        for (line in lines) {
            if (sb.length + line.length + 1 > budget) break
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
        // A header with no facts under it is noise, not memory.
        if (sb.lines().count { it.trimStart().startsWith("- ") } == 0) return ""
        return "\n\n" + sb.toString().trimEnd()
    }
}
