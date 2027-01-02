package com.codespace.ide.chat.panel

/**
 * Section 6 of the owner spec: the chat panel finally ACTS, and does it visibly.
 *
 * The decision layer is pure on purpose. Whether a reply contains a tool call, whether the
 * current mode is allowed to run it, how many rounds a single request may take, and what
 * the model is told afterward are all testable without Compose, Android, or a network.
 * Execution lives in AgentTools (which already runs inside the proot guest and already
 * announces filesystem changes); this object only decides.
 *
 * The wire is TEXT, not native function calling: the model is given the tool protocol in
 * its system instruction and emits <tool>{"name":...,"arguments":{...}}</tool>. That keeps
 * one protocol for OpenAI, Anthropic and Gemini instead of three function-calling dialects.
 */
internal data class ParsedToolCall(val name: String, val argumentsJson: String)

/** What to do with a finished reply. */
internal sealed interface ToolDecision {
    /** Plain answer: nothing to execute. */
    data class Answer(val text: String) : ToolDecision

    /** Execute these, then continue. [visibleText] is what the user should still see. */
    data class Run(val visibleText: String, val calls: List<ParsedToolCall>) : ToolDecision

    /** A call was asked for but refused before execution, with the reason shown. */
    data class Refused(val visibleText: String, val reason: String) : ToolDecision

    /**
     * The round produced nothing at all: no prose and no call.
     *
     * Separate from [Answer] on purpose. An answer that happens to be short is still an answer, and
     * treating it as silence would punish a model that replied "Done." The distinguishing evidence
     * is a reply that is blank, or whitespace only, with no declaration and no call: the request
     * came back empty. Precedent: Hermes agent/empty_response_guard.py, which classifies only an
     * empty completion (never one with content) and fails open to the previous behaviour.
     */
    data class Empty(val visibleText: String) : ToolDecision

    /**
     * The step ceiling was reached while calls were still pending.
     *
     * The old behaviour refused the batch and ended the turn with nothing, so a task that ran out
     * of budget produced no answer at all. Precedent: OpenCode packages/core/src/session/runner/
     * llm.ts:277-295, which spends one final request with toolChoice "none" and a wrap-up
     * instruction, keeping the tool definitions on the wire so the provider's cached prefix
     * survives. [note] is the sentence the reader sees.
     */
    data class WrapUp(val visibleText: String, val note: String) : ToolDecision

    /**
     * A completion declaration arrived while this turn's last tool had failed.
     *
     * Precedent: Cline sdk/packages/agents/src/agent-runtime.ts:2410 findCompletingToolMessage,
     * which returns the completing message only when its own result is not an error, so a failed
     * completion lets the run continue instead of ending it. VN Code's task_complete carries no
     * result of its own, so the equivalent evidence is the turn's last tool outcome.
     */
    data class Incomplete(
        val visibleText: String,
        val reason: String,
        /**
         * G32 (2026-12-21, owner): "the thinking tree shows step 1 then step 2 the work
         * automatically stops and then needs my follow up message". True when the model simply
         * STOPPED rather than declaring itself done, so the continuation nudge can be worded for
         * a stop instead of for a false declaration.
         */
        val silentStop: Boolean = false,
    ) : ToolDecision
}

internal object AgentToolWire {

    /**
     * 2027-01-02 (owner: "this is not for only web search it's for all"). The phrases a stop uses
     * when it is PAUSING rather than finishing. A turn that ran a tool and then announced it was
     * waiting has not delivered anything, whatever tool it was: the reader is left with the tool's
     * output in the thinking tree and nothing in the answer. OpenHands allows waiting only after an
     * actual ask (conversation/goal/controller.py:96 GoalAsked), and this is that rule for the
     * sentences a pausing model actually writes. A question mark is always a legal stop.
     */
    private val PAUSE_PHRASES = listOf(
        "waiting for", "i'll wait", "i will wait", "let me know", "what to do next",
        "next instruction", "next command", "shall i proceed", "should i continue",
        "ready to proceed", "how would you like me to proceed", "waiting on you",
    )

    /**
     * PROJECT EIGHT 8.7 (catalog 13): the tool name a model uses to say it has finished.
     *
     * Deliberately NOT in ToolRegistry: nothing executes it, so registering it would advertise a
     * capability that does nothing and put it in the approval path for no reason. It reaches the
     * model through the instruction instead, and is recognised here.
     */
    const val DONE_TOOL: String = "task_complete"

    /**
     * 2026-12-22 (owner): "tool arguments leaking into the chat twice, the second time at the end
     * of its reply was <task complete>". The declaration is a TOOL, and a model that writes it as
     * markup - with a space, without a body, with no protocol wrapper - produced a call the parser
     * could not see: the marker stayed in the visible answer, and the turn never got its "done".
     * Every shape below is the same statement, so it is recognised as the declaration AND stripped
     * from what the owner reads.
     */
    private val DONE_MARKER = Regex(
        // 2026-12-25 (owner, screenshot: the answer ended with a bare "task_complete"): the marker
        // was only recognised with brackets or angles around it, so a model that wrote the tool
        // name plainly left it in the reply AND never got its done. The bare form is the same
        // statement, and the trailing/not-in-code/not-an-echo narrowing below is what keeps prose
        // safe, not the brackets.
        """</?task[ _-]?complete\s*/?>|\[task[ _-]?complete\]|(?<![\w`])task[ _-]?complete(?![\w`])""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 2026-12-22 (owner): "can't that shape recognition cause problems... when I ask the copilot how
     * he sees completed work and he tries bringing it as text then the app just reads it as done".
     *
     * Yes, it could, so the recognition is narrowed to what a declaration actually is:
     *   - TRAILING: nothing but whitespace after it. A marker quoted mid-sentence is prose.
     *   - NOT IN CODE: inside a ``` fence or an inline `span` it is an example, never a statement.
     *   - NOT AN ECHO: if the same text was in what the model was shown this turn, it is quoting
     *     its own instructions, which is exactly the case he described.
     * Codex never has this problem because a completion there is a structured function call and
     * prose is never parsed for one; we accept the text dialect for OpenAI-compatible servers, so
     * the shape has to be held this tightly instead.
     */
    private fun trailingDoneMarker(text: String): IntRange? {
        val m = DONE_MARKER.findAll(text).lastOrNull() ?: return null
        if (text.substring(m.range.last + 1).isNotBlank()) return null
        return if (insideCode(text, m.range.first)) null else m.range
    }

    /**
     * 2026-12-28 (owner: "sometimes the copilot leaks task complete out in the chat").
     *
     * RECOGNISING a declaration and SHOWING the marker are two different jobs, and they were one.
     * [trailingDoneMarker] is deliberately narrow (trailing, not in code, not an echo) so prose is
     * never read as done - his own rule. But nothing ever REMOVED the marker from the text he reads,
     * so every shape the narrow test rejects stayed in the reply: a bare one mid-sentence, one inside
     * a fence, one after a full stop. Codex has no such token in prose at all, so the marker is
     * always noise to a reader.
     *
     * This scrubs every standalone occurrence from the visible text. It never decides anything; the
     * decision still comes from the narrow test alone.
     */
    fun scrubMarkers(text: String): String {
        if (text.isBlank()) return ""
        val hits = DONE_MARKER.findAll(text).toList()
        if (hits.isEmpty()) return text
        var out = text
        // Remove from the END backwards so earlier offsets stay valid.
        for (m in hits.reversed()) {
            val start = m.range.first
            val end = m.range.last + 1
            // 2026-12-28 (owner: "if the chat strips it what if I ask for something like that like an
            // explanation of how something works and he strips it off"). He is right, and the first
            // version of this was wrong: it removed EVERY occurrence, so an explanation lost its
            // subject. A declaration is a STATEMENT, and a statement stands alone:
            //   - inside a fence or an inline span it is an EXAMPLE, and it is his subject;
            //   - mid-sentence it is prose about the marker, and it is his subject;
            //   - at the end of the text, or alone on its own line, it is the declaration itself.
            // Only the last kind is noise. Cline's own parser draws the same line: a completion is
            // a structured call, never a word inside a sentence.
            if (insideCode(out, start)) continue
            val lineStart = out.lastIndexOf('\n', start).let { if (it < 0) 0 else it + 1 }
            val lineEnd = out.indexOf('\n', end).let { if (it < 0) out.length else it }
            val atEnd = out.substring(end).isBlank()
            val aloneOnLine = out.substring(lineStart, start).isBlank() &&
                out.substring(end, lineEnd).isBlank()
            if (!atEnd && !aloneOnLine) continue
            out = if (aloneOnLine && !atEnd) {
                // The whole line was the declaration: drop the line, keep everything else.
                val tail = if (lineEnd < out.length) out.substring(lineEnd + 1) else ""
                out.substring(0, lineStart) + tail
            } else {
                // The declaration trails the answer: drop it and the space before it.
                out.substring(0, start).trimEnd() + out.substring(end)
            }
        }
        return out.replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    private fun insideCode(text: String, at: Int): Boolean {
        val before = text.substring(0, at)
        if (Regex("```").findAll(before).count() % 2 == 1) return true
        return before.count { it == '`' } % 2 == 1
    }

    /**
     * PROJECT EIGHT 8.11 (catalog 13): tools that only ASK about the world and never change it.
     *
     * A batch made up entirely of these is waiting, not working. Raising the step cap from 6 to 25
     * made long jobs survivable but did not remove the cause: asking "is the build finished yet"
     * cost a step exactly like writing a file did, so one long build could eat the whole budget
     * while doing nothing. Poll-only batches are now free.
     */
    val POLL_TOOLS: Set<String> = setOf("job_status", "terminal_list")

    fun isPollTool(name: String): Boolean = name in POLL_TOOLS


    /**
     * PROJECT EIGHT 8.7 (catalog 13), second half: recognising a declaration is useless until the
     * model is told to make one.
     *
     * The negative half matters as much as the positive. A model that is told only "say when you are
     * done" will say it whether or not it finished, which is worse than silence because it makes a
     * half-done task look complete. So the same sentence names the other exit: if it stopped early,
     * say so in words. That is the difference between "finished" and "gave up" actually being
     * distinguishable, which is the whole point of the signal.
     */
    fun doneInstruction(): String = buildString {
        append("## FINISHING\n")
        // 2026-12-28 (owner: "the permanent fix that other projects are actually adopting, never a
        // workaround they are moving away from"). The marker is RETIRED here, at its source. It
        // existed because a turn that stops talking and a turn that finished look identical from
        // outside, and a word was supposed to tell them apart. Every project that tried that is now
        // dropping it: Cline keeps its attempt_completion only for old transcripts and completes on
        // a structured submit_and_exit, Codex has no marker at all (one TurnComplete event carrying
        // the reason), Gemini CLI ends a turn when the reply holds no tool call, and Claude Code
        // clears its indicator on a type:"result" event. So the turn ends the way all four end it:
        // the reply has no tool call. What decides whether that is FINISHED or GAVE UP is evidence
        // (the board and the last tool result), never a word the model wrote about itself.
        append("When the request is fully done, stop. A reply with no tool call ends the turn.\n")
        // A5 (2026-12-19, owner: "it seems to forget what we are talking about ... the continue
        // word breaks it"). The old ending handed the model a legitimate, cheap exit: "say in plain
        // words what is unfinished". One sentence of prose costs nothing, so a small model took it
        // and stopped mid-task, and the owner then had to write "continue". The exit is now the
        // board: work that is left is done first, and only a genuinely blocked item may be named.
        append("Check the todo board first: every item completed, or it says why it cannot be. ")
        append("If work is left, do it. A blocked step does not end the turn: do the rest, then ")
        append("name the blocked item. Stopping with work left is a failure, not a shortcut.")
    }

    /**
     * Rounds per user message. A runaway agent loop is a real failure mode (each round is a
     * paid API call and possibly a destructive command), so it is capped and the cap is
     * announced to the model rather than silently enforced.
     */
    /**
     * PROJECT EIGHT 8.3 (catalog 13): how many tool rounds one request may take.
     *
     * This was 6, and 6 is the reason long work "just stops": a poll, a build, a test run or any
     * multi-file edit needs more rounds than that, so the loop hit the ceiling and told the owner
     * "send again to continue" - which looks like the agent losing the thread, not a cap. A real
     * coding turn routinely needs 15-25 rounds.
     *
     * 25 is a runaway guard, not a working limit: it is high enough that ordinary work never meets
     * it, and the message when it is met still names the number so the owner can tell a loop from
     * a long job.
     */
    const val MAX_ROUNDS = 25

    private val CALL_REGEX =
        Regex("""<(tool|tool_call)>\s*(\{.*?\})\s*</\1>""", RegexOption.DOT_MATCHES_ALL)

    /**
     * 2026-11-04 (device finding, Stage 1): models served through a custom OpenAI-compatible
     * endpoint do not all speak the JSON dialect above. Qwen (and any Hermes-derived template:
     * Nous-Hermes, OpenHermes, many fine-tunes) emits an XML dialect instead:
     *
     *   <tool_call>
     *   <function=read_file>
     *   <parameter=path>
     *   wire-test/notes.txt
     *   </parameter>
     *   </function>
     *   </tool_call>
     *
     * That text was not matched by CALL_REGEX, so visibleText() left it untouched and the
     * transcript rendered the protocol as if the assistant had said it out loud. Parsing it
     * here - and stripping it in visibleText - is the whole fix; the model was asking for the
     * tool correctly in the dialect its template uses.
     */
    private val HERMES_CALL_REGEX = Regex(
        """<tool_call>\s*<function=([A-Za-z0-9_]+)>\s*(.*?)\s*</function>\s*</tool_call>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val HERMES_PARAM_REGEX = Regex(
        """<parameter=([A-Za-z0-9_]+)>\s*(.*?)\s*</parameter>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    /**
     * Protocol leftovers that carry no parseable call: an unclosed block, a stray half of one,
     * or a fragment split by a dropped chunk. Stripped from the visible answer so markup can
     * never be read as prose, and never turned into an execution.
     */
    private val PROTOCOL_FRAGMENT = Regex(
        """</?(tool_call|tool|function|parameter)[^>]*>""",
        RegexOption.IGNORE_CASE,
    )

    /** The first opening tag of either dialect: `<tool_call>`, `<tool>`, `<function=`, `<parameter=`. */
    private val PROTOCOL_OPENER = Regex(
        """<(tool_call|tool|function|parameter)[^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val NAME_REGEX = Regex(""""name"\s*:\s*"([A-Za-z0-9_]+)"""")
    private val ARGS_KEY = Regex(""""arguments"\s*:\s*\{""")

    /**
     * Batch 1: READ-ONLY tools. Ask mode gets these and nothing else.
     *
     * Why Ask gained tools: the mode's own promise is "answer questions about the open
     * project", and a workspace block is a LISTING, not file contents. Without read
     * tools, Ask could only ever answer from filenames and would have to guess at file
     * bodies, which is precisely the dishonesty the workspace block exists to prevent.
     * Nothing here can write, execute or reach the network.
     */
    // PHASE 1 (2026-10-30): the hand-maintained sets that used to live here are gone.
    // ToolRegistry is now the single source of truth for which name a mode may run, so
    // the advertised list and the accepted list can never drift apart again.
    // Ask reads (the whole read-only set, not just three names); Edit adds writes but
    // still never executes; Agent adds execution and still never touches secrets.
    fun allowsTool(mode: ChatMode, toolName: String): Boolean =
        ToolRegistry.allows(mode, toolName)

    /** Every mode now has at least one permitted tool, so the protocol is always sent. */
    /**
     * PROJECT EIGHT 8.20 (catalog 58 caveat): the NAMES, without the prose.
     *
     * When the request already carries full function schemas, the long description of every tool
     * is paid for twice. This keeps the names in the prompt as a cheap fallback - an
     * OpenAI-compatible server that silently ignores the `tools` field still leaves the model
     * knowing what exists - while dropping the descriptions that the schemas already carry.
     */
    fun compactNames(visible: Set<String>): String =
        if (visible.isEmpty()) "" else
            "\n\n## TOOLS\nThese are supplied as callable function schemas; call them directly " +
                "rather than writing a tool request as text. Available: " +
                visible.sorted().joinToString(", ") + "."

    fun modeRunsTools(mode: ChatMode): Boolean = true

    /**
     * Batch 2: a write in EDIT mode is a PROPOSAL, not a write.
     *
     * Edit mode's own prompt promises "nothing is applied until the user accepts it", and
     * the app already has the machinery for exactly that (PendingChangesStore + the
     * in-editor AiReviewStrip). What was missing was the producer: the staged store had
     * zero callers, so Edit mode executed write_file straight to disk like Agent mode
     * while telling the model and the user it had not. This function is the decision that
     * separates the two: in EDIT the write is STAGED for review; in AGENT it executes
     * behind the approval gate exactly as before.
     */
    fun isStagedWrite(mode: ChatMode, toolName: String): Boolean =
        WritePolicy.decide(mode, toolName) == WritePolicy.Decision.STAGE

    /** Human line for a staged proposal: the file and the size, never "applied". */
    fun stagedNote(relPath: String, chars: Int): String =
        "Proposed edit staged: " + relPath + " (" + chars + " chars). Nothing has been written to " +
            "disk. Review it in the editor strip and Apply or Discard there."

    /**
     * Tool calls in [text], in the order they appear, in either dialect.
     *
     * Unparseable blocks are skipped - and because visibleText() strips the same spans, a
     * skipped block leaves nothing behind in the answer either.
     */
    fun parse(text: String): List<ParsedToolCall> {
        val found = ArrayList<Triple<Int, Int, ParsedToolCall>>()
        for (m in CALL_REGEX.findAll(text)) {
            val body = m.groupValues[2]
            val name = NAME_REGEX.find(body)?.groupValues?.get(1) ?: continue
            // PHASE 8c: a call whose arguments never closed is skipped here too, so the
            // preview path and the execute path cannot disagree about what got read.
            val outcome = argsOutcome(body)
            if (outcome === ArgsOutcome.Unbalanced) continue
            val args = (outcome as? ArgsOutcome.Found)?.json ?: "{}"
            found.add(Triple(m.range.first, 0, ParsedToolCall(name, args)))
        }
        for (m in HERMES_CALL_REGEX.findAll(text)) {
            val name = m.groupValues[1]
            val args = hermesArguments(m.groupValues[2])
            found.add(Triple(m.range.first, 1, ParsedToolCall(name, args)))
        }
        return found.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
    }

    /**
     * The `arguments` object out of a JSON-dialect body, brace-balanced.
     *
     * The old regex was `\{.*\}` greedily anchored to the end of the body, so a reply of the
     * exact shape the protocol documents - {"name":..,"arguments":{..}} - handed the dispatcher
     * `{..}}`: one closing brace too many, because the greedy match swallowed the call's own
     * terminator. Balanced counting is the only version that survives a nested object (a patch
     * body, a JSON string argument) without guessing.
     */
    private fun argsOutcome(body: String): ArgsOutcome {
        val key = ARGS_KEY.find(body) ?: return ArgsOutcome.Absent
        val start = key.range.last
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until body.length) {
            val c = body[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return ArgsOutcome.Found(body.substring(start, i + 1))
                }
            }
        }
        // PROJECT EIGHT 8.44 (catalog 60 wiring): an unbalanced argument object used to DROP the
        // call, so one missing brace cost the entire reply. Repair is attempted on the same tail
        // Found uses before giving up. If it cannot be made valid the call is still skipped,
        // exactly as before, so nothing that used to fail now passes silently.
        val repaired = com.codespace.ide.engine.ArgumentRepair.repair(body.substring(start))
        return when (repaired) {
            is com.codespace.ide.engine.ArgumentRepair.Result.Ok -> ArgsOutcome.Found(repaired.json)
            is com.codespace.ide.engine.ArgumentRepair.Result.Failed -> ArgsOutcome.Unbalanced
        }
    }

    /**
     * XML parameters -> the JSON object the dispatcher already accepts. Values are kept
     * verbatim except for JSON escaping: a file path or a patch body must not be altered.
     */
    internal fun hermesArguments(body: String): String {
        val sb = StringBuilder("{")
        var first = true
        for (p in HERMES_PARAM_REGEX.findAll(body)) {
            val key = p.groupValues[1]
            val value = p.groupValues[2]
            if (!first) sb.append(',')
            first = false
            sb.append(jsonString(key)).append(':').append(jsonString(value))
        }
        return sb.append('}').toString()
    }

    private fun jsonString(value: String): String {
        val sb = StringBuilder(value.length + 2).append('"')
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append("\\u").append(
                    c.code.toString(16).padStart(4, '0')) else sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    /**
     * The reply with its tool blocks removed: what a human should actually read.
     *
     * Both complete dialects are removed whole; anything left of a protocol tag is removed
     * too, because an unclosed block is still protocol, not an answer.
     */
    fun visibleText(text: String, keep: Set<IntRange> = emptySet()): String {
        val ranges = ArrayList<IntRange>()
        for (m in CALL_REGEX.findAll(text)) ranges.add(m.range)
        for (m in HERMES_CALL_REGEX.findAll(text)) ranges.add(m.range)
        // Slice around removed blocks instead of blanking them: a blank leaves a hole in the
        // sentence ("Here you go           done"), which reads as a bug of its own.
        val sb = StringBuilder(text.length)
        var cursor = 0
        for (r in ranges.sortedBy { it.first }) {
            if (r.first < cursor) continue
            val kept = keep.any { it.first == r.first && it.last == r.last }
            if (kept) continue
            sb.append(text, cursor, r.first)
            cursor = r.last + 1
        }
        sb.append(text, cursor, text.length)
        var out = sb.toString()
        if (keep.isEmpty()) {
            // An OPENING protocol tag that no complete block consumed is the head of a truncated
            // or malformed call. Everything from it onward is protocol: cut the tail rather than
            // leave its parameter values standing as if the assistant had written them.
            val tail = PROTOCOL_OPENER.find(out)
            if (tail != null) out = out.take(tail.range.first)
            out = PROTOCOL_FRAGMENT.replace(out, "")
        }
        // A declaration at the very end is protocol, not prose: take it out. One quoted in the
        // middle of an explanation stays, because that is the owner asking how it works.
        trailingDoneMarker(out)?.let { r ->
            out = out.substring(0, r.first) + out.substring(r.last + 1)
        }
        return out.replace(Regex("""\n{3,}"""), "\n\n").trim()
    }

    /**
     * Decide what a finished reply means.
     *
     * [round] is 1-based and counts completed exchanges in this request. At the cap the
     * calls are refused instead of executed: the honest stop, not a silent extra round.
     */
    /**
     * 2027-01-01 (owner: his log said FAILED next to ANSWER and both he and the copilot read the turn
     * as failed). Codex marks a turn unsuccessful ONLY when it carries an error:
     * protocol/src/protocol.rs:2534-2537, TurnCompleteEvent.error, "Terminal error details when the
     * turn completed unsuccessfully". An ANSWER is a successful ending; a refusal or an incomplete
     * is not. The rule here was `decision is Run`, which logged every normal answer as a failure.
     */
    fun decisionSucceeded(decision: ToolDecision): Boolean =
        decision !is ToolDecision.Refused && decision !is ToolDecision.Incomplete

    fun decide(
        mode: ChatMode,
        reply: String,
        round: Int,
        /**
         * 2026-11-04 guard (a): text-dialect calls are read only when the request actually
         * offered tools. A model that was never given the protocol cannot be answering in it,
         * so any markup in its reply is someone else's words.
         */
        toolsOffered: Boolean = true,
        /**
         * 2026-11-04 guard (c): everything the model was SHOWN this turn - tool results, file
         * reads, attachment text, injected project context. A call whose markup (or, for the
         * text dialect, whose arguments) appears verbatim in here is an echo of untrusted
         * content, not the model's own intent, so it is never executed.
         */
        turnContext: List<String> = emptyList(),
        /**
         * Whether the last tool this turn dispatched actually worked. A completion declaration is
         * only honoured while this is false: a model that declares done straight after a failed
         * write is describing an intention, not a result.
         */
        lastToolFailed: Boolean = false,
        /**
         * 2027-01-01: the searches a research round left worth running, from ResearchOutcome. State,
         * never prose: an empty list means the last round was not a partial research round.
         */
        researchFollowUps: List<String> = emptyList(),
        /**
         * I4 (2026-12-19). The plan steps the model itself left open THIS TURN. A completion
         * declaration over an unfinished plan is not a completion, and the research is unanimous
         * that "done" must be a mechanism: VS Code's taskCompleteTool.ts carries an explicit
         * "When NOT to call" list (a failed command, an unresolved error, remaining steps,
         * unverified changes), Codex's update_plan keeps the steps as state, and Cline keeps Plan
         * separate from Act so a plan cannot be silently abandoned.
         *
         * Empty means the model planned nothing this turn, so there is nothing to hold it to. A
         * board left over from an earlier task therefore cannot block this one.
         */
        openPlanSteps: List<String> = emptyList(),
        /**
         * 2026-12-25: steps the copilot marked done whose own tool result failed. Evidence AGAINST
         * completion, so a declaration over them is refused once and named.
         */
        unsupportedDoneSteps: List<String> = emptyList(),
    ): ToolDecision {
        // (d) a call written inside a fenced code block or a quoted block is documentation,
        // never a directive: those regions are masked before anything is parsed.
        val scannable = maskQuotedAndFenced(reply)
        val detailed = parseDetailed(scannable)
        val echoRanges = HashSet<IntRange>()
        val echoes = ArrayList<ParsedToolCall>()
        val calls = ArrayList<ParsedToolCall>()
        val broken = ArrayList<DetailedCall>()
        for (d in detailed) {
            if (toolsOffered && !isEcho(d, turnContext)) {
                if (d.broken) broken.add(d) else calls.add(d.call)
            } else { echoes.add(d.call); echoRanges.add(d.range) }
        }
        // An echo is shown as literal text (the user must see what the model repeated), so its
        // block is exempt from the strip that normally keeps protocol out of prose.
        val visible = visibleText(reply, keep = echoRanges)
        // PHASE 8c: a call whose arguments never closed is not run, and neither is the rest of
        // that reply: the same cut that truncated one call can truncate the next. Saying which
        // tool was affected is the difference between a retry and a silent wrong edit.
        if (broken.isNotEmpty()) {
            return ToolDecision.Refused(
                visible,
                "A " + broken.first().call.name + " call arrived with arguments that never " +
                    "closed, so nothing was run. Send again - a shorter task or a smaller file " +
                    "usually finishes the call before the reply is cut.",
            )
        }
        // PROJECT EIGHT 8.7 (catalog 13): a completion declaration is not a tool call.
        //
        // The loop ends only when a reply carries no call, so from outside "finished" and "gave up"
        // are indistinguishable: the model that did the work and the model that lost the thread both
        // simply stop emitting calls. task_complete makes finishing an explicit statement instead of
        // an absence. It is filtered here rather than added to the registry because it needs no
        // execution - declaring IS the behaviour - and a declaration arriving beside real calls must
        // not stop those calls running, so only the declaration is removed and the rest proceed.
        // A declaration that was actually parsed (not masked, not an echo) is remembered before it
        // is removed, so "finished" can be judged against the turn's own evidence below.
        // 2026-12-28: a declaration is no longer READ. The old line decided whether the turn was
        // finished by looking for the model's word for it, which made a self-report the gate on real
        // evidence - and a model that simply stopped never reached the evidence at all. The word is
        // still removed from the reply when a legacy model emits it (it is not work), and nothing
        // else here consults it. Evidence decides, exactly as in Codex and Claude Code.
        calls.removeAll { it.name == DONE_TOOL }
        if (calls.isEmpty()) {
            // I4: the plan the model wrote this turn is not finished, so neither is the task. The
            // reason names the steps, because "you are not done" without them is just a delay.
            // 2026-12-25 (owner: "exactly Codex's shape"): this gate used to need the model to SAY
            // it was done before the evidence was checked. Codex never reads a word to decide a turn
            // ended, and a model that stops without the word leaves the same failed step behind, so
            // the evidence is checked on every turn end. Narrow by construction: it fires only for a
            // step the model itself marked done whose own tool result failed or was cut off.
            // Ask answers questions and never runs the plan, so a board left over from earlier work
            // must not turn a read-and-answer into a continuation (same exemption as the stop gate).
            if (mode != ChatMode.ASK && unsupportedDoneSteps.isNotEmpty()) {
                return ToolDecision.Incomplete(
                    visible,
                    com.codespace.ide.agent.PlanEvidence.refusal(
                        unsupportedDoneSteps.map {
                            com.codespace.ide.agent.PlanEvidence.Unsupported(it, "")
                        },
                    ),
                )
            }
            // Silence is not an answer. Blank means the provider returned an empty completion:
            // nothing to execute, nothing to read, and no declaration of being finished.
            if (reply.isBlank()) return ToolDecision.Empty(visible)
            // 2026-12-28: ORDER MATTERS and it is unchanged from the old pair of gates - a failed
            // tool is the FIRST reason, because it is the concrete thing to fix, and the board is
            // the second. What changed is only that neither waits for the model to say a word.
            if (mode != ChatMode.ASK && lastToolFailed) {
                return ToolDecision.Incomplete(
                    visible,
                    "The last tool this turn ran had failed, so the turn was not finished. " +
                        "Continuing once to fix the cause: read the failure, change the argument " +
                        "or the approach, and if it cannot be done, say what blocked it in one line.",
                    silentStop = true,
                )
            }
            // 2027-01-01 (owner: "the prompt told the copilot to report if it was partial but he
            // didn't he just stopped"). A research round that ended with evidence still missing used
            // to say so in a sentence the model was expected to obey. It stopped instead. The fact is
            // now STATE written by the tool (ResearchOutcome), so the loop continues with the searches
            // the planner already worked out, and the model is given them as work, not as advice.
            if (mode != ChatMode.ASK && researchFollowUps.isNotEmpty()) {
                return ToolDecision.Incomplete(
                    visible,
                    "The research round ended with evidence still missing. Continuing with the next " +
                        "searches it listed: " + researchFollowUps.joinToString(" | ") +
                        ". Run them now, then answer from what the sources support, or say in one " +
                        "line which part cannot be found.",
                    silentStop = true,
                )
            }
            // G32 (2026-12-21). A model that stops TALKING is, from the loop's side, identical to
            // one that finished: both send no tool call. The gate above only catches a model that
            // SAYS it is done, so a silent stop over an open plan walked straight out as an answer
            // and the owner had to type "continue" to get the rest of the work. That is the
            // complaint this branch closes, and it is closed here rather than in a prompt sentence
            // because the same sentence was added on 2026-12-18 and the stop came back.
            //
            // round > 1 means work actually started this turn (the counter is toolRound + 1), so a
            // plain question that never ran a tool is still answered untouched. Codex closes the
            // same hole in its instructions ("keep going until the query is completely resolved");
            // this is the mechanism that does not depend on the model obeying.
            // Ask is exempt: it answers questions and never runs the plan, so a board left over
            // from earlier work must not turn a read-and-answer into a continuation.
            if (mode != ChatMode.ASK && openPlanSteps.isNotEmpty() && round > 1) {
                return ToolDecision.Incomplete(
                    visible,
                    "The turn ended with " + openPlanSteps.size + " open step(s) on the board: " +
                        openPlanSteps.joinToString("; ") +
                        ". Continuing once to finish them, or to say which are blocked. If the plan " +
                        "is left over from earlier work and no longer applies, update it with " +
                        "manage_todo_list first and then stop - do not just stop again.",
                    silentStop = true,
                )
            }

            // 2026-12-27 (owner's device log: several runs, every one stopping at the second step).
            // The carry-on rule above needs a todo board, and a copilot that never wrote one had
            // nothing to trip it, so a stop straight after a FAILED tool was delivered as a finished
            // answer. Codex needs no board: its prompt says keep going until the problem is solved,
            // and the failure is in its context. This is that rule as a mechanism: a stop that
            // follows a failed call is a stop mid-problem, so it is continued once.
            // 2027-01-02 (owner: "this is not for only web search it's for all"). The three gates
            // above need a failed tool, a research round or a todo board. A turn that ran ANY tool
            // and then stopped with nothing readable fell straight out as a finished answer, which
            // is how a successful fetch ended a turn with no result shown. OpenHands allows waiting
            // only after an actual ask (goal/controller.py:96 GoalAsked), so a short stop that asks
            // nothing continues once. A question is a legal stop; a real answer is delivered.
            val pausing = PAUSE_PHRASES.firstOrNull { visible.contains(it, ignoreCase = true) }
            if (mode != ChatMode.ASK && round > 1 && round < MAX_ROUNDS &&
                pausing != null && !visible.contains('?')
            ) {
                return ToolDecision.Incomplete(
                    visible,
                    "The turn ran a tool and then stopped without giving me a result. Continue " +
                        "once: present what the tool returned, finish the remaining work, or ask " +
                        "me one direct question if you are genuinely blocked.",
                    silentStop = true,
                )
            }
            return ToolDecision.Answer(visible)
        }

        if (!modeRunsTools(mode)) {
            return ToolDecision.Refused(
                visible,
                "Ask mode does not run tools. Switch to Agent to let it act.",
            )
        }
        if (round >= MAX_ROUNDS) {
            // One final round is spent asking for the answer, with tools withheld. Ending here with
            // a refusal threw away every step already paid for and left the reader with nothing.
            return ToolDecision.WrapUp(
                visible,
                "Reached the $MAX_ROUNDS step ceiling. Asking for a summary of what is done and " +
                    "what is still missing.",
            )
        }
        val blocked = calls.firstOrNull { !allowsTool(mode, it.name) }
        if (blocked != null) {
            val why = if (mode == ChatMode.ASK)
                "Ask mode only reads the project (read_file, list_files, search_files). " +
                    "Switch to Edit to propose changes or Agent to run them."
            else "${blocked.name} is not allowed in ${mode.label} mode."
            return ToolDecision.Refused(visible, why)
        }
        return ToolDecision.Run(visible, calls)
    }

    /**
     * The follow-up turn that tells the model what happened. Sent as a USER message because
     * a tool result is an instruction to continue, and every provider here accepts a user
     * turn - a native "tool" role would have to be spelled three different ways.
     */
    fun resultMessage(call: ParsedToolCall, output: String): String =
        "[tool result] " + call.name + " returned:\n" + output.trim() +
            "\n\nContinue the task. Use another <tool> block only if you still need to act. " +
            "Do not restate the plan or summarise what you already did: pick up the unfinished " +
            "board item and carry it forward."

    /**
     * The tool protocol, appended to the mode instruction so the model knows it may act and
     * in what format. Only the tools the mode permits are advertised: offering a command
     * tool to Edit and then refusing it would be a trap, not a boundary.
     */
    fun protocol(mode: ChatMode, only: Set<String>? = null): String {
        // 2026-11-11 (Wave 1 Group A budget fix): this took NO filter, so every turn advertised the
        // whole mode catalogue no matter what Lean Tool Mode had offered, and ChatSession appended
        // the filtered block ON TOP - the prompt carried both, catalogue first. Measured: Agent
        // 13,170 chars, Ask 5,848. The protocol now describes exactly the offered set, which is the
        // one place definitions enter the prompt; [only] = null still means "the whole mode" for
        // callers that genuinely want the catalogue (tests, /tools).
        val block = ToolRegistry.promptBlock(mode, only)
        if (block.isEmpty()) return ""
        return block +
            "Use relative paths inside the open project (the workspace context names the " +
            "ACTIVE root). After a tool runs you are given its " +
            "output and must continue until the task is finished. Never claim a command ran " +
            "or a file changed unless the tool result says so. Do not exceed " +
            MAX_ROUNDS + " tool steps for one request."
    }

    /** One line describing a call, for the approval card and the transcript. */
    fun summary(call: ParsedToolCall): String {
        // 2026-12-14 (owner): a connector card said only "use_connector", so the owner was asked to
        // approve a blank. Name the service, the method and the endpoint instead.
        if (call.name == "use_connector" || call.name == "service_write") {
            return call.name + ": " + com.codespace.ide.agent.ConnectorConsent.describe(call.argumentsJson)
        }
        val key = when (call.name) {
            "run_command" -> "command"
            "write_file", "docx_create", "docx_edit", "xlsx_write", "pptx_create", "media_info", "image_convert", "video_frames", "image_ocr", "read_file", "list_files", "search_files" -> "path"
            else -> null
        }
        val value = key?.let { k ->
            Regex("\"" + k + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(call.argumentsJson)
                ?.groupValues?.get(1)
        } ?: ""
        return if (value.isBlank()) call.name else call.name + ": " + firstLine(value)
    }

    /**
     * 2026-12-06: the file a mutating call touches, or null.
     *
     * A turn-level revert needs to know which files the turn wrote, and the only place that fact
     * exists is the call arguments. Read-only tools return null on purpose: a revert must never
     * copy a file back because the turn merely looked at it. Only paths are extracted, never
     * content, so nothing extra is persisted.
     */
    fun touchedPath(name: String, argumentsJson: String): String? {
        if (name !in WRITE_TOOLS) return null
        for (key in PATH_KEYS) {
            val m = Regex("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(argumentsJson)
            val raw = m?.groupValues?.get(1)?.trim().orEmpty()
            if (raw.isNotEmpty()) return raw.take(240)
        }
        return null
    }

    /** The tools whose whole purpose is to change a file on disk. */
    private val WRITE_TOOLS = setOf(
        "write_file", "create_file", "insert_edit_into_file", "replace_string_in_file",
        "multi_replace_string_in_file", "apply_patch", "move_path",
        "create_directory", "edit_notebook_file",
    )

    /** Argument names the write tools use for their target, most specific first. */
    private val PATH_KEYS = listOf("filePath", "path", "file", "target", "to")

    /** First non-blank line, clipped: transcripts and cards must not carry a whole dump. */
    fun firstLine(text: String, max: Int = 120): String {
        val line = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
        return if (line.length <= max) line else line.take(max - 1) + "\u2026"
    }

    /** Every tool the chat agent may ask for. Exposure per mode lives in ToolRegistry. */
    val ALL_TOOLS: List<String> get() = ToolRegistry.names()

    /** Shown in the transcript for each executed step, so the work is visible, not implied. */
    fun stepLabel(call: ParsedToolCall): String = when (call.name) {
        "run_command" -> "Running a command"
        "write_file" -> "Writing a file"
        "docx_create" -> "Creating a Word document"
        "docx_edit" -> "Appending to a Word document"
        "xlsx_write" -> "Creating an Excel workbook"
        "pptx_create" -> "Creating a PowerPoint deck"
        "media_info" -> "Inspecting a media file"
        "image_convert" -> "Converting or shrinking an image"
        "video_frames" -> "Taking frames from a video"
        "image_ocr" -> "Reading text in an image"
        "task_plan" -> "Updating the plan"
        "grep_replace_all" -> "Replacing across files"
        "read_file" -> "Reading a file"
        "list_files" -> "Listing files"
        "search_files" -> "Searching the project"
        else -> ToolRegistry.spec(call.name)?.displayName ?: call.name
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // 2026-11-04 device finding #3 (raw markup in the chat) - the parse GUARD.
    //
    // The wire is text, so a reply can contain markup that did not come from the model's own
    // intent: a file it read, a README, an attachment, a page it fetched. VS Code never faces
    // this because tool calls arrive as structured parts, not as text it must interpret
    // (chatParticipants.ts:158 gates on capabilities.supportsToolCalling). VN Code chose the text
    // wire (AgentToolWire.kt header) to work with any OpenAI-compatible endpoint, so it has to
    // pay for that choice with an explicit guard.
    // ─────────────────────────────────────────────────────────────────────────────

    internal data class DetailedCall(
        val call: ParsedToolCall,
        val range: IntRange,
        /** true for the XML/Hermes dialect, whose arguments are the echo risk. */
        val textDialect: Boolean,
        /** The tag text exactly as the model wrote it; the echo check compares this whole block. */
        val text: String = "",
        /**
         * PHASE 8c: the block closed but its arguments did not parse. It must never be executed -
         * a call read as `{}` is a real invocation of a real tool with every parameter missing.
         */
        val broken: Boolean = false,
    )

    /** What the arguments region of a call turned out to be. */
    internal sealed class ArgsOutcome {
        /** A balanced JSON object: the call may run. */
        data class Found(val json: String) : ArgsOutcome()
        /** No `arguments` key at all: a legitimately parameterless tool. */
        object Absent : ArgsOutcome()
        /** The key is there and the object never closes: a truncated or corrupted call. */
        object Unbalanced : ArgsOutcome()
    }

    /** Fenced code blocks and quoted blocks are masked so nothing inside them is parsed. */
    internal fun maskQuotedAndFenced(text: String): String {
        val sb = StringBuilder(text)
        var i = 0
        while (i < sb.length) {
            if (sb.startsWith("```", i)) {
                val end = sb.indexOf("```", i + 3)
                val stop = if (end < 0) sb.length else end + 3
                for (k in i until stop) if (sb[k] != '\n') sb.setCharAt(k, ' ')
                i = stop
                continue
            }
            if (sb[i] == '>' && (i == 0 || sb[i - 1] == '\n')) {
                var j = i
                while (j < sb.length && sb[j] != '\n') { sb.setCharAt(j, ' '); j++ }
                i = j
                continue
            }
            i++
        }
        return sb.toString()
    }

    /**
     * OWNER RULE (2026-11-28): diagnose at the real boundary instead of guessing another fix.
     *
     * Records WHAT THE PARSER SAW, never the content: lengths and counts only, so no prompt, reply
     * or tool output can reach the diagnostics file. This is what will finally name why a tool
     * request ends without a call being run.
     */
    internal fun describeDecision(
        mode: String,
        toolsOffered: Boolean,
        reply: String,
        decision: ToolDecision,
    ): String {
        val fences = Regex("```").findAll(reply).count() / 2
        val markup = Regex("<tool_call").findAll(reply).count()
        val verdict = when (decision) {
            is ToolDecision.Run -> "RUN:" + decision.calls.size
            is ToolDecision.Answer -> "ANSWER"
            is ToolDecision.Refused -> "REFUSED"
            is ToolDecision.Empty -> "EMPTY"
            is ToolDecision.WrapUp -> "WRAPUP"
            is ToolDecision.Incomplete -> "INCOMPLETE"
        }
        return "mode=" + mode + " offered=" + toolsOffered + " len=" + reply.length +
            " fences=" + fences + " markup=" + markup + " verdict=" + verdict
    }

    /** Same calls [parse] returns, plus where they were and which dialect they came from. */
    internal fun parseDetailed(text: String): List<DetailedCall> {
        val found = ArrayList<DetailedCall>()
        for (m in CALL_REGEX.findAll(text)) {
            val body = m.groupValues[2]
            val name = NAME_REGEX.find(body)?.groupValues?.get(1) ?: continue
            // PHASE 8c: absent arguments stay "{}" (a tool with no parameters); a PRESENT but
            // unbalanced object is not "no arguments", it is a call that was cut mid-JSON, and
            // running it would invoke the tool with every parameter silently missing.
            val args = when (val outcome = argsOutcome(body)) {
                is ArgsOutcome.Found -> outcome.json
                ArgsOutcome.Absent -> "{}"
                ArgsOutcome.Unbalanced -> "{}"
            }
            found.add(
                DetailedCall(
                    ParsedToolCall(name, args),
                    m.range,
                    textDialect = false,
                    text = m.value,
                    broken = argsOutcome(body) === ArgsOutcome.Unbalanced,
                ),
            )
        }
        for (m in HERMES_CALL_REGEX.findAll(text)) {
            found.add(
                DetailedCall(
                    ParsedToolCall(m.groupValues[1], hermesArguments(m.groupValues[2])),
                    m.range,
                    textDialect = true,
                    text = m.value,
                ),
            )
        }
        return found.sortedBy { it.range.first }
    }

    /**
     * (c) THE ECHO CHECK.
     *
     * Suppressed when the call's own markup appears verbatim in what the model was shown this
     * turn. For the text dialect, the arguments alone are enough: a file that contains a Hermes
     * block is exactly how an instruction-injection payload travels, and a path that was printed
     * by an earlier tool result is indistinguishable from one the model invented.
     */
    internal fun isEcho(d: DetailedCall, context: List<String>): Boolean {
        if (context.isEmpty()) return false
        val haystack = context.joinToString("\n").let(::squash)
        if (haystack.isEmpty()) return false
        // WHOLE BLOCK OR NOTHING (advisor ruling 2026-11-04, after the false positive below).
        //
        // The first rule also matched a bare argument value, and that ate the commonest agent
        // flow there is: list_dir names app.conf, then the model reads app.conf. An injected
        // file repeats the entire call, tags and all, so the whole block is the honest test.
        val block = squash(d.callNameAndArgs())
        if (block.isNotEmpty() && haystack.contains(block)) return true
        val asWritten = squash(d.raw)
        return asWritten.isNotEmpty() && haystack.contains(asWritten)
    }

    /** The exact tag text this call was matched from, as the model wrote it. */
    private val DetailedCall.raw: String get() = text

    private fun DetailedCall.callNameAndArgs(): String =
        "<tool_call><function=" + call.name + ">" + call.argumentsJson + "</function></tool_call>"

    /** The first string value in the argument object, unescaped enough for comparison. */
    private fun primaryArgument(argsJson: String): String {
        val m = Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").find(argsJson) ?: return ""
        return m.groupValues[2]
    }

    private fun squash(value: String): String = value.replace(Regex("\\s+"), " ").trim()
}
