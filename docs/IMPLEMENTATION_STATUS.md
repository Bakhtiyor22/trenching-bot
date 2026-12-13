# Implementation status — 2026-10-01

## Real capture increment (2026-10-03)

The user approved [bounded real wallet capture and replay](plans/archive/20261003-real-wallet-replay.md) for the supplied mainnet wallet's latest 100 transactions. Its first deliverable is opt-in history acquisition plus offline artifact inspection; see [instructions](REAL_DATA_CAPTURE.md) and [decision](adr/20261003-bounded-wallet-history-capture.md). Successful signer transactions remain unclassified until actual sanitized examples establish the first supported decoder. Capture was reviewed and fixed on 2026-10-03, and the offline `./gradlew build` passed with 234 tests. The user's live runs then showed that mainnet uses v1 transactions, which led to further fixes, and that the latest 100 references are failed third-party transactions; see the plan's Progress section. Amendment A (successful-reference discovery) and unit 2 (the Pump.fun bonding-curve buy decoder) are implemented, and the build passes with 267 tests. One real buy from the capture decodes and normalizes. Unit 3 (market capture and observation extraction, Amendments B and C) is implemented; the user's live market capture completed with 17 observations. Unit 4's offline export (`exportRecordedReplay`) is implemented, and the real dataset replays to three closed paper positions; the build passes with 333 tests. Console import of the real dataset by the user and the final review (unit 5) remain. No schema change, agent live-provider call, paid upgrade or environment-file access is authorized by this increment.

Update 2026-10-06: a fresh wallet-reference capture of Decu's wallet selected 100 transactions, none signed by the wallet. The approved [Pump.fun user-buy discovery plan](plans/archive/20261005-pumpfun-user-buy-discovery.md) adds `-Pscope=pumpfun-user-buys`, which lists the wallet's derived Pump.fun user volume accumulator ([decision](adr/20261006-pumpfun-user-accumulator-discovery.md)). It is implemented with manifest version 3, and version 2 captures stay readable. The user's first run with it is pending.

Update 2026-10-08: the user's capture with `-Pscope=pumpfun-user-buys` found 10 of Decu's own buys across 3 tokens, and its market capture yielded 210 observations. The user then replaced the copy strategy with a dip-entry strategy. The [approved plan](plans/archive/20261008-dip-entry-strategy.md) is implemented ([decision](adr/20261008-dip-entry-strategy.md), [rates in datasets](adr/20261008-reference-rates-in-dataset.md)): engine `dip-paper-v1`, schema v2 datasets with SOL/USDT minute rates and curve state, one 4,500-slot market window per token, `captureReferenceRates`, and the console's dip form and cycle cards. The bundled sample is now `dip-sample-v2`, with hand-checked outcomes. 385 backend and 78 frontend tests pass. The user's first horizon capture is pending.

Update 2026-10-09: the approved [bonding-curve execution plan](plans/archive/20261009-bonding-curve-execution.md) replaces the flat fee and slippage model ([decision](adr/20261009-bonding-curve-execution.md)). Schema v3 datasets carry each trade's post-trade curve reserves and fee basis points; engine `dip-paper-v2` buys and sells against that curve in raw integer units, charges the trade's own protocol and creator fees, a fixed `transactionCostSol` per transaction and a configurable `latencySlots`, and rejects an entry the curve cannot fill as `EXCEEDS_CURVE`. The console configuration drops `feeBps` and `slippageBps` (rejected per field if sent) and adds `latencySlots` and `transactionCostSol`; closes record fees, impact and transaction cost. The bundled sample is now `dip-sample-v3`, re-checked by hand: take profit 0.028260434, stop loss −0.041748258. The backend suite passes with 461 tests. The local database must be reset once more; production applies `docs/schema/V20261009120000__bonding_curve_execution.sql`. The frontend form and cycle cards, and the `calibrateExecution` command, are separate parts of the plan.

Update 2026-10-10: bonding-curve execution is delivered and archived, including the frontend and offline `calibrateExecution` task. Calibration verifies exact tokens/fees, signed latency error and cost residuals; cost medians preserve half-lamport values. Review fixed entry selection missing completion during latency and moved the shared execution helper to the public papertrading contract. Final backend build passes 496 tests with zero failures/errors/skips; frontend passes 109 tests, lint and build. Local database reset/restart, sample import and calibration against the user's real captures remain user-run. Extreme synthetic curve impact values beyond the approved Int range remain a follow-up representation/rejection decision.

Update 2026-10-10 (later): the approved [capture console plan](plans/archive/20261010-capture-console.md) is delivered ([decision](adr/20261010-capture-console.md)). The local console's Captures pages create or attach wallet/market/rate captures, start or resume each acquisition step explicitly as a background operation, show the per-run budget apart from cumulative usage, offer fresh market/rates attempts, and export, import and calibrate offline. The backend build passes 530 tests; the frontend passes 116 tests, lint and build. Using it against real captures remains user-run.

Update 2026-10-10 (V3 buys): the approved [V3 decoder plan](plans/archive/20261010-pumpfun-exact-quote-in-v3-decoder.md) is delivered ([decision](adr/20261010-pumpfun-exact-quote-in-v3-buys.md)). Decu's current Pump.fun buys (`buy_exact_quote_in_v3`, routed through FLASHX) now decode alongside legacy `buy`. Curves quoted in another token are rejected as `NON_SOL_QUOTE`. Calibration applies each instruction's curve rule, and capture runs report their stop reason and accept a 1–30 minute deadline. The user's 100-transaction console sample re-decodes offline to 66 buys across 15 tokens. The backend passes 553 tests; the frontend passes 119 tests, lint and build.

Update 2026-10-10 (deletion): the approved [delete plan](plans/archive/20261010-delete-captures-and-datasets.md) is delivered. It adds local-only `DELETE /api/captures/{id}` (managed files only; attached evidence untouched) and `DELETE /api/datasets/{id}` (catalog row only; runs keep their snapshots), each behind a console confirmation.

Update 2026-11-03 (automation): the approved [capture and sweep automation plan](plans/archive/20261102-decu-capture-sweep-automation.md) is delivered for the backend (units 1–6). Engine `dip-paper-v6` adds the fee-inclusive 1.9 SOL signal-size rule; runs can reference a dataset instead of copying it; and `console.automation` discovers Decu's buys overnight, groups them into idle-gap sessions, captures each one under a rolling 24-hour request cap, replays sweep plan `decu-sweep-1` and scores it over the last 7 sessions. It is off by default (`trenching.automation.enabled`, `capture-enabled`). The build ran 1842 tests with only the 5 known Windows failures. Production applies `docs/schema/V20261102120000__automation.sql` by hand. A real night against the wallet and the frontend Automation page remain.

Update 2026-11-03 (always-on and backfill): the approved [always-on, trading days and backfill plan](plans/archive/20261103-always-on-automation-trading-days-backfill.md) is delivered for the backend. Automation can run around the clock (`poll-always`), discovery can be started by hand, results are grouped into noon-to-noon UTC+5 trading days and scored over the last 7 on read, and date-range backfills (dry run, token list, minimum signal size, request budget) extend history before live coverage and are captured after live buys. The build ran 1997 tests with only the 5 known Windows failures. Production applies `docs/schema/V20261103120000__automation_backfill.sql` by hand. The frontend controls and day views remain.

Update 2026-11-07 (retry failed buys): the approved [retry plan](plans/archive/20261107-automation-item-retry.md) is delivered for the backend (units 1 to 3). `POST /api/automation/items/{id}/retry` and `POST /api/automation/days/{date}/retry` send a `FAILED` automation item back to the step where it failed with a fresh round of attempts; the item response gains `retries` and `retryRefusal`, and the request ids of a retried item carry `r<retries>`. Production applies `docs/schema/V20261107120000__automation_item_retry.sql` by hand. Amended 2026-11-09 (user decision): a backfill's `FAILED` item is retryable in any backfill state but `QUEUED` and `SCANNING`, a retried item of a `DONE` or `CANCELLED` backfill is captured and swept in the backfill tier without reopening the backfill, and a retried item is exempt from its backfill's `requestBudget` (it still honours the request cap and reserve). The frontend Retry controls (unit 4) followed on 2026-11-09 on the Automation day page, and the plan is archived.

Update 2026-11-10 (capture resume and local sweep schema): a wallet, market or rates capture operation whose stage is already ready now succeeds without running its step, so a recovered operation whose last request came before a restart no longer fails `PREREQUISITE` (a `FULL` market operation that extends a decided window still runs). A local database created before dataset-referenced runs kept `simulation_runs.dataset_snapshot` NOT NULL, which made every automation sweep entry fail; the README Configuration notes name the one-time statements.

Update 2026-11-12 (local schema repair): dataset runs failed on the long-lived local database because five enum CHECK constraints (`trade_intents.watch`, `paper_orders.rejection_reason`, `positions.exit_unavailable`, `positions.close_reason`, `positions.exit_trigger_reason`) still listed the constants of engine `dip-paper-v4`, so any run ending `WALLET_SOLD`, `REFERENCE_UNAVAILABLE`, `SIGNAL_BELOW_MIN_SIZE` or `SIGNAL_SIZE_UNAVAILABLE` was rejected on insert (HTTP 500 from `POST /api/runs`, `SWEEP_FAILED` in automation). It is the same drift as the 2026-11-10 NOT NULL: `ddl-auto: update` never revisits an enum check or a NOT NULL it created. `config/schema` now relaxes both at startup wherever Hibernate maintains the schema (README, Local schema repair); it repairs only checks under the name PostgreSQL generates for the column, so hand-written `ck_*` rules are never widened, and a failed repair rolls back and stops the start. `SchemaDriftStartupIntegrationTest` starts the application on a database aged to `dip-paper-v4`, the upgrade path no test covered before, and also forces a failing repair. The suite ran 2073 tests with only the 5 known Windows failures. No entity or production schema change.

Update 2026-11-16 (Phase 1 of the [trace, Stop and console restructure plan](plans/20261116-automation-trace-stop-console-restructure.md): run search and buy history): the Runs page filters only ever saw the 20 runs on screen, runs drifted to later pages as the sweep wrote about 300 a day, and dataset names came from a list capped at 100. No run was ever deleted: the 14 datasets and 139 runs present on 2026-11-13 are all still stored.

What landed:
- **Run search.** `GET /api/runs` now filters, counts and pages on the server: status (`PROFIT`, `LOSS`, `FLAT`, `NO_ENTRY`, `OPEN`), token, anchor-buy time, creation time, dataset and text. Pages are cut from a stable `asOf` snapshot, set 5 s in the past.
  - Each run's tokens and anchor buy time are written when it is stored. Older runs are indexed once at startup, before which they cannot be found by token or day; a run that cannot be read is marked failed and never retried.
- **Buy history.** Every automation buy keeps an append-only step history, `automation_item_events`. Each event is written in the same transaction as its change, under a row lock, so two concurrent writers end in the usual version conflict.
  - A buy from before this change starts with `HISTORY_STARTED`, added by the first change or by the startup pass. A retry no longer erases the earlier failure, and a replaced or retaken buy says so.

The console's frontend half (filters, trace timeline, mint search) was committed separately. It still works against a backend without these fields.

Schema: additive only, created by `ddl-auto: update` in every profile (prod included) and documented in `docs/schema/20261116-trace-stop.sql`:
- the table `automation_item_events`;
- the table `simulation_run_tokens`;
- the columns `simulation_runs.anchor_block_time`, `search_indexed_at` and `search_index_failed_at`;
- two indexes.

`./gradlew test` ran 2154 tests with 1 failure, `UsageApiIntegrationTest`. That failure is not from this work: the separate Oracle deployment change lowered the provider pacing in `application.yml` while that test still expected the old values. The deployment work has since updated the test.

Update 2026-11-12 (green test suite on Windows): `./gradlew test` passes on Windows, 1999 tests with none failed or skipped. The "5 known Windows failures" each had their own cause, and a fresh Windows checkout showed a sixth:

1. `WalletActivityConfigurationTest` registered its clock without the `simulationClock` name that `WalletActivityConfiguration` has required since `49700e8` (2026-10-19). The test now names it.
2. `SharedTransactionCacheTest > a cache directory that is a symbolic link is refused` could not create a symbolic link: Windows grants that only with Developer Mode or administrator rights. Tried with a directory junction, which any account can create, it exposed a real gap. `CaptureArtifactStore` refused only symbolic links and Java reads a junction as a plain directory, so the shared transaction cache and every capture directory followed junctions. The store now refuses any reparse point, as the console's `CapturePathPolicy` already did.
3. `TransactionCacheOptionTest` expected `/var/cache/tx` back unchanged. On Windows that path is drive-relative and is rightly made absolute (`D:\var\cache\tx`).
4. and 5. `WalletHistoryParallelCaptureTest`'s fixture signatures were zero bytes ending in the entry number, so entry 9 ended in `A` and entry 33 in `a`. NTFS ignores letter case, so their `<signature>.json` artifacts overwrote each other: 70 entries left 47 files at concurrency 1 and 4 alike, and the sequential reference capture failed its own `ARTIFACT_HASH` check. The parallel capture is deterministic: both concurrencies lost the same files, and with signatures derived from SHA-512 each test passed 25 repeated runs with byte-identical manifests and artifacts. Real signatures are random 64-byte values, so a collision by letter case alone is not a practical risk, and inspection's hash check would reject one.
6. `ReplayRunnerTest > datasets persistence would reject fail at load time` edited the sample dataset by matching an LF line break. Git for Windows checks files out with CRLF (`core.autocrlf=true`; the repository has no `.gitattributes`), so the edit matched nothing in a fresh checkout. It now matches any line break.

Remaining OS-specific cases: no test is disabled on any OS. These four make their directory link with `support/DirectoryLinks`, which on Windows without the symbolic link privilege makes a junction instead, and skip only if neither link can be made:

- `SharedTransactionCacheTest > a cache directory that is a symbolic link is refused`
- `CaptureArtifactStoreTest > a transactions directory that is a link is refused and nothing is written through it`
- `CaptureArtifactStoreTest > an artifact reached through a linked directory is never read`
- `CaptureSessionServiceTest > deletion removes a link inside the session without following it`

The original WEEKLY_EXECUTION_PLAN was copied unchanged from the primary checkout. The deterministic, curated-fixture flow now includes durable PostgreSQL persistence. The complete production/live-data roadmap is not finished.

## Baseline and roadmap audit

Already present at review: Kotlin/Spring/Gradle foundation, PostgreSQL Compose, timestamped Flyway baseline, profiles, Actuator, and three context/health integration tests. Feature packages were empty. The old README's Telegram implementation did not exist in this checkout.

| Task | Implemented evidence / remaining acceptance |
| --- | --- |
| 1 — semantics | User accepted the fixture MVP semantics; ADR 0001 records the hand-calculated example. Actual Decu identity/network, supported swap programs and live scope remain open. |
| 2 — environment | Java 21 configured, Docker 29.6.2 recovered, full local build and PostgreSQL Testcontainers pass. Explicit profile behavior matches documentation. |
| 3 — contracts | Validated chain values; public wallet/market/strategy/fill/position/replay contracts and feature-owned persistence ports compile. No feature imports another feature's persistence implementation. |
| 4 — fixtures | Versioned synthetic balance-delta fixture, strict checksummed loader, bounded arrays and negative/duplicate/out-of-order variants tested. Sanitized raw/provider captures remain absent. |
| 5 — normalization | Confirmed signer buy/sell and explicit ignored outcomes, u64 amounts, stable signature/instruction identity and conflict/deduplication handling tested. Actual Solana route/instruction parsing is still partial against the original roadmap. |
| 6 — observations | Slot/price-slot, source/quality/commitment, age/wait/liquidity checks, deterministic ordering and exact persistence round-trip tested. |
| 7 — strategy | Fixed-size independent +1/+2/+3 intents, strategy/config provenance and overlap policy tested and persisted. |
| 8 — execution | Deterministic bonding-curve fills (impact from the curve, the trade's own fees, a fixed transaction cost, latency), curve-capacity and zero-value rejection and exact observation references; filled and rejected paper orders persist. |
| 9 — portfolio | Maximum-holding-slot exit, explicit unavailable exits, duplicate-close safety, state validation and exact realized quote P&L tested. |
| 10 — persistence | Seven feature-owned tables across three additive timestamped migrations; mappers, bounded repositories, provenance FKs, unique keys, open-scenario index and optimistic versions. Fresh PostgreSQL migrations/JPA validation, exact round-trips and stale-writer rejection pass. |
| 11 — orchestration | Offline replay and a Spring persisted-replay service/command implemented; remote access remains outside transactions. |
| 12 — PostgreSQL E2E | Full lifecycle restores exactly; duplicate/reordered reruns retain counts, concurrent writers converge, different configs are independent, missing prices/exits remain explicit and invalid decimals/timestamps roll back the entire run. |
| 13 — checkpoint | Shared fixture economics/provenance checked against the ADR and emitted/persisted objects. Mapping nullability and timestamp-rounding defects discovered during integration were fixed before final verification. |
| 14 — provider research | Provisional official-source comparison and setup recommendation in PROVIDER_SPIKE. Real public-devnet connectivity verified. Representative wallet/market payloads, production delivery, retention, DEX coverage and latency remain unverified. |
| 15 — operation/docs | README, ADR, fixture/persistence format, setup and limitations updated. GitHub Actions workflow added; no hosted run dispatched. |
| 16 — demo | Two separate command processes against an isolated PostgreSQL 17 container produced one run and three closed positions, matching the offline checksum/P&L. Live Decu demonstration remains pending real captures. |

## Final verification

- `gradlew.bat build replay liveTest --no-daemon` — passed.
- Default suite: **40 passed, 0 failed, 0 skipped**, including existing context/health tests and PostgreSQL lifecycle integration tests.
- Separately tagged live suite: **1 passed** against the real public Solana devnet API. `getVersion` returned **4.3.0**; confirmed `getSlot` returned **506305915**. This proves connectivity/response shape only; no wallet ingestion, prices, subscriptions or recovery were exercised.
- Earlier `unitTest`: 25 offline tests passed; these are also covered by the final default suite. No monetary behavior is validated using mocks.
- Native PostgreSQL 17.11 alternative: the unchanged baseline integration assertions passed before Docker recovery. Docker remains the default; final full verification used Testcontainers.
- Persisted command: executed twice in separate processes against a fresh disposable, localhost-only PostgreSQL 17 container. Second process returned the original creation time and performed no inserts.
- Flyway/JPA validation: passed from empty Testcontainer schemas and the isolated command-demo database.
- Packaging: application jar and offline replay passed.
- Hosted GitHub Actions: configured for Java 21, Docker/Testcontainers, `build replay`; **not run remotely**.
- `git diff --check`: passed; no git commit, branch, staging or push performed.

Both command processes left these counts:

| Runs | Wallet events | Observations | Intents | Orders | Fills | Positions |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 4 | 6 | 3 | 3 | 3 | 3 |

| Offset | Entry slot | Exit slot | Final state | Realized quote P&L |
| --- | --- | --- | --- | --- |
| +1 | 101 | 106 | CLOSED | 8.696567164180 |
| +2 | 102 | 107 | CLOSED | 8.696567164180 |
| +3 | 103 | 108 | CLOSED | 8.696567164180 |

Dataset checksum: `7da78ada00b144606af1578d5d72de54f879149f906e785833d6bab9c9e862f6`.
Run ID: `aa6556ccee5e35c671d4d5d6393b835bd667ad00eedcc8f4dce8594c7a8014f8`.
Result checksum: `aef31c7614f0f45da4b15dbaaca24ea0105049589ee566921264a4b7b41dfd6d`.

## Schema, recovery and model limits

Additive migrations create `simulation_runs`, `wallet_events`, `market_observations`, `trade_intents`, `paper_orders`, `paper_fills` and `positions`. The existing baseline is unchanged. The user's existing Compose database was not migrated during the isolated demo.

Pure calculations and snapshot serialization happen before the single replay write transaction. Any feature write failure rolls back all rows. Dataset/config/engine uniqueness prevents duplicate runs; source identity, scenario intent, fill/order identity and active scenario uniqueness are enforced in PostgreSQL. A competing insertion is recovered outside the rolled-back transaction by reading and checking the winner's result checksum. Optimistic versions reject stale position writers.

Monetary model values use scale 12/HALF_EVEN and fit `numeric(38,12)`; raw deltas fit signed u64 magnitude in `numeric(20,0)`; observed prices/liquidity fit `numeric(78,38)` with their original scales retained. Input times must be exactly representable at microsecond precision. Finer timestamps, unrepresentable decimals and aggregate batches beyond 10,000 fail atomically.

Runs are immutable experiments. A missing bounded exit stays open with a reason; adding observations creates another dataset/run. This is restart-safe replay, not live streaming checkpoints or reconnect/gap recovery. Inputs are synthetic and the supported-route flag is curated. Since engine `dip-paper-v2`, price impact comes from the curve and a fixed transaction cost stands for the priority fee; other traders' reactions to our own trade cannot be replayed. No profitability claim is supported by this example.

## Remaining setup and next increment

No registration, billing or provider credentials are needed for the fixture MVP, local PostgreSQL or public-devnet smoke test. Docker is working; its earlier failure is resolved.

Live capture needs the **public Decu address, network, tracking scope, supported swap programs and quote assets**. The proposed provider is Helius, pending adoption: register, create an API key, select the network, supply HTTP/WebSocket URLs through environment variables and set a credit budget. Provider bindings and capture/parser adapters are not implemented; see PROVIDER_SPIKE for the precise evidence gaps. No provider account was created or billed, and no secrets were read or committed.

Next research increment: capture and independently verify a supported real wallet swap plus slot-tagged pool/trade prices, then compare the existing simulator against that dataset before changing strategy rules. Live adapters, broad historical backfill and real execution remain deferred. Notifications: the `notification` module (outbox, dispatcher, send-only Telegram channel) sends one message per simulated buy and per scored day, plus the RPC account switches and low balances, once `TELEGRAM_BOT_TOKEN` and `TELEGRAM_CHAT_ID` are set ([Telegram alerts plan](plans/archive/20261122-telegram-alerts-and-backup-rpc-account.md)).

## Review and files changed

The repository's Kotlin/Spring conventions and structured review checklist were applied. The implemented persistence requirement is covered by real PostgreSQL tests and a cross-process demo. Residual gaps are raw protocol decoding, real wallet/market captures, production feed behavior and hosted CI execution.

- `build.gradle.kts`, `.gitignore`, `.github/workflows/build.yml`: task/test configuration, generated-file exclusions, MapStruct/kapt and CI.
- `application.yml`: explicit environment/profile selection. Local/prod secret configuration remains unchanged.
- `common`: chain values, decimal/time precision, stable storage identities and primitive mapper conversions.
- `walletactivity`, `marketdata`: normalization/ordered fixture inputs, feature store ports, entities, repositories and MapStruct mappings.
- `strategy`, `papertrading`, `portfolio`: deterministic lifecycle plus feature-owned persistence for intents, filled/rejected orders, fills and positions.
- `replay`, `config/ReplayPersistenceConfiguration.kt`: fixture loading/hashes, orchestration, offline/persisted commands, run ledger/transaction, mappings and UTC clock.
- `src/main/resources/db/migration/V20261001140140__simulation_runs.sql`, `V20261001141640__wallet_events_market_observations.sql`, `V20261001142600__intents_orders_positions.sql`: new schema.
- `src/test/kotlin`, `src/test/resources/fixtures`: offline boundaries, PostgreSQL round-trips/races/rollback, explicit live smoke test and sanitized synthetic fixture; existing foundation tests remain enabled.
- `README.md`, this status, `REPLAY_FORMAT.md`, `PROVIDER_SPIKE.md`, ADR 0001 and archived persistence plan: reproducible operation, accepted assumptions and verification limits. The original weekly roadmap remains unchanged.


## Follow-up — 2026-10-02: existing database compatibility

The implementation was transferred into `C:/Users/user/IdeaProjects/trenching_bot` and verified there. Startup then exposed a historical baseline rename: Git commit `b72cf6c` renamed `V1__baseline.sql` to its timestamped equivalent, while the existing database still recorded version `1`.

Restored the original V1 byte-for-byte from commit `5016c2d` (Git blob `8490d4cad8c20de5ed06ae91d06129a90e4fb659`). Both baseline files remain unchanged. New migrations still use timestamps. No schema history was repaired or deleted, no database was reset, and no existing data was removed.

Added `LegacyMigrationIntegrationTest` and a historical fixture. The test first reproduced the reported Flyway validation failure, then verified the upgrade after restoration, preservation of the original checksum/data marker, an idempotent rerun and Spring/JPA startup. All 16 targeted PostgreSQL integration tests passed.

A temporary-port application process also started against the user's existing localhost Compose database: Flyway validated five migrations, upgraded from version `1` by applying four pending migrations to `20261001142600`, and application/database health returned `UP`. The verification process was stopped afterward.

The user's current `local` profile default was retained, and its configuration test/README/ADR were aligned with that setting. Production still requires explicit profile/environment configuration. Git staging and existing user edits were preserved.

Final follow-up verification: gradlew.bat build --no-daemon passed with 41 tests, zero failures/errors/skips. Existing-database application/database health was UP; the temporary verification process was stopped.

## Follow-up — 2026-10-02: review fixes

- Prices keep scale 38 (`DecimalPolicy.PRICE_SCALE`); quote amounts and quantities stay at scale 12. Migration `V20261002115114__price_scale.sql` widens `paper_fills.execution_price` and `positions.exit_price` to `numeric(78,38)`. Engine version is now `fixture-paper-v2`, so earlier stored runs are not compared against the new results.
- `SimulationConfig.quoteMint` (default wrapped SOL): swaps against any other quote mint are ignored as `UNSUPPORTED_QUOTE`, so every scenario's notional and P&L share one unit.
- Shared `ReplayLimits`: 10,000 input records and 30,000 scenario records, so any dataset the loader accepts can be persisted. Store batch errors are `RecordBatchException` subclasses with run ids, sizes and record ids.
- The loader now applies the persistence checks: microsecond times, `numeric(78,38)` prices and liquidity, and string column lengths.
- Market data lookups are indexed per pair with binary search; the overlap check only compares against the latest position for each scenario.
- Flyway `out-of-order: true` lets databases created from the timestamped baseline apply the restored V1. `LegacyMigrationIntegrationTest` covers both histories and uses the configured PostgreSQL provider (Docker or native).
- `FixtureMarketDataSource` was removed; tests use `OrderedMarketData`.

Verification: `gradlew.bat build replay --no-daemon` passed, 45 tests with no failures. The fixture P&L is unchanged at 8.696567164180 per scenario. New run ID `ae13b5d3ba8d9bd60df6e24d034addec723f3a0ebcc7c1aa3440bb4426a1564c`, result checksum `8bc4f95d10f4f431e92c62d3f9a96cb91b03eefdff556f6516d726a3a49a89e9`. The run ID and result checksum earlier in this file are from engine `fixture-paper-v1`.

The [USDT view and market links plan](plans/archive/20261005-usdt-view-and-market-links.md) is approved and implemented. A wrapped-SOL run's page can switch to USDT: values are converted at each trade's own minute from Binance's SOLUSDT 1-minute open, for display only ([decision](adr/20261005-sol-usdt-display-conversion.md)). The page shows the current SOL price. Recorded Pump.fun trades and tokens link to Solscan, Solana Explorer, pump.fun and DexScreener. `./gradlew build` passed with 355 tests; the frontend lint, 75 tests and production build passed. Live Binance access is checked by the user locally.

The [ordered RPC account list plan](plans/archive/20261209-ordered-rpc-account-list.md) ([decision](adr/20261209-ordered-rpc-account-list.md)) replaces the primary/backup pair with up to six numbered Helius accounts (`account-<slot>`, configured by `SOLANA_RPC_URL_<n>`, `HELIUS_PROJECT_ID_<n>` and `HELIUS_PROJECT_NAME_<n>`, slots 1 and 2 still reading the earlier variables). Failover walks the list, verifying each later account as mainnet before use; messages and `GET /api/solana/accounts` name each account by its project name and position and report credit totals. No schema change; the backend part (A1 to A4) is done and the console frontend part ships in the same push.

Before that was deployed, the [console-managed RPC accounts plan](plans/archive/20261210-console-managed-rpc-accounts.md) ([decision](adr/20261210-console-managed-rpc-accounts.md)) replaced the variable slots: up to 20 Helius accounts are added, renamed, reordered and removed on the console's Accounts page (local browser only), stored in the new `rpc_account_settings` table with the endpoint and project id encrypted under `TRENCHING_SECRETS_KEY` (required in prod), and taken by the directory at once. The two accounts the server already had are imported once at the first start.
