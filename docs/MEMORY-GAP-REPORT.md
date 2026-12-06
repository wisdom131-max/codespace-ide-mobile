# Memory: VN Code against the twelve researched projects

2026-12-06, baseline `c29e70db` plus the two changes in this commit.

**Method.** Every claim about VN Code below was read from this repository at the baseline commit and
is marked V (verified in code, with file), H (hypothesis, needs a device or a runtime check) or U
(not verified). Every claim about another project comes from the research tree in this conversation
(`user_research/open-source-agent-architecture/projects/…`), which was built from those projects'
source. Where that research itself recorded "not verified", it is repeated as not verified here
rather than upgraded.

---

## 1. What VN Code's memory actually does today (verified)

**Store.** `agent/facts/FactsStore.kt`: facts on disk with `id`, `content`, `scope`
(USER or PROJECT), `projectId`, `category`, `source` (EXPLICIT_USER or INFERRED), `confidence`,
`status`, `createdAt`, `updatedAt`, `lastUsedAt`, and a `legacyKey` that the key/value tools address.
A cap (`MAX_FACTS`) refuses rather than silently dropping.

**Four write paths.**
1. The `save_memory` tool → `agent/MemoryTools.kt` → `AgentMemory.saveIn`. Owner's key/value contract,
   default scope USER. Until this commit it needed an approval card; it no longer does (owner decision
   2026-12-06, recorded in `ChatPermissionStore.SAFE_TOOLS`).
2. Automatic extraction → `MemoryExtraction.capture` (MIN_CHARS 12, MAX_PER_MESSAGE 3, MAX_CHARS 240),
   called from `ChatSession.rememberInBackground` on every user message.
3. The Facts screen, where the owner can write or accept facts directly.
4. `MemoryIntent` (explicit "remember that…" phrasing) routes a message as a directive.

**Recall is automatic and already wired.** `ChatSession.memoryBlockFor(request)` →
`FactRetrieval.blockFor` runs on every request: it loads facts, embeds the request with
`TrainedEmbeddings.embedQuery` when the model is installed, backfills vectors, ranks, and marks the
picked facts used. Bounds: `MAX_PROMPT_FACTS` 6, `MAX_FACT_CHARS_IN_PROMPT` 180, `MAX_PROMPT_CHARS`
900, `MAX_PINNED_RULES` 3, `MAX_IDENTITY_FACTS` 2. Temporal decay exists: `MemoryDecay.factor(updatedAt)`
with category exemptions (`FactRetrieval` scoring). No MMR was found anywhere in the memory code (V:
a search for `mmr` in `agent/facts` returns nothing).

**Injection.** `ChatInstructions.fitMemory` places the block in a budgeted slot, and since this
commit it is fenced as DATA with markers inside the budget (`MemoryFence`).

**Consolidation.** Since this commit, the same value arriving under a second key corrects the
existing entry instead of appending a duplicate (`MemoryConsolidation`).

---

## 2. Why only three things survive across sessions (code-level diagnosis, V)

This is not a recall bug. Recall reads every fact that exists. The bottleneck is that almost nothing
becomes a fact.

`MemoryExtraction.capture` does not store anything. It builds candidates and calls
`ReviewQueue.enqueue` (`MemoryExtraction.kt:113`). The only code that turns a queued candidate into a
real fact is the Facts screen (`ui/screens/FactsScreen.kt:689` "Accept all", plus the per-candidate
accept beside it). No background pass, no turn-end pass, no threshold promotes them.

So the automatic path is a suggestion box the owner has to visit, and the owner does not visit it.
What does get stored is what the `save_memory` tool explicitly wrote, which is exactly the handful of
facts that show up across sessions. The count of three is consistent with three explicit saves.

Two consequences follow, and both are worth fixing on their own:
- A memory the owner asked for in plain language ("remember I deploy on Fridays") depends on
  `MemoryIntent` recognising the phrasing. Anything phrased differently is captured as a candidate and
  then never promoted.
- The Facts screen's queue grows with candidates nobody sees, which also makes the feature look
  broken rather than quiet.

**Fix direction.** Promote inferred candidates automatically, with the review queue kept for the
ones that are genuinely uncertain. This is what mem0 and Hermes do (below), and it is the single
change that turns the 3 into "everything I actually said".

---

## 3. How the researched projects build memory (from the research tree)

**mem0.** An extraction pipeline: an LLM reads the turn and extracts facts, then a second prompt
(`DEFAULT_UPDATE_MEMORY_PROMPT`) classifies each new fact against existing memories as add, update,
delete or no-op. It keeps an entity record per extracted entity linked to memories, a history of
changes, and warns explicitly about memory poisoning because extraction reads untrusted conversation
text.

**Hermes.** Three creation routes: an agent-initiated `memory` tool with `add`, `replace`, `remove`,
`patch`; a review-initiated background reviewer (`agent/background_review.py`) that proposes writes
out of turn; and a provider hook through `MemoryManager`. Storage is two markdown files, split user
versus environment. Memory is fenced on ingress and scrubbed on egress with a stream-aware scrubber.
Write approval is staged. Ranking lives in the provider, not the core (no BM25, no MMR, no decay
constants in the inspected path). The research recorded that automatic extraction without a tool
call was **not verified** in Hermes.

**OpenClaw.** Retrieval is the strong part and is verified in detail: hybrid scoring at 0.7 vector /
0.3 text, MMR enabled at λ 0.7, temporal decay with a 30-day half-life, and a candidate set four
times the requested count so MMR has something to diversify. Storage is markdown chunked by heading.
Background "dreaming" consolidation runs on by default. Whether a separate extraction model decides
what to remember was **not verified**.

**The rest** (per the comparison doc): Aider, Cline, Continue, Goose, LangGraph, n8n, Swarm and
harness-engineering-101 have no durable memory of their own, or only per-session state. Their value to
this question is that they show memory is not mandatory for a coding agent, which is why VN Code's
memory has to earn its prompt space.

---

## 4. Gap matrix

| Axis | VN Code | Research best | Gap |
|---|---|---|---|
| Extraction | regex-shaped candidates from the user's message | mem0 LLM pipeline; Hermes background reviewer | **Yes**: VN's is rule-shaped and never promotes itself |
| Promotion | manual accept in the Facts screen | mem0 writes after classification; Hermes reviewer proposes and stages | **Yes**, the 3-fact cause |
| Update decision | same-value consolidation on write (this commit) | mem0 add/update/delete/noop classifier | Partial: no semantic update decision |
| Retrieval ranking | relevance with embeddings when installed, decay, no MMR | OpenClaw hybrid 0.7/0.3, MMR λ 0.7, 4× candidates | **Yes** |
| Decay | present, category-exempt | OpenClaw 30-day half-life | Small: constants differ, mechanism present |
| Prompt budget | 6 facts, 180 chars each, 900 chars block | OpenClaw fetches 4× the requested count | **Yes**: VN's cap is a hard ceiling |
| Injection trust | fence in, scrub out (this session) | Hermes same | None now |
| Poisoning defence | `FactGuard` plus fence | mem0 warns only | None, VN is ahead |
| Cross-session visibility | scope ALL_SESSIONS default; PROJECT facts keyed by `projectId` | Hermes user/environment split | H: whether `projectId` is stable across sessions is unverified and would silently hide project facts |
| Entity links | none | mem0 entities | **Yes**, low priority on a phone |
| Consolidation pass over existing facts | none | OpenClaw dreaming; mem0 update prompt | **Yes** |
| Tool discoverability | registered, with a `<tool>` example in `AgentTools.kt:143`; no system-prompt rule saying WHEN to save | Hermes tool docs per toolset | **Yes**: the copilot is not told when a save is warranted |

---

## 5. What to build, in order

1. **Auto-promote extracted candidates** (the 3-fact fix). Accept inferred candidates at turn end
   when they pass a confidence bar, keep the queue for the rest, and say in the transcript what was
   remembered. Consolidation already prevents duplicates.
2. **Tell the copilot when to save.** A short system-prompt rule naming `save_memory` and the
   situations that warrant it (a decision, a preference, a standing rule, a project fact). Without
   this, the tool is available and unused.
3. **Raise the recall ceiling and add MMR.** More candidates, then diversify, so six slots are not
   filled by six paraphrases of one fact.
4. **A consolidation pass** over existing facts: same meaning, different wording, merged with history.
5. **Entity links** last. Useful for a knowledge base, expensive on a phone.

## 6. Not verified

- Whether `projectId` is stable across sessions, so PROJECT facts survive (H; a check in the app
  settles it).
- Whether the three surviving facts came from `save_memory` or the Facts screen (H, inferred from the
  code paths).
- Any device behaviour. No APK was built and nothing was installed.
