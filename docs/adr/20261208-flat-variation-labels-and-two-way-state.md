# Flat variation labels and a two-way state

Accepted 2026-12-08 with the approved [flat variation versions and active / passive plan](../plans/archive/20261208-flat-variation-versions-and-active-passive.md) (Key Decisions 1 to 3 and 6 to 10), every open question answered as recommended. It supersedes Decisions 1 to 4 and 6 of [variation version names](20261126-variation-version-names.md) and amends Decisions 2 (a one-way state) and 5 (a single life) of [stored, editable sweep variations](20261122-stored-editable-variations.md).

## Context

A variation is one stored sweep entry: a configuration that never changes, replayed on every captured buy while the variation is active. Two rules built up around it no longer fit together.

- **Two identifiers.** On 26 November a *name* was derived from the replaces chain (`V10` shown as `V03.1`) while the stored label stayed the key. A URL, a sweep row and a log line said `V10` while the page said `V03.1`, and two counters handed out numbers: `seq` and the number parsed out of labels.
- **A one-way state.** `ARCHIVED` was final, so the edit line of a variation could never fork. A derived name relies on exactly that (the earlier ADR lists a fork as its revisit trigger). Once a variation can be made active again and edited again, the second edit of `V03` is also `V03.1` and collides on `uq_automation_variations_label`.

There is no coded limit on active variations; the plan held ten only because the state was one way and the seed held ten.

## Decision

1. **The label is the only identifier, and it is flat.** Every variation stored by a create or an edit takes `V` plus its `seq`, two digits at least (`VariationEditRules.labelOf`). `seq` is the plan's highest sequence number plus one, over active and passive rows alike, and is the single counter. Derived names (`VariationNames`, `name`) and order by name are removed; lineage stays in `replacesLabel` ("made from V03"). Stored labels are never rewritten: `V10` to `V15` read as `V10` to `V15` again, and a dotted label stored since 26 November (`V03.3`) keeps it and works in paths. Each such row used up one number once, so a gap is possible, never a collision (the highest number in any label is never above the highest `seq`); `uq_automation_variations_label` is the backstop and answers 409 `AUTOMATION_CONFLICT`.
2. **Stored labels, ids and sweep rows are never rewritten.** A label also keys sweep runs (`sha256(item|plan|label)`), the JSON of each sweep event, every console URL and sent Telegram messages.
3. **An edit still saves a new version and makes the edited one passive.** Configurations stay immutable; only the label of the new version changes. The edited variation can now be activated again, and a second edit of it makes `replacedByLabel` name the newest version.
4. **`ARCHIVED` becomes `PASSIVE`, end to end**: enum, stored value, API and console. The old word meant final, which is no longer true. A startup update stores existing rows as `PASSIVE` (see Consequences).
5. **Activate and deactivate are idempotent by target state**, `POST /api/automation/variations/{label}/activate` and `/deactivate`, which replace `/archive`. Asking for the state a variation has answers 200 and writes nothing. Each runs under the lock on the plan's active rows, so changes of one plan run one after the other.
6. **`V00` stays always active.** It is the baseline every other variation is compared with, it keeps the startup check ("at least one active variation") true, and it is the row the plan's lock always finds. It is refused for edit and deactivate.
7. **Activation re-checks what creation checked**, in this order: an active variation with the same settings (`VARIATION_DUPLICATE`, naming it); a minimum signal size that is missing or below the capture filter (`VARIATION_NOT_ACTIVATABLE`, which the next startup would refuse); a plan already keeping 2,000 earlier spans (`VARIATION_HISTORY_LIMIT_REACHED`). It does not re-run the full settings validation: a variation stored before a later validation rule existed can be activated without meeting that rule (decided 2026-12-09, kept as planned).
8. **A variation's life is a list of active spans.** The row keeps the current span (`active_from`, and `archived_at`, now `passiveSince`); each activation stores the ended span in the new table `automation_variation_spans`. A day has a verdict row for a variation when one of its spans covers the day, or a buy of that day ran under it, so the days it was passive stay exactly as they were and the console can show when it was passive.
9. **No limit on active variations is added.** The 500-row bound of a plan stays; it counts versions ever stored, not active ones. A plan with 25 active variations gets 25 sweep rows per buy.
10. **Order is by sequence everywhere**: the list, the run chips, the Telegram lines. The latest version is the last row.

Activation is forward-only, as create and edit are (Decision 6 of the stored-variations ADR): nothing already simulated is replayed, no sweep row is written, changed or deleted by either switch, and tallies are unchanged (a simulated buy with no row for the label counts `unscored`).

## Alternatives

- **Keep derived names and make a fork name `V03.1.1`.** Rejected: names would grow with every round trip and stay a second identifier.
- **Keep parsing labels for the next number (`nextBaseLabel`).** Rejected: it leaves no gap but keeps a second counter beside `seq`.
- **Show `V` plus `seq` for old rows too.** Rejected: a row stored as `V16` with `seq` 17 would show as `V17`, the two-identifier problem again.
- **One span, clearing `archived_at` on activation.** Rejected: no new table, but every past day of the gap would gain a row for the variation after the fact, and the dates it was passive would be lost.
- **Keep `ARCHIVED` in the database and the API and only show "Passive" in the console.** Rejected: a smaller diff and no data change, but two words for one state from then on.
- **An edit that leaves the original active.** Rejected: it changes an existing rule and doubles the active set with every edit; "new variation, copy settings from" already runs both.

## Consequences

- **Breaking HTTP change for the console** (its only client, shipped in the same push): `name` removed; `state` is `ACTIVE` or `PASSIVE`; `archivedAt` is `passiveSince`; `seq` and `earlierSpans` added; `?state=ARCHIVED` is 400; `/archive` is 404; `VARIATION_ARCHIVED` is `VARIATION_PASSIVE`; new codes `VARIATION_NOT_ACTIVATABLE` (`fields.minSignalSol`) and `VARIATION_HISTORY_LIMIT_REACHED`.
- **Schema.** One additive table, `automation_variation_spans` (unique `uq_automation_variation_spans_seq` on `(plan_id, label, span_seq)`, rows written once). The column `archived_at` keeps its name. One data change: the first start after the deploy runs `update automation_variations set state = 'PASSIVE' where state = 'ARCHIVED'` as the first step of the variation startup, logged once with the row count and a no-op afterwards; the startup schema repair has already widened the check on `state` to allow `PASSIVE`. It is not done by hand before the deploy because the running build cannot read `PASSIVE`.
- **Known cost:** a console request or a tick that reads all variations between the web server coming up and the startup step finishing fails once and succeeds on its next try.
- **Rollback.** Before redeploying the previous build, run `update automation_variations set state = 'ARCHIVED' where state = 'PASSIVE';`. That build ignores the spans table and reads flat labels like any other label.
- Reads of a plan take two bounded queries (rows, at most 500; spans, at most 2,000), never one per row; `activePlan()` needs no spans. The rows are read before the spans: an activation that commits between the two reads then repeats a span at worst, where the other order would lose the span it ended. A plan with more than 2,000 spans fails the read (bound + 1 is read) instead of dropping the rest. Readers that only need each label's sequence number (the run chips, the buy message) read the rows alone.
- Each active variation adds one offline replay per captured buy and no provider request, so many active variations lengthen a sweep tick rather than a provider bill.
- A change of one variation writes no other variation's row, label or `seq`.

## Revisit when

A plan needs more than 500 variations or 2,000 spans; a catch-up replay of a newly activated variation over its current window is wanted (it needs rules of its own: how far back, what a failed catch-up means for a `SIMULATED` item, whether verdicts wait for it); `V00` must itself be switchable; or the dotted legacy labels become a nuisance for a client, when renaming them by SQL with automation stopped can be planned on its own.
