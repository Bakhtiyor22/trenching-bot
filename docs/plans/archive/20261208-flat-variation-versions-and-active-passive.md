# Flat variation versions and a two-way Active / Passive state

> Every variation gets one stable number (`V00`, `V01`, … `V16`, `V17`), an edit saves the next number instead of
> `V03.1`, and any variation except the baseline can be switched between Active and Passive as often as needed, with
> no ceiling on how many are active.

Status: Delivered (2026-12-09; approved 2026-12-08, every open question answered as recommended)

## Context

Variations are owned by `console.automation`. A variation is one stored sweep entry: a `SimulationConfig` that never
changes, replayed on every captured buy while the variation is active.

### How it works today

- **Storage.** `automation_variations` (`AutomationVariationEntity`): `label` (the key), `seq` (creation order),
  `state` (`ACTIVE` or `ARCHIVED`), `replaces_label`, `replaced_by_label`, `active_from`, `archived_at`, the
  configuration columns (written once) and `request_id`. Unique on `(plan_id, label)`, `(plan_id, seq)` and
  `(plan_id, request_id)`. The id is `sha256(plan|label)`.
- **Where a label is also stored.** `automation_sweep_runs` (`label`, and an id of `sha256(item|plan|label)`), the JSON
  detail of each item's sweep events, every console URL and the Telegram messages already sent. This is why a stored
  label can never be renamed.
- **Seed.** `SweepPlans.DECU_SWEEP_1` seeds `V00` to `V09` once (`AutomationVariationSeedTransaction`). After that the
  rows are the authority.
- **Changes** (`AutomationVariationTransaction`, each one transaction under a write lock on the plan's active rows):
  - *edit*: archives the target and stores a replacement, linked by `replaces_label` / `replaced_by_label`;
  - *create*: stores a new active variation;
  - *archive*: sets `ARCHIVED` and `archived_at`. There is no way back.
- **Sweep.** `AutomationSweepService` reads `activePlan()` (every `ACTIVE` row, by `seq`) and replays each entry on each
  due buy, re-reading up to three times so a variation created meanwhile runs too.
- **Scoring.** `DayScoring` gives a variation a verdict row for a trading day when `VariationLife(activeFrom,
  archivedAt)` covers the day, or a buy of that day ran under it.
- **Console.** `VariationsPage` (All / Active / Archived tabs), `VariationDetailPage` (settings, lineage, Edit, Archive
  with a confirmation that says "it can't be made active again"), `VariationNewPage` (with "Copy settings from").

### How the naming got here

| Commit | Rule | Result |
|---|---|---|
| `219fc93` (22 Nov) | label = `V` + `seq`; an edit takes the next number | V03 → V10 → V12 |
| `26154b7` (26 Nov) | a *name* is derived from the replaces chain (`VariationNames`); an edit is stored under a dotted label; a new variation takes "one past the highest number any label starts with" | V10 is shown as `V03.1`; an edit of it is stored as `V03.3`; the next new one is `V16` |

### Problems found

1. **There is no coded limit of 10.** No constant, query or check caps the active variations. The ceiling is
   structural:
   - the plan is seeded with exactly 10 (`V00`–`V09`);
   - an edit is one for one: it archives one and creates one;
   - archive is one way, so the active set can only shrink (`ArchiveAction`: "can't be made active again");
   - only "New variation" (since 26 Nov) adds one, and it refuses settings an active variation already has.

   So in practice the plan stays at the 10 seeded lines, and a variation that was archived is lost to the sweep for
   good. Two console texts also assume 10 or V00: `AutomationDayPage.tsx:577` ("its 10 sweep runs") and
   `AutomationDayPage.tsx:329` (the literal `'V00'`).
2. **A variation has two identifiers.** The stored `label` is the key; the derived `name` is what people see. For the
   six legacy edits they differ (`V10` is shown as `V03.1`), so a URL, a sweep row and a log line say `V10` while the
   page says `V03.1`.
3. **Two mechanisms hand out numbers.** `seq` (max + 1) and the number parsed out of labels
   (`VariationNames.nextBaseLabel`). They have already diverged: a dotted edit uses up a `seq` but no base number.
4. **Derived names only work while the state is one way.** `V03.1` means "first edit of V03" and relies on "only the
   active head of a line can be edited, so a line never forks" (ADR `20261126-variation-version-names`, Decision 2).
   Once V03 can be made active again and edited again, the second edit is also `V03.1`: it collides on
   `uq_automation_variations_label`. That ADR lists exactly this as its revisit trigger. The naming and the requested
   Active / Passive switch cannot both stand.
5. **Name order hides the newest.** The list is ordered `V00, V01, V01.1, V02, …`, so the latest version sits in the
   middle of the table.
6. **The one-way state is built in.** `VariationState { ACTIVE, ARCHIVED }`, the `Variation.init` check, the entity
   comment ("only from active to archived"), the single-span `VariationLife`, `VariationArchivedException` and the
   console copy all assume it.

What is **not** a problem: the next number never comes from the count of active variations. It is `max(seq) + 1` over
every row of the plan, read under the plan's lock, with `uq_automation_variations_seq` behind it.

### Ownership

`console.automation` owns all of it. The change stays inside that module, except:

- its HTTP contract changes (**breaking for the console**, its only client, which ships in the same push);
- `console.domain.RunVariationLookup.labels` keeps its signature but orders by sequence instead of by name;
- the two Telegram messages print labels.

`replay`, `strategy`, `papertrading` and the replay fixture schema are untouched.

## Scope

### In scope

- **A.** One identifier per variation: the stored label. New labels are `V` plus the sequence number. Derived names
  are removed.
- **B.** A two-way state, `ACTIVE` / `PASSIVE`, with activate and deactivate actions, and the history of when a
  variation was active.
- **C.** Console: the Active / Passive switch, a list that stays usable with many versions, the latest version marked,
  status history, confirmations, loading, success and error states.
- **D.** Tests, README, a new ADR.

### Out of scope

- Renaming any stored label, sweep run, id or history event. `V10`–`V15` and any dotted label stay as stored.
- Replaying a newly activated variation on buys that were already simulated (ADR `20261122`, Decision 6). Activation
  is forward-only, as create and edit are today.
- Changing what `V00` is, the duplicate-settings rule, the scoring rules (22–24, 33–34) or the 500-row bound of a plan.
- The optional console features listed under "Optional, not built in this plan".

## Key Decisions

1. **The label is the only identifier, and it is flat.**
   - Every variation stored from now on, by a create or by an edit, takes the label `V` + its `seq`, two digits at
     least (`VariationEditRules.labelOf`, which already exists).
   - `seq` stays `max(seq) + 1` over all of the plan's rows, active and passive. It is the single counter.
   - `VariationNames`, `VariationName`, the derived `name` and name ordering are removed. Lineage stays visible through
     `replacesLabel` ("made from V03").
   - Why `V` + `seq` cannot collide with a stored label: every row uses up one `seq`, and a base label was always at
     most one past the highest base label, so the highest number in any label is never above the highest `seq`.
     `uq_automation_variations_label` is the backstop and answers 409 `AUTOMATION_CONFLICT`.
   - *Rejected: keep `nextBaseLabel` (parse the labels).* It leaves no gap, but keeps a second counter beside `seq`.
   - *Rejected: show `V` + `seq` for old rows too.* A row stored as `V16` with `seq` 17 would be shown as `V17`, which
     is the two-identifier problem again.
2. **Stored labels are never rewritten.** `V10`–`V15` are shown as `V10`–`V15` again (they were shown as `V03.1`,
   `V03.2`, `V04.1`, `V09.1`, `V01.1`, `V07.1` since 26 Nov). A dotted label stored since then (`V03.3`) keeps it.
   If such rows exist, one number is skipped for each, once (Open Question 2).
3. **An edit still saves a new version and makes the edited one passive.** This is today's rule (configurations are
   immutable, ADR `20261122` Decision 2); only the label of the new version changes. The edited variation can now be
   made active again (Open Question 4).
4. **`ARCHIVED` becomes `PASSIVE`, end to end**: the enum, the stored value, the API and the console. "Archived"
   meant final, which is no longer true, and one word for one state avoids a second vocabulary (Open Question 3).
5. **Two actions, each idempotent by its target state.** `activate` and `deactivate` are `POST` actions beside `edit`.
   Asking for the state a variation already has answers 200 and writes nothing, so they need no request id (as
   `archive` today).
6. **`V00` stays always active.** It is the agreed baseline every other variation is compared with, and it guarantees
   that the plan has an active variation (the startup check needs one, and the plan's lock needs a row to lock). It
   is refused for edit and deactivate as today (Open Question 5).
7. **Activation re-checks what creation checked.** A passive variation's settings were valid when stored, but the
   plan has moved on since. Activation is refused when an active variation has the same settings, or when its
   minimum signal size is below the capture filter (which would fail the next startup).
8. **A variation's life is a list of active spans.** The row keeps the current span (`active_from`, `archived_at`);
   each earlier span is stored in a new table when the variation is activated again. Scoring gives it day rows for
   the days a span covers, so the days it was passive stay exactly as they were. This is what "status history" in the
   console reads (Open Question 6).
   - *Rejected: one span, clearing `archived_at` on activation.* No new table, but every past day of the gap would
     gain a row for the variation after the fact, and the dates it was passive would be lost.
9. **No limit on active variations is added.** The existing bound of 500 rows per plan
   (`AutomationLimits.MAX_VARIATIONS_PER_PLAN`) stays. It bounds every read of the plan and counts versions ever
   stored, not active ones.
10. **Order is by sequence everywhere**: the list, the run chips, the Telegram lines. Number order and creation order
    are then the same, and the latest version is the last row.

## Module Contracts

**`console.automation` HTTP** (the console follows in the same push):

- **`AutomationVariationResponse`** (**breaking**):
  - removes `name`;
  - `state` is `ACTIVE` or `PASSIVE`;
  - `archivedAt` becomes `passiveSince`;
  - gains `seq: Int`;
  - gains `earlierSpans: List<AutomationVariationSpanResponse>` (`activeFrom: Instant?`, `activeTo: Instant`),
    oldest first; `activeFrom` null means since the plan began.
- **`GET /api/automation/variations?state=`** accepts `ACTIVE` or `PASSIVE` (**breaking**: `ARCHIVED` is now 400
  `INVALID_REQUEST`). Items come in sequence order (**order change**).
- **`POST /api/automation/variations/{label}/activate`**, no body (new):
  - 200 with the variation, `ACTIVE`, also when it already was;
  - 404 `AUTOMATION_VARIATION_NOT_FOUND`;
  - 409 `VARIATION_DUPLICATE` with `fields.label` naming the active variation that has the same settings;
  - 409 `VARIATION_NOT_ACTIVATABLE` with `fields.minSignalSol` when the stored minimum signal size is missing or
    below `capture-min-signal-sol`;
  - 409 `VARIATION_HISTORY_LIMIT_REACHED` at the span bound;
  - 409 `AUTOMATION_CONFLICT` when the row changed underneath.
- **`POST /api/automation/variations/{label}/deactivate`**, no body (**replaces `/archive`, which is removed**):
  - 200 with the variation, `PASSIVE`, also when it already was;
  - 404 `AUTOMATION_VARIATION_NOT_FOUND`; 409 `VARIATION_BASELINE` for `V00`.
- **`POST …/variations`** and **`POST …/variations/{label}/edit`**: unchanged, except that the stored label is flat
  (`V17`) and editing a passive variation answers 409 `VARIATION_PASSIVE` (**renamed** from `VARIATION_ARCHIVED`).
- Every `{label}` path still accepts a dotted label, for the rows that have one.

**`console.automation.domain`:**

- `VariationState { ACTIVE, PASSIVE }`.
- `Variation`: `archivedAt` becomes `passiveSince`; gains `earlierSpans: List<VariationSpan>`;
  `life: VariationLife` is built from the earlier spans plus the current one.
- `VariationSpan(activeFrom: Instant?, activeTo: Instant)`.
- `VariationLife(spans: List<…>)` with `covers(day, calendar)`: true when any span covers the day.
- `VariationEditRules`: `requireActivatable(target, active, captureMinSignalSol)`, `requireDeactivatable(label)`
  (today's `requireArchivable`).
- `VariationStateResult(variation: VariationView, changed: Boolean)` replaces `VariationArchiveResult`.
- New exceptions: `VariationPassiveException` (renames `VariationArchivedException`),
  `VariationNotActivatableException`, `VariationHistoryLimitReachedException`.
- **Removed:** `VariationNames`, `VariationName`, `VariationView.name`.
- `AutomationIds.variationSpan(planId, label, spanSeq)`.

**`console.domain`:** `RunVariationLookup.labels(runIds)` keeps its signature; each run's labels come in sequence
order.

**Automation messages:** `BuyVariationResult` carries `label` and `seq` instead of a name; `DayVerdictMessage` takes no
names map. Both print labels and break ties by `seq`.

## Domain Rules

1. **Label.** A variation stored by a create or an edit has `seq = max(seq of the plan) + 1` and
   `label = "V" + seq`, padded to two digits. For a plan holding `V00`–`V15` with `seq` 0–15 the next is `V16`,
   whatever is active.
2. **Labels and sequence numbers are never reused and never change.** Activating, deactivating or editing any
   variation changes no label and no `seq`, of that variation or another.
3. **The next label does not depend on state.** With every variation but `V00` passive, the next label is the same as
   with all of them active.
4. **Legacy rows are read as stored.** `V10` (which replaces `V03`) is listed as `V10` with `replacesLabel` `V03`. A
   row labelled `V03.3` is listed as `V03.3` and is reachable at `/variations/V03.3`.
5. **Deactivate.** An active variation becomes `PASSIVE` with `passiveSince = now`. `replacedByLabel` is left as it
   is. `V00` is refused with `VARIATION_BASELINE`. A passive variation is answered unchanged and nothing is written.
6. **Activate.** A passive variation becomes `ACTIVE`: its ended span `(activeFrom, passiveSince)` is stored as the
   next earlier span, then `activeFrom = now` and `passiveSince = null`. `replacesLabel` and `replacedByLabel` are
   left as they are. An active variation is answered unchanged, and no span is written.
7. **Activation is refused** when:
   - an active variation has the same configuration (`VARIATION_DUPLICATE`, naming it);
   - its `minSignalSol` is null or below `capture-min-signal-sol` (`VARIATION_NOT_ACTIVATABLE`);
   - the plan already holds `MAX_VARIATION_SPANS_PER_PLAN` (2,000) earlier spans
     (`VARIATION_HISTORY_LIMIT_REACHED`).
8. **Each variation switches on its own.** Activating or deactivating one variation writes no other variation's row.
9. **No count limit.** Any number of variations can be active at once, up to the plan's 500 rows. A plan with 25
   active variations gets 25 sweep rows per buy.
10. **Edit.** As today: the target must be active, not `V00`, and the new settings must differ from it and from every
    other active variation. The target becomes `PASSIVE` with `replacedByLabel` set to the new label; the new
    variation is `ACTIVE` with `replacesLabel` set to the target. A variation that was made active again can be
    edited again, and `replacedByLabel` then names the latest version made from it.
11. **Forward-only.** A variation runs on buys swept while it is active. Activation replays nothing that was already
    simulated. A sweep that read the active list before a deactivation may still write that variation's row for the
    buy it is on (ADR `20261122`, Decision 4).
12. **Day rows.** A variation has a verdict row for trading day D when one of its spans covers D (from the day the
    span starts through the day it ends), or a buy of D ran under it. A day it was passive on gets no row, before
    and after it is activated again.
13. **Tallies are unchanged.** Inside a window, a simulated buy with no row for the label counts `unscored`
    (Rules 22–24). So for its first days after activation a variation may read `NO_RESULT`, as a new one does.
14. **A decided verdict does not change** because a variation was activated or deactivated: no stored sweep row is
    written, changed or deleted by either action.
15. **State and time agree.** A variation is `PASSIVE` exactly when `passiveSince` is set. An earlier span has an end,
    and it ends no earlier than it starts.
16. **Time and ids.** `now` is the `SimulationClock` instant truncated to microseconds, as for an edit. A span's id is
    `sha256(plan|label|spanSeq)`. No other clock or random id is used.
17. **Idempotency.**
    - Create and edit: by request id, in the application and by `uq_automation_variations_request` (unchanged).
    - Activate and deactivate: by target state, re-read under the plan's lock; `@Version` on the row and the unique
      `(plan_id, label, span_seq)` are the database backstops.
18. **Concurrency.** Every change first takes the write lock on the plan's active rows. `V00` is always active, so the
    lock always holds at least one row and changes of one plan run one after the other. Two creates at once get two
    different labels; two activations of one variation write one span.

**Numbers.** No calculated value is added. `seq` and `span_seq` are `Int`. No `BigDecimal` arithmetic changes.

**Not applicable here:** transactions and signatures, prices and observations, amounts and decimals, `u64` values,
exit triggers, provider timeouts and rate limits. Nothing in this plan reads a provider or touches a simulated record.

**Provenance.** A sweep run still carries its run, item, plan and label. A span row carries its plan, label, number,
both instants and `created_at`.

## Data Model

**`automation_variations`** (`AutomationVariationEntity`), no new column:

- `state` (length 8) now holds `ACTIVE` or `PASSIVE`.
- The property `archivedAt` becomes `passiveSince`, still mapped to the column `archived_at`. Renaming the column
  would be destructive and buys nothing.
- `active_from` becomes updatable in the mapping (an activation sets it). No DDL.

**New table `automation_variation_spans`** (`AutomationVariationSpanEntity`), additive:

| Column | Type | Null |
|---|---|---|
| `id` | `varchar(64)`, primary key, `sha256(plan\|label\|span_seq)` | no |
| `plan_id` | `varchar(32)` | no |
| `label` | `varchar(16)` | no |
| `span_seq` | `integer`, from 0 for each variation | no |
| `active_from` | `timestamptz`, null for "since the plan began" | yes |
| `active_to` | `timestamptz` | no |
| `created_at` | `timestamptz` | no |

- Unique `uq_automation_variation_spans_seq` on `(plan_id, label, span_seq)`, which also serves the read by plan.
- Every column is written once. Rows are never updated or deleted.
- Read once per plan read, bounded by `AutomationLimits.MAX_VARIATION_SPANS_PER_PLAN` (2,000).

**One data change, needs approval** (Open Question 3):

```sql
update automation_variations set state = 'PASSIVE' where state = 'ARCHIVED';
```

- Run by the application at startup, as the first step of `AutomationVariationService.start()`: one native statement
  in its own transaction, logged once with the row count, and a no-op on every later start.
- The Hibernate-generated check on `state` is widened to allow `PASSIVE` before that, by the existing startup schema
  repair (`SchemaDriftIntegrator`), which keeps `ARCHIVED` allowed.
- Why not by hand before the deploy: the running build cannot read `PASSIVE`, so its variation reads would fail
  until the new build is up.
- Known cost: a console request or a tick that reads all variations in the moment between the web server coming up
  and the startup step finishing fails once and succeeds on its next try.
- **Rollback.** Before redeploying the previous build, run
  `update automation_variations set state = 'ARCHIVED' where state = 'PASSIVE';`. That build ignores
  `automation_variation_spans` and reads flat labels like any other label.

Nothing is dropped, renamed or narrowed. No local database reset is needed.

## Transactions & Integration

- **Activate and deactivate** are one short transaction each in `AutomationVariationTransaction`: lock the plan's
  active rows, re-read the target, check, write. No remote call and no replay.
- **Reads.** `AutomationVariationViews` and `AutomationVariationService.list()` read the plan's rows and its spans,
  two bounded queries per call, never one per row.
- **Sweep.** `activePlan()` is unchanged and needs no spans.
- **Load without a cap.** Each active variation adds one offline replay per captured buy; no provider request. The
  sweep handles 2 buys per tick, so many active variations lengthen a tick, not a provider bill. The Telegram buy
  message has one line per variation that traded and is already cut at 4,096 characters by
  `TelegramMessageFormatter`.
- **Configuration.** No property is added. No provider, credential or secret is needed.

## What To Implement

1. **Flat labels (backend).**
   - Create and edit store `V` + `seq`; `VariationNames` and the `name` field go; the response gains `seq`.
   - The list, the run chips and both Telegram messages are ordered by `seq` and print labels.
   - A fixture mirroring the server's rows proves that nothing stored is renamed.
2. **Two-way state (backend).** After 1, since both change `AutomationVariationTransaction`, `…Service` and `…Views`.
   - `PASSIVE` replaces `ARCHIVED`, with the startup update of stored rows.
   - The activate and deactivate endpoints, their refusals and error codes; `/archive` removed.
   - The spans table, `VariationLife` over spans, and `DayScoring` reading it.
3. **Console.** After 1 and 2, in its own frontend session (project rule), with the `trading-console-ui` skill.
   See "Console" below.
4. **Documents.** See Documentation Sync.

### Console (unit 3)

**Built in this plan:**

- **Vocabulary.** Active and Passive everywhere "archived" is shown: chips, tabs, the Runs filter ("V12 (passive)"),
  empty states, notices. An old `?show=archived` link opens the Passive tab.
- **The switch.** On each row of the Variations table and in the header of a variation's page:
  - *Deactivate* asks first. The confirmation says what happens: it stops being replayed on new buys, its runs and
    days stay, it can be made active again, and buys captured while it is passive are never replayed for it.
  - *Activate* acts at once and confirms with a notice: "V07 is active again. It runs on buys captured from now on."
  - While the request runs, only that row's switch shows loading; the table is not blanked.
  - A refusal is shown beside the switch in plain words with its code (`VARIATION_DUPLICATE` names the variation with
    the same settings and links to it).
  - `V00` shows no switch, with the reason in a tooltip, as Edit does today.
  - After any answer the variations and the automation views are read again, so both pages agree with the backend.
- **A list that works with many versions.**
  - Tabs All / Active / Passive with counts, and a summary line: "12 active · 9 passive · 21 versions".
  - Sort by number, newest first by default, so the latest version is on top; the choice is kept in the URL.
  - A search box over the label and the "changes from the agreed strategy" text.
  - A **Latest** mark on the highest-numbered version.
  - Passive rows stay dimmed with the Passive chip.
- **History on a variation's page.**
  - "Made from V03" and "Versions made from it: V17, V19" (every row whose `replacesLabel` is this one), replacing
    "Replaces" / "Replaced by".
  - A status history list: each span with its start and end on the automation clock, and the current state.
- **Copy.** The edit form says "Saves as V17 and makes V03 passive". The page hints stop describing `V03.1`.
- **Leftovers of the 10.** `AutomationDayPage` takes the number of sweep runs from the data and the baseline from the
  variation book instead of `10` and `'V00'`.
- **States.** Loading, error with retry, and empty states for each tab and for a search with no match.
- **Mocks and QA.** MSW handlers and fixtures for activate and deactivate, including each refusal; screenshots at
  1440 and 375 px in `frontend/qa/20261208-variation-versions/`.

**Optional, not built in this plan** (each can be approved separately):

| Feature | Purpose and value |
|---|---|
| Results in the Variations table (latest verdict, 7-day worst-case P&L, signals) | Shows which versions earn their place, so the choice of what to activate is made on the page where it is switched. Today that needs the Overview scoreboard in another tab. |
| Bulk activate / deactivate | With dozens of versions, switching a batch (for example "all take-profit tests") one by one is slow and error-prone. |
| Side-by-side comparison of any two versions | Today only "changed from the version it was made from" is shown. Comparing two unrelated versions means reading two pages. |
| A note on each version ("why I made this") | A number says nothing about intent. A one-line note makes a long list readable months later. Needs one new column. |
| "New version from this" on a row | A shortcut to the New page with "Copy settings from" filled in; the function exists, the button saves three clicks. |
| Catch-up replay after activation | Replays a newly activated version on the buys of its current window, so it does not read `NO_RESULT` for its first days. The datasets are stored and replay costs no provider request, but it needs rules of its own (ADR `20261122`, Decision 6). The most valuable and the largest. |
| Sweep load indicator | With no cap, shows active versions × buys waiting, so a slow sweep is explained before it is noticed. |

## Verification

**Backend, test first:**

- **`VariationEditRulesLabelTest`**: `labelOf` for 0, 9, 10, 99, 100.
- **`AutomationVariationServiceTest`** (Testcontainers):
  - on `V00`–`V15` a create stores `V16` and an edit of `V12` stores `V17` with `replacesLabel` `V12`;
  - on a fixture that also holds `V03.3` (`seq` 16) and `V16` (`seq` 17), a create stores `V18`, and every stored
    label reads back unchanged;
  - with every variation but `V00` passive, the next label is the same as with all active;
  - the list is in `seq` order and carries `seq`, no `name`;
  - `GET /variations/V03.3` answers 200.
- **`AutomationVariationStateTest`** (Testcontainers, new):
  - deactivate: 200 and `PASSIVE` with `passiveSince`; again: 200, unchanged, version not bumped; `V00`: 409; unknown
    label: 404;
  - activate: 200 and `ACTIVE`, `passiveSince` null, `activeFrom = now`, one earlier span equal to the ended one;
    again: 200 and still one span;
  - activate with settings an active variation has: 409 `VARIATION_DUPLICATE` naming it;
  - activate with `minSignalSol` below the capture filter: 409 `VARIATION_NOT_ACTIVATABLE`;
  - activate at the span bound: 409 `VARIATION_HISTORY_LIMIT_REACHED`;
  - neither action changes another variation's row, any label, any `seq`, or the count and content of sweep runs and
    item events;
  - edit of a passive variation: 409 `VARIATION_PASSIVE`; deactivate, activate, edit again: the second edit gets the
    next number and `replacedByLabel` names it;
  - 25 active variations at once are all listed as `ACTIVE`;
  - behind the lock: two activations of one variation write one span; an activation and a create with the same
    settings end with one of them refused; two creates get two labels.
- **Startup update test**: rows stored as `ARCHIVED` read as `PASSIVE` after `start()`, and a second `start()` writes
  nothing. The test database's check is built from the new enum, so the test replaces that check before inserting
  the legacy rows.
- **`VariationLifeTest`**: one span as today; two spans cover their days and not the gap; a span that starts and ends
  on one day covers it; a null start covers every earlier day.
- **`DayVerdictTest` / `DayScoring`**: no row on a gap day; a row on the day of activation; a row on a gap day when a
  buy of that day ran under the label; tallies of a window unchanged by a variation's state.
- **`AutomationSweepServiceTest`**: a plan with 25 active entries gives a buy 25 rows; a deactivated variation gets no
  row for the next buy, and one again after activation.
- **`AutomationControllerTest`**: the two new routes, the removed `/archive` (404), every code and its fields.
- **`AutomationRunVariationLookupTest`**, **`AutomationNotificationsTest`**, **`AutomationBuyNotifierTest`**: labels in
  `seq` order (`V09` before `V10` before `V100`), and `V10` printed as `V10`.
- **`VariationNamesTest`** is deleted with the class.

**Frontend:** Vitest for the switch (loading, success notice, each refusal), the deactivate confirmation, tabs and
counts, sort and search with the URL round trip, the Latest mark, the history list, the Runs filter wording and the
mock handlers. Then lint, Prettier, `tsc -b`, `npm run build`, and a browser check on mocks at 1440 and 375 px.

**Commands:**

```
export JAVA_HOME="C:/Users/user/.jdks/ms-21.0.10" && ./gradlew build
```

with Docker running, and `npm test`, `npm run lint` and `npm run build` in `frontend/`.

No live provider is called.

## Documentation Sync

- **`README.md`**: the Variations paragraph (flat labels, Active / Passive, spans), the variation endpoint rows
  (activate, deactivate, the removed archive, the response fields), the `GET /api/runs` chips order, the
  `trenching.automation.sweep-plan` row, and the schema paragraph (the new table, the startup update).
- **New ADR `docs/adr/20261208-flat-variation-labels-and-two-way-state.md`**: Key Decisions 1–3 and 6–10. It
  supersedes `20261126-variation-version-names.md` Decisions 1–4 and 6, and amends
  `20261122-stored-editable-variations.md` Decisions 2 (one-way state) and 5 (a single life). Both get a pointer.
- **`frontend/README.md`**: the switch, the list tools, the history.
- **This plan**: a Delivered note, then `archive/`.

## Acceptance Criteria

1. On `V00`–`V15`, `POST /api/automation/variations` stores a row labelled `V16`, and an edit of it stores `V17` with
   `replaces_label = 'V16'`. No stored label contains a dot unless it did before this change.
2. `GET /api/automation/variations` lists `V10` as `V10` with `replacesLabel` `V03`, in `seq` order, with no `name`
   field. After the change no row of `automation_variations` has been rewritten except `state`.
3. `POST …/variations/V05/deactivate` leaves `V05` with `state = 'PASSIVE'` and `archived_at` set. `POST
   …/variations/V05/activate` leaves it `ACTIVE` with `archived_at` null, and `automation_variation_spans` holds one
   row for `V05` with the ended span. Its label, `seq` and sweep-run count are unchanged.
4. With 12 or more variations active, the next swept buy has one `automation_sweep_runs` row for each of them.
5. `POST …/variations/V00/deactivate` answers 409 `VARIATION_BASELINE`.
6. After the first start on existing data, `select count(*) from automation_variations where state = 'ARCHIVED'` is
   0 and the log has one line with the number of rows changed.
7. A trading day on which `V05` was passive has no `V05` row in `GET /api/automation/evaluations`, before and after
   `V05` is activated again, unless a buy of that day ran under it.
8. In the console, the switch on a row changes its chip without a reload, the tab counts follow, a refusal is shown
   in words with its code, and the newest version carries the Latest mark at the top of the default order.
9. `./gradlew build` and the frontend checks pass.

## Open Questions

1. **Flat numbers replace the `V03.1` naming asked for on 26 Nov.** `V10`–`V15` are shown as `V10`–`V15` again, and
   "which version is it a change of" is read from "made from V03" instead of from the name.
   *Why it matters:* it decides whether `VariationNames` is removed or kept.
   *Recommendation:* yes, replace it. A dotted name cannot survive editing a variation twice, which the Active /
   Passive switch makes possible.
2. **The server's current rows are not known to this plan** (non-blocking). If edits or creates were made since
   26 Nov, there are rows with dotted labels, or base labels that differ from their `seq`. The design holds either
   way (Key Decision 1), but the first new number and the test fixture depend on it.
   *Recommendation:* one read of `GET /api/automation/variations` through the tunnel, read-only, as on 26 Nov; or
   paste its output.
3. **Renaming the stored state `ARCHIVED` to `PASSIVE`, with a startup update of the existing rows.** This is a data
   change on the server and needs approval.
   *Alternative:* keep `ARCHIVED` in the database and the API and only show "Passive" in the console. No data change
   and a smaller diff, but two words for one state from then on.
   *Recommendation:* rename, with the startup update and the rollback statement above.
4. **What an edit does to the edited variation.**
   *Recommendation:* keep today's rule: it becomes passive, and can now be switched back on. To keep both running
   from the start, "New variation → Copy settings from" already does that.
   *Alternative:* an edit leaves the original active, which changes an existing rule and doubles the active set with
   every edit.
5. **`V00` cannot be made passive.** The request says every variation switches on its own.
   *Recommendation:* keep `V00` as the one exception. It is the baseline of every comparison, it keeps startup's
   "at least one active variation" check true, and it is the row the plan's lock always finds.
6. **History of active spans in a new table** (Key Decision 8).
   *Alternative:* no table; activation clears the passive date. Cheaper, but past days of the gap gain rows after
   the fact and the console cannot show when a variation was passive.
   *Recommendation:* the table. It is additive and keeps decided days as they were.

## Delivered

2026-12-09. Shipped as planned: flat `V` + `seq` labels with `VariationNames` removed and no stored label rewritten;
`ARCHIVED` renamed `PASSIVE` end to end with the startup update; idempotent `activate` / `deactivate` under the plan
lock (V00 always active; activation re-checks duplicates, `minSignalSol` against the capture filter and the span
bound); ended active spans in `automation_variation_spans`; `VariationLife` as a list of spans; no active-variation
limit; everything ordered by `seq`. The console has the Active / Passive switch, Latest mark, status history and
refusal messages, and was checked against the real backend with no mismatch.

Differences from the plan and why:
- `VariationLife` holds its own `Span(from?, to?)` rather than `VariationSpan`, because the current span is open-ended.
- The span limit is `MAX_VARIATION_SPANS_PER_PLAN = 2000`, counted plan-wide (Rule 7), and the span read takes the
  bound plus one and fails naming the plan, instead of dropping rows.
- Review fixes: plan reads take the rows before the spans, so a concurrent activation can repeat a span but never
  lose one; the buy message and the run chips read `label → seq` from the rows only; the startup update lives on its
  own `AutomationVariationStartupTransaction`; its test installs the legacy `('ACTIVE','ARCHIVED')` check and runs the
  real schema-drift repair before `start()`.
- Not done, by decision: activation does not re-run full configuration validation (only Rule 7's checks).

Schema impact: additive. New table `automation_variation_spans` (unique `uq_automation_variation_spans_seq`), created
by `ddl-auto: update`; data update `update automation_variations set state = 'PASSIVE' where state = 'ARCHIVED'` run
by the application at the first start. Rollback before redeploying an older build:
`update automation_variations set state = 'ARCHIVED' where state = 'PASSIVE';`. Nothing dropped, renamed or narrowed;
the column `archived_at` keeps its name.

Verification: `./gradlew build` green (2,866 tests, 0 failures); frontend `npm test` (870), lint, `format:check` and
build clean; console checked against the real backend on a throwaway database.

Docs updated: `README.md`, `frontend/README.md`, new ADR `docs/adr/20261208-flat-variation-labels-and-two-way-state.md`,
pointers in `20261122-stored-editable-variations.md` and `20261126-variation-version-names.md`.
