# Unexplained tool arguments: how I do it, how others do it, and what it costs

Date: 2026-12-04. Numbers measured from `ToolRegistry.kt` after the `run_vscode_command` removal:
136 specs, 129 visible, 7 hidden, 305 declared arguments of which 303 sit in visible tools. 115 visible
tools declare arguments and explain none of them. (The earlier document said 114 and 302; those were
measured before the stub was removed. The current numbers are these.)

## How I do it

Every argument in my own catalogue carries a `description` inside the JSON Schema, and the text is
written to answer the question the model would otherwise have to guess at. Four things appear, and
they are the four things a bare `"type": "string"` cannot say:

1. **What goes in it**, not what it is called. `save_memory.category`: "A short open-ended topic such
   as Family, Work, or Travel. Reuse an existing category name when possible instead of creating a
   near-duplicate."
2. **The precondition.** `manage_shared_update.owner_words`: "An exact quote from one owner message in
   this turn, including a follow-up. Copy their words without paraphrasing or combining messages."
3. **The accepted values, when the set is closed.** `save_memory.kind`: "fact|preference|instruction|decision".
4. **What to do when it is optional.** `search_previous_messages.cursor`: "Omit for the first page.
   Otherwise copy the ENTIRE next_cursor."

Measured on a 12-tool sample: 28 of 28 arguments described. That is the pattern this app is missing.

## How others do it

**GitHub Copilot**, in the source vendored in this workspace
(`vscode-copilot-chat/src/extension/chatSessions/copilotcli/vscode-node/tools/closeDiff.ts`):

```ts
const schema = {
    tab_name: z.string().describe('The tab name of the diff to close (must match the tab_name used when opening the diff)'),
};
server.registerTool('close_diff', {
    description: 'Closes a diff tab by its tab name. Use this when the client rejects an edit to close the corresponding diff view.',
    inputSchema: schema,
}, ...)
```

Two things to copy from that one small tool: the parameter description carries the **precondition**
("must match the tab_name used when opening"), and the tool description carries a **use-this-when**
clause. The schema is written in Zod and `.describe()` is what becomes the JSON Schema `description`.

**MCP** standardises the same thing: a tool declares `inputSchema`, which is JSON Schema, and
`description` on a property is the field the model reads. A server that omits it is not
non-compliant, it is just less usable, which is exactly the state of this app's catalogue.

**The common shape** across Copilot, MCP servers and the function-calling APIs of every major provider
is the same: `name`, `description`, `parameters.properties.<arg>.description`, `required`. The
description field is not decoration; it is the only place a precondition can live.

## What it costs

Every argument description is charged twice in different ways: once in the catalogue, which is
documentation and is never sent, and once per send in the tool declaration the lean offer actually
includes. Only the second one is money.

**Recomputed 2026-12-04 from `ToolRegistry.kt`, and the earlier table was wrong about where the
charge lands.** For a FLAT schema the prompt carries `name: type` and nothing else, because
`promptBlock` sends `compactArgs`; the full schema then travels only in the native declarations
(`ChatSession.kt:1006` sets `parametersJson = it.schema`, and `OpenAIAdapter.withTools` splices it into
the request body).

`compactArgs` is not always flat, though. Its fidelity guard returns the schema VERBATIM when it
contains an `enum`, an `items` array, or more than four braces, and most tools have five or more
arguments. Measured on the 31 tools that carry the hard arguments: **20 travel verbatim and 11 are
flat**. A verbatim schema would carry its descriptions into the prompt text as well, and one did tip
the Ask budget in CI on 2026-12-04 - which is how the real defect surfaced: that text-protocol path is
not what production sends. `ChatSession` passes `nativeToolWire = nativeDeclarations.isNotEmpty()`, and
the declarations always include the done tool, so with tools on the prompt carries tool NAMES
(`compactNames`) and every schema travels only as a native declaration. In production a described
argument is therefore charged ONCE, in the declarations, which is the table below. The text-protocol
prompt still embeds verbatim schemas, but it is now measured only where it is used: in the tests that
assert a loaded definition appears exactly once.

A described argument costs 57 characters, not 40: 16 characters of JSON punctuation
(`,"description":"` and the closing quote) plus the text.

Measured densities, from the registry rather than assumed: 2.00 arguments per visible tool in Agent,
1.93 in Edit, 1.56 in Ask. The earlier table assumed 2.35, which is the average over all 129 visible
tools and not over the offered ones.

| Mode (live target) | Declarations payload | Describe every argument | Describe only bare arguments |
|---|---|---|---|
| Ask, 12 tools | ~3,445 chars | +1,173 chars (+293 tokens), +34.0% | +1,170 chars, +34.0% |
| Edit, 21 tools | ~7,028 chars | +2,494 chars (+624 tokens), +35.5% | +2,198 chars, +31.3% |
| Agent, 30 tools | ~10,675 chars | +3,544 chars (+886 tokens), +33.2% | +2,695 chars, +25.2% |

The core sets are exact in this measurement (Ask 9, Edit 15, Agent 24, from `ToolMetaIndex`); the
relevance picks are extrapolated at each mode's measured density, which is why the payload figures
carry a tilde and the character deltas do not.

Describing all 303 visible arguments costs 12,120 characters in the catalogue, which is never sent,
and the per-send figure above, which is.

**Why the earlier numbers were smaller.** Three separate errors compounded: the charge was modelled
against the prompt instead of the declarations, each argument was priced at 40 characters instead of
57, and the density was 2.35 instead of 2.00. The tool-count change is the smallest effect of the
three, so the cost is roughly a third of the declarations payload in every mode, not the tenth to a
quarter the old table implied.

That share is the whole argument against blanket coverage. It buys correctness only where the model
would otherwise guess wrong, and for many arguments (`path`, `query`) the name plus type is already
unambiguous.

## What I would actually do

**Targeted descriptions, not blanket.** One description per tool, on the argument a model gets wrong,
chosen by what a wrong value costs:

- **Highest risk, describe first**: `git_commit_push` (is the message given or generated?), any delete
  tool (does it take a path, an id or a name?), `run_vncode_command` (done: which of `query`/`line` an
  id needs), `write_file` (does `content` replace or append?).
- **Medium**: tools whose argument is a mode, a state or a filter, where the accepted values are a
  closed set the model cannot see.
- **Low, leave alone**: single `path` or `query` arguments whose name and type say everything.

At one description per offered tool, the cost is about 25 × 40 = 1,000 characters per Agent send,
roughly +12%, and it lands on the arguments where a wrong guess costs a whole round trip. That is a
better trade than +27% spread evenly.

Status: analysis only. One tool (`run_vncode_command`) was described as the exemplar in the previous
commit; the rest are untouched.
