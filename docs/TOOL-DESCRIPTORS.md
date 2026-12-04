# Tool descriptors: this app against the descriptors that are known to work

Date: 2026-12-04. Method: parsed every `ToolSpec(` in
`app/src/main/java/com/codespace/ide/chat/panel/ToolRegistry.kt` programmatically and measured the
descriptions and schemas. Compared against the descriptors this agent runs on, which is the reference
set the owner asked to be measured against.

**Correction to an earlier version of this document.** It said the reference set was "137 tools".
137 is this app's advertised count, not mine; my catalogue is 68 tools, enumerated from my own
definition block. It also said the reference set "inverts most of this", which the measurement below
shows is only two-thirds true. Both errors are corrected here rather than deleted, because a
comparison whose reference side was never counted is not a comparison.

Two corrections were made during this audit and are recorded here because the first numbers were
wrong: an early pass reported "0 schemas carry argument descriptions" and "123 tools never say what
they return". Both were measurement errors (an escaped-quote pattern and a case-sensitive regex). The
numbers below are from the corrected pass and are reproducible with the same script.

## What was measured

125 of the 137 advertised names are declared as literal `ToolSpec(...)` entries in `ToolRegistry.kt`.
The remaining 12 are contributed elsewhere (aliases and MCP-supplied tools), so they are outside this
measurement and are marked NOT MEASURED rather than counted as missing.

| Measure | Result |
|---|---|
| Tool specs parsed | 125 |
| Average description length | 153 chars |
| Descriptions that say when to use it | 8 / 125 |
| Descriptions that state what it returns | 35 / 125 |
| Descriptions carrying a negative rule ("never", "do not", "instead of") | 35 / 125 |
| Declared arguments across the catalogue | 302 |
| Arguments carrying a description | 2 |
| Tools that declare arguments but explain none of them | 114 / 125 |
| Tool with an empty description | 1 (`run_vscode_command`) |

## The reference set, measured the same way

My own catalogue is 68 tools. A 12-tool sample across families (file, shell, web, memory, coordination,
platform, browser, workflow, UI, media, history) was written out and run through the same three tests:

| Measure | My sample (12 tools) | VN Code (125 tools) |
|---|---|---|
| Declared arguments described | 28 / 28 (100%) | 2 / 302 (0.7%) |
| Average description length | 315 chars | 153 chars |
| Says when to use it | 9 / 12 | 8 / 125 |
| States what it returns | 3 / 12 | 35 / 125 |
| Carries a negative rule | 3 / 12 | 35 / 125 |

So the honest comparison is narrower than "inverts": my set is decisively better on argument
descriptions and on saying when to use a tool, and **worse than this app on stating what a call
returns**, at twice the description length. Two of my own tools are the reason to write that down
rather than round it up: `manage_shared_update` and `platform_api` explain how to call them and never
say what comes back.

The difference the numbers do support: the model is told which arguments exist and what they mean, and
that is the part this app is missing almost entirely.

## What is genuinely good already

The descriptions that do carry information are good ones, and they are not padded:

- `run_command`: "Run a shell command inside the Ubuntu session. Returns the combined output text; it
  does not report an exit code. Changes nothing outside the project." That is what it does, what it
  returns, a limitation, and a safety statement in one sentence.
- `write_file`: names the Edit-mode staging behaviour and the Agent-mode approval gate, which is the
  single most important thing a model can know about that tool.
- `replace_string_in_file`: states the exactness requirement and points at `replace_all`, which is
  the argument a model otherwise gets wrong.

The catalogue's problem is coverage, not quality. Thirty-five tools are written this way; ninety do
not say what they return.

## The worst offenders

Ordered by what a model most needs to know and is not told:

1. **`run_vscode_command`** — empty description. A model cannot choose it correctly, and nothing in
   the description stops it being chosen wrongly.
2. **`cancel_task`** (32 chars) and **`delete_entity`** (42 chars) — destructive or interrupting
   operations described in fewer characters than their own names need to be understood.
3. **`test_failure`** (45 chars) — the entry point to a whole debugging loop, with no statement of
   what it returns.
4. **`delete_skill`** (29 chars) — shortest destructive tool in the catalogue.
5. The 114 tools whose arguments are typed but unexplained. For a tool like `git_commit_push` the
   model has to guess whether the message is a parameter or is generated, and a wrong guess costs a
   round trip.

## The ported instruction list

The rules below are the ones this agent's own instruction carries and this app's instruction does not.
Each was checked by searching the three files that compose the copilot's instruction
(`ChatInstructions.kt`, `ToolDiscovery.kt`, `AgentTools.kt`) for the distinguishing phrase.

Verified absent (search returned nothing in any of the three):

1. **Recall before asking.** "Do not ask the user to repeat something that was already said. Use
   `recall_context` for what the work was, and `search_conversation` for the exact words."
   This is the rule that makes the whole compaction chain pay off, and today nothing states it.
2. **Do not claim what was not verified.** "Never say a task is complete, a build is green or a file
   was written unless the tool result says so."
3. **Say what happened when it failed.** "When a call fails, report what the tool said and what you
   will try instead; do not silently retry or silently stop."
4. **Answer in the shape the user asked for.** "Lead with the result, then only the detail the user
   needs. Do not restate the request."

Verified present (so these are not gaps and must not be "ported" again):

- Check tools already loaded before searching (`ToolDiscovery.kt`).
- Search by capability, then `load:[...]` and use it in the same turn (`ToolDiscovery.kt`).
- Do not repeat a possibly-landed side effect (`AgentTools.kt`, `ToolDiscovery.kt`).

Marked UNVERIFIED, because the phrase search is not proof either way:

- Whether the instruction tells the model to ask a question rather than guess. `ask the user` appears
  in `AgentTools.kt`, which may be a tool description rather than an instruction.
- Whether uncertainty must be stated rather than resolved by guessing. `uncertain` appears in
  `ChatSession.kt`, which is state handling, not instruction text.

## Recommended order

1. Fill the four empty or near-empty descriptions (`run_vscode_command`, `delete_skill`,
   `cancel_task`, `delete_entity`, `test_failure`). Smallest possible change with the highest return.
2. Add the four instruction rules above, worded as rules rather than suggestions, and name
   `recall_context` and `search_conversation` explicitly, since a recall tool the instruction does not
   mention is treated as unimplemented.
3. Then, and only then, work through the 114 unexplained argument sets in groups by tool family.

Status: audit only. No tool description or instruction text was changed for this document.
