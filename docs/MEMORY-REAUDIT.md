# Memory, re-audited end to end against the researched projects

2026-12-07, main `985c9e54`. Supersedes `docs/MEMORY-GAP-REPORT.md` (2026-12-06, `c29e70db`) as the
current state, and answers the owner's requirement that the whole memory system be compared against
the prior source-code research including those projects' own prompts.

**Labels.** V = verified in this repository's code at the commit above, with the file. H = hypothesis
that needs a device or a runtime check. U = not verified. Claims about other projects come from the
research tree built from their source (`user_research/open-source-agent-architecture/projects/…`);
where that research recorded "not verified", it stays not verified here.

**What changed since the previous report.** Auto-promotion now exists (`MemoryPromotion`, wired into
`MemoryExtraction.capture`), `save_memory` needs no approval card, and all seven memory and recall
tools reach every mode. So three rows of the old gap matrix have moved; the rest are unchanged.

---

## 1. The owner's five questions, answered first

**Can every mode recall and use memory?** Yes (V). `ToolRegistry.READ_ALL` is
`setOf(ASK, EDIT, AGENT)` and every one of `save_memory`, `read_memory`, `delete_memory`,
`memory_search`, `recall_context`, `recall_output` and `search_conversation` declares
`modes = READ_ALL` (`chat/panel/ToolRegistry.kt`). Recall itself is not a tool: `ChatSession.memoryBlockFor`
runs on every send with no mode test (`ChatSession.kt:1127`, `:2327`).

**Is recall automatic, without the model asking?** Yes (V). `memoryBlockFor` → `FactRetrieval.blockFor`
on every request, with an identity fallback when the message carries no usable tokens
(`FactRetrieval.kt:305`).

**Does the copilot know the tool and when to use it?** Yes (V). `ChatModePrompts.SAVE_RULE` names
`save_memory` with the four situations that warrant a save, and names `read_memory`/`memory_search`
before asking the user to repeat something and `delete_memory` for a correction. One rule serves all
three modes since 2026-12-07; the split into a recall-only rule existed only while Ask had no
reachable write tool.

**Does memory save without an approval card?** Yes (V). `ChatPermissionStore.SAFE_TOOLS` contains
`save_memory` (owner decision 2026-12-06).

**Does memory survive across sessions?** Partly verified. The store is on disk with `scope`
USER/PROJECT and `projectId` (`agent/facts/FactsStore.kt`), USER is the default on save
(`AgentMemory.kt:101`), and recall filters by project with a `"default"` fallback when the id is blank
(`ChatSession.kt:1902`). What is still H: whether the caller's `projectId` is the same string across
app restarts. If it is not, PROJECT facts silently stop being recalled. A device check settles it.

---

## 2. Axis by axis

| Axis | VN Code now | Research best | State |
|---|---|---|---|
| Storage | facts on disk: id, content, scope, projectId, category, source, confidence, status, timestamps, lastUsedAt, legacyKey; cap refuses rather than drops (V `FactsStore.kt`) | mem0 vector store + entity records; Hermes two markdown files, user vs environment; OpenClaw markdown chunked by heading | Fine |
| Write paths | four: `save_memory` tool, automatic extraction, Facts screen, `MemoryIntent` phrasing (V) | mem0 LLM pipeline; Hermes tool + background reviewer + provider hook | VN has no LLM extraction (gap 3) |
| Approval on write | none for `save_memory` (V) | Hermes stages approval | VN matches the owner's decision, not Hermes |
| Extraction | rule-shaped candidates, MIN 12 / MAX 3 per message / MAX 240 chars (V `MemoryExtraction`) | mem0 extracts with a model | Narrower, deliberate on a phone |
| Promotion | automatic for `SELF_STATEMENTS` kinds, USER scope, inside the length bounds, not a question; everything else queues (V `MemoryPromotion.decide`) | mem0 writes after classification; Hermes reviewer proposes | **Fixed** since the last report (was the 3-fact cause) |
| Update decision | `MemoryConsolidation.decide` → CREATE / UPDATE / NOOP on the write path (V `AgentMemory.kt:84`) | mem0 add/update/delete/noop prompt | Partial: no DELETE decision, no semantic merge of reworded facts |
| Consolidation over existing facts | none (V: `MemoryConsolidation` has one caller, the save path) | OpenClaw "dreaming"; mem0 update prompt | **Open** (gap 2) |
| History | `MemoryTimeline` records events per project and pages them back (V) | mem0 change history | Present |
| Recall trigger | every request, mode-independent (V) | all three projects retrieve per turn | None |
| Ranking | required word overlap for precision, semantic candidates added when a vector exists, standing score, temporal decay with category exemptions (V `FactRetrieval`) | OpenClaw hybrid 0.7 vector / 0.3 text | No hybrid weighting (minor) |
| Diversity | none: `mmr` appears nowhere in the Kotlin sources (V) | OpenClaw MMR λ 0.7 | **Open** (gap 1) |
| Candidate width | one pass over all facts, no multiplier (V) | OpenClaw 4× requested before diversifying | **Open** (gap 1) |
| Prompt budget | 6 facts, 180 chars each, 900-char block, 3 pinned rules, 2 identity facts (V `FactRetrieval.kt:17-34`) | OpenClaw fetches 4× then trims | Hard ceiling, unchanged |
| Injection trust | fenced as DATA inside the budget (V `MemoryFence`, `ChatInstructions.fitMemory`) | Hermes fences ingress | None |
| Poisoning defence | `FactGuard`: secret reason, high-entropy test, injection reason by source (V) | mem0 documents the risk only | VN ahead |
| Egress scrubbing | credentials scrubbed from provider responses (V `ServiceApi.kt:695`); memory text is not stream-scrubbed | Hermes stream-aware scrubber | Different scope, not a parity gap |
| Entity links | none (V) | mem0 entities | Deferred by the owner as expensive on a phone |
| Tool discoverability | `SAVE_RULE` names all four tools with situations (V) | Hermes per-toolset tool docs | **Fixed** since the last report |

---

## 3. What is genuinely still open, in order

1. **MMR plus a wider candidate set.** Six slots can still be filled by six paraphrases of one fact,
   and OpenClaw is the project that solved exactly this: pull four times the requested count, then
   diversify at λ 0.7. Self-contained pure code, testable without a device, no new storage.
2. **A consolidation pass over existing facts.** Same meaning, different wording, merged with a
   timeline event. mem0 and OpenClaw both do it out of band. This is the only remaining item that
   makes the store get better with age instead of merely bigger.
3. **Extraction breadth.** mem0 extracts with a model; VN matches patterns. Raising it means a second
   model call per message, which costs the owner tokens on every turn. Not recommended on a phone
   until the free-token ceiling stops binding (recorded as the live blocker).
4. **PROJECT facts never auto-promote.** Deliberate: `MemoryPromotion.decide` returns REVIEW for
   `FactScope.PROJECT` because a project fact that is wrong is worse than one that is missing. Left as
   is unless the owner says otherwise.
5. **Entity links.** Unchanged, last, as previously agreed.

## 4. Not verified

- `projectId` stability across restarts (H, device check).
- Any device behaviour: no APK has been built or installed.
- Whether a real provider cache or embedding model is present on the owner's device, which changes
  whether the semantic half of ranking runs at all (H).
