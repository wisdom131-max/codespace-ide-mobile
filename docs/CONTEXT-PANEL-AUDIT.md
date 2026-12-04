# Context-window panel: what VS Code renders, and what this panel is missing

Date: 2026-12-04. Method: read the VS Code source already vendored in this workspace
(`vscode-src/src/vs/workbench/contrib/chat/browser/widgetHosts/viewPane/`), then read this app's
`chat/panel/ContextWindowPanel.kt` (314 lines) and `engine/.../ContextMeter.kt` (180 lines).
Every claim below cites the file it came from. Nothing here is inferred from memory of VS Code.

## What VS Code actually does

**Data model** (`chatContextUsageDetails.ts:30-39`):

```ts
interface IChatContextUsageData {
    usedTokens: number;            // promptTokens + completionTokens
    completionTokens: number;
    totalContextWindow: number;
    percentage: number;
    outputBufferPercentage?: number;   // reserved for the response
    promptTokenDetails?: readonly { label, percentageOfPrompt }[];
    sessionCost?: number;
}
```

**The numerator** (`chatContextUsageWidget.ts:421-425`): `usedTokens = promptTokens + completionTokens`,
and `percentage = usedTokens / totalContextWindow * 100`. Completions count against the window.

**The reserve band** (`chatContextUsageWidget.ts:427-434`). This is the part most easily missed:

```ts
// The reserve band is a property of the model the user currently has selected
// (how much of its window is set aside for output), not of the past response,
const outputBufferPercentage = maxOutputTokens !== undefined
    ? (Math.max(0, maxOutputTokens - completionTokens) / totalContextWindow) * 100
    : undefined;
```

It is drawn as a second segment of the same bar (`chatContextUsageDetails.ts:99-103`,
`.quota-bit.output-buffer`) with its own legend, "Reserved for response" (`:106-108`), and it is
derived from the selected model, not from the last response.

**The thresholds** (`chatContextUsageWidget.ts:455-461`): `>= 90` adds `error`, `>= 75` adds
`warning`, otherwise neither. The pie shows actual usage only.

**The warning line** (`chatContextUsageDetails.ts:112-115`): "Quality may decline as limit nears.",
hidden until usage is high.

**The per-part rows** (`chatContextUsageDetails.ts:239-286`): grouped by category, each row carrying
`label` and `percentageOfPrompt`, rendered **relative to the context window** with one decimal
(`contextRelativePercentage.toFixed(1)`), and any row below 0.05% of the window is filtered out so the
list does not fill with zeroes (`:258-262`). A row that does not fall into a known category is
counted into "Other" (`:253`).

**Accessibility** (`chatContextUsageWidget.ts:187,453`): the icon carries
`aria-label="Context window usage: N%"`, updated on every render.

**Session cost** (`chatContextUsageDetails.ts:71-77`): rendered only when cost data exists; the
section is `display: none` otherwise.

## What this panel already does

From `ContextWindowPanel.kt`:

- Numerator is the provider's reported usage when present, else the measured estimate (`:79-80`).
- Denominator follows the selected model, with `ContextMeter.denominator` supplying a labelled
  assumption when the catalogue has no row.
- Colour thresholds 75/90, matching VS Code (`:84-89`).
- A source line naming where the number came from: model-reported, or measured because the provider
  sent no usage block (`:90-95`).
- Per-section rows showing share of prompt and an absolute window figure (`:243-270`).
- `contentDescription` carrying the numbers (`:70`).
- An over-share marker from `SectionBudget` when a part outgrows its allocation.

## The gaps, ranked - CORRECTED 2026-12-04

The first version of this table was wrong on three of its five rows, and the reason matters: I
compared the VS Code source against my memory of this panel instead of reading the panel's bar and
section code. Re-read before claiming. What is actually true:

| # | VS Code behaviour | This panel, verified in `ContextWindowPanel.kt` | Verdict |
|---|---|---|---|
| 1 | Reserve band drawn in the bar from the selected model's max output, with a legend | Band drawn at `:207-232`, width from the real reserve fraction, with the legend "Reserved for response" at `:234` | ALREADY PRESENT |
| 2 | Warning line when usage is high | "Quality may decline as limit nears." at `percent >= 75`, escalating to "Almost full - compact soon" at `>= 90` (`:146-152`) | ALREADY PRESENT |
| 3 | Rows relative to the window with one decimal | `tenthsLabel(section.tokens, window)` gives exactly that (`:310-314`) | ALREADY PRESENT |
| 4 | Parts under 0.05% of the window are hidden | Every non-zero part was listed | REAL GAP - now fixed |
| 5 | Session cost | No cost source exists in this app | Not applicable |

So the audit's only genuine finding was the visibility floor. It is now implemented as
`visibleSections(sections, window)`, a pure helper so the rule is asserted rather than eyeballed:
a part at 0.05% of the window (50 tokens in 100,000) is listed, one token under it is not, and an
unknown window hides nothing. The rows, their order, their numbers and the layout are unchanged.

Tests: `ContextRowFloorTest` (5).

## What I would add, and what I would not

Nothing further. The band, the legend, the warning and the decimal were already there, and the floor
was the only missing behaviour. Session cost stays out because there is no billing data to show.
