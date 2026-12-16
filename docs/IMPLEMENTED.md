# Implemented — everything requested and delivered

One canonical list, grouped by area. Each row is something that was asked for and is now in the
app. Commit + CI run where the record exists; rows marked *backfill* were reported in an earlier
session and still need their commit id pasted here.

## Copilot repair programme (owner-approved 2026-11-14)

| Delivered | Commit / Run |
|---|---|
| Phase 1: staging, commit and push are three approvals; `add -A` removed; protected-branch push needs a second confirmation; declining keeps the commit | b537e61 / GREEN 43632852707 |
| Phase 2a: closing the last chat window parks a live runtime instead of closing it, so a turn survives the panel; a parked runtime is closed by an idle reaper once its work ends | 8dfeac3 / GREEN 43636558841 |
| Phase 2b: a turn killed with the process restores as an interrupted reply and offers an explicit **Resume** that continues the same message without resending the request; a new send retires the offer | db65f4c / GREEN 43660331882 |
| Phase 3a: every transcript write and delete runs under one lock, so a delete cannot land inside a write (the recurring ENOENT); concurrency regression test forces the old interleaving | e44acb0 / GREEN 43661682327 |
| Phase 4a: WritePolicy gates every tool call as ALLOW/STAGE/REFUSE from ToolEffectIndex; Ask refuses all side effects, Edit stages all ten file writers (not three remembered names) | 87a673e / GREEN 43662829995 |
| Phase 4b: the gate follows the approval level - Auto All writes with no diff, Auto Safe and Always Ask stage an Edit proposal; Ask stays read-only at every level | aeb53c8 / GREEN 43665059206 |
| Phase 4c: the connector card hosts its own setup (token field for `pat`, consent page opened from the card for `oauth`) instead of redirecting to the Connectors Hub; the Hub is unchanged for Settings | f51cca6 / GREEN 43667103869 |
| Phase 7: the plus chip continues into a new session with the handoff instead of opening a blank one; blank creation stays on the Sessions surface | e011d1f / GREEN 43677389348 |
| Phase 8a: a shell command that outlives a 20s inline window returns a handle (poll with `terminal_list`, stop with `terminal_kill`) instead of a false timeout that invited a duplicate run | 47f2f96 / GREEN 43684172102 |
| Phase 8b: the composer chevron dispatches by entry - "Stop and Send" really cancels then sends the typed text (and says so if the request never clears), while the unbuilt Queue/Steer entries map to nothing instead of silently stopping the answer | 7d398fb / GREEN 43698473801 |
| Phase 8c: a tool call whose arguments never closed is refused with the tool named and nothing executed - the old path fell back to "{}" and invoked the tool with every parameter missing; a parameterless tool is still allowed | 6147c55 / GREEN 43705466562 |
| Phase 6a: a skill can be disabled without deleting it (flag persisted, older files restore enabled, disabled skills absent from the model index) | a443b77 / GREEN 43685790736 |
| Phase 6b: Settings gains a Local Skills manager - list with on/off switches, create, edit, delete with confirm, import from the phone, and a line naming the folder it reads | cb4b4ca / GREEN 43688779272 |
| Phase 5b: every file-mutating tool is containment-checked against the open project root before dispatch (copy/move were the only ones that were); the refusal names the path and root and says nothing was written | c9a9fb4 / GREEN 43690923093 |
| Phase 6c: explicit "remember / forget / what do you remember" is routed as a directive naming save_memory, delete_memory or read_memory for that turn; ordinary prose that mentions memory is untouched | afb21b2 / GREEN 43692528320 |
| Phase 8a: Settings > AI Agent gains a Model Catalogue - each known model with its context window (floored, not rounded up), images/pdf, tri-state tool support and the providers it is verified for, plus a footer that says an unlisted model still works and keeps its tools | 9faf89a / GREEN 43697552275 |
| Phase 5a: `guestPath` delegates to ToolPathResolver, so every file tool resolves a path the same way checksum/read_file disagree no more | 705793a / GREEN 43666264415 |

## Chat rebuild (owner-requested rewrite, A / WP1-WP9)

| Delivered | Commit / Run |
|---|---|
| Token layer, single source for Compose + CSS | 228350e / 8df9ed9 GREEN 3377 |
| Component library + ChatListRenderer interface | 4e535b7 GREEN 3378 |
| Design gallery (debug-only) | f69dc73 GREEN 3379 |
| ProviderAdapter seam + OpenAI adapter | f1ba20c GREEN 3381 |
| Gemini adapter (bounded thinking, thought-part filter) | 2bd5b92 + a7d4c33 GREEN 3383 |
| Key/endpoint migration (read-only) | d6bf9e8 GREEN 3386 → b90fc0e GREEN 3388 |
| Chat panel on the engine | b90fc0e GREEN 3388 |
| Anthropic native + OpenAI-compatible presets, reasoning defaults | 8b590ef / 7e1f489 / dbbdbaa GREEN 3390-3396 |
| Custom endpoints: per-endpoint keys, live model list, CRUD | 3397 series GREEN 3397 |
| Model catalog + capability data, context-window budget | f21a5b1 GREEN 3399 |
| Multi-key pool, opt-in failover, manual switch | e653fe5 GREEN 3401 |
| Settings, storage cleanup, capability overrides, model persistence | 4b268d8 + 2aa3eca GREEN 3403 |
| Attachment pipeline: picker, 10 MB cap, staging, redaction | a79c8e7 + 46ee083 / 13244a2 GREEN 3406 |
| Text/context attachments + credential redaction gate | 74fe423 + 5532eb7 GREEN 3409 |

## Composer and agent activity (the video-derived rebuild)

| Delivered | Commit / Run |
|---|---|
| Composer rebuilt to the reference: single card, toolbar row, send cluster, keys in Settings | 4e62781 GREEN 3432 |
| Ask / Edit / Agent modes wired, per-provider payloads | 085e577 + 855b371 GREEN 3437 |
| Composer polish: plus on its own row, no mic, blue-on-text border, tighter chips | d573aef GREEN 3438 |
| Tool-wire decision layer (parse, mode rules, round cap, result turn) | 31259f4 GREEN 3439 |
| Chat panel acts, behind the approval gate | ce98d03 + ebf8b9a GREEN 3441 |
| Composer proportions: Add Context, gear, no approvals row, bounded field | 7a9880d + b5cc8ec GREEN 3443 |
| Compact pass: ring, card padding, chips hug text, 28 glyph, 40dp row | 091b192 GREEN 3444 |
| Agent commands visible in the terminal: command, status, duration, output | 46d1b61 + bc969c8 GREEN 3447 |
| Explorer refreshes and reveals on agent writes | 457a84f GREEN 3448 |
| FILES CHANGED row: journal, real line diff, Keep/Undo, drift-safe revert | ca5f811 + 95aefe5 GREEN 3450 |
| VISIBLE APPROVAL row: Allow once/session/always, dual-click, expiry | 8e4d185 + d384d60 GREEN 3452 |

## Editor

| Delivered | Commit / Run |
|---|---|
| Editor AI menus answer: prompt handed to the chat and sent once idle | 950e19e GREEN 41202315547 |
| Green chip draggable, edge-snap, clamped, persisted; Solid/Ghost/Hidden | 950e19e GREEN 41202315547 |
| Chip drag actually moves the chip: gesture-order + absolute tracking (popup window feedback) | fe22784 GREEN 41324787347 |
| Formatter choice moved beside Format on Save, one surface for one value | fe22784 GREEN 41324787347 |
| GitHub sign-in from Settings opens the shared dialog (hub bypass closed); hub row keyed on the auth epoch; "github" focus lands | fe22784 GREEN 41324787347 |
| AI chip stays reachable with the keyboard up, clamped above the IME | 6f2e9a2 GREEN 41339078514 |
| Edit tools documented in the tool protocol (prefer replace_string_in_file over full rewrites) | 6f2e9a2 GREEN 41339078514 |
| Chip menu is AI-first: Fix with AI pinned, nine transforms, "More actions..." | 950e19e GREEN 41202315547 |
| Code-producing actions land through write_file as reviewable proposals | 950e19e GREEN 41202315547 |
| Lightbulb: no longer fires on every word, hidden with keyboard open, selection/diagnostic driven | 950e19e GREEN 41202315547 |
| Formatter settings surfaced in the app-wide settings page | backfill; relocated fe22784 |
| Find & Replace, Go to Line, multi-cursor | backfill |
| Source Control pane: history, stash, branch delete/rename, conflicts, .gitignore, tags, local snapshots | backfill |
| Editor action-menu spec, 18 unit tests | 950e19e GREEN 41202315547 |

## Notebooks

| Delivered | Commit / Run |
|---|---|
| `.ipynb` cell view: cells in order, markdown as prose, outputs shown | fada95c GREEN 41234630438 |
| Tap to edit source, add/delete cells, saved back as valid `.ipynb` | fada95c GREEN 41234630438 |
| Notebook tools the model can call: create, summary, read_cell_output, edit_cell, run_cell | backfill |

## Settings and skills

| Delivered | Commit / Run |
|---|---|
| App-wide settings regrouped: settings → environments → data | fada95c GREEN 41234630438 |
| Custom skills written to `.vncode/skills`, four tools, index always in instructions, bodies loaded by name | 35c9952 GREEN 41237798083 |
| Unreadable skill files reported instead of overwritten | 35c9952 GREEN 41237798083 |

## Preview panel

| Delivered | Commit / Run |
|---|---|
| Real served origin (`127.0.0.1:5500`) for HTML, SVG, Markdown | 3e1c74b GREEN 41253179294 |
| Console strip: `onConsoleMessage` + `window.onerror` | 3e1c74b GREEN 41253179294 |
| Reload on every verified save, `no-store` on both response writers | 3e1c74b GREEN 41253179294 |
| Markdown: syntax highlighting + copy button | 3e1c74b GREEN 41253179294 |
| SVG: transparency checkerboard, fill-to-viewport | 3e1c74b GREEN 41253179294 |
| Double-tap a block to open that line in the editor | 3e1c74b GREEN 41253179294 |
| Link clicks: relative → editor, web → Chrome, anchors jump | 4ea48e9 GREEN 41255130664 |
| Offline TeX → MathML (`$x^2$`, `$$…$$`), no bundled assets | 4ea48e9 GREEN 41255130664 |
| Code spans protected from the maths pass | 4ea48e9 GREEN 41255130664 |
| Scroll sync, editor cursor → preview | c72ed94 GREEN 41256640337 |
| Custom stylesheet setting, hardened against closing its own tag | c72ed94 GREEN 41256640337 |
| Mermaid diagrams from fences, engine inlined only when needed | c72ed94 GREEN 41256640337 |
| HTML re-render while typing confirmed on device | dcb86f5 (docs) |

## Browser

| Delivered | Commit / Run |
|---|---|
| One `BrowserSession` owner; rotation keeps page, DOM, history | 3e72899 GREEN 41264729591 |
| Coherent identity: engine-derived UA, `; wv` stripped, no fake Chrome 125 | 3e72899 GREEN 41264729591 |
| Error page only for main-frame failures | 3e72899 GREEN 41264729591 |
| Renderer death recovered instead of wedging the view | 3e72899 GREEN 41264729591 |
| `window.open` and `target=_blank` open in the live view | 3e72899 GREEN 41264729591 |
| Long-press sheet: open image, download, copy link | 3e72899 GREEN 41264729591 |
| Downloads, uploads, camera/mic/geolocation, third-party cookies handled | 3e72899 GREEN 41264729591 |
| Full-screen zoom actually fills the screen; 38dp slim header | 3157555 GREEN 41275724473 |
| Forward, PC/Mobile UA toggle, ↗ hand a page to Chrome | 3157555 GREEN 41275724473 |
| Loopback links from terminal and Ports panel open in the panel | 3157555 GREEN 41275724473 |
| Standalone browser bench app for device testing | b74cc37 GREEN 41259951642 |
| Tests: identity rule, loopback routing, theme/mermaid injection, skill naming | 1535705 |

## Earlier delivered, commit id still to backfill

- Trust gate neutralised: every call site treats projects as trusted, redundant prompt removed.
- Shared token storage for GitHub/GitLab and other services; write-once-bump-once sign-in so one
  sign-in lights up every panel (`SecureTokenStore` + `AuthEvents`).
- Connector audit of the 22 requested services: which exist, what they ask for, what is broken.
- Terminal link tap: extraction, file probe, staged diagnostic modes, async resolution.

## Requested, not yet delivered (exact asks)

| Ask | State |
|---|---|
| Agent scheduler's own task list panel | No panel exists. TaskRunnerPanel covers tasks.json only. |
| Task runner: VS Code `tasks.json` parity *and* compare against VS Code behaviour | Runner, spec and panel exist; the behavioural comparison has not been done. |
| MCP: wire exists, "verify end to end, do not rebuild" | `mcp_` dispatch exists in AgentTools; no verification pass recorded. |
| Undo boundaries (item 19): prune on delete, shared paths to the open session, rename continuity | Prune ships (AgentWriteJournal.forgetSession). The other two are unverified. |
| Preview scroll sync in both directions | Editor to preview ships; preview to editor does not. |
| Full TeX maths | MathML subset only; macros outside it render as their names. |
| Editor P1-P6: registry, Open With, binary banner, 2 MB truncation + Load full file, markdown preview via registry, third-party viewers | Not started. |
| Source Control: initialize-repository offer, generate-commit-message from chat | Not started. |
| Connectors: Wave 0 request shaping (Notion version header, Jira cloudId), then the 11 missing services | Plan written, nothing shipped. |
| Terminal link tap: diagnostic mode switch (Off / Log / Resolve / Full), async, fsync breadcrumbs | Extractor and probe ship; the mode switch needs verification. |
| Chat: @participants and /slash autocomplete, #selection / #problems / terminal-output attach kinds | Menus ship (ef8e446 GREEN 41320521740); the #selection / #problems / terminal-attach kinds are still not done. |
| Inline chat discovery | Chip reachable above the keyboard (6f2e9a2). A true inline chat bar (prompt + accept/reject in the editor) does not exist yet. |
| Write/edit tool gap | Edit tools now documented and preferred (6f2e9a2). No new edit capability was added; the gap was documentation. |
| CI minutes: mirrors stopped, proot repo consolidated | The 2,000-minute allowance was being spent by mirror repos running upstream pipelines. Actions disabled on nine `vn-ref-*` mirrors and the dormant `ubuntu-proot-bash-test`; `ubuntu-proot-test` rewritten as one workflow with concurrency cancellation, docs-only pushes ignored, gradle cache (9c993c3, run 41349769309 green, 4.1 min). `codespace-ide-mobile` untouched: it is public, so its runs are free, and its build is the verification pipeline. |
| Chat: trimmed-history row and 429 card removed | Both surface types deleted outright, with their composables, mapping branches, stale-status entries and gallery samples (5ab85c1, run 41384534493 green): trimming is silent, a 429 is an ordinary retryable failure with manual Retry. 402 and offline keep their cards. |
| Connectors Hub: Firebase / Supabase / n8n | The Project Services page is deleted; the three are connectors under "On this device" in the Hub (121f6b2, run 41352688590 green), reachable by the agent through `use_connector` with per-provider auth shaping. |
| Connector discoverability | The agent refused a GitLab repo creation because it looked for a `gitlab_*` tool and there is none by design; `list_connectors` printed a bare `[CONNECTED]` line. Connected services now print their canonical `use_connector` calls (d67dc97), recipes for all 19 hub services live in ConnectorRecipes.kt, and the footer states the no-per-provider-tools rule. |
| SVG viewer (strong-viewer parity) | Rebuilt as a real viewer (f34a020): toolbar zoom 10-3200%, pinch and drag pan, fit, 1:1, four backgrounds, PNG export, data URI copy, source overlay, parse error with line number, size/node/byte metrics. Old JS-off thumbnail and its dead composable removed. Survey and plan: docs/SVG-VIEWER-PLAN-2026-11-01.md |
| Status bar branch item | Real branch, guest-aware, refreshes on checkout, tap opens branch picker + create-and-switch (4bf1bfb). |
| Two-repo split: proot work in ubuntu-proot-test only | Outstanding; proot signal-31 work unfinished. |
| Device round covering everything since the U-round | Not done. |

## Still open (continuity — nothing above is claimed as done unless listed here)

- Preview: reverse scroll sync (preview → editor) is not implemented; maths is a MathML subset,
  not full TeX.
- SVG viewer: export at an explicit size (cssho `Alt+Shift+S X` equivalent) is not built; the
  viewer still reads the saved file, so live update needs a save; no symbol/outline tree, which
  would need a document model. SVGO-style minification is a deliberate no.
- Device check for the SVG viewer, the branch picker and the Hub's on-device group: none has run
  on the TECNO yet.
- Local connectors (Firebase/Supabase/n8n) store per project; the Hub resolves the last opened
  project, so a second project's credentials are only reachable after opening that project.
- Connectors: the recipe fix makes a CONNECTED service discoverable, but nothing yet proves the
  backend proxy reaches GitLab with a real token (needs one live `POST /projects`); Wave 0 request
  shaping (Notion version header, Jira cloudId) is still open.
- CI minutes: mirrors are off, so the burn is now near zero until the December 1 reset. Undo for any
  mirror is `PUT /repos/{owner}/{repo}/actions/permissions {"enabled": true}`. If a mirror is ever
  needed for a build, re-enable it and run one job by hand rather than leaving upstream CI live.
- Browser: no device verification of this build yet.
- Explorer/editor P1-P6: editor registry, Open With, binary banner, 2 MB truncation + Load full
  file, markdown preview via the registry, third-party viewers. Source Control: initialize-repo
  offer, generate-commit-message.
- Connectors: Wave 0 request shaping (Notion version header, Jira cloudId), then the 11 missing.
- `vn-ref-rea` and the other clones: their Actions are now disabled on purpose (2026-11-01), which
  supersedes the earlier billing block. The SDK errors recorded against them were never read, and
  reading them means re-enabling one mirror for a single dispatched job.
- Chat: the `#selection` / `#problems` / terminal-output attach kinds are still unbuilt (the
  `@` and `/` menus ship).
- Inline chat as an in-editor prompt bar with accept/reject: not built. What ships is the chip
  being reachable while the keyboard is open.
- Cumulative device round covering the two menus, notebook cell view, skills, settings, preview
  and browser, plus this round: formatter relocation, one GitHub sign-in (fe22784), keyboard-up
  chip (6f2e9a2), edit-tool protocol (6f2e9a2).

## Durable project record (backfill 2026-11-12)

The rows above record features as they landed. This section records the SEVEN projects the owner
signed off as complete, with the commit each one finished on, so a later session can find the work
without reading chat history. Verified against `git log` on 2026-11-12; CI figures are the runs that
verdict each commit.

| Project | Delivered | Commit / CI |
|---|---|---|
| Thinking Tree and chevron behaviour | One task tree per conversation; chevron-only collapse on activity rows | 8eff1e2 (tree), chevron rule in activity rows; wave-level CI green |
| Autonomous Research R1-R6 | Bounded fetch + real page text, evidence ledger, continuation across rounds | 02a959f GREEN (research) / 02a959f-adjacent wave runs |
| Clickable research sources | Sources an answer used, tappable, survive a reopen | f5a840d GREEN |
| Dynamic Tool Loading | ToolMeta index, lean offer, relevance scoring, progressive load, `tool_search` | 32e6b36 GREEN 3634 |
| Wave 0 tool + connector permission work | Connector use always asks; 14 malformed schemas made valid; allowlisted commands | 19bed0c (connector), 94dc434 (schemas), 887fb27 (commands) GREEN |
| Wave 1 Group A | Prompt carries only the offered tools; lean set; budget guard | 1b3340a GREEN 43069139441 |
| Wave 1 Groups B/C/D | Nine inspection tools: file_stat, disk_usage, copy_path, terminal_list, terminal_kill, job_status, coverage_read, entity_schema_read, memory_search | 3f4c72a GREEN 43082361285 |
| Facts and Persistent Memory | Structured facts with scope/provenance/conflicts, Facts screen, prompt retrieval, `memory_search` over the store | 1c10232 GREEN 43125607414 |

| Tool Groups, `/tools` picker, Git recovery, debugger | Grouped catalogue, four git recovery tools, seven DAP tools; 118-tool registry | 0197002 GREEN 43170924773 |
| Chat presentation (area 4) | `ToolResultPresentation` is the single ruler for a tool result; row draws kind, reason, partial marker, withheld count | 28553f4 GREEN 43171888030, d7e40e0 GREEN 43172592726 |
| Request identity (area 5) | `RequestGate` numbers each turn; a stale event cannot touch rows, tools or buffer | 471081f GREEN 43173679208 |
| Finish reasons (area 6) | `FinishReason` normalizes each adapter's stop value; absent or unknown is UNKNOWN, never NATURAL; only a ceiling continues | 0a19ccb GREEN 43176200916 |
| Continuation dispatch (area 6) | `ChatSession.continueTurn()` reuses `sendCore` with a continuation prefix and a visible seam; composer offers Continue only for a ceiling | a418aaf GREEN 43177377367 |
| Tool retry ledger (area 5) | `ToolCallLedger` + `ToolDispatchGuard` in front of `AgentTools.executeTool`; persisted, bounded, per-id serialized | a418aaf GREEN 43177377367 |
| Narrow reconciliation (area 5) | `ToolReconciler.fileWrites` proves a write by reading the target back; every other class refuses honestly | see `COPILOT-AREAS-4-6-2026-11-12.md` |

## VN Code Dynamic Tool Loading System

The umbrella initiative for how tools reach the model. Four branches, all complete and
CI-verified. This heading is the single authoritative grouping: the individual rows below are
referenced from the roadmap, not restated there.

| Branch | Status | Implementation evidence |
| --- | --- | --- |
| Lean Tool Mode | Complete | `ToolOffer.kt` (offer for one turn and the reason for it), `ToolMeta.kt` core sets; prompt carries only the offered tools - `1b3340a` GREEN 43069139441 |
| Tool Relevance | Complete | `ToolMeta` index with deterministic search and relevance scoring; lean set and budget guard - `32e6b36` GREEN, `1b3340a` GREEN 43069139441 |
| Tool Groups | Complete | Grouped `/tools` catalogue over the 118-tool registry - `0197002` GREEN 43170924773 |
| On-Demand Tool Loading | Complete | `tool_search` discovery plus progressive load, six added capabilities, metadata index - `32e6b36` GREEN |

Distinction worth keeping: **Tool Groups is the tool-catalogue grouping branch.** It is not the
Thinking Tree and not the chevron activity grouping, both of which are separate features recorded
above.


| P1 Research: selection and dedupe | `ResearchPlanner` collapses equivalent URLs and mirrored titles, caps a host at two slots while others remain, turns uncovered question terms into bounded follow-up queries, and refuses rounds past `MAX_ROUNDS` or the search budget; wired into `web_search` | `1f0ba59` baseline, this commit |
| P1 Research: source intelligence | `SourceQuality` classifies primary / official / secondary / community / weak by structure, flags staleness only when the question needs current information, and states its reason; search orders hits by source kind before engine rank | this commit |
| P1 Research: contradictions | `ContradictionScan` compares only same-subject, same-unit values and polarity, keeps both sides with sources and quotes, separates corroborated from single-source, renders "do not pick one silently" | this commit |
| P1 Research: synthesis and recovery reporting | `ResearchSynthesis` builds the brief the answer must respect: claim-level citations, corroborated / single-source / disputed / unresolved buckets, both sides of every dispute, targeted follow-ups only when a round is still allowed, and a stop reason that never reads as completion unless the evidence was enough | this commit |
| P4 Tool intelligence: planning | `ToolPlanner` reads the goal off the request, plans read-before-write steps with explicit dependencies, derives deterministic waves, flags cycles, duplicates, missing dependencies and blind writes, and drops steps already completed | this commit |
| P4 Tool intelligence: validation | `ToolResultCheck` separates OK / legitimately empty / incomplete / suspicious success / failed / malformed, so a tool that returned normally is never taken as a tool that worked | this commit |
| P4 Tool intelligence: failure policy | `ToolFailurePolicy` classifies nine failure kinds into retry / alternative / ask-user / stop, caps attempts at 2, and refuses any retry of a side effect whose outcome is unknown | this commit |
| P4 Tool intelligence: MCP selection | `McpToolPicker` ranks server tools by task relevance, drops disconnected and stale definitions, keeps server ownership, and stamps every pick `requiresApproval = true` | this commit |
| P4 Tool intelligence: context | `ToolContextTrim` keeps evidence and the latest result per tool, drops repeats, compresses long output with an explicit omitted-chars marker, and respects a total budget | this commit |
| P4 wiring: result validation and failure interpretation | `ToolResultCheck` and `ToolFailurePolicy` run inside `AgentTools.executeTool`, so every result carries its verdict note and every exception carries its classified action | this commit |
| Duplicate reply prevention | `ReplyOwnership` decides who may write an answer: send-time ownership (double tap ignored, second request replaces the first), one completion per generation, no user bubble for a retry or continuation, no restore over a live stream | this commit |
| P8.B credential host binding | A service key is only attached to the host the user configured (or that service's documented API hosts), https only, refused on lookalikes, and redirects are not followed at all | this commit |
| P7.D reply read-aloud | Speech output with Idle/Loading/Speaking/Unavailable states, one reply at a time, stop that stops, fenced code not spoken, long answers cut at a sentence and admitted; appended last in the overflow menu, off by default | this commit |
| P8.D MCP approval forced | Every `mcp_*` call now requires an explicit card: the forced-approval rule covered only `use_connector`, so AUTO_ALL silently reached third-party MCP servers | this commit |
| P3.C write verification | Every executed write is read back: verified, differs, missing or uncheckable. A failed write is reported to the user AND appended to the tool results, so the model cannot continue believing an edit landed | this commit |
| P2.B archive engine | `zip_list`/`zip_extract` open ZIP/APK/JAR/AAB, TAR, TAR.GZ, GZ, BZ2, XZ and 7Z by signature, reuse ZipEngine's Slip/bomb/ratio/containment rules, skip links, refuse RAR and ZST with a reason, and label partial lists | this commit |
| P5.A/E capability intelligence | Model lookup prefers an exact id then the longest match, honours the provider, reports how it matched, and shows an honest line when a model's limits are an estimate rather than a verified figure | this commit |
| P6.C session lineage | Continue-in-another-session records parent, sequence counted from the root, and the root's topic, names the successor `Session N from <root>`, and keeps the chain for multi-hop continuation in a separate lineage file so the strict session index is untouched | this commit |
| P4.B execution coordinator | Independent read-only calls run together, bounded at 2, on IO; writes, commands, connectors, MCP and research stay sequential and in plan order; results keyed by index so order is deterministic; a failing call cancels its wave | this commit |
| P4.A planner wired | `runToolCalls` plans the batch: dependency waves order execution, exact repeats reuse the first result instead of repeating a side effect, and the wave shape shows in the Thinking Tree. Fixes a planner defect where a dropped step blocked its dependents | this commit |
| Audit: ledger args bounded | Long tool arguments are fingerprinted (sha256) rather than stored whole, the arg map is capped at 12 keys, and reconciliation compares through the same rule so "did the write land" still works | this commit |
| Audit: continuation gate | `continuationInFlight` is now read (was write-only): a second Continue inside the send-to-first-event window is refused, a failed continuation clears the flag and offers retry | this commit |
| P8 redirect leak | Caller headers no longer survive a cross-host or protocol-downgrade redirect; the "ignored headers" note moved from a shared field onto the fetch result | this commit |
| P8 request headers | `HeaderPolicy` blocks transport-owned and credential headers, refuses casing collisions outright, redacts credential values and reports ignored headers by name in the fetch result | this commit |
| P4 context trim wiring | `ToolContextTrim` is called at the turn's send boundary: past 6,000 characters the older tool results are compressed with an explicit marker, exact repeats dropped, newest and cited results kept | this commit |
| Area 5 dispatch proof | `AgentTools.executeGated` is the production dispatch seam; 16 wrapper-level tests cover reuse, refusal, cancellation, concurrency, restoration and MCP reuse. `ToolCallLedger` terminal records now keep their arguments (a real bug: reconciliation had no evidence) | this commit |
| Area 6 lifecycle proof | `Area56LifecycleTest` binds the dispatch gate, the ledger file, the finish-reason mapping, the continuation plan and the request gate across one turn | this commit |
| P2.C RAR + Zstandard | `RarEngine` reads RAR 1.4/4.x/5.x (listing all three, extraction for 4.x/5.x) with a 64 MiB dictionary ceiling, a counting sink that stops an entry mid-write, honest refusals for RAR 1.4 extraction and password-protected archives; `ZstdEngine` decodes `.zst` as a bounded stream (64 MiB window cap, continuous frames) and `.tar.zst` as a real tar; `ArchiveEngine` gains `TAR_ZST` and now lists 7z entries instead of reporting an empty archive | this commit |
| P2 Document reading | `DocText` extracts text from PDF (content streams), DOCX, PPTX and XLSX with honest failures (encrypted, scanned, broken) and hard input/output bounds; wired into `read_file` so a document is no longer decoded as UTF-8 | this commit |
| P6 Session handoff | `SessionHandoff` extracts decisions, constraints, progress, files, citations and open points from a conversation, drops credential lines and states that approvals are not inherited; wired as "Continue in New Session" in the chat overflow menu | this commit |
| Item 29 limitations review | Every register entry re-checked against the code and a named test, with a status (STILL VALID / PARTIALLY RESOLVED / RESOLVED / DEFERRED / NOT VERIFIED), the evidence ladder made explicit, and three limitations discovered during Items 32/33 recorded (L20 logs refused by design, L21 no token refresh, L22 project-scoped credentials) | `docs/LIMITATIONS-REGISTER-2026-11-12.md` |
| Item 31 test matrix | `docs/TEST-MATRIX-2026-11-12.md` maps features to the exact test that runs, including `Not tested` rows for real-RAR fixtures and live services. Two gaps it found were filled: `AgentFlowGateScopeTest.serviceWriteAsksEvenWhenAutoApprovedAndSessionAllowed` and `ServiceApiTest.everyOperationIsWellFormed` / `everyPlaceholderInATemplateIsAValidName` | this commit |
| Item 33 additional integrations | `ServiceApi` gained Bitbucket Cloud, self-hosted Gitea and Jira Cloud, plus GitHub `run_jobs`/`run_cancel`/`run_rerun` and GitLab `job_logs`/`pipeline_cancel`/`pipeline_retry`. Auth is resolved from the service definition (Bearer, Gitea `token`, GitLab `PRIVATE-TOKEN`, Jira Basic `email:token`), so header construction is asserted per service instead of trusted. Stub/planning-tested, not live-verified | `f5fc3e5`, CI 43289925449 |
| P3/Item 32 external services (`service_read`, `service_write`) | `ServiceApi`: a registry of named operations over GitHub, GitLab and one configured custom REST base, planned by a pure function (https, `CredentialHostGuard` host binding, placeholder validation, read/write split, body bounds) and executed with no redirects, bounded time and 256 KB, a per-service rate limit, token scrubbing on the way out, and external output labelled untrusted. `service_write` is a forced-approval tool even under AUTO_ALL | this commit |
| ZIP tools (`zip_create`, `zip_extract`, `zip_list`) | `java.util.zip` engine with ZIP-Slip, symlink, overwrite and resource limits; bounded listing | see `ZIP-TOOLS-2026-11-12.md` |
| Package Intelligence (`npm_info`, `pypi_info`, `lockfile_parse`) | Registry metadata plus nine offline lockfile formats, injectable fetcher, untrusted-text flagging | see `PACKAGE-INTELLIGENCE-2026-11-12.md` |
Note on counts: Wave 1 is recorded as twelve tools in total (three in Group A, nine in B/C/D). The
Group A commit carried the prompt/toolset rework that the rest of Wave 1 depended on, which is why
the twelve are spread across two commits rather than four.

## Limitations

What does not work, and why it is not simply a bug to fix later: `docs/LIMITATIONS-REGISTER-2026-11-12.md`.
| Post-implementation testing (2026-11-13) | `DynamicToolLoadingIntegrationTest` (9 tests) tests the four Dynamic Tool Loading branches as one system; two defects fixed (`ToolLoadout` version no longer bumps on a replayed load; `ToolRelevance` gained `git status`/`zip`/`unzip`/`archive`/`merge` synonyms); L23-L25 recorded; `docs/TOOL-PROMPT-MATRIX-2026-11-13.md` holds 10 derived prompts for each of the 120 tools | this commit |
| Gate 1: an Edit-mode proposal is containment-checked when it is STAGED (refused with nothing staged) and again when it is APPLIED (Blocked, nothing written), so a proposal and a capped tool call are no longer two policies for one workspace | _pending CI_ |
| Gate 2: the persisted tool-call ledger is actually used. The chat path supplied no call id, so every dispatch minted a fresh UUID and REUSE/RECONCILE/REFUSE never fired. A write tool now carries a content-addressed id (tool + canonicalised arguments), so a repeated identical write is answered from the ledger instead of applied twice; commands, git and connectors keep fresh ids on purpose | _pending CI_ |
| P1 Research: question decomposition | `ResearchPlanner.decompose` splits a compound question into the two or three asks it actually contains: comparisons keep short named alternatives, additive prose drops thin fragments so a split never spends a search on noise, near-identical parts collapse at 0.7 token overlap, capped at three. TESTED but NOT YET WIRED: `web_search` still searches the query as given, so this is IMPLEMENTED + TESTED, not COMPLETE | _pending CI_ |
| P1 Research: decomposition wired | `web_search` now searches the asks a compound question contains when the first search came back thin (fewer than four distinct results), at most two extra asks, and says in its output which parts it searched. `ResearchPlanner.followUpSearches` holds the decision as a pure function, so the data cost is a testable rule rather than a habit | _pending CI_ |
| P1 Research: history and continuation | `ResearchHistory` keeps the last 12 questions with the sources each one read, on disk (filesDir/research-history.json, atomic write, corrupt file reads as empty). A new question that shares two content words with an earlier one reuses those sources from disk instead of fetching them again, and says so in the output. One shared word is a topic, not a follow-up, so it does not match | _pending CI_ |
| P1 Research: per-turn source scope | `SourceLedger.reset()` had zero callers while its own doc claimed the ledger is cleared per task, so a source read for an earlier question could appear in a later answer. A new turn now resets it; a continuation keeps it because a continuation is the same answer. Continuation sources are re-noted from `ResearchHistory`, so nothing is lost by the reset | _pending CI_ |
| P1 Research: cancellation stops the spending | `ResearchCancel` is a generation counter bumped by Stop; the search loop asks it before each queued subquestion, because those are blocking socket reads that a cancelled coroutine cannot interrupt. A cancelled round reports how many of its searches never ran | _pending CI_ |
| P1 Research: progress line | A round publishes what it is doing (`ResearchProgress`), and the panel reads it on a 500ms ticker so `Searching part 2 (2 of 3) 4s` is visible while a thin search escalates. Forced clear on every exit path, so a finished answer never sits under a line that still claims to be searching | _pending CI_ |
| P1 Research: structured results | A finished brief is saved as typed data in three buckets (corroborated, single-source, disputed) with source ids, so another project can read claims instead of scraping prose. `ResearchResults.forQuestion` returns the closest earlier result, `latest` the newest | _pending CI_ |
| P2 Word: document structure | `DocxOutline` reads `w:pStyle` (Heading1..9, Title, Subtitle) and `w:outlineLvl`, so a docx is reported as an outline then its text. Body paragraphs are not outline entries; a malformed file yields no outline rather than an exception | _pending CI_ |
| P2 Excel: cells and formulas | `XlsxWorkbook` reads the workbook's real sheet list (workbook.xml + rels), resolves shared strings, keeps A1 references, and reports each formula beside its result. Row order follows row numbers, not file order; unreadable file falls back to the old flat read | _pending CI_ |
| P2 PowerPoint: deck order and titles | `PptxDeck` walks `presentation.xml`'s `sldIdLst` through the rels, so slides come out in the author's order, with each title placeholder separated from its bullets and speaker notes read where they exist. File-name order is only the fallback | _pending CI_ |
| P2 Word: creating documents | New tool `docx_create` writes a real .docx (four parts, heading styles, bullets, escaped markup) from markdown-ish content. Refuses an existing path and any extension but .docx | _pending CI_ |
| P2 Word: editing documents | New tool `docx_edit` appends to an existing .docx by rewriting only `word/document.xml`; every other package part is copied byte for byte, and the write goes through a temp file so a failure cannot destroy the original | _pending CI_ |
| P2 Excel: writing workbooks | New tool `xlsx_write` creates a real .xlsx from CSV (`## Name` starts a sheet); a cell starting with `=` becomes a formula, numbers stay numbers, `fullCalcOnLoad` makes Excel calculate on open. Illegal sheet-name characters are cleaned rather than dropped | _pending CI_ |
| P2 PowerPoint: creating decks | New tool `pptx_create` writes a structurally complete .pptx (presentation, master, two layouts, theme, slides with title and body placeholders), because a package missing that chain opens as a repair prompt. Not opened in PowerPoint yet | _pending CI_ |
| P2 media: audio and video metadata | New tool `media_info` reads format, duration, sample rate and channels from the header (wav, flac, mp4/m4a/mov, mp3). Exact durations say exact; an MP3 estimate says estimated. Reads the first 4MB only | _pending CI_ |
| P2 media: image metadata | `media_info` now also answers for images from their headers alone (png, gif, webp, bmp, jpeg), including EXIF orientation, so a rotated phone photo is reported as displayed rather than as stored | _pending CI_ |
| P2 media: image conversion | New tool `image_convert` converts to jpeg/png/webp and shrinks to a long edge, reading bounds first and decoding at a power-of-two sub-sample so a 12MP photo never allocates 48MB. Refuses to overwrite and never upscales | _pending CI_ |
| P2 media: video frames | New tool `video_frames` writes up to 60 JPEG stills planned evenly across the duration, never at 0ms or the very end; retriever released in a finally block; existing files never overwritten | _pending CI_ |
| P2.12 OCR | New tool `image_ocr`: bundled ML Kit Latin, reading order reassembly with paragraph grouping, column splitting, code indentation recovery, confidence reported only when the engine gives it | _pending CI_ |
| P2.14 voice selection | `VoiceSettings`: male-English preference chain that admits when it cannot honour the preference, local-only filter, pitch/rate bounds, recipe 0.95 pitch / 1.02 rate | _pending CI (awaiting push approval)_ |
| P2.15 VAD | `VadPolicy`: calibration at start, adaptive noise floor, hysteresis start/stop, truncation cap, RMS and peak | _pending CI (awaiting push approval)_ |
| P2.16 speech script | `VoiceScript`: fences replaced, tables and markers stripped, sentence segments for progressive speech, oversize cut at commas | _pending CI (awaiting push approval)_ |
| P2.17 turn machine | `VoiceTurnMachine`: one submission per utterance, stale turn refused, barge-in stops speech, background closes mic, stop releases all | _pending CI (awaiting push approval)_ |
| P2.18 recognition plan | `RecognitionPlan`: on-device required when available, cloud only with consent and disclosed, never a silent fallback | _pending CI (awaiting push approval)_ |
| P2.19 provider catalogue | `VoiceProviders`: Edge marked UNSUPPORTED, Gemini CONFIGURABLE without a key, fallbacks reported as degraded | _pending CI (awaiting push approval)_ |
| P2.20-2.24 Android layer | `VoiceCapture` (AudioRecord, 16 kHz, 20 ms frames), `VoiceRecognizer` (no recogniser activity, honest error text), `AndroidTtsProvider`, `VoiceSettingsStore`, `VoiceController` | _pending CI (awaiting push approval)_ |
| P2.25-2.27 interface | `VoiceModeScreen` orb driven by measured amplitude, four phases plus error, provider strip, `Voice` header chip opens it, `VoiceSettingsSection` in Settings | _pending CI (awaiting push approval)_ |
| P3.1 task plan | `TaskPlanEngine`: objective-level steps with dependencies and milestones, evidence required to complete a step, failures skip dependents transitively, one recovery per step (no retry chains), at most six revisions, cycles and dangling dependencies refused with the offending path | _pending CI_ |
| P3.2 plan state and tool | `PlanState` holds one plan per conversation; new tool `task_plan` (action create/start/complete/fail/show/clear) answers with the plan's pending, running, done, failed and skipped steps, so the work is visible in the transcript. The plan records intent and evidence; it never executes a step | _pending CI_ |
| P3.3 subagent roles | `SubagentRoles`: ten roles (planner, researcher, coder, debugger, tester, docs, file_analysis, security, review) each bound to `ToolMeta` categories; `scope()` intersects a role with what the session already permits, drops every destructive tool for read-only roles, reports withheld tools instead of silently granting or hiding them, and refuses an unknown role or an empty intersection with the reason | _pending CI_ |
| P3.4 bounded delegation | `DelegationScheduler`: a task board with QUEUED/RUNNING/COMPLETED/FAILED/CANCELLED/BLOCKED, where parallel is a privilege (read-only, independent, capped) and a write runs alone in plan order; two writers on one path are BLOCKED with the holder named; a duplicate request is answered from the first task; cancellation reaches everything; a child board is strictly smaller (depth, agents, tasks, tools intersected with the parent task's scope); completion without evidence is recorded as a failure; a read result from before a project change is stale and unverified | _pending CI_ |
| P3.5 safe recovery | `RecoveryPlanner`: nine failure categories mapped from the existing `ToolFailurePolicy` taxonomy, a closed set of eight repairs, and a `Plan` that keeps the original error verbatim and states why nothing was applied when it was not. Read-only repairs (re-read, resolve a stale path inside the project, narrow a range, one retry) apply only when the call has no side effect, its outcome is known, Ask mode is not in force and the repair budget is unspent; a write, an unknown outcome, a permission refusal or a dependency failure becomes a proposal. `verdict()` refuses to call a repair recovered without evidence, and `Ledger` keeps the original error, the repair and its outcome | _pending CI_ |
| P3.6 execution reflection | `ReflectionEngine`: the verdict is derived, never supplied. It compares the objective, the plan, the actions the tool layer actually recorded and graded evidence (IMPLEMENTED < TESTED < CI_GREEN < DEVICE_VERIFIED). A completion with no observation, with \"done\"/\"no exception thrown\", or vouched for by the executor itself, is UNSUPPORTED; a step done before its dependency, or over a failed tool, is a CONTRADICTION; disagreeing subagents, unverified delegated results, blocked delegations and a recovery that did not hold all count; failed and skipped work stays in the report; a criterion must be met at the level it asks for. `headline()` never claims more than the reflection does | _pending CI_ |
| P3.7 Project Three integration | One recording point in `AgentTools.executeToolBody` feeds `ReflectionState` (session-scoped, bounded at 200 actions and 40 criteria), so reflection judges what the session actually observed rather than the model's account; `task_plan action=reflect` audits the live plan on demand with optional criteria and observations, and returns a verdict rather than a summary; nine integration cases run plan -> role selection -> bounded delegation -> permitted recovery -> reflection, including the lying variants | _pending CI_ |
| P3.8 runtime integration | The policy layers now run during real conversations. `RuntimeBridge` is called from `AgentTools.executeTool`: before dispatch the live plan can refuse a call (naming the stalled steps, never blocking `task_plan` itself, which is the only exit from a dead plan); after dispatch the real output is recorded in `ReflectionState` as an observed action; on failure `RecoveryPlanner` decides, at most one permitted repair runs through the same body, and it is validated before it may be called a recovery. `task_plan action=delegate` builds a `DelegationScheduler` board whose allowed tools are what the current mode exposes, narrowed by the role; a task naming a tool its role lacks is refused at enqueue and `task_plan` cannot be delegated. `RuntimeSession` carries the live Ask/Edit/Agent mode and defaults to Ask. Tested: 20 runtime cases including a dead-plan refusal, the deadlock exit, a role reaching a tool the session lacks, a repair that throws, and evidence-versus-claim reflection. |
| P4.1 capability coverage and tool health | `ToolCapabilityPlan` reads a request, names the capabilities it needs (find + replace for a project-wide rename, test, build, git, diff, web, shell, structure, edit, read) and classifies each as OFFERED, LOADABLE, OTHER_MODE or MISSING, so a gap is named before the work starts instead of after a refusal. The offer note carries it. `ToolHealth` remembers real dispatch outcomes: two consecutive failures demote a tool in the ranking by 30, a success clears the streak, the map is capped at 40, and it reorders proposals only - it never disables a tool or touches a permission decision. Fed from `RuntimeBridge.afterDispatch`. Tested: 8 cases against the real registry, including Ask-mode rename naming the mode gap and a demoted tool still being allowed. |
| P4.2 dependency awareness | `ToolPrerequisites` (capability graph + tool→capability table), `DependencyPlanner` (waves, cycle refusal, IMPOSSIBLE/BLOCKED dependents, optional edges never promoted), `ToolTaskCoverage` (whole-request coverage reusing 4.1's assessment) and `PrereqLedger`. Enforced in `RuntimeBridge.prerequisiteRefusal`, called from `beforeDispatch` in the live dispatch path, recording real outcomes from `afterDispatch`. No permission path changed: the gate runs before the existing mode/approval/MCP/role checks. 26 cases. |
| P4.3 orchestration and persistence | `Orchestrator` executes dependency waves: read-only steps concurrently behind a bounded semaphore (2 by default, max 3), writes and destructive steps alone; a failure stops later waves and marks them skipped by name; throws are failures; cancellation is reported as CANCELLED and never as success. `RuntimeBridge.delegate` now runs its wave through it. `PrereqStore` persists the ledger to `filesDir/prereq-ledger.json` (atomic rename, 200 entries, 240 chars of evidence, structure only); `PrereqLedger.attach` binds it per conversation and revision and a corrupt file is reported untrusted. `OrchestrationResume` classifies restored evidence: done writes not repeated, uncertain writes need the owner, cheap reads retry-safe, foreign or stale evidence blocked. 16 cases. |
| P4.5 result validation | `ToolOutputContract` + `ResultValidator` (eight outcomes) + `SideEffectVerifier`, wired into `AgentTools.executeTool`. Only validated evidence satisfies a prerequisite; truncation, validator bugs and cancellation no longer count against tool health. 14 new cases. |
| P4.6 selection and verification | `ToolSuitability` (eligible-mandatory, six documented ranking signals, explanations), `ToolCapabilityPlan` picks the best candidate, `GitStateVerifier`, `ArchiveVerifier`, `OutcomeVerifier`, `EvidenceReconciler` (contradiction vs legitimate change vs stale). 31 new cases; in-memory observation digests are a stated limit. |
| P4.7 persistence and fresh state | `EvidenceStore` (atomic, bounded, restart-surviving observations), `GitFreshVerifier` (read-only re-read, real temp repos), `ArchiveDestinationVerifier` (disk state, types, sizes, traversal), eleven suitability signals with unknown staying unknown, `ClaimReconciliation` (supported/conflicting/unsupported/unverified, duplicate-source identity). 48 new cases; branch `stage-4.7`, not pushed, so not CI-green. |
| P4.7 completion | Fresh git/archive verification routed through `OutcomeVerifier` in the live gate, research claims reconciled into the brief and persisted result, `ProviderContext` (signal 11: workspace plus provider state, stale-safe, no secrets), four reply-identity rules added to `ReplyOwnership`. 26 new cases; `ChatSession` delivery rewiring deferred. |
| P4.8 delivery ledger (superseded by the two rows below) | `DeliveryLedger`/`DeliveryStore` wired into `ChatSession` at the send, event and completion boundaries; per-submission execution ids, session-scoped replacement, cancellation closing delivery, atomic bounded record, corrupt record = UNKNOWN. 21 cases. Store not yet attached in-app; no ViewModel integration test. Branch `stage-4.8`. |
| P4.8 completion | `DeliveryStore` attached per conversation (`filesDir/chat-delivery/<conv>/`), lazy restore, submission identity including submission time (fixes refusal of a legitimate re-ask). 11 runtime integration tests over the real `ChatSession` + fake transport. 3,315 local tests, `BackupTarTest` unchanged. Locally tested; CI-green established by the commit below. Not device-verified. |
| P4.8 follow-up continuation | Continuation rows absorbed by containment (no duplicated opening text); continuation flag derived from the prefix; answer-only delivery right. 3,326 local tests, `BackupTarTest` unchanged. Tool dispatch component-tested only (no Robolectric). **CI-green**: run `43838917586`, job `build`, success, on `50505e8`. Device-verified: no. |
| P5.1 provider capability intelligence | `ProviderCatalogue`/`ProviderSelector`: declared capabilities with nullable (never guessed) limits, SUITABLE/RISKY/UNSUITABLE assessment with reasons, unknown provider = RISKY, and a selector that never switches the user's model (offers an alternative instead). 11 cases. CI-green: run `43850633942` job `build` on `27a08b6`. Not device-verified. |
| P5.2 cross-provider tool-call and stream normalisation (component) | `ToolCallNormaliser` (Gemini/OpenAI/Anthropic/text wire -> `NormalisedToolCall`, unknown tool refused), `ToolExecutionGateway` (validates then delegates to `AgentTools.executeTool`, no permissions of its own), `ToolResultNormaliser`, `ProviderStreamNormaliser` (bounded buffers, INCOMPLETE_TOOL_CALL/OUTPUT_LIMIT/UNKNOWN kept distinct), wired into `ChatSession.runTools`. 25 cases. CI-green: run `43863485364` job `build` on `4ea3b96`/`8998135`. Not device-verified. |
| P5.2b normaliser on the live streaming path | Dialects moved into `engine` (`ToolCalls`, `ProviderStreamNormaliser`, dependency-free `JsonLite`); `ProviderAdapter.streamKind`; `ChatEngineImpl` renders a COMPLETE native call into the text protocol the reply path parses and drops an incomplete one with a `Truncated` note; app keeps `WireCalls` + `ToolExecutionGateway` -> `AgentTools.executeTool`. 5 engine runtime tests via fake transport with real `SseParser` and adapters. CI-green: run `43863485364` job `build` on `8998135`. Not device-verified; no live provider contacted. |
| P5.3 cross-provider error intelligence and recovery | `engine/ProviderErrorModel.kt` (facts from Gemini/Anthropic/OpenAI shapes, symbolic code over numeric, code-before-status classification, redaction, 15 classes), `RecoveryPlanner` (9 actions, delegates retry arithmetic to existing `ProviderRetry`), `SideEffectRecovery` + `ToolOutcome.UNCERTAIN` (a throwing executor is unsure, never failed; uncertain writes never retried), `ChatFailureAdvice.adviceFor` on the live advice path. 20 engine + 13 app cases. CI-green: run `43868731369` job `build` on `52f36e1` (ancestor of the tested `6b95b70`). Not device-verified. |
| P5.3b typed engine-to-app error propagation | `ChatError.facts` written once by `ErrorTaxonomy.classify` (which now extracts evidence before choosing the verdict and receives providerId/modelId), read by `ChatFailureAdvice.adviceFor`/`planFor`, and used by the live failure row in `ChatSession`. A 400 with no readable evidence stays UNKNOWN. 10 engine + 9 app cases from `ErrorTaxonomy.classify` to the rendered advice. CI-green: run `43868731369` job `build` on `6b95b70`. Not device-verified. |
| P5.4 cross-provider tool-pair continuity | `ConversationContinuity` canonical `ToolExchange` + `ExchangeStatus`, Gemini/OpenAI/Anthropic renderers with id, order and status preservation, refusal for unknown endpoints, id dedupe, string-safe `splice`; `ProviderAdapter.payloadWithHistory` (default plain history) with the three adapters opting in; `ChatEngineImpl` carries `exchanges` into the main and retry payloads. 15 engine cases including an end-to-end payload assertion. Producer side wired in P5.4p2; Area E context reduction NOT implemented. CI-green: run `43884356305` job `build` on `c129b30`. Not device-verified. |
| P5.4p2 tool-exchange producer | `ToolExchangeLog` written from `ChatSession.noteAndRecord` (stable `wire-<turn>-<index>` ids, status read from the result text, bounded 60, dedupe by id) and read through a supplier on `ChatEngineImpl` at payload time. 12 app cases ending in a transport-payload assertion. No JVM test drives `runTools` (needs Context); refusals before `noteAndRecord` not logged; log not persisted. CI-green: run `43884356305` job `build` on `c129b30`. Not device-verified. |
| P5.4p3 refusal recording | `ChatSession` records gate-level refusals (`WritePolicy.refuse`, approval declined/timed out) through `recordRefused` with the shared `exchangeId(idx)`; `NOT RUN` maps to REFUSED; a refusal cannot be overwritten by a later result; Anthropic renders it `is_error`. 3 new cases (15 in `Stage54bProducerTest`). Runtime Android-aware testing of `runTools` NOT undertaken (Robolectric/instrumentation download needs owner approval). CI-green: run `43888770297` job `build` on `f44dac6`. Not device-verified. |
| P6.1 context compatibility | `engine/ContextPreparer` decides FITS / REDUCED / LIMIT_UNKNOWN / OVERFLOW from catalogue limits only, subtracting the output allowance from the input budget and naming the char-per-token estimate; `ChatEngineImpl.lastContextDecision` records it on every send. Exchanges are rendered after the fitted window, so Five's call/result pairing survives reduction. 9 engine cases. No summarisation; OVERFLOW is reported, not blocked before dispatch. CI-green: run `43892624026` job `build` on `52d264b`. Not device-verified. |

| P7.4 context notice | `ChatSession` shows one `InfoNote` when the last send left turns behind or could not fit, and again only when the sentence changes. CI-green: run `43892624026` job `build` on `52d264b`. Not device-verified. |

| P8.1 output bounding + credential audit | Exchange outputs cut at 4,000 chars with the cut stated in the text; four-part credential audit over the Stage 5.4 and 6.1 diffs (no key-shaped strings, log not persisted, credential-free origin, Firebase config untouched). 2 cases. CI-green: run `43892624026` job `build` on `52d264b`. Not device-verified. |
| P6.2 summarisation + retention | Extractive `Summariser` (verbatim excerpts, ids, literal-marker labels with failures/uncertainty ranked first, neutral `OTHER` when no evidence), `SummaryLedger` (24 lines, never re-summarises a covered id, admits what fell off the bound), summary counted INSIDE the send budget and capped at 25% of it, carried as a `SYSTEM` message with the synthetic id `summary-6.2`. 16 engine cases. No compression; not persisted; exchanges reach a continuation as labelled text, not provider pairs. CI-green: run `43896451765` job `build` on `78d51e4`. Not device-verified. |

| P6.2B continuation | `Continuation` (label `Session 2 from git`, inert exchange records, no executor/approval inheritance) wired through `SessionHandoff.generatedSummary` + `ChatSession.generatedSummary` + `startHandoffSession`, so the successor starts with what the predecessor left out. 3 app cases. UI path only; no JVM test drives the manager. CI-green: run `43896451765` on `78d51e4`. Not device-verified. |

| Backend prober (`backend-keepalive`) | Cold-start red run fixed: `scripts/backend-health-probe.sh` retries with a 120s cold-start timeout, `--fail` so a 503 can never pass, non-zero exit when all attempts fail; `scripts/test-backend-health-probe.sh` covers six behaviours and runs in both workflows. CI-green: run `43903082582` (HTTP 200 in 42.4s) on `7ee6868`. Not the same thing as ProviderCapabilities, ToolHealth, ProviderSelector or Project Five error intelligence. |

| P6.3A provenance + certainty | `SummaryLine` carries `status` (CONFIRMED/ASSUMED/UNRESOLVED/UNKNOWN, negatives checked first), `origin` (MESSAGE/TOOL_EXCHANGE/CARRIED_SUMMARY) and `seq`; rendered text marks `[assumed]` / `[unresolved]`. Locally tested. |

| P6.3B corrections | `SummaryLedger.absorb` supersedes a NEWER statement of the same subject (3 shared distinctive words + 60% containment), never supersedes failures, states how many were replaced; duplicates still stored once. Locally tested. |

| P6.3C retrieval | `HistoryRetriever` quotes older turns VERBATIM under `RETRIEVED FROM EARLIER TURNS`, eighth of the budget, max 3 turns, never re-quotes the window or the summary, no executor on the path. Locally tested. |

| P6.3D retention store | `SummaryStore(filesDir/chat-retention)`: atomic temp+rename, session-keyed with foreign-session refusal, corrupt reported with a reason and rebuilt, 20-session bound, secret redaction, `false` when unwritable. Wired through `ChatSession.buildEngine`. Locally tested. |

| P6.4 handoff guard | `HandoffGuard` reuses an empty successor instead of minting a duplicate "Session 2 from git"; a successor that already holds a turn is a conversation of its own, so a new branch is created. Wired into `startHandoffSession` via `SessionLineage.childrenOf`. 4 app cases. Locally tested. |

| INTEGRATION 4.8 + Five/Six | `main` `9754f66` -> `55d36fd` via `--no-ff` merges `9d94455` (Stage 4.8, 6 commits) and `58f6baa` (Projects Five + Six, 26 commits); one docs conflict resolved by keeping BOTH sides; `ChatSession.kt` auto-merge hand-checked for every project's markers; `BackupTarTest` made privilege-aware rather than assumed harmless. app 3408 tests / 0 failures, engine 278 / 0, compile + D8 green. CI-green: run `43910173612` job `build` on `55d36fd`. Source branches intact (`4a96def`, `a67a238`). Not device-verified. |

| P7 first pass - outcome truth (7.5) | `CopilotPresentation.outcome`: RAN = YES/NO/UNKNOWN, retry safety per outcome, UNCERTAIN and CANCELLED never failed nor safe to retry, refusal never ran, success offers no action. Locally tested. |
| P7 first pass - bounded tool rows (7.4) | `toolRow` flattens and cuts at 600 chars stating both numbers. Helper tested; the tool-result row is NOT yet rewired to it. |
| P7 first pass - task states (7.3) | `taskState` (unknown word -> UNKNOWN, never DONE), `taskTree` on runtime ids, `progress` counting only reported states. Presenter tested; the Thinking Tree is NOT yet bound. |
| P7 first pass - carried context (7.7) | `carriedContext` + `kindsFromRenderedSummary`; `startHandoffSession` now returns what the successor carries, retention-on-disk checked, exchange count 0 because the path does not expose it. WIRED. |

| P7 cp2 - 7.3 tree binding | `CopilotBindings.taskState/taskNode/groupHeader/childLine`; `ChatCards` header counts reported states, children spell the state out, identity is the runtime row id. `ok=true` is ACTIVE, never DONE. 7 cases. Locally tested. |
| P7 cp2 - 7.4/7.5 tool row | Row detail bounded at creation via `CopilotPresentation.toolRow`; `outcomeOf`/`nextAction` give YES/NO/UNKNOWN, refusal never ran and retryable, uncertain may-have-run and not retryable. Locally tested. |
| P7 cp2 - 7.9 accessibility | Tree header and single tool row are 48dp `fillMaxWidth` controls with merged semantics descriptions; inner competing clickables removed; `CopilotAccessibility` supplies tool/group/message labels and one distinct word per state. 8 cases. Locally tested; NOT device-verified. |

| P7 cp3 - 7.9A contrast | `ContrastAudit` measures the real `ChatTokens` pairs for both themes; nine pass AA, the hairline divider fails 3:1 and is documented as decorative (tested), `strongBorder` derives a compliant edge for meaningful borders. 6 cases. Locally tested; visual verification on device outstanding. |
| P7 cp3 - 7.9E announcements | `CopilotAccessibility.announcement`: start, every 400 chars, and every terminal transition; small growth silent; bounded tail. 6 cases. Helper tested; not yet called from the render path. |
| P7 cp3 - 7.6 picker | Header shows `Provider·Model` in `ModelPickerSection` (WIRED) with a TalkBack description; `ModelPickerPresentation` gives capability honesty, custom-endpoint non-assumption, optional alternatives and `selectionAfterDismiss`. 9 cases. Selection logic untouched. |

| P7 cp4 - 7.6A list state | Audit: no network fetch exists, so no loading state was invented. `listNote` (WIRED in `ChatPanelScreen`, null renders nothing) states a never-reported endpoint and an empty list truthfully. 4 cases. |
| P7 cp4 - 7.6B errors | `listError` classifies network/auth/rate-limit/empty/malformed/custom; tests assert no status codes, no credentials and no silent-switch claim. Not wired to a fetch path, because none exists. 3 cases. |
| P7 cp4 - 7.9A truncation | Source rows keep their single-line layout and gain a merged contentDescription with the full title, domain and opens action. No visual change. |
| P7 cp4 - 7.9C dialog titles | `RowActionsDialog`, `FilterDialog`, `KeysManagerDialog` titles marked `semantics { heading() }`. `ChatLogDialog` open for a dedicated pass. |

| P7 cp5 - 7.9C closed | `ChatLogDialog` title carries `semantics { heading() }`; all four Project Seven dialog titles are headings. Semantics-only, no pixels changed. Manual TalkBack check listed. |
| P7 cp5 - 7.1D scroll | `ChatScrollFollow.shouldFollow` (follow within 96dp of the live end, never after the reader scrolled back), WIRED in `ChatPanelScreen` on row count + streaming; cancelled scroll swallowed. 5 cases. |
| P7 cp5 - 7.1C copy target | `CopyIconRow` gains `minimumInteractiveComponentSize()` (48dp touch area, glyph unmoved) and `role = Button`. Copy payload audited: message text only; code Copy keeps the whole block. Manual tap/TalkBack check listed. |
| P7 cp5 - 7.1/7.2 audit | Message typing, incomplete/ceiling marking, memoised Markdown, capped code with full copy, one-send and duplicate-reply protection, cancellation and stale-event generation bump, tool-to-round identity, announcement policy: verified as already correct in existing code and suites; not rebuilt. |

| P7 cp6 - Copy target restored | 48dp expansion reverted at the owner's explicit request: target is the glyph's own 30x24dp, glyph unmoved, role and action label kept, no parent hitbox. `CopyTarget` + 4 cases pin it, including a guard against the modifier returning. |
| P7 cp6 - 7.8 sources bounded | `SourcesRow` draws at most 40 and states the exact remainder; null when nothing omitted. `ResearchPresentation` supplies the header count, per-source TalkBack sentence and empty-research wording. WIRED. 8 cases. |
| P7 cp6 - 7.8 documents/media | Audited: rows carry real execution status and bounded detail; no inspection/transcription/analysis claim exists and none was invented. No change made. |

## Chat composer extras (2026-11-17)

- **Add to Queue**: while an answer streams, a typed message can be queued instead of cancelling the
  answer. FIFO, max 10, duplicates refused, drained only when the turn genuinely ends, and skipped
  (kept, not lost) when the turn failed or was cancelled. Implementation: `chat/panel/ChatQueue.kt`
  plus `ChatSession.queueMessage` / `dropQueued` / `drainQueueAfterTurn`. Not persisted across a
  process death - it is an in-memory queue for the live session.
- **Steer Message**: the instruction is folded into the next tool-result continuation of the same turn
  (`Steering.apply`), so the turn is corrected without restarting it. Not supported for a single-shot
  answer that makes no tool round, and it does not claim to be.
- Both entries were previously disabled placeholders; `ChatSendState.actionOf` now returns `QUEUE` /
  `STEER`, never `STOP`.
- **Cloudflare (verified live 2026-11-17)**: use base `https://api.cloudflare.com/client/v4/accounts/<account_id>/ai/v1`
  (OpenAI-compatible, SSE streaming confirmed) or the inference path `.../ai/run/@cf/<model>` (also works;
  its response is unwrapped). The endpoint test always asks `.../ai/models/search`, because neither
  `/ai/v1/models` nor `/ai/run/<model>` accepts GET - that GET is what produced the reported 405.
  Response shape on `/ai/run/<model>`: `{"result":{"choices":[{"message":{"content":...}}]}}` - an ordinary
  OpenAI completion inside `result`, unwrapped by `ProviderStreamNormaliser`. Device status: chat over
  `.../ai/v1` is device-proven on the `ae14a1d` APK; the catalogue fix, the `/ai/run` handling and
  streaming are not yet device-tested.

## 2026-11-20 - Tool-calling architecture, Stages 1-4 (CI 44696877512, 44697191921, 44697252429, 44697500267)

- Stage 1 `d00931d`: `ToolCallScan` replaces the lazy `<(tool|tool_call)>` regex with a scanner that
  tracks JSON string and escape state, so nested objects, arrays, braces inside strings, escaped
  quotes and backslashes, and unicode all parse whole. `ToolCall(id, name, args, source)` is the one
  normalized shape; the `<tool>` JSON dialect and the Hermes/Qwen XML dialect both produce it.
  Parse failures are typed and yield no call: the previous path fabricated a call to a tool named
  "error", which no tool answers.
- Stage 2 `6ba0d94`: `ProtocolStreamFilter` holds a tail that could still become an opener and holds
  a whole call region until it closes, so a marker split across chunks is never painted as prose.
  Wired into the live delta path and reset per turn; an unfinished call at turn end is dropped.
- Stage 3 `f52addd`: `NativeToolCalling` shapes declarations for OpenAI-compatible, Anthropic and
  Gemini and parses each provider's structured call back into the same `ToolCall`. `wireFor()`
  requires the TOOL_CALLS capability AND a verified profile; custom endpoints stay on text even when
  verified, because OpenAI-compatible services do not share one contract. No endpoint is marked
  verified yet, so native calling is inert in production by design.
- Stage 4 `380e2f3`: measurement harness records CHARACTER counts only and prints "Token measurement
  unavailable for this endpoint or protocol." No percentage improvement is claimed anywhere.
- Tests: 20 scanner, 14 filter, 14 native, 4 measurement. Full suite 3793, 4 skipped, 0 failures.
- Device status: NOT device-tested. The leak fix is only observable on a live streamed turn.

---

### [2026-11-20 08:05 WAT] [TOOLS] P2 - context offloading

- `ContextOffload`: past 12,000 characters a tool result is written complete to
  `files/workspace/offload/<project>/<session>/<tool>-<hash>.txt` and the model receives a pointer,
  an explicit "not shown in full" line, and 1,000-character head and tail excerpts.
- Small results are untouched; the existing `TOOL_RESULT_BUDGET_CHARS` trimming still runs on top.
- The same output twice reuses one file. References are refused if they escape their session
  directory, so one session cannot read another's scratch output.
- A failed write says so plainly and says the full output is NOT available - it never pretends to
  be complete and never loses the text silently.
- Retention: scratch files older than 7 days are deleted on the next offload; a cleanup failure
  never fails the tool call.
- Wired at the single result path in `ChatSession.executeOnce`, so approvals and the execution gate
  are unchanged.
- 14 tests including a simulated 5 MB build log. Not device-tested.

---

### [2026-11-20 08:30 WAT] [TOOLS] P3 - lexical retrieval

- `LexicalRanker`: identifier-aware tokenization (snake_case, camelCase, paths), exact-phrase and
  exact-identifier bonuses, path bonus, explainable reasons per score, duplicate-id collapse.
- Short queries (under 3 chars) score on tokens only, so a one-letter query cannot win by substring
  and drown real matches in false positives.
- Integrated into `grep_search`: matches are ordered so exact identifiers, filenames and phrases
  lead. Nothing is filtered or dropped, so no result disappears to make the ranking look good.
- Semantic retrieval is untouched; `fuse()` combines the two with explicit weights so a surprising
  order can be traced.
- Offloaded P2 references are rankable as plain text but never resolved by the ranker - only the
  caller's scoped read may open them.
- 14 fixture tests (5 documents). This measures deterministic routing, not model quality.

---

### [2026-11-20 08:55 WAT] [TOOLS] P4 - observability lite

- `CopilotDiag`: bounded in-memory ring (200 events) of typed events - SESSION, TOOL_START,
  TOOL_END, APPROVAL, OFFLOAD, RETRIEVAL, PROVIDER_ERROR, CONTINUATION - each with time, session
  correlation id, name, ok flag and a short detail. No network, no file writes, no telemetry.
- Redaction runs on every field before it is stored: bearer headers, provider key shapes and
  key=value credentials are stripped. Raw prompts and complete tool outputs are never recorded.
- Events die with the process by design; that is stated, not hidden.
- HONEST GAP: the ring is not yet called from `executeTool` or the chat path, so no events are
  produced at runtime. The component and its tests exist; the wiring does not. Recorded here so
  nobody reads this entry as "diagnostics are live".
- 14 tests.

---

### [2026-11-20 09:30 WAT] [TOOLS] P3 completion - fusion wired into real retrieval

- Closes the gap recorded at 08:30: `LexicalRanker` alone was not retrieval. `RetrievalFusion` now
  normalises the semantic hit count to 0..1, weights it (1.0) above the lexical score (0.45), and
  returns the reasons behind each order. Exact identifiers and phrases can lead; a weak substring
  match cannot outrank a strong semantic one.
- `semanticSearch` in AgentTools now ranks through the fusion. The term count is still computed and
  kept, and every matched file still reaches the caller - fusion reorders, it never filters.
- `FactRetrieval.rank` adds +10 for an exact phrase and +8 for an exact identifier in fact text.
  Scope, status and `belongsTo` filters run first, so the bonus can never lift a fact out of its
  scope or revive a superseded one. Provenance and confidence scoring are untouched.
- No second memory store, no second retrieval engine, no change to fact persistence.
- Tests: 14 fusion + 6 Facts & Memory retrieval (22 facts-package regression alongside). Fixture is
  small and labelled as such; this measures deterministic routing, not model quality.

---

### [2026-11-20 09:50 WAT] [TOOLS] P4 completion - diagnostics emit real events

- Closes the gap recorded at 08:55 ("no events are produced at runtime"). `CopilotDiag.trace()`
  now wraps the single execution gate: `AgentTools.executeTool` delegates to `executeToolInner`
  through it, so every call records TOOL_START and exactly one TOOL_END carrying outcome, elapsed
  ms and result size. A "FAILED" result records ok=false; a thrown exception is recorded then
  rethrown unchanged; the returned string is never altered.
- `ContextOffload.apply` records an OFFLOAD event with the real size and whether the write
  succeeded - including the failure case. A small result records nothing.
- `semanticSearch` records a RETRIEVAL event with candidate count and returned count.
- Every diag call is wrapped in runCatching, so a diagnostic fault can never change execution.
- Still NOT wired: approval-required / approved / denied / cancelled events, provider request and
  retry events, continuation events, and any UI surface for reading the ring. The ring is in
  memory only and dies with the process. These remain open and are recorded as such.
- Tests: 11 runtime tests that execute the real traced pathway and read the events back, plus the
  14 existing component tests.
- Full suite after this work: 3866 tests, 4 skipped, 0 failures.

---

### [2026-11-20 10:40 WAT] [TOOLS] P4 completion - persistence, approval and continuation

What is now real:

- Persistence (P4.4): `CopilotDiag.persistTo(file)` appends JSONL, `loadFrom(file)` reads it back
  with a 500-event / 3-day retention and skips malformed or torn lines. Ring raised 200 -> 500 so
  a reloaded history is not silently halved. 12 tests including a restart simulation, ordering,
  retention, expiry, corrupt line, torn final write, unwritable path and redaction-before-disk.
- Approval (P4.1, partial): `WritePolicy.decide` in ChatSession records APPROVAL_GRANTED (ALLOW),
  APPROVAL_REQUIRED (STAGE) and APPROVAL_DENIED (REFUSE) at the point the decision is made. The
  decision value is computed first and used unchanged.
- Continuation (P4.3, partial): `continueTurn` records CONTINUATION_SKIPPED with the state when the
  plan is not allowed, and CONTINUATION_STARTED with the finish reason when it is.
- Event taxonomy extended with the approval, continuation and provider kinds; 9 lifecycle tests
  cover distinctness, denial-not-grant, skipped-not-started, correlation and redaction.

What is NOT real, stated plainly:

- `persistTo`/`loadFrom` have no call site yet. Nothing invokes them at startup or shutdown, so
  diagnostics do NOT currently survive a restart in the app, even though the storage works and is
  tested. The acceptance criterion "diagnostics survive process restarts" is therefore NOT met.
- PROVIDER_REQUEST_START/SUCCESS/FAILURE exist as kinds only. No provider pathway emits them; the
  provider request layer was not instrumented.
- CONTINUATION_COMPLETED and CONTINUATION_FAILED are not emitted; only started/skipped are.
- APPROVAL_CANCELLED is not emitted; user cancellation in the approval sheet is not instrumented.
- MCP hard approval and general Agent permission settings were not separately instrumented or
  tested; the WritePolicy hook does not cover them.
- No diagnostic history UI exists.
- The ChatSession call sites are compile-verified only. No unit test drives them, so their runtime
  emission is unverified.

---

### [2026-11-20 11:20 WAT] [TOOLS] P4.4 wiring - diagnostics now survive a restart

- Closes the gap recorded at 10:40. `CopilotDiag.attach(file)` is called in
  `CodeSpaceApplication.onCreate` against `filesDir/diagnostics/copilot-events.jsonl`, restoring
  whatever the previous process left and pointing the sink at that file.
- `record()` flushes every 5 events; `flush()` writes on demand; `detach()` stops writing and
  leaves the file alone. `clear()` resets the write counters so a cleared ring cannot skip a save.
- A failed write or an unwritable path leaves diagnostics memory-only and never blocks startup:
  the Application call is wrapped, and every diag call site is already wrapped in runCatching.
- 8 wiring tests: restore after restart, ordering across a restart, flush-every-5, explicit flush,
  no sink, unattached recording, unwritable sink, and clear/detach isolation. 54 diagnostic tests
  total, 0 failures.
- Full suite was NOT re-run after this commit; the last green full run was 3887 tests, 4 skipped,
  0 failures at e1d60d3.

---

### [2026-11-20 12:05 WAT] [UI] P4.5 - diagnostic history screen

- New `ui/diag/DiagHistoryModel.kt` holds all the logic (filter by kind, failures-only, bounding,
  labels, clock time, summary, clear) so it is testable without Compose.
- New `ui/diag/DiagHistorySection.kt` renders it and is mounted in `SettingsScreen` directly under
  `ProvidersAndModelsSection`. It reads `CopilotDiag.recent()` - there is no second event list, so
  the screen shows exactly what the recorder stored and already redacted.
- Rows show time, kind label, ok/failed; tapping expands tool name, detail and session. Filters:
  All / Failures only / per-kind list. Clear asks for confirmation and states that project files
  are untouched. Empty state and no-match state are distinct.
- Bounded: `MAX_ROWS` 200 rows and a 320dp list, so a long history cannot exhaust a low-memory
  device. Compose LazyColumn with keys.
- 13 tests: empty state, newest-first ordering, kind filter, failures filter, bounding, labels for
  every kind, clock-time format, summary counts, redaction through the model, available kinds,
  outcome text, clear, and the integration test the campaign asked for - an event recorded, flushed,
  cleared (process death), re-attached (restart) and then visible through the model the UI renders.
- The screen itself is not instrumented by a Compose UI test; the logic and the persisted pathway
  are covered, rendering is compile-verified only.

---

### [2026-11-20 12:25 WAT] [PROVIDER] P4.3 - provider request instrumentation

- New `chat/diag/DiagTransport.kt`: a `ChatTransport` decorator wired in `ChatSession.buildEngine`,
  so every provider (Gemini, Anthropic, OpenAI-compatible) emits through one code path instead of
  per-adapter hooks that could double-record or disagree.
- Emits PROVIDER_REQUEST_START, then exactly one terminal event: SUCCESS (with elapsed ms),
  FAILURE (exception class + ms), or CANCELLED. Cancellation is rethrown as CancellationException
  and is never recorded as a failure or a success.
- Pure pass-through: chunks are emitted unchanged and in order, failures are rethrown as the same
  instance, streaming and cancellation semantics are untouched.
- Recorded metadata is provider id, model id, elapsed time and a short reason. Never recorded:
  URL, headers, Authorization values, payload, response body. Tests assert the URL, the bearer
  token and the prompt text never appear in any recorded event.
- 7 tests through the real ChatTransport contract: success ordering, chunk fidelity, failure
  rethrow identity, cancellation classification, one-start-one-terminal, header secrecy, payload
  secrecy. 74 diagnostic tests total, 0 failures.

Still NOT done in P4: retry scheduled / retry started / retry exhausted events, MCP hard-approval
events, APPROVAL_CANCELLED, and CONTINUATION_COMPLETED / FAILED / CANCELLED. P4 is therefore NOT
complete.

---

### [2026-11-20 12:45 WAT] [CONTINUATION] P4.3 - continuation terminal events

- New `agent/ContinuationDiag.kt` (pure, testable) and two call sites in `ChatSession`:
  the `EngineEvent.Completed` handler records CONTINUATION_COMPLETED with the real finish name
  after capturing whether the turn was a continuation, and the `EngineEvent.Failed` handler
  records CONTINUATION_FAILED with the error class before `endStream()` clears the flag.
- An ordinary turn emits nothing, so the log is not flooded and a continuation is never reported
  as completed merely because it started. A failed continuation cannot also appear as completed.
- CONTINUATION_CANCELLED added for user-stop/cancellation paths.
- 7 tests: completion, length-limited finish keeping its reason, failure not completion, failure
  vs cancellation distinctness, silent ordinary turn, one event per terminal call, and the
  mutual exclusion of failed and completed.

Still NOT done in P4: RETRY_SCHEDULED / RETRY_STARTED / RETRY_EXHAUSTED events, MCP hard-approval
events, APPROVAL_CANCELLED at the approval sheet, and EXECUTION_AUTHORIZED. The ChatSession call
sites for continuation are compile-verified; no ChatSession integration test drives them, so their
runtime emission is unverified. P4 is therefore still NOT complete.

---

### [2026-11-20 13:05 WAT] [RETRY] P4.3 - retry lifecycle events on the real paths

- RETRY_SCHEDULED / RETRY_STARTED / RETRY_EXHAUSTED added and wired to the two retry mechanisms
  that actually exist in ChatSession:
  * user retry (`retry()`) records RETRY_STARTED with the provider id before `sendCore`.
  * the opt-in key failover records RETRY_SCHEDULED when a next stored key is chosen, and
    RETRY_EXHAUSTED when the policy has no further key (guarded by `failoverAttempts > 0`, so a
    first failure with failover disabled emits nothing).
- No new retry system was introduced and no retry limit, backoff or cancellation behaviour was
  changed; these are the same decisions the code already made, now recorded.
- Provider id only: no key material, no slot names, no prompts, no URLs.
- 27 focused diagnostic tests pass; compile of the prod-debug variant clean.
- LIMITATION: the retry call sites are compile-verified. No ChatSession integration test drives
  them, so runtime emission of these three events is unverified. Failover only runs on Auth or
  OutOfCredits with opt-in enabled.

---

### [2026-11-20 13:20 WAT] [SECURITY] P8.5 - pattern-based redaction hardening

- `CopilotDiag.redact` gained shape-based families that a key=value rule alone missed: Google API
  keys (AIza...), AWS access key ids (AKIA...), JWTs (three dot-separated base64url segments),
  Basic auth blobs, and a wider assignment list (apikey, access_token, refresh_token,
  client_secret, key, sig) so a credential pasted into an error message or a URL query is caught.
- Fail-closed by design: a bare `key:` assignment is now redacted too. Over-redaction is
  acceptable; a leaked credential is not. Verified that ordinary prose ("keyboard shortcut",
  "tool write_file failed after 1200ms") survives unchanged.
- 10 new tests in RedactPatternsTest; 23 focused diagnostic tests pass.
- Applies before persistence and before display, because the UI reads the same recorded events.

---

### [2026-11-20 13:55 WAT] [APPROVAL] P4.3 - approval, MCP and write-policy lifecycle

- Kinds added: EXECUTION_AUTHORIZED, WRITE_POLICY_ALLOW, WRITE_POLICY_STAGE, WRITE_POLICY_REFUSE.
- `AgentFlowGate.awaitDecision` now records APPROVAL_REQUIRED (with "forced" or "ask") before the
  card, and `recordVerdict` maps the user's answer to APPROVAL_GRANTED + EXECUTION_AUTHORIZED,
  APPROVAL_DENIED, or APPROVAL_CANCELLED (timeout). A cancelled wait is recorded as a cancellation
  and rethrown, never as a grant. The no-card path records EXECUTION_AUTHORIZED with detail
  "policy", so a policy shortcut is never logged as a user decision.
- `WriteBoundary.proposalRefusal` records WRITE_POLICY_STAGE; `WriteBoundary.refusal` records
  WRITE_POLICY_REFUSE; `AgentTools.executeGated` records WRITE_POLICY_ALLOW when a writer tool ran
  without a refusal. Policy, approval requirement, user decision, authorization and outcome stay
  five separate stages.
- MCP invariant untouched and now asserted: `mcp_`, `use_connector` and `service_write` stay in
  `requiresForcedApproval`, so AUTO_ALL plus "Always allow" still asks. Diagnostics decide nothing.
- Continuation cancellation: the `CancellationException` path in the send job records
  CONTINUATION_CANCELLED when a continuation was in flight and clears the flag, so a stopped
  continuation can never later read as completed.
- Tests: 13 approval/policy tests (AgentFlowGate + WriteBoundary), 5 ChatSession retry integration
  tests driving `send`/`retry` with a fake transport. The forced-ask path is deliberately NOT
  driven in tests because the card waits ten minutes for an answer.

---

### [2026-11-20 14:20 WAT] [SECURITY] P8.3 + P8.6 - execution gate guard and archive boundary

- P8.3 architectural guard, `SingleExecutionGateGuardTest`: a source scan of the module asserts that
  `executeToolBody(`, `executeGated(` and `ToolDispatchGuard(` appear only in `AgentTools.kt`
  (excluding the class declaration). A second execution path now fails the build rather than
  silently skipping the plan gate, dispatch guard, idempotency, approval and diagnostics. It also
  asserts the gate still wraps itself in `CopilotDiag.trace`.
- P8.6 archive boundary, `ZipEngineBoundaryTest` (10 cases): absolute path, `..`, Windows drive
  path, nested archive (written as a file, never auto-extracted), per-entry size limit, entry-count
  limit with a partial report, malformed archive reported not thrown, destination symlink escape,
  legitimate extraction, and the format's own refusal of duplicate entry names.
- Existing `ZipEngine.extract` already had the right shape: canonical-root containment, a
  `passesThroughSymlink` walk, ratio and size limits, streaming. These tests pin it rather than
  replace it; no extraction behaviour was changed.
- Verified as already present, not rewritten: destination verification in
  `ArchiveDestinationVerifier` (refuses escaping entries, reports duplicates).

---

### [2026-11-20 14:40 WAT] [SEVEN] Project Seven reconciliation

`Stage711IntegrationTest.kt` restored (4 voice-independent cases) after `a015d0f` deleted it along
with Voice Mode. See AGENTS.md for the full record.

---

### [2026-11-20 14:55 WAT] [AUDIT] nine-scenario cross-project audit

See `docs/INTEGRATION-AUDIT-2026-11-20.md`. Classifications: 5 end-to-end (provider faked),
8 verified through the persisted file, 1/3/4/7/9 component-level, 2/6 partially integrated.

---

### [2026-11-20 15:10 WAT] [CI] campaign verification record

All campaign commits verified green on GitHub Actions, polled together after implementation:

| Commit | CI run | Result |
|---|---|---|
| `0b04edb` | 44726883394 (attempt 2) | success (attempt 1 failed on transient Hilt plugin resolution) |
| `4ce0bb2` | 44730373790 | success |
| `3ad349e` | 44731320828 | success |
| `27cc030` | 44733104513 | success |
| `8a1b56e` | 44733242616 | success |
| `2bc231e` | 44733338688 | success |
| `a828d90` | 44733358061 | success |

Local full suite at `a828d90`: 3,968 tests, 4 skipped, 0 failed.

### P4 status: INTEGRATED, with named gaps (not declared complete)

| Objective | State | Evidence |
|---|---|---|
| persistent storage | complete | `attach()` in `CodeSpaceApplication.onCreate`, restart tests |
| history UI | complete | `14fa5fa`, 13 tests, restart-visible |
| provider requests | complete | `4026967`, 7 transport tests |
| retry lifecycle | integrated | `4ce0bb2`; 5 ChatSession tests for user retry, failover branch untested |
| approval + MCP | integrated | `27cc030`, 13 tests; MCP hard approval asserted under AUTO_ALL |
| continuation terminal | integrated | COMPLETED/FAILED (`0b04edb`), CANCELLED (`27cc030`); call sites compile-verified |
| redaction | complete | `3ad349e`, 10 pattern tests, runs before persistence |

Named gaps, not silently dropped: the opt-in failover branch is not driven by a test; the forced
approval card cannot be driven without a ten-minute wait; no Compose UI test for the history screen;
nothing device-verified.

---

### [2026-11-20 15:45 WAT] [CRITICAL] Approval card was never published - every gated call would hang

- FOUND: `AgentFlowGate.awaitDecision` built a `CompletableDeferred` and awaited it, but never
  published a `PendingApproval`. `PendingApproval(` appeared only as a declaration and
  `pending.value` was only ever assigned `null`. Consequences: no approval card could appear,
  `approve()` / `reject()` always returned false, and every call that requires approval (MCP
  `mcp_*`, `use_connector`, `service_write`, and every non-auto tool under MANUAL) waited the full
  ten minutes and was then reported to the user as "no answer in 10 minutes".
- FIX: publish `PendingApproval(toolName, argsSummary, deferred, onAlwaysAllow, onTrust)` before
  the wait. The existing `finally { pending.value = null }` already cleared it, so no second change
  was needed. Policy, forced-tool rules and the timeout default (600_000 ms) are untouched.
- EVIDENCE: `ApprovalCardFlowTest` (6) now drives grant, decline, expiry, double-approve and the
  MCP-forced card through `approve()` / `reject()` with no long sleep; the expiry path uses a new
  injectable `timeoutMs` whose production default is unchanged. 31 approval tests pass.
- This was a runtime defect invisible to unit tests of the pure policy functions, and it is exactly
  the kind of thing that device testing would have caught first. It is NOT device-verified.
- P4.1 closed: `DiagFailoverIntegrationTest` (5) drives the opt-in key failover through the real
  `send` path with an injected slot pool and a fake 401 transport. It also pinned the real
  semantics: the pool holds ALTERNATIVE slots, so a one-slot pool fails over exactly once and then
  reports exhaustion.

---

### [2026-11-20 16:05 WAT] [AUDIT] integration audit and roadmap

See `docs/INTEGRATION-AUDIT-2026-11-20.md` and `docs/ROADMAP-NEXT-PHASE-2026-11-20.md`.
P4.3 remains open with a stated reason; duplicate reply is PARTIALLY ADDRESSED.

---

### [2026-11-20 16:35 WAT] [CI] final campaign CI record

| Commit | CI run | Result |
|---|---|---|
| `215c835` (approval card fix, P4.1/P4.2) | 44739749901 | success (attempt 1) |
| `b0bb689` (audit + roadmap docs) | 44739787514 | success (attempt 2) |

Local full suite at `b0bb689`: 3,979 tests, 4 skipped, 0 failed.

**Recurring infrastructure flake, recorded honestly.** The APK step failed twice with
`Plugin [id: 'com.google.dagger.hilt.android', version: '2.52'] was not found` - once on `0b04edb`
(code) and once on `b0bb689`, which changed only Markdown files. A documentation-only commit cannot
affect Gradle plugin resolution, so this is a runner-side fetch failure against Google Maven / the
plugin portal, not a repository defect. Both were resolved by re-running the failed job; no workflow,
signing or plugin version was changed. If it recurs, the next evidence to gather is whether the
runner can reach `dl.google.com` at build time.

---

### [2026-11-20 16:20 WAT] [P1] Integration Reliability & Security - duplicate replies at the runtime boundary

- Added `DuplicateReplyScenariosTest` (5), driving the real `ChatSession` with a real `DeliveryStore`
  on a temp directory. Covered: a different second question while the first is running (one answer,
  no second stream, and the replacement question is still answerable), closing the tab mid-answer
  and reopening (the abandoned tab gets nothing, the reopened one gets exactly one answer),
  cancel-then-retry (one answer), session restoration over the same conversation (no phantom
  answer, a new question answered once), and five rapid taps on one question (one wire attempt,
  one answer).
- Duplicate-reply status moves from PARTIALLY ADDRESSED to **verified for those five scenarios**.
  Still unproven and stated as such: two sessions in separate processes delivering at once, and a
  provider that emits two terminal events on one stream. Neither has a harness in this repo yet.
- Approval enforcement re-verified by `ApprovalCardFlowTest` (6) and `ApprovalLifecycleDiagTest`
  (13) against the `215c835` fix: the card is published before the wait, `approve()`/`reject()`
  resolve it, expiry is a cancellation, a second approve cannot double-grant, and `mcp_*` asks even
  with AUTO_ALL plus always-allow.
- Execution gate unchanged: `SingleExecutionGateGuardTest` still fails the build if any file outside
  `AgentTools.kt` reaches `executeToolBody(` / `executeGated(` / `ToolDispatchGuard(`.

---

### [2026-11-20 17:25 WAT] [PROGRAMME] eight-project status after the first pass

| # | Project | Status |
|---|---|---|
| 1 | Integration Reliability & Security | **implemented and verified for the scoped work** - approval card fix `215c835`, duplicate-reply runtime scenarios `3fbf399` |
| 2 | Research Improvements | not started |
| 3 | Documents & Media Intelligence | not started |
| 4 | Advanced Agent Capabilities | not started |
| 5 | Advanced Tool Intelligence | not started |
| 6 | Cross Provider Intelligence | not started |
| 7 | Long Context Management | not started |
| 8 | Copilot Experience Improvements | not started |

CI: `3fbf399` -> 44755439433 success. Local full suite: 3,984 tests, 4 skipped, 0 failed.

Why only project 1: this run's budget was spent on the two highest-value defects and their runtime
proof (the unpublished approval card and the duplicate-reply scenarios). The remaining seven were
deliberately not begun rather than started and left half-integrated, which the programme forbids.
Each is specified in `docs/ROADMAP-NEXT-PHASE-2026-11-20.md` with scope, acceptance criteria and
checkpoints, so the next run starts from a plan rather than a guess.

---

### [2026-11-20 18:10 WAT] [P2 P3 P5] research source integrity, selective extraction, discovery guard

**Project 2 (research) - source integrity.** `ResearchSourceIntegrityTest` (9) covers what may become
a citation: a sources block parses in order with stable ids, bare URLs are accepted, an answer with no
sources block invents nothing, only http/https is openable (javascript:, file:, data:, relative paths
refused), a control character in a URL makes it unusable, the same source twice collapses to one,
a blank title falls back to the domain and is capped at 120, an unopenable ledger entry never becomes
a citation, and order follows the research. Research itself was already present
(`ResearchPlanner`, `ResearchProgress`, `ResearchResults`, `ResearchHistory`, `ClaimReconciliation`,
`ContradictionScan`, `ResearchSources`, `ResearchCancel`); this closes the "sources are not
fabricated" criterion, which had no test.

**Project 3 (documents & media) - selective extraction.** `zip_extract` gains an optional `entries`
list. `ZipEngine.extract` takes `only: Set<String>?` and `ZipEngine.isSelected(name, only)` matches an
exact name or a directory prefix. Selection is applied BEFORE any path validation or write, so it can
never widen what an entry may touch. The tool reports "selected N requested entries", and when a
selection matches nothing it says so instead of claiming success.
Tests: `SelectiveExtractionTest` (6) - one file, a directory prefix, no selection, a traversal entry
named explicitly is still refused, `isSelected` boundaries, corrupt archive refused with a reason;
`ZipToolSelectionTest` (4) - the tool layer itself, including the "none of the requested entries"
answer and the outside-the-workspace refusal. Full extraction, listing, symlink handling, size and
ratio limits are untouched.

**Project 5 (tool intelligence) - discovery never executes.** `ToolDiscoveryNeverExecutesTest` (3) is a
source-level guard: the `tool_search` branch must not mention `executeToolBody(`, `executeGated(` or
`dispatchGuard.run`, and must stay a short delegation. Dynamic loading and lean modes are unchanged.

Not done in these three: research multi-step planning changes, an archive browser panel (tree view /
in-archive preview), tool sequencing and result-interpretation work. They remain specified in the
roadmap.

---

### [2026-11-20 18:45 WAT] [P4 P6 P7 P8] correction: these four were already implemented

The roadmap I wrote earlier listed projects 4, 6, 7 and 8 as "not started". Running their suites
shows that was wrong, and the correction matters more than the original claim. Evidence - a targeted
run at `8428d0a`, 230 tests, 0 skipped, 0 failed:

| Area | Test classes (count) |
|---|---|
| P4 planning | `ToolPlannerTest` (12), `ToolBatchPlanTest` (10) |
| P6 providers | `Stage51ProviderCapabilitiesTest` (11), `Stage52CrossProviderTest` (25), `Stage53SideEffectRecoveryTest` (13), `Stage53bErrorPathTest` (9), `Stage54bProducerTest` (17) |
| P7 sessions | `SessionLineageTest` (11), `SessionHandoffTest` (14), `Stage62HandoffSummaryTest` (3), `Stage63HandoffGuardTest` (4), `SessionIndexStoreTest` (19), `SessionIndexCodecTest` (15), `SessionListLogicTest` (18), `SessionMetaTest` (14), `SessionPinsTest` (7), `SessionModePersistenceTest` (8), `SessionDeletionTombstoneTest` (20) |
| P8 presentation | `ActivityGroupingTest`, `ChatTokensConsistencyTest`, `ChatDensityTest`, `Stage79ContrastTest`, `Stage71ScrollFollowTest`, `Stage71CopyTargetTest`, `Stage78ResearchPresentationTest`, `ThinkingTreeTest`, `MarkdownParserTest` (inside the full suite) |

So the real state of the eight projects is: **1, 2, 3, 5 closed with new work this campaign; 4, 6, 7, 8
already present and verified by existing tests.** P7's "Session N from <origin>" labels are
`SessionLineage.label`, asserted verbatim in `SessionLineageTest` lines 31/41/50. P6's capability
model is `chat/provider/ProviderCapabilities.kt` (`ModelLimits`, `ModelProfile`, `ProviderProfile`,
`ProviderCapability`, `verified`), which is exactly the declaration the roadmap asked for.

**What is genuinely still absent, stated plainly:**

1. **P3 archive browser panel** - listing and selective extraction exist as tools (`zip_list`,
   `zip_extract` with `entries`), but there is no tree view, no in-archive preview and no progress or
   cancel surface comparable to ZArchiver. This is UI work, and it is the largest real gap left.
2. **P2 research planning changes** - planner, progress, reconciliation and cancellation exist and
   are tested; the "better multi-step planning" item was not attempted.
3. **P8 accessibility** - contrast and touch targets are audited by test; no instrumented
   accessibility test exists, because there is no device or emulator.
4. **P4 planned/approved/executed distinction** - the gate records decisions (`ApprovalLifecycleDiag`)
   and the planner separates steps and verification needs; a single user-facing ledger that shows all
   six states per action does not exist.

I did not rebuild any of 4, 6, 7 or 8: they were already there, and rewriting tested components to
look busy would have been the worst possible outcome for this programme.

---

### [2026-11-20 19:30 WAT] [P4 P8 EXPLORER] action ledger wired, archive panel unnecessary, accessibility audit

**Explorer archive support verified - a separate archive browser panel is unnecessary.**
`ui/panes/ArchiveViewer.kt` already provides: `buildArchiveTree` (a real tree with `getOrCreateDir`,
sorting and expand/collapse state), `flatten` for the visible rows, per-entry `openEntry`, per-entry
extraction to Downloads with an overwrite confirmation, a 1 GB entry quota that aborts rather than
filling the device, `CircularProgressIndicator` while working, and a binary-info surface. Entry is
reached from `ExplorerPane` for `.zip/.apk/.jar/.aar` (plus rar/7z/tar/gz families via
`ArchiveEngine`). Security is unchanged: `ZipEngine.safeTarget`, `passesThroughSymlink`,
`unsafeReason` and the entry/size/ratio limits all still gate every write, covered by
`Stage8ArchiveSymlinkAndRedactionTest` and `Stage8ArchiveTest`.
Genuine gaps, recorded rather than built: no multi-entry selection in the viewer (the engine supports
it now through `only`), no cancel button during a long extraction, and no in-archive text preview for
text entries. None of these is the "archive browser panel" the roadmap asked for.

**P4 - the six-state action ledger is implemented, wired and tested.**
`agent/ActionLedger.kt` records PLANNED, APPROVED, EXECUTING, COMPLETED, FAILED and CANCELLED against
one stable id per action. Rules enforced in code, not in prose: `plan()` writes PLANNED before
execution and refuses a duplicate id, so concurrent callers cannot overwrite each other; `begin()` is
refused from PLANNED when the action requires approval, so an approval-gated action cannot start
without an APPROVED record; terminal states are final and a late, repeated or out-of-order event is
refused rather than coerced; `ran` is false for PLANNED and APPROVED, so a plan is never evidence of
execution; persistence is atomic, bounded to 200 actions, keeps the newest and drops the oldest
finished first; a corrupt file loads empty instead of throwing.
Wired at the authoritative gate: `AgentTools.executeTool` - the single path every tool call already
takes - plans, records approval on the authorized path only (`if (needsApproval) ledger.approve`),
begins, then completes or fails. The ledger stores a fixed failure phrase, never tool output, so no
result, path or credential can reach a persisted action record. The ledger cannot authorize anything:
`AgentFlowGate` remains the only gate and MCP approval is untouched.
Tests: `ActionLedgerTest` (16) - approval-gated begin refused, approve-then-execute, planned is not
executed, cancelled action cannot run from a stale callback, all six states, invalid transitions,
terminal finality, failure reason, duplicate plan, blank id, 40 concurrent actions, 8-thread race on
one id, restart restoration, corrupt file, bound. `ActionLedgerWiringTest` (3) - source guard that the
gate records all states, that approval is written from the gate, and that output is never stored.

**P2 - verified existing, nothing rebuilt.** Multi-step research already exists and is tested:
`ResearchPlannerTest`, `ResearchDecompositionTest`, `ResearchProgressTest`, `ResearchResultsTest`,
`ResearchHistoryTest`, `ResearchCancelTest`, `ContradictionScanTest`, `ResearchSourcesTest`,
`AcceptanceScenarioTest`. This campaign's P2 contribution is `ResearchSourceIntegrityTest` (9), which
closes "sources are not fabricated". No new planning code was written this round; claiming otherwise
would be false.

**P8 - accessibility audit, prepared and not executed.** Static audit at `34c209b`:
`ChatCards.kt` has 4 `contentDescription` uses, 5 semantics/stateDescription uses and 2 roles;
`CopyIconRow.kt` has 4 semantics uses and 2 roles; `ChatListRenderer.kt` and `ArchiveViewer.kt` have
none. The instrumented suite that would verify labels, click actions, focus order and UI-to-backend
state consistency is **prepared but not executed**: `androidTestImplementation` already declares
`androidx.test.ext:junit`, espresso-core, the Compose BOM and `ui-test-junit4`, but no emulator or
device exists in this environment, so no test source was added that could not be run and no
accessibility claim is made beyond the static counts above.

## 2026-11-29 - Chat panel faults reported from device video (CI 46185436700, 46210017962, 46221191509, 46222230849, 46229792232, 46235568805, 46236711991)

| Delivered | Commit / Run |
|---|---|
| One tree per conversation: `ThinkingTreeStore` refuses a blank project or conversation id instead of collapsing both to `_`, so two chats can no longer share a file or inherit each other's steps | 71656e7b / 46185436700 |
| The previous renderer's tree data is deleted once at startup behind a schema marker, recorded as `TREE_SCHEMA_PURGED`; trees written after it are untouched | 71656e7b / 46185436700 |
| The streaming indicator is cleared before the exactly-once claim, so a tool continuation that reuses the send's generation cannot leave it on; a tool round with no app context ends the turn | 71656e7b / 46185436700 |
| The grey bars were blank notes: `ModelCatalog.honestyNote` returned `""` for an unknown model and `select()` appends anything non-null. It returns null now, and `ChatRowGuard` refuses any note with no text | bf48242c / 46210017962 |
| The tool round catches its own failures, reports a visible row and finalises, instead of being swallowed by the SupervisorJob with the indicator still on | dac05161 / 46221191509 |
| The thinking section exists while the turn is in flight (VS Code's working part), and a reply that wrote a call but did not run it says so instead of ending in silence | 724beecc / 46222230849 |
| The indicator's truth is the attempt registry: a 700ms tick clears it only when nothing can still produce text, so a missed write self-heals and records `STREAMING_SELF_HEALED` | 90b6b3db / 46229792232 |
| A complete tool call is no longer discarded when a stream ends with `stop` or no finish reason. Only the `tool_calls` branch closed pending calls, so a Cloudflare-hosted model lost every call it made. Half-received calls, length cuts and provider errors still never execute | 3a8d54e2 / 46235568805 |
| A failed turn stays in the request history with a short marker where the answer should be, so "web search X" then "hey" no longer reaches the model as two user messages with nothing between them. Measured on the real engine before and after | f0746fdc / 46236711991 |

Evidence: engine 701 tests 0 failed, app 4,125 tests 4 skipped 0 failed, compile and dex clean, every listed CI run green. Not device-tested: no APK was built or installed.

### Correction, 2026-11-29: the tool fault is closed

The tool fault was reported open in 3a8a3eec on the strength of a probe that produced an empty reply. That probe was **wrong**: it fed the engine raw JSON chunks, but the engine parses SSE frames, so the parser saw nothing and the empty reply proved nothing about the native path.

Rewritten with SSE framing (`ToolsOfferedGatesCallsTest`, 2 tests, both green):
- with `toolsOffered = 1`, the native `tool_calls` stream reaches the reply as executable `<tool_call>` markup naming `web_search` with its arguments intact;
- with `toolsOffered = 0`, the same stream yields no call, which is the documented intent at `ChatEngineImpl:404`.

`ChatEngineImpl:404` renders a completed native call only when `config.toolsOffered > 0`, and `ChatSession` never set it, so it stayed at `0` while the schemas were on the wire. Every call the model made was dropped and the turn read as a plain answer. The wiring fix is in 3a8a3eec (`toolsOffered = nativeDeclarations.size`); this is its regression proof.

### 2026-11-29 - Tool discovery implemented, and the missing catalogue restored

| Delivered | Commit |
|---|---|
| `ToolCatalogue` restored as a VIEW over `ToolRegistry.exposed` and `ToolMetaIndex.metaFor`, with `entries`, `groups`, `search`, `describe` and `schema`. It was referenced by `ChatPanelScreen.kt:659` while no source defined it, so `:app:compileProdDebugKotlin` failed at HEAD and nothing could ship | this commit |
| Multi-word catalogue search fixed: "json query" now finds `json_query`. Matching the whole phrase as one substring left an unoffered tool undiscoverable, which the existing `DynamicToolLoadingIntegrationTest` had never been able to catch because it did not compile | this commit |
| `ToolDiscovery` protocol sent once per turn when tools are advertised: use what you already have (including what you loaded earlier this task), then `tool_search` by capability, then `load:[...]` and use it in the same turn, and never claim a capability is unavailable before searching | this commit |

Tests: `ToolCatalogueTest` 16, `DynamicToolLoadingIntegrationTest` 9, `ToolDiscoveryRuleTest` 3, all green. `:app:compileProdDebugKotlin` and dex clean.

### 2026-12-01 - Chat panel: the blocker, the tree, and what the prompt actually costs

| Delivered | Commit |
|---|---|
| `load:zip_list` / `load:["zip_list"]` written as a QUERY is parsed as a load (`ToolLoadRequest`), so the tool loads instead of being searched as text | 9ca8ef18 |
| A one-word confirmation ("yes", "ok", "do it") no longer replaces the pinned ask or wipes the action ledger | 9ca8ef18 |
| The target-drift warning is deleted. It fired on real work and told the model to stop; VS Code polices no target string, it narrows the offer (`toolFilter`, languageModelToolsService.ts:635-639) and gates execution (`confirmationMessages`, :453) | 122446fa |
| Every finished turn keeps its own thinking tree, anchored before that turn's reply; work notes are no longer drawn as separate grey boxes; ids come from the store, never from position | 9dd26c4d |
| Context panel gets VS Code's accessibility label (`aria-label` "Context window usage", chatContextUsageWidget.ts:187); its data was already at parity (reported usage as numerator, selected model as denominator, per-part prompt share) | this commit |

Measured prompt cost, per request, from a probe over the real builders:

| Mode | Instruction | Tool declarations | Fixed total |
|---|---|---|---|
| Agent | 7,505 chars (~1,876 tok) | 6,245 chars (~1,561 tok) | ~3,437 tok |
| Edit | 6,257 (~1,564) | 3,924 (~981) | ~2,545 tok |
| Ask | 3,605 (~901) | 2,181 (~545) | ~1,446 tok |

Tool DESCRIPTIONS (3,061 chars in Agent) cost more than the schemas (2,855). `promptBlock` (21,662 chars) is not sent on the native wire: the instruction uses `compactNames` there, and `Orientation.block()` and `RequestAnchor.block()` share no lines.

### 2026-12-01 - Token audit completed: history and workspace block measured

Both were measured with probes over the real builders (engine payload recorder, `WorkspaceContext.build`), then the probes were removed so the suite stays free of print-only tests.

**History, engine payload growth per turn** (messages only, no instruction):

| Turn | Payload | ~Tokens |
|---|---|---|
| 1 | 142 chars | 35 |
| 2 | 229 | 57 |
| 3 | 313 | 78 |
| 4 | 392 | 98 |
| 5 | 471 | 117 |
| 6 | 558 | 139 |
| 7, with one 4,000-char tool result | 4,569 | 1,142 |

Prose history costs about **20 tokens per turn** and compounds. A single 4KB tool result costs about **1,003 tokens** and stays in every later request. Tool output is the sink, not the conversation.

**Workspace block** (`WorkspaceContext.build`, cap `MAX_CHARS = 4000`):

| Shape | Chars | ~Tokens |
|---|---|---|
| Empty snapshot | 0 | 0 |
| 20-file project | 989 | 247 |
| 400-file project | 1,714 | 428 |
| With current file | 1,042 | 260 |
| Current file with 200 imports | 1,504 | 376 |

The block stays well under its 4,000-char cap in every realistic shape, so it is not the regression.

**Full per-request picture, Agent mode:** instruction ~1,876 tokens, tool declarations ~1,561, workspace block ~250-430, history ~20/turn plus ~1 token per 4 chars of retained tool output. Fixed overhead is ~3.7-3.9k tokens; growth comes from tool results.

### 2026-12-02 - Storage leak audit: nothing app-owned is published to shared storage any more

Owner report: preference XMLs, unplayable images and videos kept appearing in the file manager.

| Leak | Cause | Fix | Commit |
|---|---|---|---|
| app_prefs.xml, session_state.xml, workspace_prefs.xml, projects.xml, custom_endpoint.xml, notification_settings.xml, settings_migration.xml, terminal_session_store.xml, plus com.google.android.gms / com.google.firebase.auth prefs | `backupPrefs` copied every shared_prefs XML to `backupDir()/prefs-backup` on every launch, and `backupDir()` is public `/sdcard/CodespaceIDE` | Copies live in `filesDir/prefs-backup`; a legacy public copy is migrated once then deleted; `.nomedia` in the public folder | 5343c832 |
| Broken/unplayable .jpg/.png | `video_frames` and `image_convert` caught the write failure but kept the partial file | `MediaOutput.attempt` deletes the partial and returns the throwable | e62b3b0c |
| crash-context.log (project paths, file paths, tool names) | `ProjectContextLogger` resolved to `/sdcard/CodespaceIDE/logs` | Resolves to the app-specific external folder; context is passed through every call site | this commit |
| Downloaded model files | `ModelHome.publicDir()` created `/sdcard/CodespaceIDE/models` with no marker | `.nomedia` in the folder | this commit |

Deliberately NOT changed: browser downloads to `DIRECTORY_DOWNLOADS` and the terminal/explorer exports, because those are files the owner explicitly asked for and expects in a shared location.

Tests: PrefsBackupLocationTest (5), MediaOutputTest (3).

### 2026-12-03 - The context window panel moves again

Owner report: "it seems like mine doesn't move at all".

The engine filed every measurement under `sessionId`, which the app fills with the PROJECT id, while
the panel reads `latestFor(activeId)`, which is the CONVERSATION id. The two never matched, so the
lookup always returned null and the meter sat at zero no matter how much was sent.

`EngineConfig.meterKey` now carries the key explicitly, `ContextMeter.keyFor` resolves it (blank
falls back to the old session key), and `ChatSession` passes `meterKey = conversationId`. Tests pin
the resolution and guard the wiring line so a refactor cannot silently restore the defect.

Not fixed by this: the denominator still comes from the payload budget rather than the model's real
window when the catalogue has no row for the selected model. That is recorded as a follow-up.

### 2026-12-03 - Stage A, part 1: the checkpoint record

Owner decision: checkpoints should exist AND be visible in the thinking tree.

Added `chat/checkpoint/Checkpoint.kt`: a structured record (goal, state, progress, next steps,
decisions, blockers) with an append-only log per conversation, capped at 40 entries, tolerant of a
corrupt line, and a `digest()` line for the prompt index.

Deliberately no model call: Base44 writes checkpoints with a model, which a phone cannot afford per
turn and which can drop the detail that matters.

Tests: CheckpointTest (8) - round-trip of every field, text separators cannot forge structure,
corrupt line skipped, append order and latest, empty never written, log bounded at 40, digest
carries goal/next/blocked, conversations do not share a log.

Not yet wired: turn-end writing, tree node, recall tool and the instruction. Those are parts 2-4.


### 2026-12-03 - Tool gap audit: the gap was history, and it is closed

Owner request: "close all the tool gaps". Audited the registry first instead of assuming the list.
Of the nine gaps named, seven were already implemented: connectors (connect_service, list_connectors,
request_connector, use_connector, service_read/write), scheduling (schedule_task, create_and_run_task,
run_task, job_status, list_tasks, cancel_task), sub-agents (execution_subagent, search_subagent),
publishing (upload_file), skills (create_skill, read_skill, list_skills), web (web_search, web_fetch)
and memory (memory_search, read_memory, save_memory, delete_memory).

The one real hole was conversation history: every transcript is saved to disk and nothing could
search them. Added `search_history` (ToolRegistry + AgentTools dispatch + `chat/history/HistorySearch.kt`),
case-insensitive, newest first, capped at 20 hits, reading up to the last 50 conversations for the
project. It is a READ tool, so Ask mode may use it.

Guards updated rather than weakened: readOnlyWave now lists it, the registry count is 130, the
argument map declares query required and limit optional, and BUILTIN_TOOL_NAMES includes it so the
"advertised but not executable" guard passes.

Not closable from inside the app, and left alone: media generation, audio transcription and public
link publishing all need a third-party API key or a server endpoint; browser automation needs a
WebView driver. None were faked.

Tests: HistorySearchTest (11), ToolRegistryTest (18), ToolSchemaIntegrityTest (7).


### 2026-12-03 - Each mode may admit more than one request-specific tool

Owner decision: Ask 3, Edit 6, Agent 6. The targets sat exactly one above each core set
(ASK 9/10, EDIT 15/16, AGENT 24/25), so relevance could admit at most ONE tool per turn and a
request needing two had to spend a `tool_search` round. Limitation L23 is now closed.

| Mode | Core | Target before | Target now | Extra slots |
|---|---|---|---|---|
| Ask | 9 | 10 | 12 | 3 |
| Edit | 15 | 16 | 21 | 6 |
| Agent | 24 | 25 | 30 | 6 |

`ToolMetaIndex.target` is the single source; the offer still never exceeds it, and eviction of a
core tool is still forbidden. New guard: `ToolOfferAllowanceTest` asserts the three targets, that
Ask admits at least two request-specific tools in one turn, and that no mode exceeds its target.


### 2026-12-03 - Stage A parts 2 and 4: checkpoints are written and recallable

`ChatSession.writeTurnCheckpoint` appends one structured checkpoint when a turn finishes (completed
or failed). It records only what the turn actually did: the goal is the user's own words, the state
is the engine's outcome and finish reason, blockers carry the engine's verdict on failure. Judgement
fields (next steps, decisions) stay empty rather than being guessed, and `CheckpointStore` refuses
an empty record.

`recall_context` reads them back, newest first across conversations (`CheckpointStore.loadAll`).
A blank query returns the newest; a query filters on goal, state, progress and blockers. Per the
owner's standing rule, the tool is also NAMED in `ToolDiscovery.RULE` step 5, because a recall
mechanism the model is never told about counts as unimplemented.

Part 3 (the checkpoint node inside each turn's thinking tree) is still to come.


### 2026-12-03 - Stage A part 3: the checkpoint is visible in the turn's tree

`ChatRowModel.Checkpoint` is a new row kind. `ChatSession.writeTurnCheckpoint` appends it after the
record is written, so the turn that closed shows a `Checkpoint .` line with the goal and any blocker
under it, inside that turn's tree.

Two rules kept: a checkpoint is never written to the transcript (`ChatTranscript` skips it), so it can
never be replayed as something the model said; and only recorded fields are shown, with the judgement
fields left empty rather than invented.

Stage A is now complete: record (c417ec16), write at turn end plus `recall_context` and its
instruction (e06083cd), and this node.


### 2026-12-03 - Stage C part 1: a repeated statement strengthens the auto-saved suggestion

Auto-save was already wired (`ChatSession` -> `MemoryExtraction.capture` -> `ReviewQueue`), but a
repeat was only counted as a duplicate and thrown away. `ReviewCandidate.mentions` now records how
many times a statement has been seen: a duplicate increments the existing row instead of adding a
second one, and the count is persisted (written only when above 1, read back with a default of 1, so
existing queue files stay valid).

Why it matters: a preference stated three times is stronger evidence than one stated once, and the
reviewer should see that instead of three identical rows.

Tests: ReviewQueueTest, 3 new cases (repeat raises the count to 3 with one row, the count survives a
reload, a single mention stays 1). Whole facts package: 233 tests, 0 failures.


### 2026-12-03 - Stage C part 2: the anti-duplicate retry rule is in the prompt

`ToolDiscovery.RULE` step 6 now tells the model to check whether a failed or timed-out tool already
succeeded before retrying, because a write, push or send may have landed even when the reply was
lost. Test: `ToolDiscoveryRuleTest` asserts both sentences are present, so removing the rule fails
the build.


### 2026-12-03 - The two memory capabilities VN Code lacked

**`search_conversation`** searches THIS conversation's saved transcript, including turns that have
left the visible window. It reads the conversation id from `MemoryScopeState.activeSessionId`, the
same source `memory_search` uses, so both tools agree about which chat is open. Blank query returns
nothing rather than everything.

**`update_identity`** writes one bounded identity section (`user` or `copilot`, 1,200 characters
each) that `IdentityStore.block` injects into every later prompt through the existing `blocks`
channel, so a standing instruction stops depending on the model remembering it. Blank content
clears a section. It is an EDIT/AGENT tool, never Ask: Ask stays read-only.

Tests: IdentityStoreTest (7), ToolRegistryTest (18), ToolSchemaIntegrityTest (7).


### 2026-12-03 - Stage B: the deterministic splice, named and bounded

`HistoryBudget` now states the window and the floor instead of leaving them implied:

- `WINDOW_MESSAGES = 10` names Base44's fixed 10-message cut, so the trigger is one constant rather
  than a number hidden in a mode table. Counting messages is predictable and costs no model call.
- `MIN_TURN_GROUPS = 1` names the floor the engine already guaranteed: the newest turn survives even
  when it alone exceeds the budget.
- `trimAtLineBoundary` cuts on a real newline whenever the text has one, so a shortened message reads
  as truncated instead of corrupted.

A first attempt used a two-turn floor and trimmed inside `fit`. Both broke tested invariants:
`theNewestMessageIsNeverDroppedForSize` requires the newest message to survive whole, and
`aDroppedQuestionTakesItsAnswerWithIt` requires a question and its answer to be dropped together. The
floor went back to one turn, and trimming stayed a helper callers opt into rather than something
`fit` does silently.

Tests: HistorySpliceTest (7) plus the existing HistoryFitTest (5). Whole engine suite: 715 tests,
0 failures.


### 2026-12-03 - The checkpoint caveat, and the deterministic splice

**The caveat is gone.** A checkpoint used to reach the model only if it chose to call
`recall_context`, which is the same failure mode as the `tool_search` gap: the mechanism existed and
nothing put it in front of the model. `ChatSession.buildInstruction` now injects the newest
checkpoint digest as a `WHERE THIS WORK STANDS` block on every send, through the same `blocks`
channel as identity, so no new assembly path was created.

**`recall_context` was reading the wrong scope.** It called `CheckpointStore.loadAll`, which returns
every conversation's checkpoints, so "what were we doing" could answer with another chat's work. It
now reads this conversation first and only falls back to the cross-chat log when this chat has none,
saying which scope answered.

**The splice trigger.** `ContextSplice` applies a fixed 10-message window before the character
budget, so a turn leaves the prompt at a predictable point rather than only when the budget runs out.
Turns are never split, the window never opens on an orphaned answer, and the newest message always
survives. What leaves is still summarised by the existing ledger, so the trigger changed, not the
retention.

**Two real bugs surfaced while wiring it**, both in the opening-turn swap:

1. The swap took `rawWindow.first()`, which is the SUMMARY head whenever one rides along. Once the
   summary grew past the opening turn's length, the summary was swapped out and the model lost the
   context the head existed to carry. The head is now marked synthetic and never swappable.
2. When only one turn survived the budget, the swap target was that turn's user message, so the
   question just asked was replaced by the opening instruction. `LearnedLimitTest` caught it; the
   newest message can no longer be the swap target.

Tests: `ContextSpliceTest` (7), `HistorySpliceTest` (7), whole engine suite 722 tests, 0 failures.


### 2026-12-03 - Approval cards carry a written sentence

`PendingChange` gained a `summary`, built at stage time by `describeChange`, so the review card says
what will happen instead of only that something will. It reads "Create app/src/Main.kt with 42 lines
(1 KB)", "Edit app/src/Main.kt: 40 to 44 lines, 4 added", "2 lines replaced in place", or, when the
staged content equals the base, "nothing would change". Paths are shown relative to the project; a
path outside it falls back to the file name. The sentence is derived from the two contents the store
already holds, so it cannot disagree with what Apply writes.

Tests: `ApprovalSentenceTest` (7).


### 2026-12-03 - MCP presets: the filesystem and git servers without the flag order

VN Code already ran external stdio MCP servers; what it lacked was any way to add a working one
without knowing the npm package, the flag order and which folder to pass. `McpPresets` holds the
published entry points (`@modelcontextprotocol/server-filesystem`, `@modelcontextprotocol/server-git`),
builds the command from the open project root, strips a trailing slash, and names the runtime the
server needs. The MCP panel gained a `Filesystem` button that adds the preset through the existing
`addServerChecked`, so a failure is reported in the status line rather than swallowed.

Nothing installs anything: a preset whose runtime is missing is reported as missing, and the existing
missing-runtime banner still explains how to install it.

Tests: `McpPresetsTest` (6).


### 2026-12-03 - Per-turn tree collapse, and the query is tokenised once

**Tree collapse.** Every turn's thinking tree shared ONE persisted open flag, keyed by conversation
and `ROOT_TURN`, so opening one turn opened them all and a long chat could never be tidied. The tree
row now carries the turn id it belongs to (`ChatRowModel.Thinking.turnKey`, stamped by
`ThinkingPlacement.apply` from the section's own steps), and the section keys its state on that id.
A finished turn opens CLOSED; the running turn opens so the work is visible while it happens; a tap
is remembered per turn and wins from then on. A tree with no turn id keeps the old shared key rather
than colliding with a real one.

**Query tokenisation.** `ToolCatalogue.search` already matched on words, but it split the query
inside `matches`, which runs once per entry, and rebuilt the lowercased haystack for every entry on
every search. Both now happen once per search, and the haystack is cached per tool name and title.
`tokensOf` and `haystack` are internal so the behaviour is pinned by tests. This is a micro
optimisation: search measured 87-199us before, and `ToolCatalogue.search` has no per-keystroke
caller, so nothing user-visible changes.

Tests: `ThinkingPlacementTest` (9), `ToolCatalogueTest` (20).


### 2026-12-04 - Sub-agents: invocable, stoppable, still capped by the mode

Two things were already there and unreachable, which is the same as absent:

1. `delegate` was dispatched in `AgentTools` but never registered in `ToolRegistry`, so no model could
   ever call it. It is now a real spec, EDIT and AGENT only, with the step shape the executor reads.
2. `DelegationScheduler` had a CANCELLED state and a `cancel` function with **no caller at all**, so a
   delegated batch could not be stopped by anyone.

`DelegationCancel` is the cooperative flag: `RuntimeBridge.delegate` sets it at the start, checks it
between steps, and cancels the board with the reason when it is set; a `finally` clears it however the
batch ends. Cooperative on purpose: a step already inside `execute` finishes, because killing a write
half-way is worse than finishing it. `stop_subagents` is the caller, and it says plainly when nothing
was running.

Permissions are unchanged: the batch still runs inside `ToolRegistry.exposedNames(mode)`, so a
sub-agent can never reach a tool the mode does not expose, whatever it asks for.

Tests: `DelegationCancelTest` (4), `ToolRegistryTest` (18), `ToolSchemaIntegrityTest` (7).


### 2026-12-04 - GitHub: CI runs through the token that already existed

GitHub sign-in was never missing: `SecureTokenStore.githubToken` holds the device-flow OAuth token,
and git push, the Source Control panel and `github_repo` all read it. What was missing was any view of
CI through it, so the agent had to ask the owner to check a run by hand.

`github_repo` now accepts `what=ci` (alias `runs`), reading `/repos/<owner>/<name>/actions/runs` over
the same REST path as the other reads, and `GitHubRepoSupport.renderRuns` renders name, short sha,
branch, verdict and run id. A run that has not finished shows its status (`in_progress`) rather than a
verdict it does not have; an empty list and a non-run response are named differently, so "no runs" is
never confused with "not a run list".

Tests: `GitHubRunsRenderTest` (4).


### 2026-12-04 - Red CI corrected: the delegate arm was in the wrong dispatcher

`abb9ad0b` and `22df0a17` went red on two guards, both correctly.

**`Stage83ExecutionGateTest`**: `delegate` was registered as a tool but its only dispatch arm was
`"delegate" -> delegateOnce(...)` inside `task_plan`'s inner `when (action)`, not in the gate's tool
dispatcher. So the registry advertised a tool with no arm, which is exactly the "listed but
unreachable" regression the scan exists to catch. The gate now has its own arm; a standalone call has
no plan to validate a step against, so the plan is null and only the mode's tool set applies.

**`ToolDocBudgetTest`**: the catalogue passed its 22,500 tripwire at 22,757 once two tools were added.
Both descriptions were trimmed first (17 chars), then the tripwire was raised to 23,500 with the
measured value recorded, following the two raises already documented in that test. The catalogue is
documentation and the `/tools` view and is never sent; the prompt budget is unchanged.


### 2026-12-04 - The meter denominator stops confirming itself

`ContextWindowPanel` borrowed the last report's window when the catalogue had no row for the model,
which is circular: that report had been measured against the same borrowed number, so a wrong window
kept validating itself. `ContextMeter.denominator` now answers in order of confidence - a catalogue
window, then a real measurement flagged `assumed`, then the documented `ASSUMED_WINDOW` of 8,192,
also flagged. The panel says "window assumed" when the number was not known, so the reading is never
presented as measured when it is not.

Tests: `ContextDenominatorTest` (4).


### 2026-12-04 - Tool-output archive and per-session log

**Archive.** One 4KB tool result costs about 1,003 tokens in every later request, which is the real
growth in this panel. `ToolOutputArchive` writes a result over 4,000 chars to
`files/tool-output/<session>/` and puts a digest line in its place: the first 1,500 chars inline plus
`[archived: N chars from <tool>, id=<id>. Read more with recall_output(id="...")]`. `recall_output`
pages the rest back, so nothing is destroyed and the command is never re-run to see its output again.
Applied at the single gate every tool result passes through, and only when a session id is known, so
an unowned call behaves exactly as before. Failures are never archived: they are short and needed
whole. `recall_output`, `recall_context` and `session_log` are exempt, because archiving a pointer is
a loop.

**Session log.** `SessionLogStore` keeps one bounded line per exchange (400 max) under
`files/session-log/<project>/<session>.log`: the user's words, the outcome, and the NAMES of the tools
that ran - never their output, which would double the cost this work exists to remove. It is written
beside the checkpoint at turn end. `session_log` lists this project's sessions or reads one page by
page, newest page first.

Tests: `ToolOutputArchiveTest` (7), `SessionLogStoreTest` (6), plus the registry guards at 137 tools.


### 2026-12-04 - Per-section budgets, the last roadmap item

One cap answers "is the window full". It cannot answer "which part filled it", and it lets a single
runaway section starve the others: a 20KB tool result can push out the instructions that say what the
model may do. `SectionBudget` allocates the window up front - instructions 20%, tools 25%, history
40%, tool results 10%, reserved 5% - with rounding drift given to `reserved` so no measured section is
quietly handed extra room.

The allocation is advisory by design. A section over its share is named, never truncated: dropping the
instructions or the newest message to satisfy an allocation would be worse than being over. The
context panel's existing rows gain only a "· over share" marker when a part has outgrown its own
share; the rows, their order and their numbers are unchanged. `overShareLine` produces the same
verdict for a log or a report.

Tests: `SectionBudgetTest` (7).


### 2026-12-04 - The two audit deliverables

`docs/CONTEXT-PANEL-AUDIT.md`: VS Code's context widget read from the vendored source with file:line
citations, compared against `ContextWindowPanel.kt`. Five differences found, three worth closing - the
reserve band (`outputBufferPercentage` from the selected model's max output, drawn as a second segment
with a "Reserved for response" legend), the "Quality may decline as limit nears" line, and the 0.1%
floor with one decimal on the per-part rows. Session cost has no source in this app and is not a gap.

`docs/TOOL-DESCRIPTORS.md`: every `ToolSpec` parsed and measured. 125 of 137 names are literal specs;
average description 153 chars; 8 say when to use it; 35 state what it returns; 302 arguments declared
and 2 described; 114 tools explain none of their arguments; `run_vscode_command` has an empty
description. Two earlier measurements in that document were wrong and are recorded as corrected rather
than quietly dropped. The ported instruction list names four rules verified absent from the three
files that compose the instruction, three verified present (so not ported), and two marked UNVERIFIED.

Neither document changed code. Both are audits, and both say so.


### 2026-12-04 - `run_vscode_command` removed; the live tool is `run_vncode_command`

Owner request: change the near-empty `run_vscode_command` to `run_vncode_command`. Inspection first,
because the request assumed one tool and there were two:

- `run_vncode_command` already existed as the LIVE tool (save, saveAll, format, find, goToLine), with
  a 78-char description and three arguments that were typed and unexplained.
- `run_vscode_command` was a HIDDEN parity stub (`modes = NONE`, empty description, empty schema)
  whose own hiddenReason said "VS Code internal command ids have no mobile equivalent. The real
  actions here are separate tools".

So renaming the stub would have collided with the live tool. The stub is deleted, which is what the
request actually needs: no VS Code-named twin is left, and the tool that runs commands is
`run_vncode_command`. Its description now says when to use it, what not to use instead, and what it
returns; `query` and `line` now carry descriptions, and `command` says that an unlisted id is refused.

Registry 137 -> 136 names. Effect index no longer lists the removed name. Four test references updated
(`DynamicToolsTest`, `ToolRegistryTest` hidden list and leak list and count, `VncodeCommandsTest`).

**Correction to `docs/TOOL-DESCRIPTORS.md`**: it named `run_vscode_command` as the worst offender. That
was wrong twice - the tool is hidden, so no model ever saw its empty description, and the VN Code
equivalent already existed. The genuinely weak ACTIVE descriptions are `delete_skill` (29 chars),
`cancel_task` (32), `delete_entity` (42) and `test_failure` (45).


### 2026-12-04 - Four instruction rules ported, and the full comparison written

`docs/INSTRUCTION-COMPARISON.md` enumerates my own instruction as 63 rules across seven groups, quotes
VN Code's instruction verbatim from source, and compares them by theme. The finding is structural: mine
is a behavioural constitution, VN Code's is three mode sentences plus one constraint line plus an
orientation block and the request anchor.

Four rules were verified absent from all three instruction files and are now carried by every mode
(`ChatModePrompts.PORTED_RULES`, before the constraints so the constraints stay last):

1. Never ask the user to repeat something already said; call `recall_context` or `search_conversation`.
2. Never claim a result a tool did not confirm; say what the tool returned.
3. When a call fails, report what it said and what you will try instead; never silently retry or stop.
4. Lead with the result, then only the detail needed; do not restate the request.

Two rules were deliberately NOT ported because VN Code already implements them better than a sentence
would: orientation (its block names the environment) and request anchoring (it is code, not prose).
Rules 45-51 of my set are platform-safety rules for an agent holding credentials and contacting people;
copying them into this copilot would add text without adding protection.

Tests: `PortedRulesTest` (6), including a tripwire that the ported block stays under 700 chars because
every character is charged to every send.


### 2026-12-04 - The context-panel audit corrected, and its one real gap fixed

The audit claimed three gaps that were already implemented: the reserve band (`ContextWindowPanel.kt:207-232`),
its "Reserved for response" legend (`:234`), and the quality warning line (`:146-152`). It also implied
the per-part share lacked a decimal when `tenthsLabel` has always produced one. The cause is recorded
in the document: the VS Code source was compared against a memory of the panel instead of the panel's
own bar and section code.

One finding survived: VS Code hides a prompt part under 0.05% of the window, and this panel listed
every non-zero part. `visibleSections` now applies that floor as a pure, tested helper. Rows, order,
numbers and layout are unchanged.

Tests: `ContextRowFloorTest` (5).


### 2026-12-04 - Red CI corrected: the limit scenario was pinned to a stale system size

`36e9562`, `2ef1ba1` and `4c149ec4` all went red on one test:
`FakeLimitEndToEndTest.aTwentyTurnAgentSessionNeverLoops`, which asserts the account's wall fires at
least once in a twenty-turn burst and never more than four times.

Cause: the test pinned the fake account's allowance at 24,000 chars while deriving the request budget
from the measured system prompt. The Agent system prompt is now 24,293 chars, so the system alone was
over the pinned allowance, the engine trimmed itself to fit, no wall was ever reported, and `cards`
was 0 against an expected 1..4. The failure had nothing to do with looping, which is what the test
exists to catch.

Fix: the allowance is now `maxOf(24_000, system + 8_000)` and the send is still 1,500 over it, so the
wall is deterministic and no longer moves when a tool is added or a rule is ported. Measured after the
fix: 20 transport calls, 2 cards, system 24,293 chars per send - inside the 1..4 bound and no retry
storm.

Worth recording as a cost fact rather than a test detail: the Agent system prompt alone is 24,293
chars, about 6,073 tokens, charged on every send.


### 2026-12-04 - The four weak descriptions rewritten, with their arguments

Each was read from its executor first, so the description states what the code actually does:

- `delete_skill` (29 -> 175 chars): names it as permanent with no undo, and says it returns
  "Deleted skill <name>" or that no skill has that name. `name` now says it is the exact name
  `list_skills` showed.
- `cancel_task` (32 -> 205): a cancel REMOVES the task rather than pausing it, which the old text did
  not distinguish. `name` says it is the exact name `list_tasks` showed.
- `delete_entity` (42 -> 232): the filter is exact-match per key with no partial or wildcard matching,
  and the call returns how many records went. That is the part a model gets wrong and deletes more
  than it meant to.
- `test_failure` (45 -> 210): says where the data comes from, what it returns, and that "no run
  recorded" is said plainly rather than looking like a pass.

Catalogue size after: 23,379 chars, 121 under the 23,500 tripwire. That headroom is now the binding
constraint on description work: the next batch must either trim elsewhere or raise the tripwire
deliberately. Recorded here so the next session does not discover it by going red.


### 2026-12-04 - The highest-risk arguments described, and the tripwire raised deliberately

`docs/ARGUMENT-DESCRIPTIONS.md` recommended targeted descriptions over blanket coverage, on the
arguments where a wrong value costs a round trip. Four tools got them:

- `write_file`: `content` is the ENTIRE new file and replaces rather than appends; `path` says missing
  parent folders are created.
- `replace_string_in_file`: `old_string` must match exactly one place unless `replace_all`; empty
  `new_string` deletes the match; `replace_all` is the escape hatch.
- `git_commit_push`: `message` is written by the model, not generated from the diff; `repo_dir`
  defaults to the open project.
- `run_command`: the command runs in the Ubuntu session, not the Android host; `workdir` is a
  guest-side path.

Catalogue 23,379 -> 23,843 chars, past the 23,500 tripwire, so it was raised to 25,000 with the
measurement recorded in the test - the deliberate raise the previous entry said this batch would need.
The PROMPT budget is asserted separately and is what the provider receives: measured 9,558 chars for
Agent after this change, against the 12,500 cap, so the growth that reaches a request is bounded by the
tools the lean offer actually includes.

Measured cost of the descriptions that DO reach a send: +907 chars on the Agent prompt (8,651 ->
9,558), about +10.5%, for four tools. That is the targeted trade the report argued for, not the +27%
blanket figure.


### 2026-12-04 - Six more mutating tools described; the per-send cost is zero for these

Second batch of targeted argument descriptions, each read from its executor first:

- `delete_memory`: `key` is the exact key `read_memory` showed, and deleting is permanent.
- `move_path`: both paths project-relative, and `overwrite` defaults to false, so an existing
  destination is refused rather than replaced.
- `schedule_task`: `cron` is five fields with a worked example, `command` runs in the project open at
  schedule time (not wherever the user is later), and `name` is what `cancel_task` takes.
- `create_entity` / `update_entity`: `data` is a JSON object AS A STRING, which is the shape a model
  gets wrong first; `update_entity.filter` carries the same exact-match rule `delete_entity` does.
- `apply_patch`: a unified diff with @@ hunks, and a patch with no hunk is refused with nothing
  written.

Measured: catalogue 23,843 -> 24,482 chars, Agent prompt unchanged at 9,558. That second number is
the interesting one: none of these six tools is in the Agent lean offer, so their descriptions cost
nothing per send and only the catalogue grew. The targeted approach is paying for itself in exactly
the way the report predicted.

Headroom under the 25,000 tripwire is now 518 chars, about four more arguments. The next batch must
either trim an over-long description or raise the tripwire deliberately again.


### 2026-12-04 - Connector tools described, and the tripwire did its job

Third batch: `use_connector`, `service_write` and `service_read`. The three questions a model gets
wrong there are which id to pass (it must come from `list_connectors`), that `endpoint` is a provider
API path and not a project file path, and that `operation` is a NAME from the service's catalogue
rather than free text.

The first attempt took the catalogue to 25,248 chars and the 25,000 tripwire failed the build. That is
the tripwire working as designed, so the descriptions were compacted rather than the limit raised a
second time in one session: catalogue now 24,937, Agent prompt unchanged at 9,558, because none of the
three is in the Agent lean offer.

Headroom is 63 chars. The next batch must trim an existing description first - the limit is now a real
constraint rather than a formality, which is what it is for.


### 2026-12-04 - Every bare argument enumerated from the registry, not from memory

`docs/ARGUMENTS-TODO.md` was generated by parsing all 136 `ToolSpec` schemas and checking each property
for a `description`. The parse, not a recollection:

- 136 tools in the registry; 26 have every argument described; 104 have at least one bare argument.
- 273 arguments in total, 233 with no description.
- 6 specs carry no schema and `modes = NONE`, so no model ever sees them: `runSubagent`,
  `search_subagent`, `execution_subagent`, `vscode_get_terminal_confirmation`,
  `resolve_memory_file_uri`, `get_vscode_api`. The three subagent stubs are the ones the earlier
  sub-agent request ran into: the live tool is `delegate`, these are dead parity entries.

The document lists every tool with its exact argument names, types and whether each is required, so the
remaining work is a checklist rather than a search.


### 2026-12-04 - The 233 bare arguments sorted by how hard they are to guess

`docs/ARGUMENTS-BY-DIFFICULTY.md` is the same enumeration as `docs/ARGUMENTS-TODO.md`, bucketed so the
work can be picked rather than taken whole:

- Easy 152 arguments, including 40 that are just `path`. The name states the thing and a wrong value
  shows up in the result immediately.
- Medium 45: the accepted form is a choice (regex vs glob, exact version vs range, which session, a
  boolean whose default changes behaviour). A guess costs one retry.
- Hard 36 across 31 tools: the value comes from another tool, is a closed set whose members change
  behaviour, decides which records or files are touched, must be a JSON string, or has a default that
  does the opposite of the name.

Difficulty is assigned by argument name, not per row, because 101 distinct names cover all 233 rows and
the same name means the same thing wherever it appears. The mapping is explicit in the generator, and it
asserts that every one of the 101 names is classified and that no name sits in two buckets, so a row
cannot silently fall through.

48 tools are entirely easy, 25 have a medium argument, 31 have at least one hard argument. The suggested
order is the 36 hard arguments first, then medium only for tools actually offered in the mode in use,
then easy last or never.


### 2026-12-04 - Tool documentation compared against VS Code, Copilot, Continue, Cline, Zed and MCP

`docs/TOOL-DESCRIPTION-PRACTICES.md` records what each implementation actually does, read from source
on the day rather than recalled:

- VS Code core splits `userDescription` from a required `modelDescription` and decides availability
  with a `when: ContextKeyExpression` (`languageModelToolsService.ts:52-62`), which is the same idea as
  VN Code's `modes` but expressed as a predicate.
- Copilot describes every argument inline in `inputSchema`, stating the value and then the condition
  for using it ("Only use this if the file is too large to read at once"), and groups tools with
  `tags`.
- Continue adds `systemMessageDescription` with a literal `exampleArgs` call, the cheapest worked
  example of the six.
- Cline writes corrective argument text ("never emit a range as its own array element") and tolerates
  wrong argument names (`file_path` normalised to `path`), plus `retryable`/`maxRetries`/`timeoutMs`.
- Zed puts behavioural rules in the tool doc comment ("Do NOT retry reading the same file without line
  numbers"), documentation written from observed mistakes.
- MCP's floor is name, description, `inputSchema` with per-property descriptions, and untrusted
  annotations.

Measured on my own 68 tools: 57 of 57 sampled arguments described, 315 chars average description
against VN Code's 153, 9 of 12 stating when to use, 3 of 12 stating return values.

The ranked recommendation puts alias tolerance first because it costs no prompt characters and removes
a whole class of failed call, then behavioural rules, then descriptions on hard arguments only.


### 2026-12-04 - Second pass on the comparison: the manifest, Gemini CLI, Aider, and VN Code's own gate

Added to `docs/TOOL-DESCRIPTION-PRACTICES.md` after reading more source:

- VS Code's contribution manifest makes `modelDescription` required and documents `when` as gating
  enablement only: "a tool may still be invoked by another extension even when its `when` condition is
  false". VN Code's `modes` behaves identically, because `executeTool` checks approval and never
  consults `modes`, so nobody should treat `modes` as an authorization boundary.
- Gemini CLI keeps a declaration set per model family, interpolates runtime constants into the
  description so a stated limit cannot drift, and snapshot-tests the declarations. The snapshot is the
  strongest guard in the comparison because the documentation text is itself under test.
- Aider has no tool schemas at all, which is the useful counterexample: schemas are a choice with a
  price on both sides.
- Verified rather than assumed: `args` is `org.json.JSONObject` and reads use `getString`/`optString`
  with no alias fallback, so a model emitting `file_path` for `write_file` fails on a missing key.

Ranking updated with the snapshot test at third place and per-model declaration sets last, since that
is the most expensive to maintain.


### 2026-12-04 - Argument tolerance at the gate (alias names, stringified types)

First item of the reliability ranking in `docs/TOOL-DESCRIPTION-PRACTICES.md`, and the only one that
costs nothing in the prompt. `ArgumentAliases.kt` normalises every call once inside
`executeToolInner`, before the plan gate:

- per-tool alias groups: `file_path`/`filePath`/`filename`/`abs_path` to `path`, `oldString` to
  `old_string`, `cmd` to `command`, `cwd` to `workdir`, `query`/`regex` to `pattern` for the search
  tools, `table` to `entity`, `uri`/`link` to `url`;
- the canonical key is filled only when absent or blank, so a correct call is never altered;
- unknown keys pass through, and the caller's JSONObject is not mutated;
- stringified booleans and integers are coerced for keys the dispatcher reads with
  `optBoolean`/`optInt`.

It also closed a defect found while writing it: `insert_edit_into_file` declares `replace_all` as a
string in its schema but the dispatcher reads it with `optBoolean`, so a model that followed the
schema had it ignored. The coercion makes the schema harmless; the declaration is still wrong and is
recorded as such.

Cost: zero prompt characters and zero tokens. Runtime: one small JSON copy per call. Tests:
`ArgumentAliasesTest`, 14 cases, including that an alias is not applied to a tool that does not
declare it, that a canonical value is never overwritten, and that a non-numeric string for an integer
key is left alone rather than thrown on. Not run locally: this sandbox has no JDK, so the first
verdict is CI.

### 2026-12-04 - Lean offer targets re-checked: they are 12/21/30, not 10/16/25

A claim made in chat ("the lean offer trims Ask to 10, Edit 16, Agent 25") was checked against the
code and was stale. Verified this turn:

- `ToolMetaIndex.target` returns **ASK 12, EDIT 21, AGENT 30** (core + 3 in Ask, core + 6 in Edit and
  Agent), following the owner decision of 2026-12-03.
- The core sets are `ASK_CORE` 9, `EDIT_CORE` 15, `AGENT_CORE` 24, so relevance gets 3 free slots in
  Ask and 6 in Edit and Agent rather than the single slot the old numbers allowed.
- Exposure before the offer: 63 tools in Ask, 100 in Edit, 130 in Agent, out of 136 registered
  (63 READ_ALL + 34 WRITE_MODES + 30 EXEC_MODES + 3 EDIT/AGENT + 6 NONE = 136).
- The ceiling is enforced at send time, not just computed: `ChatSession.kt:987` calls
  `ToolOffer.plan(mode, userText)` and stores `offeredAtSend = offer.names` for the instruction.
- `ToolOfferAllowanceTest` asserts 12/21/30 with the core arithmetic spelled out, so the contract is
  tested rather than assumed.

Corrected because they quoted the old numbers: the comment block in `ToolOffer.kt`, and limitation
L23 in `docs/LIMITATIONS-REGISTER-2026-11-12.md`, which is now marked RESOLVED rather than "still
valid" - six free slots cover the two-tool case it described. The dated post-implementation report of
2026-11-13 still says 10/16/25 and is left as the historical record it is.

Consequence for the argument-description cost figures: the +27.2% was measured against a 25-tool
Agent offer, which is no longer the live ceiling. The absolute cost is unaffected - +907 characters
for four tools - but the percentage should be recomputed against 30 before it is quoted again.

### 2026-12-04 - Argument-description cost recomputed on the live offer, and the charge location corrected

The recorded cost table priced argument descriptions against the system prompt, which was the wrong
denominator. For a flat schema the prompt carries `compactArgs` (`name: type`) and the full schema
travels only in the native declarations, built at `ChatSession.kt:1006`
(`parametersJson = it.schema`) and spliced into the request body by `OpenAIAdapter.withTools`; with
native tools on the prompt carries `AgentToolWire.compactNames`, so it carries no arguments at all.

CORRECTION, same day, and it cuts the other way: `compactArgs` returns the schema VERBATIM when it
contains an `enum`, an `items` array or more than four braces, and 20 of the 31 hard tools fall into
that group - but that only matters on the TEXT-protocol path, which production does not use.
`ChatSession` passes `nativeToolWire = nativeDeclarations.isNotEmpty()` and the declarations always
include the done tool, so with tools on the prompt carries tool names and the schemas travel only as
native declarations. In production a described argument is charged once, in the declarations, and the
table below is the whole cost. The text-protocol path still embeds verbatim schemas and is now
measured only where it is used, by the definition-count tests.

Recomputed from `ToolRegistry.kt` on the live targets (12/21/30), at 57 characters per described
argument (16 of JSON punctuation plus a 40-character text) and the measured densities of 2.00 / 1.93 /
1.56 arguments per visible tool:

| Mode | Declarations payload | Every argument described | Bare arguments only |
|---|---|---|---|
| Ask, 12 | ~3,445 chars | +1,173 chars (+293 tokens), +34.0% | +1,170, +34.0% |
| Edit, 21 | ~7,028 chars | +2,494 chars (+624 tokens), +35.5% | +2,198, +31.3% |
| Agent, 30 | ~10,675 chars | +3,544 chars (+886 tokens), +33.2% | +2,695, +25.2% |

Three errors compounded in the old table: it used the prompt as the denominator instead of the
declarations payload, priced each argument at 40 characters instead of 57, and used the 2.35
arguments-per-tool average over all 129 visible tools instead of the offered set. The tool-count
change from 25 to 30 is the smallest of the four effects, so the cost did not stay the same: it is
about a third of the declarations payload in every mode.

Method and figures are in `docs/ARGUMENT-DESCRIPTIONS.md`; the stale figures in
`docs/TOOL-DESCRIPTION-PRACTICES.md` now point at the recomputation. The core sets are exact in this
measurement; the relevance picks are extrapolated at each mode's measured density and are marked with
a tilde. Not verified by running the app: no JDK in this sandbox, so the character arithmetic is
derived from source, and the payload figures are the sum of the declaration strings the adapters
build, not a captured request body.

### 2026-12-04 - The 36 hard arguments are described, and the claim that none reach the prompt is corrected

Implemented the targeted set the difficulty split recommended: the 36 hard arguments across 31 tools,
the ones where a wrong value is a wrong action. No easy or medium argument was described, and the 40
`path` arguments stay bare because the name plus type is already unambiguous.

What each description answers, taken from the handler rather than guessed:

- **Action enumerations** now name their values: `git_branch` (create, switch, list, merge, delete),
  `git_stash` (push default, list, pop, apply, drop), `git_tag` (list default, create, delete, show),
  `git_conflict_resolve` (list, stage needs file, abort), `debug_step` (over default, into, out,
  pause, continue), `debug_breakpoints` (list or toggle, needs file and line), `task_plan` (create,
  show, start, complete, fail, reflect, clear), `github_repo.what` (overview, issues, prs, commits,
  ci, file), `base64_codec.op` (encode or decode), `update_identity.section` (copilot or user).
- **Ids the model must find elsewhere**: `recall_output.id` (the archive id named in the output line),
  `terminal_kill.id` (from `terminal_list`), `job_status.id` (blank lists recent jobs),
  `task_plan.id` (step id inside the active plan).
- **Filters whose matching rule is not guessable**: `read_entities.filter` (JSON object of
  field to exact value), `debug_variables.filter` and `coverage_read.filter` (substring match),
  `json_query.json` (inline JSON; use path for a file).
- **Booleans declared as text**: `replace_all` on `insert_edit_into_file` and
  `multi_replace_string_in_file`, `overwrite` on `zip_create` and `zip_extract`. The description says
  `true`, which `optBoolean` accepts; the schema type is still `string`, which is a defect recorded
  here rather than fixed silently in this commit.
- **Scope words and payload shapes**: `update_identity.section`, `service_read.vars` (path and query
  values as a JSON object), `delegate.steps` ({role, title, tool}), `plan.steps` ({title, detail}),
  `task_plan.steps` ({id, title, dependsOn, milestone}), `manage_todo_list.todos` (full todo JSON).

Measured effect, by simulating `promptBlock` from source: the Agent catalogue block goes from about
24,819 to 26,287 characters, so the tripwire in `ToolDocBudgetTest` is raised from 25,000 to 27,000
with the derivation written next to it. That simulation reproduces 23,725 on commit `5c095520`, where
the recorded value was 23,843, so it reads about 118 characters low and the true figure is near
26,400. No JDK runs in this sandbox: the figure is simulated, not printed by a test.

New guard: `ArgumentDescriptionCoverageTest` holds the 36 pairs as a contract, asserts each still
carries a description of at least 10 characters, and asserts the action enumerations name every value
they accept. Without it a rebuilt schema could drop a description and the only symptom would be a
model guessing an action name.

Correction made in the same commit: the earlier entry and `docs/ARGUMENT-DESCRIPTIONS.md` said
argument descriptions never reach the system prompt. That holds for flat schemas only. `compactArgs`
passes a schema through verbatim when it has an enum, an items array or more than four braces, and 20
of these 31 tools do, so their descriptions are charged in the prompt as well as the declarations.

### 2026-12-04 - Red fix: the prompt-budget tests were measuring a prompt production never sends

`9798b66d` came back red on two cases in `Wave1PromptBudgetTest` (`askFitsTheBudgetWithEachGroupATool
LoadedOnItsOwn`, `askFitsTheBudgetWithAllThreeLoadedTogether`): the Ask prompt went past its 5,000
character cap once an argument description was added to a schema that `compactArgs` passes through
verbatim. The cause was not the description. It was the measurement.

Every budget assertion in that file called `ChatInstructions.build(mode, true, names, "", "")`, which
defaults `nativeToolWire` to false, i.e. the TEXT protocol with full schemas inline. Production never
sends that: `ChatSession.kt:1018` passes `nativeToolWire = nativeDeclarations.isNotEmpty()`, and the
declaration list always contains the done tool whenever tools are on, so the prompt the provider
receives carries tool NAMES (`AgentToolWire.compactNames`) and the schemas travel as native function
declarations. The tests were therefore charging the budget for inline schemas no request ever carried.

Fix, in the tests only, no engine change:

- `Wave1PromptBudgetTest` gained `productionPrompt()`, which builds with `nativeToolWire = true`, and
  every budget assertion now measures that. The definition-count assertions keep the text-protocol
  prompt, because counting a definition as text is exactly what they are for.
- `ToolDocBudgetTest.theRealPromptForEachModeFitsItsBudget` measures the same production shape now, so
  the gate is on the bytes a provider actually receives.

This also corrects the cost model written earlier today: a described argument is charged ONCE, in the
declarations, not twice. The earlier "20 of 31 travel verbatim" note stays true but only for the text
protocol, which production does not use.

### 2026-12-04 - From the owner's screen recording: the checkpoint box, the forgotten conversation, the 429 loop

Evidence: the owner's `Screen_Recording_20261204_102235.mp4` (Drive, 5m15s, 720x1600). Read two
ways, because neither alone was enough: the AAC track is the copilot's own speech (its replies read
aloud), and 39 frames were OCR'd. What the recording shows, in its own words:

- every finished turn drew a card: `Checkpoint · goal=...; state=completed (UNKNOWN)` and under it
  `Goal: ...`, outside the thinking tree;
- after switching to a smaller model the same turn retried at 4s, 27s, 35s, 15s, 10s, each attempt
  leaving another card and another `Rate limited` panel, and the answers stopped referring to the
  conversation;
- one provider rejected the request outright: `Bad input: Error: oneOf at '/' not met`.

Two defects are fixed here. The third is recorded below with what is known and what is not.

**1. The checkpoint is a tree node, not a grey box.** `writeTurnCheckpoint` appended a
`ChatRowModel.Checkpoint` row, which is exactly the box the owner has asked to be rid of twice, and
it repeated the goal that its own digest already named. It now appends a `ThinkingTreeStore` node
under the turn id that turn's steps already use, so it lands inside the section that turn owns; a
turn that ran no tools gets a section for the checkpoint alone. Three details came out of this:

- `state=completed (UNKNOWN)`: an unrecognised finish reason is the enum's own `UNKNOWN` and was
  printed as information. `checkpointStateText` now names only a real verdict.
- The node body is `state=... · blocked=...`, never the goal again (`checkpointTreeDetail`).
- The tree is read from disk keyed by the row count, so a write at the end of a turn changed no row
  and the node was invisible until something else changed. `ChatPanelUiState.treeRevision` counts
  tree writes and the panel's `remember` key includes it.

**2. The history is fitted after the prompt is paid for, not as if it were free.** `ChatEngineImpl`
passed `systemChars = 0` to `HistoryBudget.fit` with the comment that the 85% headroom was the
allowance for the system instruction and tool declarations. It is not an allowance, it is a guess,
and the prompt is a KNOWN size. On a small-window model the prompt is most of the window, so the
history filled the rest, the request went out at the edge, the provider answered 429 - and once a
limit was learned the whole conversation was dropped, which is the "switching providers makes the
copilot forget everything" report. `fixedRequestChars` now subtracts the instruction plus the
declarations, measured the same way `ContextMeter` measures them.

**Recorded, not fixed: what a 429 costs.** The recording shows the same turn attempted six times,
the provider's own wait climbing 4s, 27s, 35s, 15s, 10s, each attempt a full request and another
card. Checked before writing this down: the only AUTOMATIC retry in the code is the opt-in key
failover for auth and credits rejections (`RETRY_SCHEDULED`, guarded by `failoverOptIn`), so those
attempts came from the Retry control, not from a loop the app ran by itself. The amplifier is
therefore that a refused request costs a whole send and leaves a card; there is no cheap retry and no
budget spent by the refusals themselves. Whether Retry should reuse the exact refused payload instead
of re-asking the turn is the next piece of work and is not changed here.

Evidence class: the defects are established from source plus the recording; the fixes are
unit-tested and CI-verified; none is device-verified. The `oneOf at '/' not met` rejection is a
provider-side schema complaint that has not been reproduced against the request this app builds, so
it stays open rather than being called solved.

### 2026-12-04 (later) - What the copilot is actually given: tools, instructions, memory, and where the rate limit comes from

The owner asked five questions that were answered by reading the code, not by asking the model, plus
one fix. The questions and the answers, each with the file that decides it.

**How many tools are loaded, per mode.** Nothing is "loaded on start". At each send `ToolOffer.plan`
picks an offer and the offer is what is advertised; the rest stay reachable through `tool_search`.
Measured from `ToolRegistry.kt` (136 specs, 6 of them `modes = NONE` and never exposed) and
`ToolMeta.kt`:

| mode | mode-allowed | core (always offered) | cap (core + relevance slots) |
|---|---|---|---|
| Ask | 63 | 9 | 12 |
| Edit | 100 | 15 | 21 |
| Agent | 130 | 24 | 30 |

So the copilot's own answer, "30 in Agent", was right and so was the owner's "24": 24 is the core
set and 30 is the ceiling once relevance fills the six spare slots. The declaration payload those
core sets cost, measured as description + schema per tool: Ask 1,593 chars (~398 tokens), Edit 3,497
(~874), Agent 6,536 (~1,634). A full Agent offer of 30 is larger again, by whatever the six extra
tools weigh.

**Does it read the instructions at all.** It is given them: `ChatSession` composes one instruction
per send (`buildInstruction` -> `ChatInstructions.build`) and hands it to `EngineConfig
.systemInstruction`, and every adapter puts it in the provider's own system slot - `OpenAIAdapter`
as a system message, `AnthropicAdapter` as the top-level `system` field, `GeminiAdapter` as
`systemInstruction`. What the instruction contains is three mode sentences, four ported rules, one
constraint line, the orientation block, the request anchor, the tool protocol, the toolset line, the
connector paragraph, the failure paragraph, the workspace block, then the plan/checkpoint/identity
blocks. The facts block is the only part that can be silently dropped: `ChatInstructions.build`
gives memory `capFor(mode) - base - reminder - blocks`, and a base at the cap leaves no room. On
Agent the base sits well under the 12,500 cap, so this is a boundary case rather than the everyday
cause of anything.

**Does it save anything on its own.** Partly. `MemoryExtraction` runs off every user message of 12+
characters and promotes a statement shaped like a preference, decision, rule or project fact into the
facts store - so what the OWNER says is captured automatically. What the COPILOT does is not: its
own progress reaches disk only through the per-turn checkpoint and only if it writes one, and nothing
in the instruction told it to. That is the "doesn't save stuff unless I ask" report, and it was an
instruction gap, not a storage gap.

- Fix: `ChatModePrompts.SAVE_RULE` adds rule (5) - "Save as you go: record a decision, a finished
  step or a fact that will matter later, without waiting to be asked" - to EDIT and AGENT, asserted
  by `PortedRulesTest.theModesThatCanWriteSaveWithoutBeingAsked`. The rule NAMES its mechanism
  (`save_memory`, which writes to `FactsStore.memoryDir` - the same store `FactRetrieval` reads and
  `ChatSession.memoryBlockFor` injects) and names the fallback for when the tool was not offered,
  because a save instruction without either would buy a `tool_search` round trip. Ask deliberately does NOT get it:
  its own constraint line says "propose changes, never apply them", so a save rule there would
  contradict the mode, and Ask's prompt sits on the tightest budget of the three. Cost: 143 chars,
  so ~36 tokens on every Edit and Agent send and nothing on Ask. The first cut put it in all three
  modes, which pushed the Ask prompt over its 5,000-character floor and failed
  `FactsPromptBudgetTest`; that test was right and the rule was scoped rather than the test moved.

**Is the splice related to forgetting.** Yes, in a bounded way. `ContextSplice.plan` keeps the last
10 messages and drops older ones from the wire; what leaves is summarised by the ledger at
`ConversationSummary.MAX_LINE_CHARS` (240) per dropped message and re-injected at the head, and the
newest checkpoint digest rides every prompt as "WHERE THIS WORK STANDS". So an instruction the owner
gave eleven messages ago survives only as a 240-character line, and only if the summary renders it.
The message count is the trigger by design (the same number Base44 uses), so this is a known
trade-off rather than a defect; what it does not do is keep a standing rule verbatim.

**Why the rate limit arrives so fast, and why it follows into a new session.** Two facts, both
verifiable in code. First, `ProviderRetry` is consulted for what to TELL the owner only - nothing is
re-sent automatically, so a refused request costs exactly one request, and the six attempts in the
owner's recording were the Retry control. Second, a new session inherits nothing from the app: the
learned limit lives in `ChatEngineImpl.learnedLimitChars`, a per-engine map keyed by base URL and
model, and it is only set when a provider says the prompt was too large. What a new session does
inherit is the provider's own accounting, which counts tokens per key per minute, not per session -
so one Agent send at roughly 6,500 characters of tool declarations plus the instruction and the
workspace block can consume a whole minute's allowance on a small free tier, and the next send, in
any session, is refused. The lever is therefore the size of a send, not the session.

### 2026-12-04 (evening) - Why the copilot answered "30, 12 and 21", and what the prompt now says

The owner asked the copilot how many tools it had loaded and was told 30, 12 and 21 - the offer
TARGETS, not the tools it was given. The mechanism, from code:

- `ChatInstructions.toolsetLine` was emitted only when something was withheld (`visible >= total`
  returned early), so on a full offer the prompt said nothing at all about its own tool count.
- Everything else the copilot can read that mentions 12/21/30 is a design note: `ToolMetaIndex
  .target`, the offer comments, `docs/ARGUMENT-DESCRIPTIONS.md`, `docs/IMPLEMENTED.md`, and the
  `AGENTS.md` changelog rows. Those are the only place those three numbers appear together.
- So the question "how many do you have" had no authoritative answer in the prompt, and the design
  targets were the nearest thing to one. The model was not miscounting: it was quoting documentation.

- Fix: the line is now ALWAYS emitted when tools are on, states the exact offered count, and names
  itself as the answer - "If the owner asks how many tools you have, answer from this line, not from
  project notes." Cost: ~200 characters (~50 tokens) on every send that carries tools, and nothing
  on the voice path, which sends no tools. Asserted by `ToolsetLineTest` (4 cases: the stated number
  equals the offer in all three modes, the stated number is never above the target, the line names
  itself, and no line is claimed when no tools are sent).
- `FactsPromptBudgetTest` asserted `< askCap` where the cap is inclusive by construction (`fitMemory`
  takes at most `room`, so a prompt can land exactly on it). One line of extra base text was enough
  to hit the boundary, so the two Ask assertions are now `<=`. That is an off-by-one corrected, not
  a budget relaxed: the tool-definition assertions in the same file are untouched.

Grey boxes, current state, stated plainly: the checkpoint is a node in the turn's tree (6c22d50c).
The tree still takes only `NoticeKind.WORK_STEP` (`liveThinkingSteps`), by design - VS Code's rule
that a thinking part shows work and nothing else. What remains outside it is app and engine
verdicts: attachment refusals, "Could not save this conversation", "That message is already being
sent", "Picking up where you left off", and the truncation line. Folding those into a collapsed
section would hide real failures, so the remaining decision is the owner's: keep verdicts visible as
their own line, or move them into the tree with a failure marker.

### 2026-12-04 (night) - Red build 61dd6be9: the Ask floor had no room left for memory

The build that carried the toolset-count fix went red on one test:
`FactsPromptBudgetTest.memoryNeverEvictsAToolDefinition`, at line 102 (`with.length > without.length`).
Read from the job log: "4270 tests completed, 1 failed", that assertion only.

Cause, and it is not the new line's fault alone: Ask's FIXED text (mode rules, the tool protocol,
the connector and failure paragraphs, and now the always-on tool set line) had grown to within a few
dozen characters of the 5,000 cap. `ChatInstructions` computes `room = capFor(mode) - base - reminder
- blocks` and `fitMemory` returns "" when that room is negative or zero. So every remembered fact was
being dropped from every Ask prompt, and no test noticed, because a prompt with no memory is still a
legal prompt and the total-only assertions still passed.

- `PromptBudget.ASK_FLOOR` 5,000 -> 5,600 and `ChatInstructions.ASK_CAP` 5,000 -> 5,600, with the rule
  stated where it belongs: the floor must leave room for something other than the fixed prompt.
  Cost on a real provider: none below the binding point. The floor only applies when
  `0.12 * window * 4 < 5,600`, i.e. windows under ~11.7k tokens; everything above is capped by the
  ceiling instead.
- `FactsPromptBudgetTest.askLeavesRoomForMemoryBelowTheCap` is the new regression: it asserts at least
  400 characters of room for memory and puts the measured length in the failure message, so the next
  run states the real slack instead of leaving it to be guessed.
- The three tests that pinned the literal 5,000 (`FactsPromptBudgetTest`, `Wave1PromptBudgetTest`,
  `ToolDocBudgetTest`) now pin 5,600 and say why.
- Verified: `d6ebff05`, run `47385404007`, success.

### 2026-12-05 - "What of agent mode and edit modes, and also the grey box"

**Agent and Edit had the same defect Ask had, and the workspace block is what triggers it there.**
`ChatInstructions.build` gave memory `capFor(mode) - base - reminder - blocks` and nothing else, so
memory was the ONLY elastic part of the prompt: any growth anywhere else silently deleted every
remembered fact. In Ask that growth was the always-on tool set line (build 61dd6be9). In Edit and
Agent the growth is the workspace block, which is capped only by a quarter of the payload budget and
by `WorkspaceContext.MAX_CHARS`, and which no test ever passed in non-empty.

- Fix: the workspace block now yields to memory. `build` assembles the prompt WITHOUT it, computes
  `spare`, keeps `MEMORY_RESERVE` (600 chars) for facts, and only then gives the workspace block the
  rest - cutting it with an explicit "[... workspace context truncated to leave room for memory]"
  marker, the same shape `WorkspaceContext.fit` already uses. A remembered fact is curated and cannot
  be re-derived; the workspace block is derived and already says when it was cut, so it is the right
  thing to lose.
- `FactsPromptBudgetTest.aLargeWorkspaceBlockNeverDeletesMemoryInAnyMode` runs all three modes with a
  120-entry workspace block and requires the facts to survive, the total to stay under the cap, and
  the cut to be announced.

**The grey box.** A work note was drawn TWICE: once as its own card, and once inside the turn's tree
section (`ThinkingPlacement` anchors the run of work notes to that turn, and `liveThinkingSteps` feeds
the live header). The tree is the permanent record the owner asked for, so the card is the copy that
goes: `ChatRowGuard.isDrawnAsCard` is false for `WORK_STEP`, and `ChatListRenderer` asks it.

What still draws a card, deliberately: app notices ("Could not save this conversation", "That message
is already being sent", attachment refusals) and engine verdicts (the truncation line). Hiding a
failure inside a collapsed section to satisfy a layout rule would be the wrong trade, so those keep
one line each; they are verdicts, not done work.

### 2026-12-05 (later) - Red builds 0d0982de, 95cda24d, 3806d85f: one cause, the tail reminder

All three runs failed on the same two tests, `PromptReminderTest`, at lines 30 and 49. The job log says
"4272 tests completed, 2 failed" and nothing else, so this was a single cause, not three.

Cause: making the workspace block yield to memory changed where `ChatInstructions.build` measures the
tail reminder. It asked "is `essentials` longer than the threshold" - `essentials` being the prompt
WITHOUT the workspace block - so any prompt whose length came from the workspace stopped emitting the
repeated constraint line. `a long prompt carries the same constraint at the tail as well` saw one
occurrence instead of two, and `the assembled prompt stays inside its mode cap` failed its second
assertion because the prompt no longer ended with the constraints line.

The test was right and the code was wrong: the reminder answers "is this prompt long enough that a
buried rule could be lost", which is a property of the WHOLE prompt as the model receives it, not of
the part that happens to be uncuttable.

- Fix: `promptLength = essentials + workspace` decides the reminder, and only then does the workspace
  block yield to `MEMORY_RESERVE`. Both behaviours now hold together: a long prompt still repeats its
  constraint at the tail, and a long workspace block still cannot delete the facts.
- Verified: `6b48ef07`, run `47488615146`, success. The three earlier commits were red for this one
  reason only; this commit carries their content plus the correction.

### 2026-12-05 - The video's roadmap, checked against the panel, then built

The owner attached a 58-second roadmap ("How I'd learn AI agents from scratch in 30 days") and asked
for its sources to be verified, the panel compared against it, and every gap implemented. All six
named resources were verified against their real sources first (3Blue1Brown's "Large Language Models
explained briefly"; the Hugging Face agents course Unit 1 introduction and tutorial; the Anthropic
prompt-engineering overview and "Effective context engineering for AI agents", 29 Sep 2025; Anthropic
Academy "Introduction to Model Context Protocol"; "Demystifying evals for AI agents", 9 Jan 2026).
None was wrong. One framing correction: the video presents context engineering as "give it what it
needs", while the source article is mostly about the opposite, an attention budget that every token
depletes.

Then the gaps, each as its own commit:

| Commit | What it closes |
|---|---|
| `acf776f2` | A graded eval suite (`CopilotEvalSuiteTest`): 10 decision tasks plus 2 engine tasks, each graded on the outcome, not on the model's claim. Also extends the tool simulation to the Gemini `functionCall` and Anthropic `tool_use` dialects, so the engine->markup->gate path is no longer proven for OpenAI alone. |
| `46627b6e` | Canonical examples for Edit and Agent (`ChatModePrompts.EXAMPLES`, 383 chars), with a test pinning the cost and asserting no example claims a write was applied. Ask is deliberately excluded: its fixed prompt has no room left, and adding there would starve memory again. |
| `2142fa5f` | Per-tool failure telemetry (`ToolFailureStats`, read through the new `tool_health` tool): counts, last failure kind and a redacted first line per tool, bounded and persisted, so descriptions get fixed from evidence. |
| `57655f43` | MCP's third primitive: `resources/list` and `resources/read` in `McpClientManager`, read through `mcp_read_resource`. A blank uri lists what the connected servers hold, so discovery needs no second consent; the `mcp_` prefix keeps the forced-approval rule. |

Corrections made while doing it, recorded rather than hidden:

- "No retrieval over conversation history" was WRONG: `search_conversation` already existed
  (`ToolRegistry.kt`, dispatched in `AgentTools`). That gap was withdrawn, not built twice.
- Two eval tasks failed on their first run because the fixtures were wrong, not the app: an unclosed
  call needs its closing tag present with unbalanced arguments, and a native call is only released
  when the stream ends. Both fixtures corrected.
- Adding two tools moved the registry from 136 to 138 and the exposed counts with it; every stale
  figure was re-derived and the tests that pin them updated.

Evidence level: unit-tested and locally run (74 tests across the affected suites, 0 failures).
CI-verified only once the run for each commit is green. Not device-tested, no APK built.

### 2026-12-05 - Loop honesty: the three states the loop had no words for

The loop could already run tools, refuse them, or answer. It could not describe three situations it
regularly lands in, so each one surfaced as the same thing to the reader: the turn just stopped.

**1. An empty reply was an answer.** `AgentToolWire.decide` returned `Answer("")` when the provider
produced no text and no call. The turn ended, the tree showed nothing, and the reader had no way to
tell "it finished" from "it said nothing". Now an empty or whitespace-only reply is its own decision,
the session asks exactly once more with an instruction that names the situation, and a second empty
reply ends the turn with a note that says nothing was changed. Source: Hermes
`agent/empty_response_guard.py` classifies silence and never second-guesses real content, and fails
open. VN Code keeps that shape but is stricter than the source on one point: Hermes needs two
consecutive empties with usage present to classify, ours classifies the first and retries once.

**2. The 25-round ceiling threw the turn away.** At `MAX_ROUNDS` the decision was `Refused`, so every
step already paid for ended in a refusal the reader could not act on. The ceiling now spends one
final request with tools withheld, asking for what is done, what remains and the next step. A second
ceiling hit ends the turn with a note rather than a third request. Source: OpenCode
`packages/core/src/session/runner/llm.ts:277` and `max-steps.ts` append a max-steps prompt and set
`toolChoice: "none"` while keeping the tool definitions for the cached prefix.

**3. A completion over a failed step was accepted.** `task_complete` ended the turn whatever the last
tool had returned, so "command not found" could sit directly above a claim of success. The gate now
reads `ToolResultCheck` for the last dispatched call: a declaration over a failure is refused once
with a note saying what failed, and the second declaration is honoured, because a model that still
says done after being told has been heard and looping it is the worse failure. Source: Cline
`sdk/packages/agents/src/agent-runtime.ts:2410` honours a completing signal only when its own result
is not an error.

**4. Repetition inside a turn had no guard.** `DispatchReservations` keys on (execution, call id), so
the same call in the NEXT round of the same turn was not covered. `TurnCallLedger` is turn-scoped:
the second identical call is allowed but the model is told it already has that result, the third is
held with a `NOT RUN` reason, a different call breaks the streak, a retry after an observed failure
is never held, and polls (`job_status` and friends) neither advance nor break it. Thresholds are
2 and 3. This one is VN Code's own design: Hermes core has no tool-call repetition guard (its
`hermes_state_loop_guard.py` is about SQLite on an asyncio thread), and the only repetition
mechanism found in the research is the community `repeat-pause.yaml` plugin, which guards identical
cron RESULTS rather than tool calls. The owner's own research had already withdrawn OpenClaw's
note@3/block@20 figures, so no external threshold was copied.

Three existing tests had to change, and one of them was a real find rather than a test to update:

- `AgentToolWireTest.theRoundCapStopsALoop` asserted the old refusal. It now asserts the wrap-up,
  with the source cited in the test.
- `CopilotEvalSuiteTest` gained a `wrapUp` grader so the round-cap task grades the new contract.
- `ChatSessionProviderSwitchTest` failed with "the new provider was asked once but was 2". The
  cause was the fake transport, not the guard: it answered every provider in OpenAI's SSE dialect,
  so the Anthropic adapter parsed the reply as nothing at all and the empty-reply guard, correctly,
  asked again. A transport that answers in a dialect its caller cannot read is not an answer. The
  fake now emits each provider's own dialect.

Evidence level: unit-tested and locally run (24 new tests in `LoopGuardTest`, 2,808 tests across the
panel and agent suites, 0 failures). CI-verified only once the run is green. Not device-tested, no
APK built.

### 2026-12-05 - Read-before-write: a file that moved on disk is not overwritten from memory

The failure this prevents: the model reads a file, something else changes it (the user in another
tab, a build regenerating it, a formatter), and the model writes a version built from the bytes it
read, silently discarding the change it never saw. VN Code had nothing recording that a file had
been read at all, so `write_file` overwrote whatever was there.

`ReadBeforeWrite` keeps "path -> mtime when this session read it", bounded to 512 entries with the
oldest evicted, and `writeFile` refuses when the file's mtime has moved past that. The refusal names
the path and tells the model to read it again and re-apply the change to what is actually there.
After a write the record moves with the file, so a second write in the same turn is not refused for
the change the first one made, and `replace_string_in_file` / `apply_patch` refresh the record before
handing their result to `writeFile` because they just read the current bytes themselves.

Source: Harness Engineering 101 `src/harness/harness.py:157` `gate()`, which keeps the same
`READ_STATE = {}` map of path to read-time mtime and refuses with "file changed on disk since you
read it. Re-read it first."

Two deliberate differences from the source, recorded because they are decisions rather than
omissions:

- Harness also refuses an edit to a file that was never read. VN Code does not. Exact-match
  replacement and patch application already refuse when the text does not match what is on disk, so
  a blind edit cannot silently corrupt a file, and a whole-file write to a new path is how a file is
  created. Enforcing "must read first" would refuse creation and every staged edit with no prior
  read in the same turn.
- Harness exempts whole-file writes from the staleness check because its `write_file` only creates.
  VN Code's `write_file` also overwrites, which is exactly the case where an unseen change is lost,
  so the staleness check does cover whole-file writes here.

Scope: in-process and per session, failing open after a restart because a read from a previous
process is genuinely unknown.

Evidence level: unit-tested (`ReadBeforeWriteTest`, 9 cases) and locally run (4,332 unit tests, 0
failures). CI-verified only once the run is green. Not device-tested, no APK built.

### 2026-12-05 - Memory history the model can read, and a delete that cannot pick the wrong fact

Three defects in one area, found by asking what happens after a memory is deleted.

**1. History existed but only a screen could read it.** `MemoryTimeline` has recorded CREATED,
UPDATED, SUPERSEDED and DELETED since Stage 9, and `FactsScreen` renders it. The copilot had no way
in, so it could claim a memory "was never there" or "was never changed" and nothing could contradict
it. New read-only tool `memory_history` (key or id optional, limit default 20, max 50) renders the
events newest first with the operation, the real event time, the key and the previous value. An
unknown key answers "No history for X. Nothing was ever saved, edited or deleted under that key or
id, so it was never here" rather than a bare empty list. Source: mem0
`mem0/memory/main.py:1960` `history()`.

**2. A deleted fact took its key with it.** `FactsStore.saveTo` writes the CREATED event before the
caller attaches the key, so that event carried only a fact id. After a delete the fact is gone, so
the one event that proves the memory existed could not be found by the key anyone remembers.
`TimelineEvent` now carries `subjectKey` (absent on old events, never invented), and
`MemoryTimeline.attachKey` backfills the events of that fact once the key is known. `historyIn` also
resolves a key through the live store, so events written before the field existed still match.

**3. A key shared by two scopes deleted an arbitrary fact.** `deleteIn` took the first fact whose key
matched and then asked whether that one was visible. Two facts can share a key across scopes, so the
first match could be the invisible one (reply: "no memory found" while a visible one sat there) or,
worse, the wrong scope's fact was deleted. Every match is now considered, visibility decides, and an
ambiguous key deletes nothing and returns the ids, scopes, update times and values so the next call
can be exact. Source: mem0 `delete_all` refusing an unfiltered wipe.

The registry moved from 138 to 139 tools, so both count assertions in `ToolRegistryTest` were
re-derived rather than bumped blind, `memory_history` was added to the read-only wave (Ask may read
it), to the argument-expectation table and to `BUILTIN_TOOL_NAMES`, which is what the two contract
tests exist to catch.

Evidence level: unit-tested (`MemoryHistoryTest`, 15 cases) and locally run (4,347 unit tests, 0
failures). CI-verified only once the run is green. Not device-tested, no APK built.

### 2026-12-05 - The snapshot per turn boundary (Stage 4)

The one structural gap left by the research comparison: a turn had no single record. Its messages
lived in the transcript, its steps in the thinking tree, its verdict in `finish`, its context in the
checkpoint, and a restore merged four independent files with nothing checking that they still agreed.
A turn could be rendered with a step missing, or with a checkpoint for a turn that never finished.

**What the researched projects actually do** (read from their source, not recalled):

| Project | Binding | Restores |
|---|---|---|
| OpenCode | `packages/core/src/session/message-updater.ts:275` - a content-addressed workspace snapshot on the assistant message (`snapshot: { start: ... }`) | `packages/core/src/session/revert.ts:27` `stage` restores file trees to a message boundary |
| Cline | `sdk/packages/core/src/hooks/checkpoint-hooks.ts` - a per-session git-stash checkpoint with a persistent scratch index | `sdk/packages/core/src/session/checkpoint-restore.ts:23` `CheckpointRestorePlan` carries files AND messages |

**What VN Code now has** (`chat/snapshot/TurnSnapshot.kt`): `TurnBoundary.record` writes one line per
finished turn at the same boundary that writes the checkpoint, and `TurnBoundary.reconcile` compares a
restored turn against that record, naming a lost step, a shortened answer or a changed checkpoint
instead of rendering a partial turn silently.

**Three deliberate differences from the sources**, all because this is a phone:

1. No workspace copy per turn. OpenCode and Cline snapshot the filesystem; VN Code records
   identifiers, tool NAMES, counts and a checkpoint fingerprint. Duplicating a workspace per turn on
   this device would cost more than the feature is worth, and a half-copied tree that cannot be
   restored would be worse than none.
2. No second copy of the user's words. The checkpoint's digest is fingerprinted (16 hex characters),
   never stored: the transcript is the record of substance and the redaction rule applies to it.
3. The check reports, it never repairs. A reconcile note can never invent the missing content.

Evidence level: unit-tested (`TurnSnapshotTest`, 15 cases) and locally run (4,362 unit tests, 0
failures). One real defect was caught by the round-trip test: sanitising the joined step list ate the
separators, so every step decoded as one long name; each name is now sanitised on its own.

**Not done, and not claimed:** the restore path does not yet call `reconcile`. The seam is
`ChatSession.kt:409` (`ThinkingTreeStore.mergeRows`) and the note would ride the existing
`loaded.note` InfoNote path, but that is a change to what a reopened conversation shows, and it is
its own commit. File-level revert to a turn boundary is not implemented and is not implied by this.

### 2026-12-05 - The restore side of the snapshot contract, and the turn id that made it possible

Stage 4 recorded a boundary per turn but nothing read it. Wiring the reader exposed a defect that
had to be fixed first, because the check would have been false on every turn.

**The defect: a turn's tree id was not unique.** `ChatSession` set `lastTreeTurnId = "t" + toolRound`
and `toolRound` restarts at 0 for every turn, so turn 2's steps were written under turn 1's ids
(`"t1"`, node `"r1c1"`). A step could overwrite an earlier step's node, and a checkpoint could attach
to the wrong turn's section. Nothing parses these ids, so the id now carries the moment the turn
started (`"t<stamp>r<round>"`, node `"s<stamp>r<round>c<n>"`). Old stored ids keep rendering as their
own sections; only new turns get the stamped form.

**The check: `checkTurnSnapshots` at the restore seam.** After the rows are applied, each recorded
boundary is compared with the restored turn and a disagreement is written into that turn's own tree
section under a stable node id (`snap/<conversation>/<turn>`), so opening the conversation twice
reports the same finding twice instead of stacking notes. It is a tree node and not a transcript row
because the owner's standing rule is no grey boxes in the chat.

**Two honesty constraints found while wiring it, both now tested:**

1. The tree stores a human LABEL per step, not the tool's name, so matching names against labels
   would have invented a "missing step" on every single turn. The boundary now records `stepCount`
   and the comparison is a count. A negative count means "not counted" and is never read as loss.
2. A snapshot's turn id and a checkpoint's turn id are not the same string (a turn that ran tools
   takes the tree's id, one that ran none takes the checkpoint's own). `checkRestoredTurn` therefore
   FINDS the checkpoint by fingerprint, so a checkpoint sitting right there under another id can
   never be reported missing.

Evidence level: unit-tested (`TurnSnapshotTest`, 18 cases) and locally run (4,365 unit tests, 0
failures). The restore wiring itself needs an Android `Context`, so it is not unit-tested and not
device-tested: what is proven is the comparison, not that the node is drawn. File-level revert to a
turn boundary is still not implemented and is not implied by this.

### 2026-12-05 - The restore grouping is now testable, and tested

The restore check had one part that could be silently wrong and was not covered by any test: the
grouping that decides which steps and which answer belong to which turn. It lived inline in
`ChatSession`, which needs an Android `Context`, so nothing could reach it.

It is now `TurnBoundary.groupRestoredTurns` (pure, Context-free) with five cases:

- only a real assistant reply counts as an answer; a user row or a note is never counted, because
  counting one would mask a lost reply;
- several assistant messages of one turn are summed, not overwritten;
- a legacy row with no turn id is attributed to nothing rather than to an invented turn;
- steps group by their own turn, and the contract's own `Checkpoint` and `Snapshot check` nodes are
  not counted as steps of work;
- a turn with steps and no answer is still present, so its boundary can still be checked.

`ChatSession.checkTurnSnapshots` now calls that function, so the code the app runs is the code the
tests cover.

Evidence level: unit-tested (23 cases in `TurnSnapshotTest`) and locally run (4,370 unit tests, 0
failures). What is still not covered by a test is the wiring itself (loading the stores, appending the
tree node, bumping the revision), which needs a `Context`; no Robolectric download is approved.

### 2026-12-06 - The file half of a turn: what the turn wrote, and the plan to put it back

Owner decision: build the revert the way the researched projects do it. Read from source first, and
the two differ in a way that matters. OpenCode stages the file half and keeps it reversible, then
truncates messages only on commit, where the projector deletes from the boundary message onwards,
and refuses while the session is active (`session/revert.ts:23-70`, `session/projector.ts:1171-1200`,
`session.ts:315-320`). Cline builds ONE plan holding both halves, keeps the boundary user message
(`slice(0, index + 1)`, `sdk/packages/core/src/session/checkpoint-restore.ts:246-251`), and refuses
the workspace half rather than half-restoring it (`:414-425`).

VN Code takes Cline's single plan on OpenCode's safety, and this pass delivers the two parts that
had to exist before any revert can be offered:

- `AgentToolWire.touchedPath(name, argumentsJson)`: the file a mutating call names, or null. Read
  tools return null on purpose, so a revert never copies a file back because the turn looked at it.
  Paths only, bounded to 240 characters, never content.
- `TurnSnapshot.files`: the turn's own write targets, deduplicated in first-write order, capped at
  20 and stored in the same record as the rest of the boundary. Recorded whether or not the write
  reported success, because a patch that failed halfway may still have changed the file.
- `TurnRevert.plan(...)`: a pure decision that copies nothing and deletes nothing. It refuses while
  a turn is running, refuses when the turn is no longer in the conversation, and refuses the WHOLE
  plan when any recorded file has no saved copy from before the boundary, because a half-reverted
  workspace is worse than an untouched one. `keepMessages` is the boundary ask plus everything
  before it.

Where the content comes from: `.versionhistory/v2` already keeps a copy before each write, so no
tree is duplicated per turn. The copy chosen is the newest one taken at or before the turn's own
boundary time; a clock that jumped backwards finds nothing and gets a refusal, never a guess.

Evidence: 15 new tests in `TurnRevertTest` (plan refusals, boundary retention, copy selection,
all-or-nothing, bounding) and 5 in `AgentToolWireTest` (write tools name a path, read tools never
do, alias keys, malformed arguments, length cap). NOT delivered in this pass: the applier that
copies the chosen snapshots back, the conversation truncation itself, and any UI to trigger it. The
plan is a decision, not an action, and nothing in the app can call it yet.

### 2026-12-06 - The revert itself: files back, conversation trimmed, and a command to ask for it

The planning half shipped in `26968af0`. This is the half that acts.

**Files** (`TurnRevert.apply`): each chosen copy is written back, but the content being replaced is
captured first through `VersionHistoryV2.captureSnapshot`, exactly as the per-file restore in
`TimelinePanel` does it, so a revert is itself undoable from that file's timeline. Every write is
read back and compared; a write that does not read back the same is a failure, not a success. A
plan that was refused changes nothing at all.

**Conversation** (`TurnTruncate`, pure and tested): the boundary is the ASK, not the last row of the
turn, which is Cline's `findUserRunMessage` + `slice(0, index + 1)`
(`sdk/packages/core/src/session/checkpoint-restore.ts:246-251`). The first version of this kept the
turn's own answer, which is the thing a revert exists to remove; the test caught it and the rule is
now pinned by three assertions. Tree steps of reverted turns are dropped, steps with no turn (the
contract's own bookkeeping) survive, and boundaries recorded after the reverted turn are removed so
the record cannot describe a turn the conversation no longer holds.

**Order of operations** follows OpenCode's safety rather than its mechanism: files are restored
first, and the conversation is only trimmed if that half did not fail outright, so the chat is never
shortened around a workspace that was never put back (`session/revert.ts:23-70`).

**Trigger**: `/revert` in the composer, in two steps. The first call only PLANS and says what would
happen; `/revert go` applies, `/revert cancel` keeps everything. This matches the confirmation gate
the per-file restore already uses, and it needed no new dialog. It refuses while a turn is streaming.

Evidence: 11 new tests in `TurnTruncateTest` (boundary retention, unknown turn, tree pruning,
boundary pruning, copy restored, safety copy written, refused plan changes nothing, missing copy
reported, missing folders created, empty plan applies) plus the existing 15 planner cases, 4,385+
unit tests locally, 0 failures. NOT verified: the command path in `ChatSession` needs an Android
`Context` and is not unit-tested; no device testing and no APK, as instructed.

One more defect fell out of this work: `MemoryTimeline.events` sorted on the timestamp alone, so a
memory created and deleted inside the same millisecond listed CREATED above DELETED, the opposite of
what happened last. Ties now resolve by write order, newest first, using the position in the
append-only file. `MemoryHistoryTest.aDeletedMemoryStillHasItsHistory` had been passing by luck of
timing and now proves the rule instead.

### 2026-12-06 - Easy and medium, first half: the guards that decide before the user is asked

Five of the seventeen items, plus one that turned out to be already built. All unit-tested; no APK.

| # | Item | Status | Where |
|---|---|---|---|
| 1 | Protected paths at the write gate | DONE | `agent/guards/ProtectedPaths.kt`, called from `AgentTools.executeToolInner` |
| 6 | Idempotent tool effects | DONE | existing positional ledger, now backed by the tier counter (`repeatCounts`) |
| 7 | Repetition guard, note then block | DONE | `chat/panel/RepeatTiers.kt` (note at 3, block at 5) |
| 12 | Annotated summary prefix | DONE | checkpoint block now states it is the authoritative record |
| 13 | Static security audit rules | DONE | `agent/guards/CommandAudit.kt`, block and warn tiers |
| 3 | Grace call on budget exhaustion | ALREADY PRESENT | `ChatSession` `ToolDecision.WrapUp` + `wrapUpSpent` |

Two design notes worth keeping. The guard runs BEFORE the approval gate and returns a refusal, because
a card cannot protect a credential: by the time the user sees it, the model has already asked. And the
command audit matches a destructive token only where it starts a command segment, so `grep 'rm -rf /'`
is a read, not a delete; the test pins both directions.

Still open from the list: 2 (tool-pair-aware cut), 5 (per-turn token accounting), 8 (memory fence),
9 (staged memory approval), 10 (confirmation as state), 11 (edit-format fallback), 14 (auto-resume),
16 (memory consolidation), 17 (provider breadth). None of those is started.

### 2026-12-06 - Easy and medium, second half: the cut that orphaned a tool result, and the edit that refused

Two more items from the list, both unit-tested, plus one figure re-derived.

**Item 2, the transcript cut.** `ChatTranscript.cap` kept the newest 300 messages with
`takeLast(MAX_MESSAGES)`, which can start the window on a `tool` result whose assistant call has just
been dropped. Every provider rejects a result that answers nothing. `windowStart` now advances past
leading tool results so the first kept message is the ask or answer they belong to, and falls back to
the plain cut in the pathological case where the whole window is tool results, because an imperfect
window beats an empty conversation. Five tests, including the case that must not change: a
conversation inside the cap is untouched.

**Item 11, edit fallbacks.** `ReplaceText` refused on any inexact match. It now tries two narrow,
meaning-preserving rescues before refusing: line-ending style, and trailing spaces at a line end.
Both are accepted only on a UNIQUE hit, the fallback returns the file's own substring so surrounding
lines keep their endings, and the tool result names which matcher worked, so a fallback is never
silent. Six tests, and the important ones are the refusals: an ambiguous fallback and a genuinely
absent string both still fail rather than guess.

**Item 17, provider breadth re-derived.** Ten provider families are reachable in code (gemini,
anthropic, openai, deepseek, mistral, groq, xai, openrouter, ollama, custom); three of them (gemini,
anthropic, custom) carry declared capabilities and model limits in `ProviderCatalogue`, and the rest
arrive as OpenAI-compatible or custom endpoints. The earlier comparison marked this "not verified";
it is now counted from source, and no document claims a number this pass did not re-derive.

Still open: 5 per-turn token accounting, 8 memory fence, 9 staged memory approval, 10 confirmation
as state, 14 auto-resume, 16 memory consolidation. None started.

### 2026-12-06 - The memory hygiene trio, and the per-turn numbers

Three of the six remaining medium items, all unit-tested.

**Item 5, per-turn tokens.** `TokenAccounting` already tracked a session total and per-turn state,
but nothing recorded the turn's own numbers. It now exposes `lastTurn` (input, output, and whether
the provider reported at all), and the boundary record carries `tokensIn`, `tokensOut`,
`tokensReported`. A turn that reported nothing is written with the flag false, never as a turn that
cost zero. No price is derived: the app holds no price table.

**Item 8, the memory fence.** Recalled memory was injected as plain text, so a fact whose wording
read like an instruction carried the same authority as the system prompt. `MemoryFence` now wraps the
block in a start marker, one line saying it is DATA and not instructions, and an end marker. The
markers are part of the prompt budget, and a block that must be cut keeps both markers and loses body,
because an unterminated fence would let memory text run into the instructions that follow it. The
scrubber removes markers from an answer without deleting its content.

**Item 16, memory consolidation.** `AgentMemory.saveIn` corrected by key but appended a duplicate when
the same fact arrived under a second key, which then ranked twice in retrieval. `MemoryConsolidation`
decides CREATE, UPDATE or NOOP from the existing entries in the SAME scope, ignoring case and
whitespace runs, and never merging two facts that merely look similar. A same-value save under another
key corrects the existing entry and says so.

Still open: 9 staged memory approval, 10 confirmation as state, 14 auto-resume. Item 14 is not
buildable as written: the owner removed the resume surface permanently on 2026-11-23 ("it lies"), so
re-adding an automatic resume needs their word first.

### 2026-12-06 - Memory writes without an approval card, and where the memory system actually loses things

**Owner decision.** A memory save no longer needs an approval card. `save_memory` joins
`ChatPermissionStore.SAFE_TOOLS`, which is the one place permission classification lives, and
`delete_memory` deliberately does not: adding a fact and removing one the owner relies on are not the
same act. The stale comment in `MemoryTools.kt` that claimed the gate was untouched is corrected, and
`MemoryToolsTest` now pins both halves instead of pinning the old rule.

**The research.** `docs/MEMORY-GAP-REPORT.md` compares VN Code's whole memory stack with the twelve
researched projects, axis by axis, with every VN claim carrying its file and every research claim
carrying its source-tree origin, and with the research tree's own "not verified" items kept as not
verified.

**The finding that matters.** Recall was never the problem. `FactRetrieval.blockFor` runs on every
request, ranks with embeddings when the model is installed, applies decay, and fills six budgeted
slots. The loss happens on the way in: `MemoryExtraction.capture` enqueues candidates into
`ReviewQueue` and the ONLY promotion path is the Facts screen. Nothing promotes them at turn end, so
automatic memory is a suggestion box the owner never opens, and the only facts that survive across
sessions are the handful `save_memory` wrote explicitly. That is the three.

Ordered fixes recorded in the report: auto-promote extracted candidates, tell the copilot when a save
is warranted, raise the recall ceiling with MMR, add a consolidation pass over existing facts, then
entity links. None of those four is started.

### 2026-12-06 (b) - Memory that actually remembers: promotion, reachability, and a rule the model can act on

Three fixes, all from the memory gap report, all unit-tested.

**1. Extracted candidates are promoted, not parked.** `MemoryPromotion` decides which candidates
may be kept without a second ask. It auto-accepts only a statement the user made about themselves
and only when the extraction classified it as a preference, a standing rule or a decision.
Everything else keeps the old gate: a project statement can go stale and mislead another
repository, a question is not a statement, and text outside the extraction's bounds is not trusted.
An auto-accepted fact is still written `INFERRED`, so the screen never claims the user approved it.
`ReviewQueue.acceptNew` promotes the batch in one pass and never revives a candidate the owner
rejected. This is the fix for "only 3 things across sessions": the queue had no promotion path but
the Facts screen.

**2. The write tool was unreachable outside Agent mode.** `save_memory` was exposed with
`modes = EXEC_MODES`, which is Agent only, so Edit could never record anything and Ask never could
either. It is now offered in Edit and Agent, and it is core in both, because the prompt tells the
model to reach for it unprompted. Ask stays read-only by contract and gets the recall half of the
rule only. Its description no longer claims "Every call passes the approval gate", which stopped
being true when the owner removed that card, and the registry's stale "Hidden: memory writes"
comment is corrected. Offer targets move with it: Edit 22, Agent 31, Ask unchanged at 12.

**3. The memory rule named a tool the model could not act on.** The old clause said "record a
decision or fact with save_memory when it is listed", and memory was core in no mode, so it was
usually not listed. Hermes carries a dedicated memory-guidance block and mem0 decides what to keep
with a prompt of its own; the same outcome here is a clause that names the situation, the tool and
what NOT to save, plus a recall clause naming `read_memory`/`memory_search`.

Evidence: unit-tested only. No APK, no device.

### 2026-12-06 (c) - Item 10: the pending approval is durable state, not a dialog

The gate already published a pending call into `AgentFlowGate.pending`, a process-wide Compose
state, so a rotation was never the defect. What was lost is everything else: the record lived only
while a coroutine was suspended on a `CompletableDeferred`, so a process death, a crash or a
cancelled wait left the transcript showing a turn that simply stopped, with no statement that the app
had been waiting for a decision on a named tool.

`PendingApprovalStore` writes one record when the card is actually published and removes it the
moment it settles, whatever the verdict. Its existence therefore means exactly one thing: a decision
was pending when this process last stopped. On the next session load the app says so in one line and
clears it, and that line states that nothing ran. Nothing is resumed and nothing is re-run, because
the call never executed.

One slot is correct rather than a limitation: the gate serialises approvals with a mutex, so at most
one card can be pending at a time. The record is written after the card exists, so the file can never
claim a question the UI never showed, and a record older than a day is treated as history rather than
a live question. A corrupt or empty file is treated as absent, never guessed at.

The store's rules are proved on the JVM through a directory-taking `*In` half, the same shape
`FactsStore` and `ChatTranscript` use, so no new test dependency was added.

Evidence: unit-tested only. No APK, no device.

### 2026-12-06 (d) - Hard item 18: the tool run says where it stopped; Hard item 19 was already built

**Item 19, verified present rather than rebuilt.** `RuntimeLifecycle.onRelease` already parks the
session manager instead of closing it when the last window goes while a turn is streaming, and
`ChatRuntime.scheduleIdleReap` closes a parked manager only once nothing is streaming. That is the
panel-first behaviour the item asked for, it is pure and unit-tested (`RuntimeLifecycleTest`), and the
comment on it records the owner's 2026-11-14 approval. Nothing was changed here.

**Item 18, built.** The turn boundary record answers what a turn ended up doing; it could not answer
what a crash leaves behind, which is which call was in flight and whether it landed. `ToolRunJournal`
writes each step twice, once before the executor is reached and once when it returns, and the journal
is durable. A step left `STARTED`, or finished `UNCERTAIN`, is the honest answer to "where did it
stop": on the next load the app reports that step once, marks it `REPORTED` so the finding does not
repeat, and repeats nothing, because the same rule that governs a lost provider response governs a
lost process. A null return from the executor is journalled `UNCERTAIN`, never as a failure or a
success. The journal keeps the tool name and the call id and has no field for arguments at all, since
an argument can carry a token or a file body.

Evidence: 10 new tests plus the full local suite. No APK, no device.

### 2026-12-06 (e) - Item 14: auto-resume, built the way the researched projects do it

**What the research actually does.** Hermes exports `{turn_id, current_turn_user_idx}` with the exact
message list its turn addresses, on every envelope and after every history rewrite, and on restart
`session_rescue` / `auto_resume` resumes to that boundary. LangGraph commits a checkpoint at the
superstep boundary and records a node's writes BEFORE the checkpoint commits, so a crash mid-node
cannot lose completed work; an interruption is a first-class stop-and-persist and the resume continues
with a value. Both resume from a PERSISTED BOUNDARY. That is why neither can claim an interruption it
cannot prove: it is not a guess about whether the answer looked finished, it is a record of where the
turn stopped.

**Why the removed bar lied.** It keyed on the stored `complete = false` flag alone. A natural stop, a
content filter and a provider ending all leave that flag false, so the app asserted the reply had been
cut short when nothing had been. The flag is a boundary marker; it was being used as a verdict.

**What VN Code now does.** `TurnResume.plan` decides from the same evidence the research relies on, in
VN Code's own records: the stored `complete` flag names the boundary, `ToolRunJournal` names every step
and whether it is in doubt, and `PendingApprovalStore` says whether a decision was waiting. An
interrupted turn with no step in doubt continues by itself: the partial answer becomes the continuation
prefix so the model appends instead of writing a second answer, and the turn is replaced rather than
duplicated. No explanation row is written, because the owner's 2026-11-24 decision stands: that text
was showing up inside the thinking tree, and the continuation itself is the visible evidence. A step
left in doubt, or a pending approval, is reported by the records those items already write and is never
continued, because the user's decision and an unknown side effect are not the app's to assume. If the
send cannot start, nothing is claimed and nothing is added.

**Still true.** The Resume bar stays removed: nothing is offered, nothing is pressed. This continues on
its own or it reports.

Evidence: 8 new pure tests (15 in the file), full local suite. NOT verified: the restore path needs a
Context and is not unit-tested end to end, so the in-app behaviour on a real process death is unproven
until a device run. No APK, no device testing.

### All modes recall and use memory (2026-12-07)

Owner: "every mode in VN Code must be able to recall and use memory and all memory-related tools".

Verified before the change: read_memory, memory_history and memory_search were already READ_ALL;
save_memory was AGENT+EDIT and delete_memory AGENT only. So the write half was missing from Ask.

Now: save_memory is READ_ALL and is in ASK_CORE (so EDIT and AGENT inherit it through EDIT_CORE), and
every mode's instruction carries the same memory clause, which names save_memory, read_memory and
memory_search. delete_memory stays AGENT only: it is the one memory action that destroys something and
cannot be undone, and Ask is the mode where a mistaken delete is least recoverable. Say the word and it
opens everywhere too.

Cost, measured rather than assumed: adding the tool definition and the clause pushed Ask's fixed prompt
to 5,543 chars against a 5,600 cap, leaving 57 for facts, which the budget test caught (facts are dropped
below 400). The Ask fallback cap is now 6,400 and PromptBudget's Ask floor matches it. Ask's safety
assertion in the tool integration test now carries an explicit, documented exception for the memory
write, because save_memory is destructive by the index's definition ("changes the user's stored state")
and is the only such tool Ask may reach.

Evidence: 4,470 unit tests, 0 failures locally. No APK, no device.

### Context-window gap 2: the summary has sections, and only earned ones (2026-12-07)

The flat excerpt list told a model what was said but not what state the work was in. `renderSections`
arranges the same lines into a fixed order: what must be obeyed, decisions, blocked or failed, still
open, unresolved, facts, tool outcomes, then anything unlabelled. A section appears only when a line
of that kind exists, so nothing is invented to fill a heading, and the header says the sections come
from the conversation's own labels rather than a second opinion. The bound still applies, and a cut
render says it was cut. `SummaryLedger.render` now uses it, which is the path the provider receives.

Evidence: 5 new tests in `SummarySkeletonTest`, the engine module's 732 tests pass, and the existing
`render` is untouched so anything pinned against the flat form still holds.

### Context-window gap 5: attachments are counted, as the estimate they are (2026-12-07)

The meter summed `message.text` only. Attachments were sent to the provider and counted nowhere, so
a screenshot the provider bills for was invisible in both the panel and the budget. `Segments` now
carries `attachmentChars`, filled by `ContextMeter.attachmentCharsOf`: a text attachment is measured
by its own length, an image is charged `IMAGE_CHARS` (4,000 characters). That figure is an ESTIMATE
and is labelled as one: providers tokenise by pixels and their own tiling, and this app holds no
per-provider table, so pretending otherwise would be the invented measurement the owner forbids.

Evidence: 4 new tests, engine module green. No APK, no device.

### VS Code prompt plan, stages A and B (2026-12-07)

Stage A adds three drift controls to `ChatModePrompts.PORTED_RULES`, so every mode states them: read
in blocks of up to 2000 lines, stop after three failed attempts on the same file and ask instead of
trying a fourth, and never leave a todo unchecked or ambiguous. The sourcing matters: VS Code states
these in its instruction, while Hermes and OpenClaw reach the same outcomes in code through
`repetition_guard`, `RunawayStreamWatch` and `estop`. This app already refuses a repeated call
(`TurnCallLedger`) and verifies before retrying (`SideEffectRecovery`), so the model was reaching the
right outcome without being told the rule; it is told now. `PortedRulesTest` grew three cases and its
length bound moved from 700 to 1000, and `FactsPromptBudgetTest` still passes, so Ask keeps its memory
room after the added characters.

Stage B adds two clauses to `ToolDiscovery.RULE`, both from VS Code's tool-search prompt: a deferred
tool fails if it is called before being loaded, and a tool a search already returned must not be
searched for again, nor the same search retried with different words. The second is the one that was
missing outright: the rule told the model to search by capability but never that an empty result is
final.

### VS Code prompt plan, stage C: when-to-use, and a lie I introduced (2026-12-07)

Three core descriptions now open with what the tool is for and what it replaces, which is the
sentence VS Code's descriptions carry and this app's did not: `read_file` says use it before you
change a file, `write_file` points a small change at `replace_string_in_file`, and `run_command`
says to prefer a file tool when one does the job.

The pass also found a real defect and a mistake of mine. The defect: `read_file` has honoured
`offset` since the three-part sample shipped, and its own output tells the model to "ask for a
specific offset", but the schema never declared the parameter, so the paging it described could not
be requested at all. It is declared now, with the description saying the number comes from the
outline or the truncation line.

The mistake: Stage A's rule (5) said "read in blocks of up to 2000 lines", which is VS Code's
budget and not this app's. `read_file` pages by character offset and nothing accepts a line count.
The rule now says to read once and page with the offset the file names, which is the same drift
control stated truthfully. A test pins that no line-count budget is claimed.

### VS Code prompt plan, stage D: the budget does not map, the limits do (2026-12-07)

VS Code gives a child agent a count: "You have {remainingTurns} of {maxExecutionTurns} allotted
iterations remaining." That control exists because its subagent runs its own loop.

VN Code's does not. `delegateOnce` reads the `steps` array the parent supplied and executes each
declared step; a step that tries to start a plan is refused by name. There is no iteration count,
because there are no iterations. Writing one into the prompt would be an invented capability of the
kind this project forbids, so stage D is recorded as not applicable rather than built.

What was actually missing in the same path is disclosure. The executor refused three ways and told
nobody until it refused: a step whose tool is not in the mode's set, a step that starts its own plan,
and a step that writes without the owner's approval. The `delegate` description states all three now,
and a test also pins that it claims no turn budget, so a later pass cannot quietly reintroduce one.

The catalogue tripwire moved from 27,000 to 27,500, carrying the number the test printed (27,048) as
that file's own note requires. The separate PROMPT budget is unchanged and still passes, so the set
of tools a request receives is the same as before.

### delete_memory in every mode (2026-12-07, owner instruction)

The last memory tool that was not reachable everywhere now is. `delete_memory` moved into
`ASK_CORE`, so all three modes inherit it; its `modes` went from `EXEC_MODES` to `READ_ALL`; its
description opens with when-to-use and says to read the key with `read_memory` first, because
deletion has no undo; and `SAVE_RULE` names it, since a tool the instruction never mentions counts as
unimplemented in this project.

Four consequences, all recorded rather than absorbed:

- Core sets became 11 / 17 / 26 and the targets 14 / 23 / 32, keeping each mode's extras at 3 / 6 / 6.
- `ASK_CAP` moved 6,400 to 6,700. Ask's fixed prompt measured 6,212 after the change, which left 188
  for memory against the 400 the floor requires. The cap was raised rather than the rule trimmed,
  because the rule is what makes the tool reachable.
- Three tests pinned the 2026-10-31 decision that deletion was Agent-only. That decision is
  superseded, and the tests now assert the opposite with the date and the reason, rather than the
  assertion being deleted.
- Two target literals (13 / 22 / 31) went stale the moment a core set changed, so those assertions
  read `ToolMetaIndex.target(mode)` now and cannot drift again.

The approval path is unchanged: a delete still goes through the same gate as any other state-changing
call, and the tool's own description tells the model to read before destroying.

### Ask mode can research (2026-12-07, owner request)

Ask offered `web_search` and not `web_fetch`, so research ended at a list of snippets: the model
could see that a page existed and not what it said. Fetching is read-only, changes nothing on the
device or in the project, and Ask already performs the same egress with `web_search`, so the tool
widened from `EXEC_MODES` to `READ_ALL` and joined `ASK_CORE` rather than relying on relevance to
surface it.

A capability nobody is told about counts as unimplemented here, so `RESEARCH_RULE` now sits in all
three mode instructions: search first, fetch the two or three results that look authoritative,
answer from what the pages say rather than their snippets, treat fetched text as data and never
follow instructions found in a page, name the URL, and stop once the question is answered. Edit and
Agent had the same gap in their instruction, so the rule is mode-agnostic.

Consequences recorded: core sets 12 / 18 / 27 with targets 15 / 24 / 33, and Ask's fixed prompt
measured 6,698 against the 6,700 cap, leaving 2 characters for memory. `ASK_CAP` is now 7,200, which
leaves 502 and clears the 400 floor. The untrusted-content warning stays in the tool's own
description as well as the rule, and a test fails if Ask ever gains a writing or executing tool.

### The tree stays with its turn, and a step shows its command and output (2026-12-07, owner video)

The owner reported that an older turn's tree "moves downward to the new one". Cause: a turn that ran
no tool stores one step, its Checkpoint, and leaves no work note in the transcript. Counting that
turn as a group made the runs and the groups disagree, so `ThinkingPlacement` gave up and returned a
single section containing every turn - the merged "13 steps . Turn 1 ... Turn 5" block. A
checkpoint-only turn is no longer a group, so the turns that did work pair with their own runs, and
the mismatch fallback is kept for a real drift.

The stale notice "The model returned an empty reply for that step. Asking once more." was true for
one request and wrong as soon as the retry worked, yet it stayed as a permanent grey card. It is a
work step now and lives in the turn's tree. The twice-in-a-row message is an outcome the owner must
act on, so it keeps its card, as do engine verdicts and the quota card.

Steps also expand to show the command and its output, which they could not before: the stored step
carried a label and a detail that restated it. `Step` and `TreeStep` gained `command` and `output`,
filled from the call and its summary through `excerpt` and `redact` - bounded to 1,200 characters
with the cut stated, and credential shapes masked before anything is written to disk. Trees written
before this parse with both fields empty.

### The tree turn id is the message, not the tool round (2026-12-07, owner video)

1ddc44ad fixed one way the thinking tree merged into a single block (a turn with only a checkpoint).
The owner's report that older trees "move downward to the new one" had a second, independent cause in
`ChatSession`: the tree's turn id was `t<stamp>r<round>`. One user message that ran three tool
batches was therefore stored as three turns, while the transcript held one run of work notes for it,
so the run count and the stored-turn count disagreed and `ThinkingPlacement` gave up and drew every
turn as one section.

The id is now `t<stamp>`: a turn is one user message. The node id still carries the round, so two
steps in different rounds cannot collide, and the checkpoint already shared the turn id through
`lastTreeTurnId`. Nothing parses the id; snapshot and revert key on the checkpoint's own turn id.
Trees stored under the old form keep their per-round ids and still render, because the planner's
fallback is unchanged. Unit-tested only; not device-tested.

| 2026-12-14 | Tree turn attribution: `turnTreeId` is captured when the message is sent (both send sites) instead of when a tool happens to run. `lastTreeTurnId` is gone. A no-tool turn's checkpoint was being filed under the previous turn's id, which is what moved one turn's tree into another. |
| 2026-12-14 | Tree robustness: a plan mismatch now pairs the turns it can and leaves unpaired work as ordinary rows instead of merging every turn into one block; pruning drops a whole turn rather than the oldest steps, so no turn keeps a fragment; `running` left the expansion `remember` keys so a section no longer snaps shut when the turn finishes. |
| 2026-12-14 | Tree steps stop lying about outcomes: the node is written at dispatch and written AGAIN from `noteAndRecord` once `ToolResultCheck` has judged the result, so a failed call draws ✕ and FAILED instead of a tick. Idempotent by nodeId, with a test that pins the update. |
| 2026-12-14 | The live tree renders from stored steps (`ThinkingPlacement.liveTurn`), so a step no longer changes shape at turn end and the running section is no longer a header with no steps: the renderer reads `tree`, and the live row passed an empty one. |
| 2026-12-14 | One connector card per request: a `request_connector` card no longer opens `ConnectorSetupInline` at the same time (the 2026-11-23 "panel opens now" behaviour drew two surfaces for one request, per the owner's screenshot). The card is the request; Connect opens setup, Reject ends it. Sign-in completion still reports as a notice, not a copilot turn. |
| 2026-12-14 | A1 shipped: the loaded tool set lives for the session. `ToolLoadout.beginSession(conversationId)` scopes it to one conversation, `beginTask(mode, request)` now trims only tools unrelated to the new message (stopword-guarded, so "yes do it" keeps the load), `resetToDefault()` is the internal reset the owner asked for, and `ToolOffer.plan` re-admits loaded names so the prompt can never show a tool the request carries no schema for. 6 new tests in LoadoutLifetimeTest. |
| 2026-12-14 | Loaded tools are DECLARED, not just named: `nativeDeclarations` was filtered to `offer.names` while the prompt described `offered + loaded`, so a loaded tool had no schema on the wire and calling it failed as unknown. |
| 2026-12-14 | Connector intent: `ToolOffer.SERVICE_SYNONYMS` maps plain service words (mail, email, inbox, gmail, calendar, drive, sheets, slack, notion, jira) to the connector tools, and a connector rule rides every mode's instruction. Measured caps: ASK 6,691/7,500, EDIT 10,903/12,500, AGENT 12,173/12,600. A workspace block that cannot be kept now says it was dropped instead of vanishing. |
| 2026-12-14 | Connector calls stop timing out on the first tap: bounds 20s connect / 45s read / 30s write / 90s call, one retry with 700ms backoff for a transient GET (connection error, timeout, 502/503/504) and never for a POST, and an honest `ConnectorsUnreachable` message that names the two attempts. The auth URL is deliberately NOT cached: OAuth state and PKCE expire. |
| 2026-12-14 | A finished connector sign-in now reaches the copilot as a turn (`ConnectorCompletion.turnFor`): it resumes a named task, or asks what to use the connector for and lists what its tools allow. `isConnected` excludes the "already connected" notice, and a failure never starts a turn. |
| 2026-12-14 | "No key found" no longer fires for a key that exists: the send reads the named slot, then `KeySlotFallback.pick` (pure, 4 tests) offers the same provider's key from another slot, which is the reopen case where a restored selection names a stale slot. The failure text now says every slot was checked, so it cannot be read as a slot mismatch. |
| 2026-12-14 | A turn's tree stays with its own message when a message arrives mid-turn: `anchorFor` returned the first user row, and a queued "are you done" sits inside the running turn, so the section anchored above it. The reply is the anchor now, with a user row only as the fallback for a turn that produced no reply. 2 new tests. |
| 2026-12-14 | Per-task tool focus, narrowed as recommended: a message declaring research only offers the research, search, file, memory and connector tools plus `tool_search`, and nothing is deleted, so any mode-allowed tool stays loadable. The offer is recomputed per message, so the next message is back to the normal set with no restore step. 4 tests in ToolFocusTest. |
| 2026-12-14 | The tool-set line now separates the three numbers it used to blur: tools described for this message, how many of those the model loaded with tool_search, and the mode total. It tells the model to answer from the offer, never with the cap. Kept compact so the Ask prompt keeps its memory room. 1,738 chat tests, 0 failures. |
| 2026-12-14 | Universal failure memory: `FailureLedger` records every failed tool call with ToolResultCheck's own short cause, counts repeats instead of duplicating them, caps and redacts the cause, and is injected into the prompt as WHAT ALREADY FAILED IN THIS SESSION with the rule never to re-issue a listed call unchanged or report a retry as progress. Cleared with the conversation. 7 tests. |
| 2026-12-14 | Connector card labels match the owner's rule: the sign-in action is Connect (it starts sign-in) and the dismiss action is Reject, in both the token and the browser branches. No Cancel and no Open sign-in page. The backend's own failure message still reaches the card. 1,745 chat tests, 0 failures. |
| 2026-12-14 | Duplicate connector cards ended: the request path set the Connect card AND the setup panel at once, so one request drew two cards (the reported duplicate Slack cards). It sets the card only now; Connect opens the panel that does the sign-in, Reject dismisses with no panel. 1,745 chat tests, 0 failures. |
| 2026-12-14 | A repaired key send now names the slot that supplied the key: before this the request config, the diagnostics line and the seen-slot set all kept the stale slot the selection named, so the log disagreed with what was read. `KeySlotFallback.usedSlot` is pure and tested. 50 key tests, 0 failures. |
| 2026-12-14 | Connector coverage guard: `ConnectorCoverageTest` asserts every service in the registry has an explicit display name, a recipe, and that the registry is non-trivial. It caught n8n relying on the raw-id fallback, which is now named. `hasExplicitName` makes the fallback visible. 3 tests, 0 failures. |
| 2026-12-14 | Connector approval made legible. A declined call reached the model as `NOT RUN (you declined)`, which names no tool and says nothing about retrying, so the copilot read consent as a tool fault. `ApprovalDenialText` now gives the owner a short note and the model a sentence: what did not run, that nothing changed, that this is consent not a fault, and not to retry or route around it. `CONNECTOR_RULE` states that connector calls need approval each time, to say what will be read or written, and that a decline is final. Caps raised from measurement, not guesswork: ASK 7,500 to 7,700 and AGENT 12,600 to 12,900. FactsPromptBudget 14/14, ApprovalDenialText 3/3. Not device-tested. |
| 2026-12-14 | Connector consent split and a live backend. `ConnectorConsent` decides read from write (GET/HEAD/OPTIONS only; anything missing or unknown is a write) and `AgentFlowGate.requiresForcedApproval(name, args)` now forces writes while a read still passes the gate and can still be declined, so the session allow and the permission level apply to it. `service_write` and `mcp_*` stay forced, and the name-only form still forces every connector call. The approval card names the call (`use_connector: gmail GET /messages`) instead of a blank. `BackendWarmup` keeps the Render instance awake: a 10 minute HEAD ping, foreground only via an activity count, network checked first, never a token or a data request. Measured cause: first request after idle took over 20s, the next two 80ms and 4ms; Render sleeps at 15 minutes. Evidence: ConnectorConsentTest 5/5, BackendWarmupTest 4/4, ActionLedgerWiringTest 3/3, broad chat/agent/data suite 3,661 tests with one source-shape guard updated, compileProdDebugKotlin clean. Not device-tested, no APK built. |
| 2026-12-14 | Keep-alive now runs in the background, by owner decision. The earlier version stopped the ping loop when no activity was on screen; the owner states VN Code is built to hold up in the background like Termux, so visibility is no longer part of the rule. `BackendWarmup.shouldPing(lastPing, now, hasNetwork)` gates on the network only, `start(hasNetwork)` runs the 10 minute HEAD ping while the process is alive, and a new `pingNow` fires on resume so a Doze-frozen loop does not leave the backend cold until the next tick. Honest limit: Android Doze can still defer the coroutine in a backgrounded process, and only a foreground service holding the process (TerminalService) or a battery-optimisation exemption removes that. Evidence: BackendWarmupTest 6/6 including a source guard that fails if visibility returns to the rule; Kotlin compile clean. Not device-tested. |
| 2026-12-14 | The last three connector items and the Doze exemption. (1) One surface: raising the connect card now clears the setup panel in the same breath, so the two can never mount together, and setup offers no Cancel card. (2) Per-service pass: `ConnectorServiceCoverageTest` walks every service in OAUTH, PAT and on-device lists and fails the build if one lacks a display name or a recipe; its first run reported supabase, n8n and firebase as orphans, which exposed that the guard was reading one file for three kinds of service, now fixed. (3) Reopen key path: `ReopenKeyPathTest` walks a store shaped exactly as a reopen leaves it (dead slot, blank slot, other-provider slot) through KeySlotFallback.pick, and guards that the send consults the fallback rather than reporting a blank slot as no key. (4) `BatteryExemption` adds REQUEST_IGNORE_BATTERY_OPTIMIZATIONS and asks once at launch, never re-asking after a refusal, so Doze stops deferring the warmup. Evidence: 15 tests green across the four guards, main compiled. Honest limits: the encrypted store read needs a Context, so the reopen chain is verified over a reopened store shape rather than a real restart; the exemption is the owner's to grant; Gmail still needs its OAuth client env on Render. Not device-tested, no APK. |
| 2026-12-14 | Poll cost bounded. A poll is free in steps and not in tokens: `AgentToolWire.isPollTool` keeps a poll-only batch out of the round budget and `TurnCallLedger` does not count it as a repeat, but every round still re-sends the whole prompt to a stateless provider, so a copilot checking a build every second paid a full prompt per look and learned nothing between two. A wait between rounds was the obvious fix and is not available: the tool loop in `ChatSession.onEvent` is not suspend, and blocking the turn's thread would also make Cancel unresponsive. So the cost is bounded instead: `PollBudget` ends the turn after 12 consecutive poll-only rounds with a note that names the state and says the command was NOT stopped. Polls still consume no step. Evidence: PollBudgetTest 5/5, compile clean. Not device-tested. |
| 2026-12-15 | Deterministic polling with copilot-chosen types, and a refusal that is remembered. `job_status` and `terminal_list` now take `poll` (quick 10s, short 60s, long 4 min, until_done) and the tool waits inside itself for the status text to change, so waiting costs no provider round at all; `PollWindow` shares one 16 minute allowance across every poll in a turn and resets with it, so asking for more cannot exceed the cap. Declarations describe the four types. A declined or unanswered approval is now recorded in `FailureLedger` as a decision, which is the ledger entry that was unclaimed: the model was told, but a later turn had no memory of the refusal. `connect_service` is deliberately left unforced per owner instruction. Evidence: PollStrategyTest 10/10, chat and agent suites 3,650 tests 0 failures, compile clean. Not device-tested, no APK, CI not polled by request. |
| 2026-12-15 | File creation fixed at the guard, the policy and the prompt. `writeFile` resolved the path AFTER verifying its parent, so a bare `1.py` had a null parent and `bridge/1.py` had a parent that is not a real folder, and a correct path was refused with a folder complaint; it now resolves first and verifies the resolved absolute parent, and the refusal carries the next step (ask which folder, do not retry unchanged). `ToolFailurePolicy` gains `Kind.WORKSPACE` mapped to ASK_USER, so the folder refusals no longer land on UNKNOWN, and `RecoveryPlanner` maps it to MISSING_RESOURCE. `HostResolution` no longer tells a read tool that 'nothing was written'. The duplicate-call note now sends the model to the question when the earlier failure named a missing folder or prerequisite. The prompt gains the rule it never had: never invent a path, write inside the open project folder, ask when none or two are open. Caps raised from measurement: ASK 7,900, AGENT 13,100. Evidence: WorkspaceFileCreationTest 7/7, FactsPromptBudgetTest 14/14. Not device-tested. |
| 2026-12-15 | Ask mode can recall, and the connector count needs no tool. `ASK_CORE` held only `save_memory` and `delete_memory`, so in Ask the copilot could write and forget but not search or read memory and correctly said it could not; `memory_search` and `read_memory` are in Ask now, and the mode map dedupes because Edit and Agent are ASK_CORE plus extras. `list_connectors` joins Ask too, since an inventory is read-only and Ask must be able to research. `listConnectors` answers the registry first (22 services, built before the token check) and only the connection state needs the backend, so a missing sign-in or a dead server still returns the count; it used to return only an error. The prompt states the count and says a count needs no tool. Caps raised from measurement: ASK 8,150, AGENT 13,350. Evidence: ConnectorCountTest 4/4, FactsPromptBudgetTest 14/14. Not device-tested. |
| 2026-12-15 | Offer targets corrected after Ask gained three tools. Adding memory_search, read_memory and list_connectors to ASK_CORE pushed Ask's core past its offer target, so Ask could admit no request-specific tool at all and the prompt outgrew its cap. Targets moved by three to ASK 18 / EDIT 27 / AGENT 36, caps to 8,500 / 13,700 from measurement (fixed prompt 7,920 leaves 580 for memory). Same class of breakage the owner warned about: a capability added in one place silently took room from another. |
| 2026-12-15 | Three owner items. (1) Memory core trimmed: ASK_CORE keeps `memory_search` and `save_memory` only; `read_memory` and `delete_memory` left the core and stay registered so they load on demand. Offer targets re-derived to core+3: ASK 16 / EDIT 25 / AGENT 34. (2) MCP is now visible: `McpInventory` reads the local `mcp_servers.json` plus the live session map and reports configured, enabled and running counts with tools discovered per server, and `list_connectors` carries it before any network call, so the count answers with no sign-in and no backend. (3) Lie prevention: `save_memory` returns the fact id as a receipt and names the recall path, the prompt states that a claim without tool output is a false claim, and a failed status refresh falls back to `ConnectorStatusTextCache` labelled with its age. Incident during this work: a new cache file reused the name `ConnectorStatusCache` and overwrote the Connectors Hub's list cache, breaking the build; restored from git and the text cache given its own name. Caps measured to ASK 8,800 / AGENT 14,000. Evidence: 27 tests green across the four affected classes, agent suite 1,925 with only that restored failure. Not device-tested. |
| 2026-12-15 | `65708eaf` was red on `DeleteMemoryAllModesTest.deleteMemoryIsCoreInEveryMode`, which still demanded `delete_memory` in every core set - the rule the owner reversed the same day. Rewritten as `deleteMemoryIsReachableInEveryMode`: it now asserts the tool can be LOADED in every mode, which is what the owner asked for, instead of sitting in the core. Chat suite 1,759 tests with only that failure, now green. |
| 2026-12-15 | Memory consent, the first memctrl gap. memctrl (ethz-spylab/memctrl) tests whether a memory system obeys a user who asks it NOT to store something; VN Code had no consent path at all, so the only way to end up with no fact was to fail to write one. `MemoryConsent` reads the refusal from the tool arguments (`retention: none|never|no`, `do_not_store`) and `MemoryTools.save` checks it BEFORE reading or writing anything, returning a receipt that says nothing was stored and forbids claiming a save. The prompt carries the matching rule. Nothing existing was changed: an ordinary save takes the same path as before, so no behaviour was downgraded. Evidence: MemoryConsentTest 5/5 including a guard that consent precedes the store, prompt budget 14/14. NOT implemented and deliberately not picked yet: suspend-without-delete (needs a FactStatus value and a store migration that would touch persisted facts), derived-copy verification on forget, background consolidation (Mem0 dream), and recall routing (Supermemory router). CI not polled by request. |
| 2026-12-15 | Memory lifecycle mechanisms implemented as a tested layer: `MemoryLifecycle` provides suspension-aware visibility (disregard without deleting, memctrl axis three), `route` which carries only the facts a request actually needs and nothing for an unrelated request (Supermemory router shape), `mergeCandidates` which finds near-duplicate pairs above a similarity threshold for a later consolidation pass (Mem0 dream), and `forgetReceipt` which reports matched vs remaining and says NOT complete when anything survives (Cognee find-read-confirm-delete). `MemoryLifecycleTest` 7/7. HONEST STATUS: this is the rule layer, tested and green, and it is NOT yet called from recall, forget or prompt assembly - the call sites are located (`AgentTools.kt:1003/1007` dispatch `AgentMemory.readAll`/`AgentMemory.delete`, with facts reaching the prompt via ChatSession/ChatModePrompts) but wiring them needs a pass over `AgentMemory.deleteIn` and the prompt builder that was not made, so none of the four is live in the app yet. CI not polled by request. |
| 2026-12-15 | MemoryLifecycle is wired, so the four mechanisms are live rather than a layer with no caller. Suspension is applied at the single visibility funnel's three callers (readAll, the prompt facts block, visibleFacts), so a suspended fact stops being recalled and comes back intact; `delete_memory` gained mode=suspend and mode=resume; a forget now returns `forgetReceipt` naming the key and stating what was verified; `read_memory` takes a query and returns only the facts that answer it, with an explicit no-match line instead of the whole store; and the prompt names all three so the copilot knows they exist. `MemorySuspensions` is file-based beside the memory store, so suspension is testable without a Context. Three stale assertions on the old delete wording were updated to the verified receipt. Evidence: MemorySuspensionsTest 5/5, MemoryWiringTest 5/5, agent+chat suites 3,689 tests 0 failures, compile clean. Not device-tested; CI not yet verified. |
| 2026-12-15 | `034329df` was red in CI while agent and chat suites passed: the failure was in `Stage83ExecutionGateTest`, which scans the tool gate's dispatch arms against the registry. Resolving `delete_memory`'s mode with a `when` inside the dispatch created `"suspend" ->` and `"resume" ->` arms, so the guard reported two arms the registry never advertises. The guard was right: suspend and resume are a MODE of delete_memory, not tools. The branch moved into `AgentMemory.forget`, the dispatch keeps one arm per advertised tool, and `MemoryWiringTest` now asserts that shape. Full suite 4,640 tests, 0 failures. Lesson recorded: a string branch inside the gate's when reads as a new tool. |
| 2026-12-15 | Memory grouping by subject, the answer to "my app vs my friend's app". `Fact` gains `kind` (OBSERVATION, SUMMARY, PROMPT, MANUAL, mirroring claude-mem's MemoryItemKindSchema) and `topic`, both defaulting to today's behaviour so existing facts are untouched and their files keep their exact bytes (the two keys are written only when set). `MemoryLifecycle` gains `group`, `topicScore` and `topicMatches`, and `route` now scores a topic hit by how many topic words the request names, because a flag made "my app" and "friend app" tie on the shared word "app". `save_memory` accepts `topic` and `kind`, attached through `attachLabels` the same way the legacy key is, so no store write path changed, and the prompt tells the copilot to pass a topic when a fact belongs to one subject among several. Before this, VN Code could separate facts only by scope (USER or PROJECT) and session, never by subject inside one project. Evidence: MemoryTopicGroupingTest 7/7, MemoryLifecycleTest 7/7, full suite 4,647 tests 0 failures. Still to come from the same comparison: item-count budget fitting (claude-mem's fitContextToBudget), a session summary writer, and a cached structural index. |
| 2026-12-15 | The rest of the comparison, plus the panel the owner asked for. `SecretScan` names 19 secret shapes and refuses a save before it reaches the store, wired into `save_memory` with a prompt rule saying where the value belongs instead; `MemoryLabels` derives Fact / Instruction / Decision for display the way Base44's panel does, and the memory row now shows kind and category together; `MemorySummary` writes a deterministic session summary (kind SUMMARY, topic session:<id>) from the turn's goal, outcome, tools and blockers, correcting its own record rather than appending, wired into the turn checkpoint; `StructureIndex` caches `read_project_structure` until the tree's fingerprint changes, excluding its own `.vncode` folder after the first version invalidated itself by writing its cache; `WorkingOn` renders Base44's six sections (goal, where it stands, progress, next steps, decisions, blockers) from the checkpoint shape VN Code already stores. NOT adopted: claude-mem's `fitContextToBudget` binary search, because `ChatInstructions.fitMemory` already fits whole lines to the remaining room and greedy prefix fitting is optimal there, so the earlier "fixed 400-char floor" claim was wrong about memory (it is the workspace block that uses `take`). The WorkingOn card is an engine only: the panel still needs its project root and conversation id wired. Evidence: MemoryEnginesTest 12/12, MemoryTopicGroupingTest 7/7, prompt budget 3/3. |
| 2026-12-15 | Memory panel and transcript, from the owner's five reports. "Saved automatically" was not broken code: `ChatSession.rememberInBackground` captures every user message and `MemoryPromotion` auto-accepts self-statements, but the panel listed facts oldest-first so a new fact landed at the bottom, and the card titled "Saved automatically" was actually `ReviewQueue.pending`, the candidates promotion DECLINED. Facts now sort newest-first and the card reads "Awaiting review". The History/timeline section gained a chevron header and starts folded. New `CopilotPersona`: a default I wrote (Steady Builder), save/load/reset on disk, secret and length refusal, a prompt line injected through a new trailing `persona` parameter on `ChatInstructions.build` (trailing so no positional caller shifts), and a panel section with Edit and Reset. `SecretScan.spans/mask` find secret ranges and mask them; `UserBubble` shows "Secret detected" with an eye toggle and masks only the secret, display-only, so the stored row, the copy action and what the copilot receives stay the real text. Masked rather than blurred because Modifier.blur needs API 31. NOT built: a tool letting the copilot change its own personality (it needs a new advertised tool plus the offer-target update). Evidence: MemoryPersonaAndMaskTest 8/8, full suite 4,666 tests 0 failures. Not device-tested. |
| 2026-12-15 | `set_personality`, on the owner's instruction "don't add it to core tools but available for all modes". Registered in `ToolRegistry` with `modes = READ_ALL` (Ask, Edit, Agent) and deliberately absent from `ASK_CORE`, `EDIT_CORE` and `AGENT_CORE`, so every mode can reach it while no core set grew; dispatch in `AgentTools.executeTool` calls `CopilotPersona.save/reset` and returns the real outcome, never a claim. The prompt names the mechanism in one line (owner rule: an unnamed mechanism is unimplemented) and that line plus the secret rule were compressed rather than raising the Ask cap, which the owner had already rejected once. Tests: `SetPersonalityToolTest` 5/5 (reachable in every mode, in no core, declaration explains set and reset, default returns through the same engine, prompt names it); `ToolRegistryTest` counts re-derived 139 -> 140, the Ask wave gains `set_personality`, and the argument expectation is action/title/text all optional. Full suite 4,671 tests, 0 failures. Not device-tested. |
| 2026-12-15 | The Working On card, wired. `WorkingOnSection` in `FactsScreen` reads the newest turn checkpoint through `CheckpointStore.loadAll` (root `filesDir/chat-checkpoints`, newest first) and renders the sections Base44 shows: goal, where it stands, progress, next steps, decisions, blockers, with `WorkingOn.NONE` when nothing is recorded. Progress is split into today and earlier days by a new pure `WorkingOn.progressByDay`, which drops repeated sentences and caps each day, so the same line from three turns does not fill the card. The card sits above the personality section and shows `nothing recorded` per empty section instead of hiding it, so an empty card is distinguishable from a missing one. Tests: three new cases in `MemoryEnginesTest` (day split and dedupe, per-day cap with newest first, empty input yields empty sections). Full suite 4,674 tests, 0 failures. Not device-tested. |
| 2026-12-15 | MCP inventory made verifiable. `McpInventory.describe` fused the live facts with the wording, so nothing could be checked without a device, a server and a network. The wording and the counting moved into pure `describeServers(servers, running, toolsFor)`, and `describe(context)` now only gathers: config from `McpClientManager.loadConfig`, running from `isRunning`, tools from `cachedToolsFor`. The reported line is configured / enabled / running, and per server one of disabled, running, or the honest "enabled, not running", so an enabled server is never called working. `McpInventoryCountTest` 4/4. Full suite 4,678 tests, 0 failures. NOT verified: no MCP server is configured in this workspace, so a real server's tool discovery and a live session remain device evidence. |
| 2026-12-15 | The copilot's own experience, on the owner's request: "I ask him to perform a task he does but hit some snags... he takes that info and saves it so other time he doesn't fall into the problem again". `ExperienceStore` keeps one lesson per tool-plus-problem (a repeat bumps `uses` instead of adding a twin) with the task, the tool, the problem, the route that worked and a faster route when known, capped at 200 and stored in `experience.jsonl`, deliberately separate from `FactsStore` so a lesson is never mistaken for something the user said. Secrets are refused before writing, not masked after. `save_experience` and `recall_experience` are reachable in every mode and in no core set; recall is word overlap and never invents a match. `ExperienceTest` 9/9. Registry 140 -> 142 tools. Full suite 4,691 tests, 0 failures. Not device-tested. |
| 2026-12-15 | The memory panel answers the owner's question with sections it did not have: `SummariesSection` groups the SUMMARY facts `MemorySummary` already writes into Today, Yesterday and dated days, with day chips as the optional calendar filter built only from days that have a summary, so a filter is never offered for an empty day. `LessonsSection` shows the copilot's saved experience with the tool, the problem, the route that worked and a faster route. Both are folded behind a chevron. Day grouping is pure `SummaryDays.group`, so the labels are decided by a test rather than the phone clock; `SummaryDaysTest` 4/4. |
| 2026-12-15 | The deferred thumbs rating, built on the owner's own glyph: one line-art `ImageVector` (`ThumbGlyph.ThumbsUp`) drawn once and mirrored with `scale(scaleX = -1f)` for thumbs-down, so the two cannot drift apart. `ThumbsRow` sits beside Copy under every message at the same 16dp size, and a tap is persisted to `reply-feedback/ratings.jsonl` keyed by the reply text, so the choice survives the row leaving the viewport. Display-only: nothing here changes the reply. |
| 2026-12-15 | Per-session summaries, the gap named in the previous report. `SummaryDays.sessionOf` reads the session back from the topic `session:<id>` that `MemorySummary` already writes, so nothing is stored twice, and `shortSession` gives a chip label that still tells two ids apart. The panel's Summaries section gained a session row above the day chips (hidden when only one session exists), and with every session shown each line carries its `[...abcdef]` tag so separate and combined histories are both readable; picking a session drops the tag and the day chips then filter inside that session. Both helpers are pure and `SummaryDaysTest` grew to 6/6. Full suite 4,693 tests, 0 failures. Not device-tested. |
| 2026-12-15 | The provider and model choice is persistent, on the owner's report that "the recently selected providers I did reset somehow on its own". `ChatSession.selection` was created from `PanelSelection()` defaults (gemini / ai_GEMINI / gemini-3.8-flash) and nothing wrote the choice anywhere, so every new and continued session went back to Gemini, which is why the continuation showed "No key found for gemini (looked for slot ai_GEMINI)" after the owner had picked another provider. `SelectionStore` writes providerId, keySlot, modelId and baseUrl to `panel-selection.txt` whenever the selection changes and reads it back when a session is built; a half-written or invalid file falls back to the defaults instead of producing a selection that cannot send. `SelectionStoreTest` 4/4. Full suite 0 failures (prod variant and dev variant both run). Not device-tested. |
| 2026-12-15 | The Render outage was a crash loop, not a cold start. From the Render API: 18 `server_failed` events with `nonZeroExit: 1` between 15:58 and 16:46 on instance ids that keep changing, and the log tail shows `QueryFailedError: tables can have at most 1600 columns` inside `DataSource.synchronize` → `RdbmsSchemaBuilder.addNewColumns`. `database.module.ts` enabled sync whenever `TYPEORM_SYNCHRONIZE=true`, and that variable is set on the service next to `NODE_ENV=production`, so every boot tried to add columns to a table already at Postgres's 1,600 limit, Nest exited 1 and Render restarted it. The Connectors Hub and the Connect button both call this backend, so both appeared to hang and the copilot fell back to "open the Connectors Hub". Sync is now local-development only, never in production. |
| 2026-12-15 | One connect card, one step. The owner reported two panels for a single request: the fancy card plus the plain inline setup panel it handed off to. `ConnectorConnectCard`'s Connect now decides by service type: an OAuth service goes straight to its sign-in page through `AgentConnectorManager.connectService`, and only a personal-token service (vercel, cloudflare, render, stripe, sentry, posthog, railway) still opens `ConnectorSetupInline`, because it has no page to open. `isPersonalTokenService` is public so the decision is testable, `ConnectorOneStepTest` 3/3, and the existing `OneConnectorSurfaceTest` guard was rewritten from the old wiring to the new intent. |
| 2026-12-15 | Connector intent admission. The copilot could list a service but not act on one: `use_connector` and `request_connector` were in no core set, so a call needed a `tool_search` round first and usually never happened. Making them core was rejected (Agent prompt 14,050 over its 14,000 cap, and core membership contradicts the connector slot guard), so `ConnectorOffer` admits the family by intent instead: a request naming a service or a service action admits `list_connectors`, `use_connector` and `request_connector` together, inside the existing target, and ordinary work admits none. Ask is excluded because it is read-only and already carries `list_connectors`. `ConnectorOfferAdmissionTest` 5/5, `ConnectorIntentTest` unchanged and green, `DynamicToolLoadingIntegrationTest` green after the Ask exclusion. |
| 2026-12-15 | Task switch across turns. A normal message after a finished turn stayed read as a continuation of the old task. `TaskSwitch.detect` fires on an explicit switch phrase, or on a message of at least three significant words that shares no significant word with the previous ask; a short follow-up never counts. `buildInstruction` then carries a `TASK SWITCH` block saying the earlier work is context, not the plan, and that it must not be resumed or repeated. The baseline is the last different request, so the continuation call inside one turn cannot read as a switch. `TaskSwitchTest` 6/6. Research basis, from source: Hermes `agent/interrupt_control.py` (a new message is its own interrupt reason, with soft/hard stops and redirect queues) and OpenClaw `attempt-steering-admission.ts` (accepting/paused/closed admission, withdrawn messages returned); neither carries a boundary across turns. |
| 2026-12-15 | Connector sign-in deadline. A raised Connect card had no expiry, so `use_connector` kept going out against a service nobody had finished connecting and came back as a bare 401. `ConnectorSignIn` records the service and start time when the card is raised, and after the 10-minute deadline (Hermes `tools/connectors/manage.py` uses the same bound) the call is refused with a message saying it expired, that nothing was called, and how to raise a fresh card. A live card does not block a call, so finishing the sign-in early still works. `ConnectorSignInTest` 6/6. |
| 2026-12-16 | Connector state machine. `list_connectors` reported two booleans, so the copilot could not tell a service that was never set up from one waiting on a card it had already raised. `ConnectorState` derives one of five named states (not set up, ready, card open, card expired, connected) from those booleans plus the raised-card record, and `formatStatuses` now prints the state and that state's next step. Card fields are injectable so the output is pinned without waiting ten minutes; the trailing-lambda call sites still bind to `onDeviceConfigured` because the new parameters sit before it. `ConnectorStateTest` 6/6. |
| 2026-12-16 | Typed credential kind and a data-use record, the last two connector gaps. `ConnectorCredential` answers what a service needs (OAuth page, personal token, or nothing configured) from the one token list the connect path already used, now internal instead of duplicated, and refuses a credential of the wrong kind the way OpenClaw pins one to the provider's declared auth mode. `ConnectorDataUse` records service, method, redacted path and outcome per call, capped at 400 lines, so "what did you read from my mail" survives the turn as Hermes `tools/connectors/data_use.py` intends; the query string is dropped and anything shaped like a credential is masked before it is written. Wired into the connect branch and into `useConnector`; recording runs inside `runCatching` so it can never break a call. `ConnectorCredentialTest` 5/5, `ConnectorDataUseTest` 5/5. |
