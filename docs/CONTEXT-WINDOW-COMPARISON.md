# Context window: VN Code against the researched projects

Written 2026-12-07. Baseline: main at `fd2a051b`. Every VN Code figure below was re-read from the
code for this document. Every researched figure is quoted from the research tree in
`user_research/open-source-agent-architecture/`, which was derived from the projects' own source at
the commits named in each project file. Nothing here is recalled from an earlier report.

Evidence labels: **[code]** read in this repository now, **[research]** quoted from the research
tree, **[unverified]** stated as a limit rather than a fact.

---

## 1. VN Code, what it does now

| Aspect | Value | Where |
|---|---|---|
| Budget source | The model's own window when known; a fixed fallback while it is unknown | `PromptBudget.capFor` [code] |
| Window shares | Ask 0.12, Agent 0.25 of the window, multiplied by 4 chars per token | `PromptBudget` [code] |
| Floors and ceilings | Ask 6,400 to 8,000 chars, Agent 12,500 to 24,000 chars | `PromptBudget` [code] |
| Token estimate | `CHARS_PER_TOKEN = 4`, no image cost term | `PromptBudget` [code] |
| Section shares | instructions 20, tools 25, history 40, tool results 10, reserved 5 | `engine/SectionBudget.kt` [code] |
| History window | 10 messages, a count and not a size, so the trigger is predictable | `engine/ContextSplice.plan` [code] |
| Cut rules | A turn is never split, the newest message always survives, the cut moves forward to the first user message | `ContextSplice.plan` [code] |
| What leaves | Summarised by `Summariser` into a summary ledger at the head of the request | `ContextSplice` doc comment [code] |
| Tool output | Past 4,000 chars archived to disk, 1,500 inline plus a digest, paged back 4,000 at a time | `agent/ToolOutputArchive.kt` [code] |
| Loop bound | 25 tool requests per turn, taken from VS Code's `chat.agent.maxRequests` | `PromptBudget.MAX_TOOL_REQUESTS` [code] |
| Memory in the prompt | A budgeted block placed after the workspace block, capped at 900 chars and 6 facts | `ChatInstructions.fitMemory`, `FactRetrieval` [code] |

## 2. The researched projects, one by one

### Hermes
- System prompt assembled in `agent/prompt_builder.py` from 16 ordered blocks; block selection is
  gated per model family. [research]
- Token estimate is chars/4 plus a learned image cost. [research]
- Compaction is triggered by a preflight gate before a call, and manually. [research]
- Order: prune tool outputs first, summarise only if still over budget. Head and tail protected.
  [research]
- The summary carries `SUMMARY_PREFIX`, and every clause is annotated with the incident that
  produced it. One clause exists solely because a REFERENCE-ONLY framing produced seven
  narration-only turns after a compression. [research]
- Micro-compaction merges adjacent turns and defrags markers; a provider-native compaction path
  exists alongside it; compaction events are recorded and displayed; the pre-compaction transcript
  is archived. [research]

### OpenClaw
- The cut point is chosen so a tool call and its result are never split. [research]
- Three prompt shapes, selected by how much room is left. [research]
- Summary skeleton is fixed: Goal, Constraints, Progress (Done / In Progress / Blocked), Decisions,
  Next Steps, Critical Context. [research]
- A forked session's abandoned branch is summarised. [research]
- The tool catalogue is sorted so the prompt prefix stays cache-stable. [research]

### Goose
- Separate crates for limits: `context_limit.rs` and `output_token_limit.rs`, with `context_mgmt`
  and `token_counter.rs`. [research]
- `ops_context_relevance.rs` and `ops_tool_pair_compaction.rs`: relevance pruning and tool pair
  compaction as their own operations. [research]
- `agents/context_report.rs` reports the budget as data so a UI can explain why a turn was
  compacted. [research]

### OpenCode
- Split across `session/system-prompt.ts`, `session/prompt.ts`, `session/context.ts`,
  `runner/to-llm-message.ts`, with a `recent-text.ts` window. [research]
- Instructions are discovered per directory, which is how a monorepo carries different rules per
  subtree. [research]

### Continue
- 32 context providers in groups: code (Codebase, Code, CurrentFile, File, FileTree, Folder,
  OpenFiles, RepoMap, Search, Diff, Problems, Terminal, DebugLocals, Clipboard, OS), external
  (GitHub issues, GitLab MRs, Jira, Discord, Google, Http, URL, Web, Docs, Greptile), data
  (Database, Postgres), protocol (MCP, CustomContextProvider) and Rules. [research]
- Retrieval runs through `core/context/retrieval` pipelines; `core/indexing` builds the index.
  [research]

### Aider
- The distinctive piece is the repository map: a tree-sitter symbol map in `repomap.py` bounded by
  `--map-tokens`. [research]
- Files enter the chat explicitly through `add`, or read-only through `--read`; history lives in
  `history.py`; summarisation is in `sendchat.py`. [research]

### Cline
- A context extension point under `extensions/context`, the system prompt held inside the runtime
  rather than extracted, and tool presets in `extensions/tools/presets.ts`. [research]
- Per-message restorable checkpoints. [research]

### LangGraph
- No context-window budgeting of its own; it owns the checkpoint contract (`put` at every superstep
  boundary, `put_writes` before the checkpoint commits). [research]

### mem0, n8n, swarm
- mem0 has no workspace or context assembly; it is a memory service and injection is the caller's
  job. [research]
- n8n and swarm carry no context-window mechanism in the files studied. [research]

## 3. Where VN Code differs

| Axis | VN Code | Best in the research | Difference |
|---|---|---|---|
| Budget origin | Model window with floors and ceilings | Model window (Hermes, Goose) | Same idea, VN adds hard floors and ceilings |
| Section shares | Fixed percentages 20/25/40/10/5 | Not present | VN is alone here |
| History trigger | 10 messages, deterministic | Budget-driven (Hermes preflight) | VN is more predictable, the sources are more adaptive |
| Prompt shapes | One shape per mode | Three shapes by remaining room (OpenClaw) | VN is missing the ladder |
| Cut safety | Never split a turn, newest survives, cut moves to the first user message | Never split a call/result pair (OpenClaw) | Same outcome by a different rule: a pair cannot be split because it lives inside one turn. Not a gap; earlier note corrected below |eparately for compaction |
| Summary shape | Ledger at the head | Fixed six-section skeleton (OpenClaw), annotated prefix (Hermes) | VN is missing the skeleton and the per-clause annotation |
| Micro-compaction | Not present | Merge adjacent turns (Hermes) | Missing |
| Provider-native compaction | Not present | Hermes native path | Missing |
| Budget as data | `ContextWindowPanel` shows the budget | `context_report` (Goose) | Both report; VN's panel is the owner's existing UI and is not to be changed |
| Relevance pruning | `FactRetrieval` for memory only | `ops_context_relevance` for all context (Goose) | VN prunes memory, not the rest of the prompt |
| Image cost | None | Learned image cost (Hermes) | Missing |
| Repo map | None; files are read on demand | tree-sitter symbol map (Aider), repo map provider (Continue) | Missing, and expensive on a phone |
| Cache stability | Not addressed | Sorted tool catalogue (OpenClaw) | Missing |

## 4. What to build, in order

1. A second and third prompt shape chosen by remaining room, following OpenClaw, rather than one
   shape per mode. This is the largest verified gap: every mode sends one fixed prompt whether the
   window is nearly empty or nearly full.
2. A fixed summary skeleton, and a prefix clause that is annotated with why it exists, following
   OpenClaw and Hermes. The annotation matters: Hermes keeps the incident that produced each clause
   so a later edit cannot quietly remove the reason.
3. Micro-compaction of adjacent turns, following Hermes.
4. Relevance pruning across the prompt, not only memory, following Goose.
5. Image cost in the token estimate, following Hermes.

CORRECTION (2026-12-07, after reading `ContextSplice.plan` again): the tool-pair cut was listed
first here and it should not have been. The rule already moves the cut forward to the first USER
message, so a window never opens mid-turn, and a call and its result live inside one turn. VN Code
already satisfies OpenClaw's pair rule through its turn rule. It was not a gap and no work is
needed for it.

Not recommended for this device: a tree-sitter repo map. Aider's and Continue's approaches assume a
desktop index; on the TECNO the cost is in the index build, not the prompt.

## 5. Limits of this document

- The researched figures are quoted from the research tree, not re-read from the projects' source in
  this session. The research tree states the commit it studied for each project.
- No VN Code figure here was measured on a device. All are read from code and unit tests.
- `docs/IMPLEMENTED.md` records the earlier context work (splice, checkpoint, summary ledger,
  recall_context, ToolOutputArchive, SectionBudget); those items are cited here only through the
  code that implements them.

### Item 1 (prompt-shape ladder): RETIRED, with the measurement that retired it (2026-12-07)

OpenClaw drops named prompt blocks through three shapes (FULL/COMPACT/MINIMAL) as room runs out. The
proposal here was the same rule keyed off remaining room. Two probes killed it:

1. With the real offer, all three modes fit their caps: Ask 6,400 cap / 5,139 prompt / 1,261
   headroom; Edit 12,500 / 8,999 / 3,501; Agent 12,500 / 10,575 / 1,925. Nothing needs dropping.
2. The full text tool protocol costs 2,645 / 4,689 / 6,297 chars against 319 / 476 / 593 for the
   compact form, and it almost never rides a request. `ChatSession` builds `nativeDeclarations` from
   `ToolRegistry.exposed(mode).filter { it.name in offer.names }` whenever `toolPlan.sendTools` is
   true, with no provider check, and `AnthropicAdapter`, `OpenAIAdapter` and `GeminiAdapter` all
   consume `config.toolDeclarations`. So `nativeToolWire` is true for every tool-sending request and
   `ChatInstructions` takes `AgentToolWire.compactNames`.

`AgentToolWire.protocol` remains reachable in exactly one state: tools on, but `offer.names` empty, so
the filtered declaration list is blank while `visible` is not. The prompt then documents the visible
names in full. That is a corner, not a regime, and a ladder keyed off remaining room would fire in it
only if the corner were also near the cap. Building three shapes to serve it would add a rule that no
mode exercises in normal use, which the owner's instruction rules out ("only where each is actually
right rather than building it for completeness").

What would reopen this: a provider that cannot take native declarations at all, or an offer that
stays empty while tools are enabled. Neither exists in the current code.
