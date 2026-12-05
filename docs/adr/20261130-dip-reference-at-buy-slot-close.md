# Dip reference at the close of the wallet's buy slot

Accepted 2026-11-30 with the approved [plan](../plans/archive/20261130-dip-reference-at-buy-slot-close.md) (Key Decisions 1–6, Domain Rules 1–16, and its three Open Questions answered with the recommendations). Engine `dip-paper-v7`. It amends Decision 2 of the [post-trade price and wallet-sell decision](20261025-post-trade-price-and-wallet-sell.md) for this option only: with the default `WALLET_BUY` that decision stands unchanged.

## Context

Under `priceMeasure = POST_TRADE`, P0 is the curve's spot price right after the tracked wallet's own buy, read from that buy's market observation (spec P4). Trades that land after the buy in the same slot do not move P0.

Run `57aafeaf…2e2e` (dataset `c10012f2…dcf7`, variation V07, engine `dip-paper-v6`) showed why that matters. Checked against the chain on 2026-11-30, the capture was complete (all 369 bonding-curve trades in slots 473408505–473408719 recorded, post-trade prices identical to the chain) and the engine was right under the rule it had.

| Moment | Post-trade price | Market cap |
|---|---|---|
| The wallet's 4.89 SOL buy, slot 473408511, first in its slot | 2.2607e-7 (today's P0) | $15,604 |
| A 7.9 SOL buy and four small trades follow in the same slot | 2.7084e-7 at the slot's end | $18,694 |
| 16:18:27, lowest before the trigger | 1.8572e-7, −17.9% from P0 | $12,818 |
| 16:18:51, trigger | 1.8014e-7, −20.3% from P0 | $12,433 |

Every chart shows the market at about $18.7k when the wallet bought, so a 20% dip looks reached at 16:18:27, 24 s before the run entered. The user wants to be able to measure the dip from the price at the end of the wallet's slot.

The within-slot order of trades is not chain order in replay: the canonical order is by observation id ([decision](20261025-post-trade-price-and-wallet-sell.md), Decision 5). The console already proves chain order where it can, by ordering a slot's trades by their reserve chain (each bonding-curve trade's reserves before it equal the previous trade's reserves after it). That proof is what identifies the last trade of the slot.

## Decision

1. **Opt-in, off by default.** `SimulationConfig.referencePoint` is `WALLET_BUY` (spec P4, the default) or `BUY_SLOT_CLOSE`. `WALLET_BUY` keeps every outcome, price and configuration hash. `SimulationConfig.agreed()` and the spec stay on `WALLET_BUY` for now; the slot close runs as a variation next to the agreed ones, and the sweep scoreboard decides.
2. **The slot's last trade is proven by the reserve chain, or there is no P0.** Under `BUY_SLOT_CLOSE`, P0 is `BondingCurve.spotPrice` of the reserves after the last trade, in executed order, of the buy's pair in the buy's slot. Executed order is proven only when every observation of the pair in that slot records a trade and the links form exactly one chain: no two equal before-states, one start, no cycle, in exact `BigInteger`. Otherwise the cycle ends `REFERENCE_UNAVAILABLE` at the buy's slot, with no fallback to the buy's own price.
3. **The buy stays in the chain and the end stays eligible.** The wallet's buy observation must still be found exactly once, be eligible, and be part of the chain. The chain's last observation must pass `ObservationEligibility.issue`. The intent's `referenceObservationId` names that last observation. When the wallet's buy is the slot's last trade, P0 equals `WALLET_BUY`'s. A slot-close P0 may be lower than the buy's post-trade price, when a sell follows in the slot; that is valid.
4. **It requires `POST_TRADE`.** Under `TRADE_AVERAGE` the reference is the buy's average fill, which has no slot-close counterpart. `SimulationConfig.of` refuses the combination, and the console answers 400 with field error `referencePoint`.
5. **No new outcome, no new refusal code.** An unprovable slot reuses `REFERENCE_UNAVAILABLE`, already in the enum check constraints, so production needs no hand-applied SQL. A schema-v3 dataset needs no run-level refusal: its observations record no trades, so every `BUY_SLOT_CLOSE` cycle ends `REFERENCE_UNAVAILABLE`, explicitly and not by a misread absence.
6. **The minimum market cap is judged at the slot-close P0** (plan Open Question 1), at the buy's minute rate as today. P5 says "at the reference price", and one run has one reference. The signal size is still sized from the buy's own observation. The check order is unchanged.
7. **The watch is unchanged.** No trade in the buy's slot can trigger. The wallet-sell check still covers the buy's slot through the trigger's slot, so a wallet sell after the buy in the same slot still ends `WALLET_SOLD`.
8. **One reserve-chain implementation, owned by `marketdata`.** `marketdata.domain.SlotTradeChain` reads only `MarketObservation`. The console's `SlotExecutionOrder` delegates to it, so the strategy and the chart use the same proof.
9. **Engine `dip-paper-v7`, hash and report.** The configuration hash appends `referencePoint=BUY_SLOT_CLOSE` after `minSignalSol` only when set; every existing hash, `mvp()` and `agreed()` included, is unchanged. The `DECIDED` cutoff identity follows the engine version. A stored report or variation row without the field reads as `WALLET_BUY`.

## Alternatives

- **The pre-trade reserves of the next recorded trade as P0:** needs no in-slot order, but it reads a later slot and silently absorbs any unrecorded trade in between.
- **The maximum price of the slot:** not a price the market closed at.
- **Falling back to the buy's own post-trade price when the order cannot be proven:** a silent fallback that mixes two references in one run (strict rule 42; the same no-fallback stance as Decision 2 of the post-trade decision).
- **Taking the last observation in canonical (observation id) order:** that order is not chain order, so it can name a trade that did not close the slot.
- **Switching `agreed()` and spec P4 to the slot close now:** it would change the agreed hash and the `DECIDED` cutoff identity and reopen in-flight captures, before the sweep has compared the two references.
- **A new refusal or outcome for an unprovable slot:** the existing `REFERENCE_UNAVAILABLE` already means that the data cannot say what P0 was.

## Consequences

- Every run id changes once with the engine version, as with `dip-paper-v5` and `dip-paper-v6`. With `WALLET_BUY` every outcome, price, observation id, configuration hash and result checksum equals `dip-paper-v6`'s and only the run id differs. Stored runs keep their ids and versions, and `dip-paper-v6` `DECIDED` cutoffs reopen on resume.
- A `BUY_SLOT_CLOSE` run can enter earlier than the same run under `WALLET_BUY` when buyers followed the wallet in its slot, and more tokens pass the minimum market cap in that case.
- A slot with an unrecorded or ambiguous trade ends `REFERENCE_UNAVAILABLE`. Automation puts that outcome in `SweepOutcomes.SIZE_UNKNOWN`, so such a row is neither a signal nor scored (`EvaluationScoring.tally` leaves it out). Under `BUY_SLOT_CLOSE` an unprovable buy therefore drops out of both signals and scoring, and a slot-close variation and V07 are scored on slightly different buy sets.
- Residual risk: the reserve chain detects a missing trade only in the middle of a slot, where it splits the chain in two. A trade missing at the very start or end of the slot leaves one valid chain and is undetectable, so a wrong P0 is possible there. The capture's lead and gap rules are what protect against it.
- Schema: `automation_variations` gains the nullable `reference_point` column (added by Hibernate `update`; no hand-applied SQL). Rolling back to the previous build would sweep a slot-close variation as `WALLET_BUY`, so archive such variations first.
- The console accepts, stores and shows the field, and lists it as `AGREED` source `P4`, so a slot-close run shows as differing from the agreed preset.
- Catching a new variation up on buys already simulated stays out of scope (forward-only variations); manual runs on stored datasets cover history.

## Revisit when

- the agreed spec adopts the slot close as P4, which would make it the `agreed()` reference and supersede the default;
- the pool after migration is traded, so a slot's order and post-trade price exist beyond the bonding curve;
- the console or capture proves a slot's order some other way than the reserve chain.
