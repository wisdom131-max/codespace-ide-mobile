# VS Code Copilot against VN Code: prompt stack compared

Source for the VS Code side: the report supplied by the owner on 2026-12-07, `microsoft/vscode` at
`133ed4ce`, shallow clone. Source for the VN Code side: this repository at the commit this file was
added in. Every VN Code claim below was read from the file named beside it in the same pass; nothing
here is quoted from memory.

Labels used: VERIFIED means read from source in this repository. NOT PRESENT means searched for and
not found. ESTIMATE means a number derived from source text rather than measured at runtime.

## 1. Is the prompt a program

| Aspect | VS Code | VN Code | Difference |
|---|---|---|---|
| Composition | 35 `prompt-tsx` source files, 181,891 source tokens, rendered per request | `ChatInstructions.build`, one call site (`ChatSession.kt:2297`), composed per request | Same model: both compose per request rather than storing text |
| Conditional sections | `detectToolCapabilities()` reads the live tool list, so a section appears only if its tool is present | Tool protocol is built from `visible` only; the connectors and failure paragraphs are gated by `sendTools`; `ToolDiscovery.RULE` is sent only when tools are offered; each mode has its own text | VERIFIED but coarser: VN Code gates on whether tools exist, not on which tools exist |
| Size | `defaultAgentInstructions.tsx` 11,000 tokens, `vscModelPrompts.tsx` 22,138 tokens | Ask fixed text 5,543 chars, Edit and Agent larger, all measured by the budget tests | VN Code's instruction is roughly an order of magnitude smaller. That is a choice, and it is why the four ported rules fit |

## 2. Per-model variants

VS Code writes a separate prompt per model release: `gpt5`, `gpt5.1`, `gpt5.2`, `gpt5.3-codex`,
`gpt5.4`, `gpt5.5`, `gpt5.6`, `gpt6`, plus `anthropic`, `gemini`, `kimi`, `minimax`, `xAI`, `zai`,
`familyH`, `vscModel`.

VN Code has no per-model prompt overlay. NOT PRESENT: a search of `chat/panel` and `engine/src/main`
for model names returns only `MaxTokensField.kt`, which maps the token field per provider. What VN
Code does have is per-provider wire behaviour (adapters, content parts, reasoning budget) and
`nativeToolWire = cfg.toolDeclarations.isNotEmpty()`, which changes the tool section per provider.

## 3. What the instructions say

| VS Code instruction | VN Code equivalent | State |
|---|---|---|
| "You are a highly sophisticated automated coding agent..." | none | NOT PRESENT |
| "Always try making file edits using the replace tools. NEVER use EditFile unless told" | none in the prompt; the tool offer and `AgentWriteJournal` govern writes | NOT PRESENT as an instruction |
| "Do not announce which tool you're using" | none | NOT PRESENT |
| "Always read 2000 lines of code at a time" | none in the prompt | NOT PRESENT |
| "Do not loop more than 3 times attempting to fix errors in the same file" | enforced in code, not stated: `TurnCallLedger` refuses a repeated identical call, `stallTickMs` watches for a stalled stream, `SideEffectRecovery` requires verification before a retry | Same outcome by a different mechanism, and the model is not told |
| "Never leave items unchecked, unmarked, or ambiguous" | todo tools exist (`manage_todo_list`), no instruction about completeness | NOT PRESENT as an instruction |
| Tone: "warm and friendly yet professional... light, witty humor" | none | NOT PRESENT |
| Anthropic delta: "Do not spawn a subagent for work you can complete directly" | none | NOT PRESENT |

What VN Code does say, VERIFIED in `ChatModePrompts` and `ToolDiscovery`:
`PORTED_RULES` (never ask the user to repeat what was said, never claim a result a tool did not
confirm, report a failure and what you will try instead, lead with the result), `SAVE_RULE` (memory
guidance that names the situation, the tools and what not to save), `ToolDiscovery.RULE` (seven
numbered steps), and a per-mode instruction.

## 4. Tool descriptions

| Aspect | VS Code | VN Code |
|---|---|---|
| Count | 35 contributed tools plus 43 core definitions | 139 `description =` entries in `ToolRegistry.kt` |
| Length | 3,925 tokens of `modelDescription`, average 112 tokens each | median 73 characters, longest 213 characters (ESTIMATE, counted from source literals) |
| Opening | when-to-use first, in capitals: "USE THIS INSTEAD OF RUNNING INDIVIDUAL COMMANDS..." | capability phrases, no when-to-use opener |
| Grouping | `toolNames.ts` labels categories: Core, Jupyter, Web Interaction, VS Code Interaction, Testing, Redundant but Specific | `ToolMeta` carries category, keywords, a destructive flag and a cost |

The measured gap is the same one the first comparison found against OpenClaw, now with a number:
VS Code's descriptions are roughly six times longer than VN Code's, and the difference is the
when-to-use sentence, not the parameter list.

## 5. Tool search and deferred loading

VS Code: "You MUST use tool_search to load deferred tools BEFORE calling them. Calling a deferred
tool without loading it first will fail." and "Do NOT call tool_search again for a tool already
returned by a previous search... Do not retry with different patterns."

VN Code, VERIFIED in `ToolDiscovery.kt`: `tool_search` is core in every mode, `ToolLoadout` caps a
task at 12 loaded extras, and the rule states use what you have, search by capability in plain
words, load then use in the same turn, never claim a capability is unavailable before searching,
call `recall_context` when the earlier work is no longer visible, verify before retrying a side
effect, and answer without a tool when none is needed.

Two VS Code clauses have no VN Code counterpart: an explicit prohibition on re-searching a tool
already returned, and a statement that calling a deferred tool without loading it will fail.

## 6. Subagents

VS Code: three prompt files (`execution_subagent`, `search_subagent`, `explore_subagent`) plus a
background todo agent, with an explicit budget: "You have {remainingTurns} of {maxExecutionTurns}
allotted iterations remaining. When one iteration remains, do not call tools; return only the
`<final_answer>`."

VN Code: the package exists (`agent/subagents/` with `SubagentRoles`, `DelegationCancel`, and the
bridge in `RuntimeBridge`). NOT PRESENT: any `remainingTurns` or `maxExecutionTurns` text; a search
of `agent/subagents` for a turn budget returns nothing. So VN Code delegates but does not tell the
child how many iterations it has.

## 7. Compaction

VS Code: `summarizedConversationHistory.tsx`, 13,503 tokens, plus a separate background summarizer.
A model writes the summary.

VN Code: `ConversationSummary` is deliberately extractive and never calls a model. Every line is an
excerpt of a message or tool result with the ids it came from, classified by literal markers, capped
at 6,000 rendered chars, 240 per line and 24 lines, and since `f0160281` rendered under fixed
sections built only from labels that exist. The trade is stated in its own header: extraction cannot
compress forty turns into three sentences, and it cannot invent one.

## 8. Layering and caching

VS Code documents two facts in `prompts/AGENTS.md`: the system message is accepted only at session
create or resume, so there is no mid-session update; and the runtime splits the prompt after
`</environment_limitations>`, so everything after that line is one block that differs every session.
That is caching designed into the layer order.

VN Code rebuilds the whole instruction every request at `ChatSession.kt:2297`. NOT PRESENT: any
cache-stable prefix or launch-time freeze. This is a cost property, not a correctness one: a
provider that caches prefixes sees a different prefix on every turn, so the discount is not earned.

## 9. Skills, prompts and dogfooding in the repository

VS Code: 86 `SKILL.md`, 27 `.prompt.md`, 34 `.instructions.md`, 9 `AGENTS.md`, a 179-line
`.github/copilot-instructions.md`, and a root `AGENTS.md` addressed to coding agents.

VN Code: 0 `SKILL.md`, 0 `.prompt.md`, `.github` contains only `workflows`. The repository does have
a root `AGENTS.md` that carries the owner's rules, and `docs/IMPLEMENTED.md` plus per-topic reports.
The skill *capability* exists in the product (`create_skill`, `list_skills`, `read_skill`,
`delete_skill` in `AgentTools`), but the repository does not use it on itself.

## 10. The judge

VS Code runs approvals through `languageModelToolsConfirmationService`, which is code and policy, not
a second model.

VN Code is the same: `AgentFlowGate` decides by policy, `mustAsk` gates on mode and tool, and since
`d718d115` a pending card is durable state in `PendingApprovalStore`. There is no second model in
the approval path either. The owner's note that OpenClaw is ahead here stands: neither VN Code nor
VS Code has a model acting as judge.

## 11. The sixteen surfaces

| Surface | VS Code | VN Code |
|---|---|---|
| Identity | yes | no |
| Policy sections | yes | yes (`PORTED_RULES`, mode instruction) |
| Output format | yes | partly (lead with the result, completion signal) |
| Tool descriptions | yes, rich | yes, terse |
| Conditional descriptions | per live tool | per offered tool list |
| Mode prompts | yes | yes, three modes |
| Model overlays | 16 variants | none |
| Tool search | yes, with a retry prohibition | yes, without one |
| Environment injection | yes | yes (orientation, request anchor, workspace block) |
| Injected-context framing | yes | yes (summary head, checkpoint, retrieved turns) |
| Skills | yes | capability only |
| Subagent prompts | yes, with a turn budget | package exists, no budget text |
| Compaction | model-written, 13.5k-token prompt | extractive, no model |
| Memory | yes | yes (`FactsStore`, `FactRetrieval`, `save_memory`) |
| Progress | yes | yes (checkpoint block, thinking tree) |
| Commit prompts | yes | not verified in this pass |

## 12. What this changes in the gap order

Unchanged and confirmed by a second source: terse tool descriptions, now with a number against both
OpenClaw and VS Code.

New, and cheaper than the remaining context-window items:

1. The three drift-control instructions VN Code enforces in code but never states: the read budget,
   the three-try cap on the same file, and todo completeness. Stating them costs a few hundred
   characters and removes the mismatch between what the app does and what the model believes.
2. An explicit "do not re-search a tool already returned" clause in `ToolDiscovery.RULE`, which is
   one sentence and closes the last tool-search difference with VS Code.
3. A turn budget in the subagent prompt, so a child knows when to stop and answer.

Deliberately not recommended: per-model prompt overlays. VS Code maintains sixteen because it ships
one agent to every editor user; VN Code has three modes and a provider-agnostic instruction, and
sixteen prompts on a phone-sized budget is the wrong trade.

Cost note on caching: a cache-stable prefix is a real saving, but it conflicts with the per-turn
rebuild that makes the workspace block and memory current. It is a design decision for the owner,
not an obvious fix.

## 13. Limits of this comparison

The VS Code side is the owner's report, not a second read of that repository in this pass. The VN
Code side was read from source in this pass. Description lengths are character counts of source
literals, not tokens measured at runtime. Nothing was executed and no device testing was done.
