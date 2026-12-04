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

## The gaps, ranked

| # | VS Code behaviour | This panel | Evidence | Cost to close |
|---|---|---|---|---|
| 1 | Reserve band drawn in the bar, from the selected model's max output, with a "Reserved for response" legend | Nothing drawn. `ContextMeter.Segments.reservedChars` exists and is measured, but the panel never renders it | `chatContextUsageWidget.ts:427-434`, `chatContextUsageDetails.ts:99-108`; `ContextMeter.kt:19` has the field | Small: one more fill segment and a legend inside the existing bar |
| 2 | Rows grouped by category, window-relative percentage with one decimal, rows under 0.05% hidden | Flat list, prompt-relative percentage, no decimal, no floor | `chatContextUsageDetails.ts:239-286` | Small: grouping over the existing `sections` list |
| 3 | Warning line when usage is high | Colour only, no sentence | `chatContextUsageDetails.ts:112-115` | Trivial: one Text, shown past the existing threshold |
| 4 | Session cost | No cost source exists in this app, so nothing to render | `chatContextUsageDetails.ts:71-77` | Not applicable |
| 5 | Icon `aria-label` with the percentage | Present | `chatContextUsageWidget.ts:187` | Done |

Gap 1 is the substantive one: it answers "how much room is left for the answer", which the current
panel cannot answer at all, and the number is already measured.

## What I would add, and what I would not

Add, all inside the existing layout and without moving or restyling a component:

1. The reserve segment on the existing bar plus its legend, from the selected model's output limit.
2. The warning sentence, shown only past the existing warning threshold.
3. The 0.1% floor and one decimal on the existing rows.

Not add: session cost (no billing data), and any change to the panel's structure, order or tokens.

Status: audit only. No panel code was changed for this document.
