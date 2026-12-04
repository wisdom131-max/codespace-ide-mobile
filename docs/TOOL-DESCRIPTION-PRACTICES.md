# How other agents document their tools, and how I document mine

Read on 2026-12-04. Every claim below comes from a file fetched that day or from a schema read out
of my own tool list. Where I could not verify a number I say so instead of estimating.

## 1. VS Code core: the platform layer splits the description in two

`src/vs/workbench/contrib/chat/common/tools/languageModelToolsService.ts` defines what a tool is:

| Line | Field | Meaning |
|---|---|---|
| 52 | `toolReferenceName?: string` | short name a user can type in chat |
| 55 | `when?: ContextKeyExpression` | availability is an expression, not prose |
| 60 | `userDescription?: string` | copy for the UI |
| 61 | `modelDescription: string` | **required**, what the model reads |
| 62 | `inputSchema?: IJSONSchema` | arguments |

Two things follow. A tool has one description for the model and, optionally, a different one for the
human, so UI wording never leaks into the prompt. And whether a tool is offered is decided by `when`,
so the model is never told in prose "only use this in situation X": it is simply not given the tool.

## 2. GitHub Copilot extension: every argument is described, unconditionally

A tool in `src/extension/tools/node/readFileTool.tsx` is an object of `{ name, description, tags,
source, inputSchema }`. `readFileV2Description` states behaviour and limits in the tool description
("This tool will truncate its output at 2000 lines and may be called repeatedly with offset and limit
parameters to read larger files in chunks"), and each argument carries its own description:

- `filePath`: "The absolute path of the file to read."
- `offset`: "Optional: the 1-based line number to start reading from. Only use this if the file is
  too large to read at once..."
- `limit`: "Optional: the maximum number of lines to read. Only use this together with `offset`..."

Note the shape: a plain statement of the value, then a condition for using it. `tags` groups tools for
filtering, which is how Copilot keeps a large catalogue out of the prompt without writing prose about
it.

Honest limit: of ten Copilot tool files I sampled, only some build `inputSchema` inline in that shape;
others assemble it elsewhere in the extension, so I am not claiming a repository-wide count of
described arguments.

## 3. Continue: description, per-argument description, and a worked example

`core/tools/definitions/readFile.ts` is the most compact example of the full pattern:

- tool description: "Use this tool if you need to view the contents of an existing file."
- argument description that enumerates accepted forms: "Can be a relative path (from workspace
  root), absolute path, tilde path (~/...), or file:// URI".
- `systemMessageDescription` with a `prefix` and `exampleArgs: [["filepath", "path/to/the_file.txt"]]`,
  which injects a literal example call into the system message.

It also carries `wouldLikeTo`, `isCurrently`, `hasAlready` strings, used for activity text rather than
for the model.

## 4. Cline: long descriptions, corrective argument text, and tolerance for wrong names

`sdk/packages/core/src/extensions/tools/definitions.ts` describes `read_files` across several
sentences: what it reads, that multiple files should be read in one call, the per-call cap
(`MAX_READ_LINES`), that longer files report a total line count to page through, that binary files are
refused, and that it returns contents or errors per path.

Arguments come from Zod, converted with `zodToJsonSchema`, and the descriptions are corrective rather
than neutral. From `schemas.ts` (27 `.describe(` calls in that file):

- "each element is one file and must include path ... never emit a range as its own array element"
- "Prefer this tool over running terminal command to get file content for better performance"

The same file shows a technique no other implementation here uses: alias tolerance. Some models emit
`file_path` or `filePath` instead of `path`, so the schema accepts those and normalises them. It costs
no prompt characters and removes a whole class of failed call.

Tools also carry `retryable`, `maxRetries` and `timeoutMs`, so retry behaviour is declared next to the
tool instead of guessed by the runtime.

## 5. Zed: the documentation comment is the schema

`crates/agent/src/tools/read_file_tool.rs` derives the JSON schema from the Rust struct, so the doc
comment on each field becomes the argument description, and `<example>` blocks inside it become worked
examples:

> /// The relative path of the file to read. ... `<example>` If the project has the following root
> directories: /a/b/directory1 ... you should use the path `directory1/file.txt`.

The tool-level doc comment carries behavioural rules for the model, not just a summary:

> /// This outline IS a successful response - use the line numbers to read specific sections ...
> /// Do NOT retry reading the same file without line numbers if you receive an outline.

That second sentence prevents a specific failure. It is the clearest example of documentation written
from observed model mistakes rather than from the code's structure.

## 6. MCP: the shared minimum

The 2025-06-18 tools specification defines `name`, `title`, `description`, `inputSchema` (JSON Schema,
with a `description` per property), an optional `outputSchema`, and optional `annotations` describing
behaviour. The spec is explicit that clients MUST treat annotations as untrusted. The pattern every
implementation above shares, and the floor for a tool server, is: name, description, JSON schema with
per-property descriptions.

## 7. VN Code today

`ToolSpec` in `ToolRegistry.kt:19-32` carries `name`, `displayName`, `description`, `schema`, `modes`
and `hiddenReason`. So:

- one description, serving both the model and the UI, with no `userDescription` split;
- availability by `modes`, which is the right idea and is VN Code's equivalent of VS Code's `when`;
- no tags, no annotations, no worked examples, no retry or timeout metadata;
- no alias tolerance: the reader takes `args.getString(name)` with no fallback names;
- 26 of 136 tools have every argument described; 233 arguments are bare (`docs/ARGUMENTS-TODO.md`).

## 8. How I document mine

68 tools. On a 20-tool sample spanning files, browser, workflows, connectors, memory and messaging:
**57 of 57 arguments carry a description**. Average tool description is 315 characters, against VN
Code's measured 153. 9 of 12 sampled tools state when to use them; only 3 of 12 state what they return.

Where mine are strongest, and worth copying:

- Defaults are stated in the argument: "Omit to keep existing trigger on update."
- Preconditions are stated in the tool: "Call get_workflow_guide first."
- Safety is stated where the mistake happens: "Do NOT put secrets (passwords, OTPs, API keys, tokens)
  in the instruction."
- Consequence is stated, not just mechanics: "This stops all iMessage sends to this connection, not the
  underlying workflows."

Where mine are weakest: return values, and length. 315 characters per tool is twice VN Code's average,
which is affordable for 68 tools and is not affordable for 136.

## 9. What this says to do, ranked by reliability per character of prompt

1. **Alias tolerance in the argument reader.** Cline's approach, zero prompt cost. `write_file` with
   `file_path`, `replace_string_in_file` with `oldString`, `run_command` with `cmd` all currently fail
   where they could succeed.
2. **Behavioural rules in the tool description**, as Zed and Cline write them: what a refusal means,
   what not to retry, what a successful-looking response actually is.
3. **Per-argument descriptions on hard arguments only.** Every implementation above describes all
   arguments, but none of them has measured the cost. The measurement here is +10.9% on a 10-tool
   offer and +27.2% on the 25-tool Agent offer, which is why the 36 hard arguments come first.
4. **A worked example for the three format-bound tools**: `apply_patch`, `multi_replace_string_in_file`,
   `schedule_task`. Continue shows the cheapest form: one prefix line and one literal call.
5. **The model/user description split**, only where UI copy would differ from prompt copy.
6. **Annotations or tags**, only if the catalogue grows past what `modes` and the lean offer already
   control.

What I would not copy: blanket per-argument description at +27%, and the prompt-tsx layering, which
exists to compose prompt fragments at runtime and would be a rewrite of `ToolRegistry`, not a change to
it.
