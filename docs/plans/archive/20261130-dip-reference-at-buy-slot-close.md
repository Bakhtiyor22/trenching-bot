# Dip reference at the close of the wallet's buy slot

> An opt-in `referencePoint` rule: P0 can be the curve price after the last trade of the tracked wallet's buy slot, instead of right after the wallet's own buy.

Status: Delivered (2026-12-01; approved 2026-11-30 with the recommended answers to the three Open Questions)

## Context

Under `priceMeasure = POST_TRADE`, `DipEntryStrategy.intent` takes P0 from the wallet buy's own market observation: the curve's spot price right after that one trade (spec P4, [post-trade price decision](../adr/20261025-post-trade-price-and-wallet-sell.md), Decision 2). Trades that land after the wallet's buy in the same slot do not move P0.

Run `57aafeaf…2e2e` (dataset `c10012f2…dcf7`, mint `DiaL…nqRZ`, variation V07, engine `dip-paper-v6`) showed why that matters. Checked against the chain on 2026-11-30: the capture was complete (all 369 bonding-curve trades in slots 473408505–473408719 recorded, post-trade prices identical to the chain), and the engine was right under the current rule.

| Moment | Post-trade price | Market cap |
|---|---|---|
| Decu's 4.89 SOL buy, slot 473408511, first in its slot | 2.2607e-7 (today's P0) | $15,604 |
| A 7.9 SOL buy and four small trades follow in the same slot | 2.7084e-7 at the slot's end | $18,694 |
| 16:18:27, lowest before the trigger | 1.8572e-7, −17.9% from P0 | $12,818 |
| 16:18:51, trigger | 1.8014e-7, −20.3% from P0 | $12,433 |

Every chart shows the market at ~$18.7k when Decu bought, so a 20% dip looks reached at 16:18:27, 24 s before the run entered. The user wants to be able to measure the dip from the price at the end of Decu's slot.

The within-slot order of trades is not chain order in replay: the canonical order is by observation id (ADR 20261025, Decision 5). The console already proves chain order where it can: `console/application/SlotExecutionOrder` orders a slot's trades by their reserve chain (each bonding-curve trade's reserves before it equal the previous trade's reserves after it) and draws `slotOrderProven` on the chart. That proof is what identifies "the last trade of the slot".

## Scope

### In scope

- A `ReferencePoint` rule in `SimulationConfig`: `WALLET_BUY` (default, spec P4) or `BUY_SLOT_CLOSE`.
- Moving the reserve-chain proof from the console into `marketdata`, so the strategy and the chart use the same code.
- Engine `dip-paper-v7`, the configuration-hash part, the stored-report default.
- The console run form, run detail, preset, and stored editable variations accept and show the rule (backend contract here; frontend in its own session, per `CLAUDE.md`).

### Out of scope

- Changing `SimulationConfig.agreed()` or spec P4 (Open Question 2).
- Changing the seeded code plan `SweepPlans.DECU_SWEEP_1`, or catching a new variation up on buys already simulated (stored-variations decision 6, forward-only).
- Chain order for anything else (the same-slot wallet-sell rule, fill selection, TP/SL). They keep the canonical order.
- The pool after migration (no post-trade price exists there yet).

## Key Decisions

1. **Opt-in, off by default.** The agreed spec says P4 is the price "immediately after" Decu's buy. `WALLET_BUY` keeps every existing outcome, price and configuration hash. `BUY_SLOT_CLOSE` is used through a variation or a manual run.
2. **The slot's last trade is proven by the reserve chain, or there is no P0.** `BUY_SLOT_CLOSE` takes the chain's last observation. If the slot's trades do not form exactly one chain, the cycle ends `REFERENCE_UNAVAILABLE`, with no fallback to the buy's own price (strict rule 42; same no-fallback stance as ADR 20261025, Decision 2). On real data, slots like this one are proven.
3. **`BUY_SLOT_CLOSE` requires `POST_TRADE`.** Under `TRADE_AVERAGE` the reference is the buy's average fill, which has no slot-close counterpart. `SimulationConfig.of` refuses the combination.
4. **No new outcome, no new refusal code.** An unprovable slot reuses `DipWatchOutcome.REFERENCE_UNAVAILABLE` / `RejectionReason.REFERENCE_UNAVAILABLE`. These already exist in the enum check constraints, so production needs no hand-applied SQL. A schema-v3 dataset needs no run-level refusal: its observations record no trades, so every cycle ends `REFERENCE_UNAVAILABLE`. That is explicit, not a misread absence like the sell rule.
5. **One reserve-chain implementation, owned by `marketdata`.** It reads only `MarketObservation` (curve reserves and trade), which `marketdata.domain` owns and the strategy already imports. The console's `SlotExecutionOrder` delegates to it (no duplicated logic, `CLAUDE.md`).
6. **Engine version bump to `dip-paper-v7`**, as with v5 and v6 for their opt-in rules (README: "Increment the engine version if simulation semantics change"). Every run id changes once. Stored runs keep their ids and versions. The `DECIDED` cutoff identity changes with the engine version, so `dip-paper-v6` cutoffs reopen on resume (as on the v6 bump).

Rejected: **the pre-trade reserves of the next recorded trade** as P0. It needs no in-slot order, but it reads a later slot and silently absorbs any unrecorded trade in between. **Max price of the slot**: not a price the market closed at.

## Module Contracts

- **`marketdata.domain.SlotTradeChain`** (new, public object):
  `fun order(observations: List<MarketObservation>): List<MarketObservation>?`
  Takes the observations of one pair in one slot, in any order. Returns them in executed order when they form exactly one reserve chain, otherwise null. A single observation that records a trade is its own chain. Precondition (`require`, with message): all share one pair and one slot.
- **`console.application.SlotExecutionOrder`**: same signature and behaviour. Its private chain/link code is replaced by a call to `SlotTradeChain.order`, mapping back to `ChartPoint`s.
- **`strategy.domain.ReferencePoint`** (new enum): `WALLET_BUY`, `BUY_SLOT_CLOSE`.
- **`strategy.domain.SimulationConfig`**: new `val referencePoint: ReferencePoint`. `of(..., referencePoint: ReferencePoint = ReferencePoint.WALLET_BUY)` is the last parameter. `mvp()` and `agreed()` are unchanged. This is an additive change to a cross-module value type: every caller compiles unchanged.
- **HTTP contract (console, additive):**
  - `POST /api/runs` and the variation create/edit requests: `config.referencePoint` is `"WALLET_BUY"` or `"BUY_SLOT_CLOSE"`; absent or null means `WALLET_BUY`. With `BUY_SLOT_CLOSE` and a price measure other than `POST_TRADE`, the answer is 400 with field error `referencePoint`.
  - `GET /api/config/defaults` returns `referencePoint` and lists `limits.referencePoint`.
  - Run detail `config`, the preset, and the variation responses carry `referencePoint`. The preset lists it as `AGREED`, source `P4`, so a slot-close run shows "differs from agreed".

No breaking change.

## Domain Rules

1. With `WALLET_BUY`, every outcome, price, observation id, configuration hash and result checksum equals `dip-paper-v6`'s; only the run id differs (engine version).
2. `SimulationConfig.of` with `BUY_SLOT_CLOSE` and `TRADE_AVERAGE` throws `IllegalArgumentException` naming both fields. The console validator reports it as field error `referencePoint` before calling `of`.
3. Under `BUY_SLOT_CLOSE`, P0 is `BondingCurve.spotPrice` of the reserves after the last trade, in executed order, of the buy's pair in the buy's slot. The intent's `referenceObservationId` names that observation.
4. Executed order is proven only when every observation of the pair in the buy's slot records a trade, and the links form one chain. A trade's link is: reserves before = reserves after minus its own SOL and token deltas, signed by side, as `SlotExecutionOrder` computes today, in exact `BigInteger`. The chain must have no two equal before-states, exactly one start, and no cycle.
5. The wallet buy's own observation must still be found exactly once and be eligible (ADR 20261025, Decision 2), and it must be part of the chain.
6. The chain's last observation must pass `ObservationEligibility.issue(observation, maxAgeSlots)`.
7. Any failure of rules 4–6 ends the cycle `REFERENCE_UNAVAILABLE`, decided at the buy's slot. As today, the intent's reference and dip prices keep the buy's average for the record only, and `referenceObservationId` is null. The buy's own post-trade price is never used as a fallback.
8. When the wallet's buy is the slot's last trade, P0 and `referenceObservationId` equal `WALLET_BUY`'s.
9. A slot-close P0 may be lower than the buy's post-trade price, when a sell follows in the slot. That is valid, not an error.
10. The buy-time check order is unchanged: `UNSUPPORTED_SUPPLY`, `REFERENCE_UNAVAILABLE`, `SIGNAL_SIZE_UNAVAILABLE` / `SIGNAL_BELOW_MIN_SIZE` (still sized from the buy's own observation), `REFERENCE_BELOW_MIN_MARKET_CAP` (judged at the slot-close P0, per Open Question 1, at the buy's minute rate as today), closed window, then the watch.
11. The watch is unchanged. No trade in the buy's slot can trigger. The wallet-sell check still covers the buy's slot through the trigger's slot, so a wallet sell after the buy in the same slot still ends `WALLET_SOLD`.
12. On a dataset whose observations record no trades (schema v3), every `BUY_SLOT_CLOSE` cycle that passes the supply check ends `REFERENCE_UNAVAILABLE` (`UNSUPPORTED_SUPPLY` is checked first, rule 10), and nothing is refused at run level.
13. Numbers: reserves and link arithmetic are exact `BigInteger`. P0 is at `DecimalPolicy.PRICE_SCALE` with `DecimalPolicy.ROUNDING` (via `BondingCurve.price`). The dip level is `DecimalPolicy.price(P0 × (1 − dipBps/10000))` and the market cap is `DecimalPolicy.scale(...)`, both unchanged. No `Double`.
14. Determinism: `SlotTradeChain.order` gives the same result for any input order of the same observations. The same dataset and configuration give the same run id and result checksum, and `SimulationRunLedger` stays idempotent on the run id.
15. The configuration hash appends `referencePoint=BUY_SLOT_CLOSE` after `minSignalSol` only when set. Every existing configuration keeps its hash, `mvp()` and `agreed()` included.
16. A stored report or variation row without the field reads as `WALLET_BUY`.

Negative cases that need a test each:
- a slot observation without a trade record;
- two trades with the same before-state;
- an unrecorded trade in the middle of the slot, so two chains;
- a cycle;
- the buy's observation missing or ambiguous;
- the chain's last observation ineligible (quality, commitment, age);
- `BUY_SLOT_CLOSE` with `TRADE_AVERAGE`;
- a schema-v3 dataset;
- the same dataset replayed twice.

## Data Model

- **`automation_variations`** gains `reference_point varchar(16)`, nullable, `updatable = false`, `@Enumerated(EnumType.STRING)`. This is additive: Hibernate `update` adds it, with its enum check, in `local`, `test` and `prod`. Existing rows stay null and the mapper reads null as `WALLET_BUY`. New rows always write the value. A `NOT NULL` column would be destructive on a populated table, so it stays nullable.
- **`simulation_runs`**: no change. The configuration lives in the JSON `configuration_snapshot` and `report_snapshot`. `StoredConfiguration` gains `referencePoint: ReferencePoint = ReferencePoint.WALLET_BUY`.
- **`trade_intents`**: no change. `watch` and `rejection_reason` already allow `REFERENCE_UNAVAILABLE`, and `reference_observation_id` exists.
- No SQL to apply by hand. Nothing destructive. Rollback: the previous build ignores the extra column, and a variation created with `BUY_SLOT_CLOSE` would then sweep as `WALLET_BUY`, so archive such variations before rolling back.

## Transactions & Integration

No transaction boundary changes, no provider call, no new configuration property. The rule runs inside the existing pure replay. Fixtures suffice.

## What To Implement

1. **The reserve-chain proof moves to `marketdata`.** `SlotTradeChain.order` holds today's chain logic. `SlotExecutionOrder` delegates to it and its tests stay green unchanged. *(marketdata, console chart; no dependency.)*
2. **The slot-close reference.** `ReferencePoint`, the `SimulationConfig` field and validation, and in `DipEntryStrategy`: under `BUY_SLOT_CLOSE` the reference observation is the proven chain's last observation, otherwise `REFERENCE_UNAVAILABLE` (rules 3–12). Update the KDoc of `SimulationConfig` and `DipEntryStrategy`. *(strategy; needs 1.)*
3. **Engine `dip-paper-v7`.** Version constant and KDoc history, the `ruleParts` hash entry, and the `DipOutcomeCutoff` identity follows automatically. *(replay; needs 2; parallel with 4.)*
4. **The console backend accepts and shows the rule.** `ConsoleConfigRequest`, `ConfigResponse`, `ConsoleConfigValidator` (400 on the bad combination), `SimulationConfigLimits.referencePoint`, `AgreedStrategyPreset` field, `StoredConfiguration`. For variations: the `AutomationVariationEntity` column, `AutomationVariationMapper` (null → `WALLET_BUY`), `VariationView` field map, and the variation responses. *(console; needs 2; parallel with 3, no shared files.)*
5. **The console frontend, in its own session.** A "Reference point" select on New run and in the variation edit form ("Right after Decu's buy" / "End of Decu's slot"), enabled only with the post-trade price measure. The value in the run detail config table and the variation views, with "differs from agreed" for `BUY_SLOT_CLOSE`. MSW fixtures and handlers, and tests. Follow the `trading-console-ui` skill. *(frontend; needs 4's contract and can start against it with mocks.)*

After deploy (user): create a variation from V07 (or agreed) with `BUY_SLOT_CLOSE` on the Automation page. It sweeps buys from then on. For past buys, launch manual runs on their stored datasets.

## Verification

- `SlotTradeChainTest` (marketdata):
  - order is independent of input order;
  - a single observation is its own chain;
  - null for a missing trade record, a duplicate before-state, two starts, or a cycle;
  - the precondition fails for mixed slots or pairs.
- `SlotExecutionOrderTest`: unchanged, green.
- `SimulationConfigTest`:
  - the default is `WALLET_BUY`;
  - `BUY_SLOT_CLOSE` with `TRADE_AVERAGE` is refused;
  - `mvp()` and `agreed()` are unchanged.
- `DipEntryStrategyReferencePointTest` (new, strategy). A synthetic slot shaped like slot 473408511 (wallet buy first, a large buy and small trades after it) must give:
  - P0 = the last trade's post-trade price;
  - `referenceObservationId` naming the last trade;
  - the dip level from it;
  - an earlier trigger than `WALLET_BUY` on the same tape.

  Further cases:
  - the wallet's buy last in its slot (rule 8);
  - a sell after it, lowering P0 (rule 9);
  - each negative case from Domain Rules, ending `REFERENCE_UNAVAILABLE`;
  - min market cap judged at the slot-close P0;
  - a wallet sell after the buy in the same slot still ends `WALLET_SOLD`.
- `DipEntryStrategyTest`, `DipEntryStrategySignalSizeTest`: unchanged, green (rule 1).
- `ReplayRunnerTest`:
  - engine `dip-paper-v7`;
  - `mvp()` and `agreed()` hashes unchanged;
  - a `BUY_SLOT_CLOSE` hash differs;
  - `dip-sample-v3` outcomes and checksum under `mvp()` unchanged except the run id;
  - replaying twice gives one run.
- `DipOutcomeCutoffTest`: the identity carries `dip-paper-v7`.
- `ConsoleConfigRequestTest` / `RunLaunchServiceTest`:
  - `referencePoint` is accepted;
  - absent means `WALLET_BUY`;
  - an unknown value is a 400;
  - `BUY_SLOT_CLOSE` with `TRADE_AVERAGE` is a 400 naming `referencePoint`.
- `AgreedStrategyPresetTest`: the field is listed as agreed, P4.
- `RunReportReaderTest`: a stored v6 report reads `WALLET_BUY`.
- `AutomationRepositoryIntegrationTest` / `AutomationVariationCreateArchiveTest` (Testcontainers):
  - a variation created with `BUY_SLOT_CLOSE` stores and reads it;
  - a row with a null column reads `WALLET_BUY`;
  - edit keeps immutability.
- Frontend: `runForm.test.ts`, `NewRunPage.test.tsx`, `VariationEditForm.test.tsx`, `automationModel.test.ts`, `handlers.test.ts`.

Commands:

```powershell
$env:JAVA_HOME = 'C:/Users/user/.jdks/ms-21.0.10'
.\gradlew.bat unitTest
.\gradlew.bat build
```

In `frontend/`: `npm test`, `npm run lint`, `npm run build`, then check New run, run detail and the variation form in the browser.

## Documentation Sync

- README: the optional-rules paragraph (`referencePoint`, its requirement on `POST_TRADE`, `REFERENCE_UNAVAILABLE` on an unprovable slot), and the `POST /api/runs` row of the API table.
- `docs/REPLAY_FORMAT.md`: the `dip-paper-v7` entry and the `referencePoint=BUY_SLOT_CLOSE` hash part.
- New ADR `docs/adr/20261130-dip-reference-at-buy-slot-close.md` (simulation fidelity). It amends ADR 20261025 Decision 2 for this option only. Its revisit trigger is "the agreed spec adopts the slot close as P4".
- `docs/strategy/decu-dip-v2-spec.md`: unchanged unless Open Question 2 is answered yes.

## Acceptance Criteria

1. Replaying dataset `c10012f2…dcf7` under V07's configuration with `referencePoint = BUY_SLOT_CLOSE` gives:
   - P0 `2.7084…e-7`, from observation `pumpfun-bonding-curve-trade/v1:CABxcUGtjm…:2:1:DiaL…nqRZ`, the slot's last trade, a 0.0001 SOL sell;
   - dip level `2.1667…e-7`;
   - trigger observation `…5neZ75rWaf…:2:2…` at slot 473408572 (16:18:27);
   - an entry fill in slot 473408573 or later.

   Under V07 unchanged, the trigger stays at slot 473408687. Checked by the user with a manual run from the console after deploy; the unit fixture proves the same shape offline.
2. `ReplayRunner.configurationHash(SimulationConfig.agreed())` and `…(mvp())` are unchanged from `dip-paper-v6`, and `ENGINE_VERSION` is `dip-paper-v7`.
3. A run with `BUY_SLOT_CLOSE` and `TRADE_AVERAGE` is refused with 400 and field `referencePoint`, and nothing is stored.
4. `automation_variations.reference_point` exists after startup on a database created by the previous build. Existing variations read `WALLET_BUY`, and a variation created with `BUY_SLOT_CLOSE` sweeps with that P0.
5. The run detail page of a slot-close run shows "Reference point: End of Decu's slot", marked as differing from agreed.

## Open Questions

Answered 2026-11-30: the user approved the plan with all three recommendations.

1. **Is the $10k minimum market cap (P5) judged at the slot-close P0 or at Decu's own post-trade price?**
   Recommendation: at the slot-close P0. P5 says "at the reference price", and one run should have one reference. Consequence: when buyers follow Decu in his slot, more tokens pass the filter.
2. **Should the agreed spec (P4) and `agreed()` switch to the slot close?**
   Recommendation: not now. Run it as a variation next to V00/V07 for a while and decide from the sweep scoreboard. Switching `agreed()` would change its hash and the `DECIDED` cutoff identity, and reopen in-flight captures.
3. **Should a new variation be caught up on buys already simulated?**
   Recommendation: no (stored-variations decision 6 keeps edits forward-only). Use manual runs on stored datasets for history. A catch-up needs its own plan.

## Delivered

2026-12-01, uncommitted in the working tree of `develop` at delivery.

**What shipped**

- Unit 1: `marketdata.domain.SlotTradeChain` holds the reserve-chain proof. `console.application.SlotExecutionOrder` delegates to it and keeps its one-observation rule, so a lone slot point stays "proven" on the chart.
- Unit 2: `ReferencePoint`, `SimulationConfig.referencePoint`, and the slot-close P0 in `DipEntryStrategy` (Domain Rules 2–13).
- Unit 3: engine `dip-paper-v7`. The hash part is `referencePoint=BUY_SLOT_CLOSE`. The `mvp()` and `agreed()` hashes are unchanged, and the v6 run ids and checksums are kept in `ReplayRunnerTest` as `DIP_PAPER_V6_*`.
- Unit 4: the console backend.
  - The request field and the 400 `referencePoint`.
  - Defaults and limits.
  - The preset field (AGREED, P4).
  - `StoredConfiguration` defaults to `WALLET_BUY`.
  - The `automation_variations.reference_point` column, read as `WALLET_BUY` when null.
  - `VariationView` differences.
- Unit 5, the frontend, built in its own session:
  - a "Reference point" select on New run and in the variation form, enabled only with the post-trade measure;
  - the value in run detail and the variation views, with "differs from agreed".

**Where it differs from the plan**

- **Rule 12.** On a schema-v3 dataset a cycle can still end `UNSUPPORTED_SUPPLY` before the reference check (rule 10). Rule 12 now says so.
- **Variation mode.** `referencePoint` is the one optional field there; absent means `WALLET_BUY`, as the plan's HTTP contract says. When `priceMeasure` itself is missing, only "priceMeasure is required" is reported, without a combination error.
- **Automation scoring.** It counts `REFERENCE_UNAVAILABLE` as `SIZE_UNKNOWN`, so under `BUY_SLOT_CLOSE` an unprovable buy is neither a signal nor scored. A slot-close variation and V07 are therefore scored on slightly different buy sets. This is recorded in the ADR, and the behaviour is unchanged.
- **Frontend extras:**
  - a non-blocking warning for "End of Decu's slot" on a dataset that records no trades;
  - slot-close wording on the scenario cards;
  - a shared `useRunPreset` hook.
- **Shipping together.** The frontend always sends `config.referencePoint`, so the backend and frontend must ship together.

**Docs updated:** README, `docs/REPLAY_FORMAT.md`, `docs/REAL_DATA_CAPTURE.md`, and the new ADR `docs/adr/20261130-dip-reference-at-buy-slot-close.md`.

**Verification**

- `./gradlew build`: 2901 tests, 0 failures, Testcontainers included.
- `frontend/`: `npm test` (855 tests), `npm run lint`, `npm run format:check` and `npm run build`, plus a browser check against the mocks.
- Acceptance criteria 1, 4 and 5 against real data and the server are left for after deploy.
