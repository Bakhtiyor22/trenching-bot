# An ordered list of Helius accounts, with each one's usage on the dashboard

> The bot uses any number of Helius accounts in a fixed order, moves to the next one when the one in use runs out of
> credits, holds capture only when all of them are out, and shows each account's credits on the Dashboard and the Solana
> page under its project name.

Status: Delivered (2026-12-10; approved 2026-12-09, every open question answered as recommended)

## Context

Since 22 Nov the bot has exactly two accounts, a `primary` and a `backup`
([plan](archive/20261122-telegram-alerts-and-backup-rpc-account.md),
[decision](../adr/20261122-rpc-account-failover-and-provider-balances.md)). The user now has more Helius accounts, each
with a token (API key), a project name and a project id.

### How it works today

- **Owner.** `console.solana.accounts`, wired in `console.config` (`RpcAccountsConfiguration`,
  `RpcAccountRefreshConfiguration`).
- **Identity.** The enum `RpcAccountName { PRIMARY, BACKUP }`. Its label is the primary key of `rpc_accounts`, the
  account name in logs, the notification keys and the `name` / `active` values of `GET /api/solana/accounts`.
- **Configuration.** `trenching.solana.rpc-url` (`SOLANA_RPC_URL`), `backup-rpc-url` (`SOLANA_RPC_BACKUP_URL`),
  `usage.primary-project-id` (`HELIUS_PROJECT_ID`) and `usage.backup-project-id` (`HELIUS_BACKUP_PROJECT_ID`). The API
  key is the `api-key` parameter of the RPC URL (`HeliusApiKeys`). A backup without a primary fails startup.
- **Choice.** `RpcAccountDirectory : RpcEndpointSource` answers `choose()` from memory: the first configured account
  that has credits and is verified as mainnet (`RpcAccountRules.active`). The primary is trusted as mainnet from the
  start; the backup is verified once (`getGenesisHash`) by the timed refresh or at the switch.
- **Out of credits.** A 429 whose body says "max usage reached" (`HttpSolanaReadRpc` → `exhausted(account)`), or a
  balance read of zero. An account returns at `resume-credits` (1,000) or, when its balance cannot be read, when it
  answers the hourly `getHealth` question. `ReturnWait` slows an account that keeps failing after it returns.
- **Balances.** `HeliusUsageClient` reads `GET {base-url}/v0/admin/projects/{projectId}/usage` per account every 15
  minutes and stores credits left, used, limit, cycle end and plan in `rpc_accounts`.
- **Messages.** `RPC_ACCOUNT_SWITCHED` and `RPC_BALANCE_LOW`, whose wording says "primary" and "backup".
- **Console.** `RpcAccountsSection` on the Solana page shows two cards; `RpcCreditsHold` shows the hold on other pages.
  The Dashboard shows nothing about the accounts.

### What is already general, and what is not

`HttpSolanaReadRpc` already follows any number of switches inside one request (it asks `choose()` again after each
"out of credits" answer and stops when it is offered an account it already left), and `RpcLimiterRegistry` already
paces each endpoint on its own. The two-account limit sits in the enum, the four properties, three rules of the
directory (`choose`, `exhausted`, `initial`), the message wording, the API values and the frontend.

### Checked against the Helius documentation (9 Dec 2026)

- The Admin API has one endpoint, project usage. **No endpoint returns a project's name**, so the name has to be
  configured.
- The usage answer also holds `credits` and `requests` per product (`rpc`, `das`, `webhooks`, …). The bot reads none of
  that today.
- Limit: 5 requests a second per project. Whether a read costs credits is not documented.
- The out-of-credits answer ("max usage reached") is still not documented; the existing two signals stay.

## Scope

### In scope

- **A. Backend:** an ordered list of accounts in place of the pair: configuration, identity, failover across the list,
  messages, and the accounts API with the project name and totals.
- **B. Frontend** (its own session, on contract A): the Solana page for any number of accounts, and a new accounts
  panel on the Dashboard.

### Out of scope

- Accounts of another provider with a different usage API.
- Adding, removing or reordering accounts from the console. They stay environment configuration, and a change needs a
  restart.
- Spreading requests across accounts at the same time (round robin). One account is in use at a time.
- The bot's own request counts per account on the API usage page. `api_usage_buckets` has no account in its unique key
  and `ddl-auto: update` cannot change one (rejected for the same reason in the 22 Nov decision).
- A usage history per account (credits used per day) and the per-product breakdown. See Open Questions 5 and 6.
- Changing `max-requests-per-24h`. It stays one global guard (Open Question 7).

## Key Decisions

1. **An ordered list replaces the pair; the rule does not change.** The active account is the first in slot order that
   has credits and is verified as mainnet. So the bot moves 1 → 2 → 3 as each runs out, and goes back to an earlier
   account as soon as it has credits again. This is Decision 1 of the 22 Nov record with "pair" read as "list".
   *Rejected:* staying on the current account until it runs out. It reads the same in the first month but leaves a
   refilled account 1 idle behind account 3, and it would be a second rule to test for no gain.
2. **An account is a numbered slot.** `RpcAccountName` (enum) becomes `RpcAccountKey(slot: Int)`, 1-based, with the
   label `account-<slot>`. The label is the key everywhere the enum label was: the `rpc_accounts` primary key, logs,
   notification keys, the API. The project name is a display name only and is never a key, so renaming a project loses
   nothing.
3. **Each account is still an RPC URL, plus a project id and a project name.** The user has a token per account; the
   Helius RPC URL is that token in `https://mainnet.helius-rpc.com/?api-key=<token>`. Keeping the URL keeps
   `chaincapture` vendor-free, keeps one secret per account and leaves `HeliusApiKeys` as it is. *Rejected:* a token
   property with the URL built by the bot (Open Question 2).
4. **Fixed slots in `application.yml`, each a placeholder.** `trenching.solana.accounts[0..5]`, six slots, each
   `rpc-url`, `project-id`, `project-name`. A blank slot is skipped, so gaps are allowed and no slot is required.
   Placeholders (not Spring's own `TRENCHING_SOLANA_ACCOUNTS_0_…` binding) are what let the test profile blank the list
   whatever the machine exports, as rule R8 of the 22 Nov plan requires. More slots are a YAML-only change.
5. **The variables the server has keep working.** Slot 1 reads `SOLANA_RPC_URL_1`, else `SOLANA_RPC_URL`; slot 2 reads
   `SOLANA_RPC_URL_2`, else `SOLANA_RPC_BACKUP_URL`; the project ids the same way. A deploy with the environment
   untouched behaves exactly as today.
6. **Every account but the first is verified as mainnet before it is used** (R12 of the 22 Nov plan, generalized).
   When an account is reported out of credits, the directory verifies, in slot order, each other account that has
   credits and is not yet verified, and stops at the first that is mainnet. An account on another network is skipped
   and never offered. The first configured account is trusted from the start, as the primary is today.
7. **The stored state starts fresh at the deploy.** The rows `primary` and `backup` are no longer read. Cost: if
   account 1 is out of credits at that moment, its first request (or the balance read 30 seconds after start) marks it
   out again and one switch message is repeated. *Rejected:* reading the old names as slots 1 and 2, which is code that
   is dead after one start.
8. **The project name is shown; the project id and the URL still never are.** The name appears on the console and in
   Telegram messages. Logs keep the slot label only (`account=account-2`).
9. **No change in `chaincapture`.** `RpcEndpointSource`, `RpcEndpointChoice` and `HttpSolanaReadRpc` stay as they are;
   only a test is added there.
10. **The Dashboard reads the existing accounts endpoint.** No new endpoint and nothing added to `GET /api/dashboard`,
    whose 5-second poll would otherwise carry the accounts too; the accounts poll keeps its own interval.

## Module Contracts

Owner: **`console.solana.accounts`**, with its wiring in `console.config`. Everything below is internal to that module
except the HTTP contract, which the console frontend consumes.

### Configuration (`console.config`)

- `SolanaRpcProperties`: `rpcUrl` and `backupRpcUrl` are removed; `accounts: List<SolanaAccountProperties>` is added,
  with `configuredAccounts` (the non-blank slots, each with its slot number) and `rpcConfigured: Boolean`. Not a data
  class; `toString` shows the count only.
- `SolanaAccountProperties(rpcUrl: String?, projectId: String?, projectName: String?)`, not a data class, `toString`
  shows nothing.
- `SolanaUsageProperties`: `primaryProjectId` and `backupProjectId` are removed.
- Callers of `properties.rpcUrl` (`CaptureConfiguration`, `WalletActivityConfiguration`, `SolanaProbeConfiguration`,
  `AutomationQueryService`, `AutomationStartupLog`) read `rpcConfigured` or the first configured account's URL.

### Domain (`console.solana.accounts.domain`)

- `RpcAccountKey(slot: Int)` replaces `RpcAccountName`: `label` is `account-<slot>`, `ofLabel(String): RpcAccountKey?`
  accepts only that form with a slot of 1 to 99, ordered by slot.
- `RpcAccountConfig(key, endpoint, host, projectId: String?, projectName: String?)`; `displayName` is the project name,
  or `account <slot>` without one. `toString` still shows the key only.
- `RpcAccountConfigs`: the configured accounts in slot order; the "backup needs a primary" check goes.
- `RpcAccountRules.active` and `withCredits`: unchanged in meaning, keyed by `RpcAccountKey`.
- `RpcAccountMessages.switched` and `lowBalance` take the configs, so they can name an account and its position.

### Application (`console.solana.accounts.application`)

- `RpcAccountDirectory`: same public functions, `RpcAccountKey` in place of `RpcAccountName`.
- `RpcAccountsSnapshot(active: RpcAccountKey?, accounts: List<RpcAccountStatus>, totals: RpcAccountTotals)`.
- `RpcAccountStatus` gains `projectName: String?`. `RpcAccountStanding.NOT_CONFIGURED` is removed: the snapshot lists
  configured accounts only.
- `RpcAccountTotals(creditsRemaining: Long, creditsLimit: Long, accountsCounted: Int)`.
- Ports `RpcAccountBalances.read`, `RpcAccountHealth.answers`, `RpcAccountNetworkCheck.check` take an `RpcAccountKey`.
  Adapters: `HeliusUsageClient`, `JsonRpcAccountHealth`, `JsonRpcAccountNetworkCheck`, and the fixture
  `FixtureRpcAccountBalances`.

### HTTP: `GET /api/solana/accounts` (**breaking for the console frontend**)

```
{ active: "account-2" | null,
  accounts: [ { name: "account-1", slot: 1, projectName: "…" | null, state, host,
                creditsRemaining, creditsUsed, creditsLimit, cycleEndsOn, plan,
                balanceCheckedAt, balanceProblem, outOfCreditsSince } ],
  totals: { creditsRemaining, creditsLimit, accountsCounted } }
```

- `name` and `active` were `primary` / `backup` and are now `account-<slot>`.
- `slot`, `projectName` and `totals` are new. `configured` is removed.
- `accounts` holds the configured accounts only, in slot order; it is empty when none is configured. `state` is
  `ACTIVE`, `STANDBY`, `OUT_OF_CREDITS` or `WRONG_NETWORK`.
- The current page reads `configured` and the two old names, so **parts A and B are pushed to `develop` together**.

### Not changed

`chaincapture` (`RpcEndpointSource` and the rest), `notification` (kinds and outbox), `apiusage`, and the automation's
`RPC_CREDITS` hold, which still starts when `choose()` answers out of credits.

## Domain Rules

**Configuration**

1. A slot with a non-blank `rpc-url` is an account; its slot number is its position in the list, from 1. Slots are
   used in ascending order. A blank slot is skipped.
2. With no account configured nothing is read or sent and every caller gets `NOT_CONFIGURED`, as today.
3. Each `rpc-url` passes `RpcEndpointRules.violation` (https, or http to this machine). Two slots with the same
   trimmed URL fail startup naming both properties. Two non-blank project ids that are equal fail startup the same way:
   two keys of one project share one balance.
4. A project name is trimmed, at most 64 characters, with no control character; two equal non-blank names fail
   startup. A failed check names the property and quotes no value.
5. A slot with a project id or name but no URL is ignored and logged once at startup as a `WARN` with its slot number.
   It does not fail startup: the server may hold such a variable today.
6. Under the `test` profile the list is empty whatever the environment exports.

**Choice and failover**

7. The active account is the first in slot order that has credits and is verified as mainnet. None: `choose()` answers
   out of credits and capture holds.
8. The first configured account is mainnet from the start. Every other account starts unverified and is verified by
   the timed refresh (30 seconds after start, then each interval) or at a switch (Rule 9).
9. On `exhausted(account)`, before the state changes: for each other configured account in slot order that has
   credits, stop if it is verified mainnet; verify it if it is unverified and stop if that makes it mainnet; otherwise
   go on. At most one `getGenesisHash` per unverified account, outside every lock of the request path and outside any
   transaction. A check that could not be made leaves the account unverified and is repeated later.
10. One request can cross several accounts: 1 out, 2 out, 3 answers. It never returns to an account it left.
11. An earlier account that has credits again becomes active on the read that says so, and one message says so.
12. Out of credits, return at `resume-credits`, the hourly `getHealth` question and `ReturnWait` are per account and
    unchanged (22 Nov Rules 12 to 14, R13). A plain 429, a 401 and a 403 never switch accounts.
13. A stored row whose name is not `account-<slot>` of a configured account is ignored, never deleted.
14. A restart announces nothing: the account the last message named is taken to be the first with credits in the
    stored state.

**Messages**

15. `RPC_ACCOUNT_SWITCHED|<from>|<to>|<instant>` and `RPC_BALANCE_LOW|<account>|<cycleEndsOn>` keep their shape, with
    slot labels (`none` for no account). The outbox's unique key still makes each one message.
16. A switch title names the display name and the position: "RPC moved to <name> (account 2 of 4)", "RPC is back on
    <name> (account 1 of 4)" when the new slot is lower than the old one, "No RPC account has credits" for none. Its
    lines are one per configured account in slot order.
17. No message or log line carries a URL, a key or a project id. A project name reaches Telegram through the
    formatter's escaping only.

**Numbers**

18. Credits stay whole `Long` credits, floored once by `HeliusUsageMapper` (`RoundingMode.FLOOR`). There is no `Double`.
19. `totals.creditsRemaining` and `totals.creditsLimit` are sums over the configured accounts that hold a balance read
    and are not `WRONG_NETWORK`; `accountsCounted` is how many that is. A sum past `Long.MAX_VALUE` stays at
    `Long.MAX_VALUE`. Credits used are not summed: the accounts' cycles end on different days.

**Unchanged by this work**

20. No simulation semantics are touched. The account that served a request is recorded in no evidence, and every
    operation still checks the genesis hash of the account it starts on (22 Nov Decision 9), so replay and verdicts are
    the same whichever account answered.
21. Time comes from the injected `Clock`; nothing here creates ids.

**Negative cases, each a test**

Only slot 3 configured (it is the one account); slots 1 and 3 with 2 blank; the same URL in two slots; the same project
id in two slots; a 65-character name; a name with a line break; a name without a URL; account 2 on another network
between 1 and 3 (skipped, shown `WRONG_NETWORK`); account 2 unreachable at the switch (3 is verified and used, 2 is
tried again later); all accounts out (hold, one message, no buy becomes `FAILED`); account 1 refilled while 3 is in
use; three accounts crossed in one request; the same exhaustion reported twice (one change, one message); a rate-limit
429 on account 2 (no switch); a stored `primary` row and a stored `account-5` row with five slots blank (both
ignored); a restart while on account 3 (no message); a failed balance read on one account (the others are still read).

## Data Model

**No schema change.** `rpc_accounts.name varchar(16)` holds `account-<slot>` (10 characters at most). Rows are created
on first write, as today.

The rows `primary` and `backup` stay in the table unread. They can be removed by hand after the deploy; this is
optional and nothing depends on it:

```sql
delete from rpc_accounts where name in ('primary', 'backup');
```

Rollback: redeploy the previous commit. It reads `primary` and `backup` again (stale by the time it was away, corrected
by its first balance read) and ignores the `account-…` rows.

## Transactions & Integration

- **Transactions:** unchanged. A state change is made in memory under the lock and stored with its messages in one
  short transaction (`RpcAccountStore.save`). No remote call is made inside one.
- **Helius Admin API:** one `GET` per configured account per `refresh-interval`, so six accounts are 576 reads a day,
  recorded as `HELIUS_ADMIN`. The limit is 5 a second per project and the reads are sequential.
- **`getGenesisHash`:** one per account per process, plus retries of a check that could not be made. At a switch the
  request thread waits for at most one read timeout (10 s) per unverified account, five in the worst case of six slots.
- **Pacing:** each endpoint has its own limiter already, so a switch starts the next account at its own pace.
- **No live provider is needed** to build or test this: the fixture adapter and the fake servers of the existing tests
  cover it.

**Properties** (all optional, no prod default, nothing in `application-prod.yml`):

| Property | Variable | Notes |
|---|---|---|
| `trenching.solana.accounts[0].rpc-url` | `SOLANA_RPC_URL_1`, else `SOLANA_RPC_URL` | Secret |
| `trenching.solana.accounts[1].rpc-url` | `SOLANA_RPC_URL_2`, else `SOLANA_RPC_BACKUP_URL` | Secret |
| `trenching.solana.accounts[n-1].rpc-url`, n = 3 to 6 | `SOLANA_RPC_URL_<n>` | Secret, new |
| `…accounts[0].project-id` | `HELIUS_PROJECT_ID_1`, else `HELIUS_PROJECT_ID` | Private |
| `…accounts[1].project-id` | `HELIUS_PROJECT_ID_2`, else `HELIUS_BACKUP_PROJECT_ID` | Private |
| `…accounts[n-1].project-id`, n = 3 to 6 | `HELIUS_PROJECT_ID_<n>` | Private, new |
| `…accounts[n-1].project-name`, n = 1 to 6 | `HELIUS_PROJECT_NAME_<n>` | Shown, new |

Removed: `trenching.solana.rpc-url`, `backup-rpc-url`, `usage.primary-project-id`, `usage.backup-project-id`.
`application-test.yml` sets `trenching.solana.accounts: []` in place of its three blank lines.

## What To Implement

**A. Backend** (one owner; A1 to A3 touch the same files, in this order)

- **A1. The list is configured and bound.** Six slots in `application.yml` with the fallbacks of Decision 5; the
  properties classes with Rules 1 to 6; every caller of `rpcUrl` moved over; the test profile's empty list. With the
  environment untouched the application starts with the same accounts as before.
- **A2. Accounts are slots, and failover walks the list.** `RpcAccountKey` through the domain, the directory, the three
  ports and their adapters, the fixture and the persistence mapping (Rule 13); `choose`, `exhausted` and the initial
  networks by Rules 7 to 9. With three accounts, 1 and 2 out and 3 with credits, capture runs on 3; with all out, it
  holds.
- **A3. Messages and the API name the accounts.** `RpcAccountMessages` by Rules 15 to 17; the snapshot with
  `projectName` and totals (Rule 19); `RpcAccountsResponse`, `RpcAccountsMapper` and the controller's contract.
- **A4. Documents.** The ADR and the README and deploy notes listed under Documentation Sync.

**B. Frontend** (its own session, after A3 fixes the contract; `trading-console-ui`, and `dataviz` for the meters)

- **B1. The Solana page shows every account.** One card per account in slot order, titled with the project name and
  "Account n"; a line above with the credits left across all accounts; the copy, the hold alert and the help texts say
  "the next account" instead of "the backup"; a balance problem names the variables of that slot
  (`SOLANA_RPC_URL_3`, `HELIUS_PROJECT_ID_3`); a closing hint names the variables of the next free slot.
- **B2. The Dashboard shows each account's usage.** A new "RPC accounts" section: one dense row per account with its
  name, state chip, credits used of the limit as a meter, credits left, and the cycle end; a total line; the hold
  alert when no account can take requests; a link to the Solana page. It reads `useSolanaAccounts` on its own poll and
  has loading, empty ("No RPC account is set up") and error states.
- **B3. Types, mocks and tests** follow the contract: `RpcAccount`, `RpcAccounts`, `rpcAccountFixtures` with four
  accounts in mixed states, the MSW handler, and the existing tests of both pages.

A must be finished before B is verified in the browser. A and B are pushed together.

## Verification

Tests are written first. Existing classes are extended; names in **bold** are new.

- `SolanaRpcPropertiesTest`: Rules 1 to 5, each failure naming its property and quoting no value; `toString` shows no
  URL, id or name.
- **`SolanaAccountsBindingTest`** (context): the legacy variables fill slots 1 and 2; a numbered variable wins over its
  legacy one; under the `test` profile the list is empty even when the placeholders resolve.
- `RpcAccountRulesTest`: `active` and `withCredits` over three and six accounts, with gaps.
- `RpcAccountDirectoryTest`: 1 → 2 → 3 → none → back to 1; one change and one message per exhaustion; a restart on
  account 3 announces nothing; unknown stored rows ignored.
- `RpcAccountNetworkAndReturnTest`: Rule 9 with account 2 on another network, unreachable, and unverified; the return
  wait per account.
- `RpcAccountMessagesTest`: titles, positions, the display name with and without a project name, a name with `<` and
  `&`, keys with slot labels.
- `RpcAccountRefreshTest`: every configured account is read; one failed read does not stop the rest; the hourly
  question per account.
- `HeliusUsageClientTest`, `JsonRpcAccountNetworkCheckTest`: keyed by slot, otherwise as they are.
- `HttpSolanaReadRpcAccountsTest` (`chaincapture`): one request crosses three accounts and ends on the third; all
  three out gives `CREDITS_EXHAUSTED`.
- `RpcAccountsMapperTest`: `slot`, `projectName`, `totals`; no `configured`.
- `SolanaAccountsApiIntegrationTest` (Testcontainers): three accounts end to end; the response never contains a URL,
  key or project id; totals follow Rule 19; `rpc_accounts` holds `account-1..3`.
- Frontend: `rpcAccounts.test.ts`, `RpcAccountsSection.test.tsx`, `RpcCreditsHold.test.tsx`,
  `DashboardPage.test.tsx`; then both pages in the browser against the mocks at desktop and phone width.

Commands (set `JAVA_HOME` to the IntelliJ JDK first; Docker running):

```bash
./gradlew compileKotlin
./gradlew test
./gradlew build
```

and in `frontend/`: the project's test, lint and build scripts.

## Documentation Sync

- **New ADR** `docs/adr/20261209-ordered-rpc-account-list.md`: supersedes Decision 1 and generalizes Decision 10 of the
  22 Nov record; records Decisions 2, 4, 5 and 7 above.
- `README.md`: the configuration table (the three rows of the two accounts become the slot rows), the "Solana RPC
  accounts" section (list, order, verification, the API shape, the row names), and the notification keys line.
- `deploy/README.md`: how to add an account on the server, by variable name.
- `application.yml`: the comments above the slots.
- `docs/IMPLEMENTATION_STATUS.md`: the accounts line.
- This plan moves to `docs/plans/archive/` with a `## Delivered` note.

## Acceptance Criteria

1. With the server's environment untouched, the application starts and `GET /api/solana/accounts` lists the same
   accounts as before under `account-1` and `account-2`.
2. With `SOLANA_RPC_URL_3`, `HELIUS_PROJECT_ID_3` and `HELIUS_PROJECT_NAME_3` set, a third account appears with
   `slot: 3`, its project name and, after the first refresh, its credits.
3. With accounts 1 and 2 out of credits and 3 with credits, a market capture completes; `active` is `account-3`;
   `rpc_accounts` has `out_of_credits_since` set on `account-1` and `account-2`; the outbox holds one
   `RPC_ACCOUNT_SWITCHED|account-1|account-2|…` and one `…|account-2|account-3|…`.
4. With every account out, no buy becomes `FAILED`, an operation start answers `409 RPC_CREDITS_EXHAUSTED`, the outbox
   holds one "No RPC account has credits" message and `active` is null.
5. When a balance read shows account 1 at or above `resume-credits`, `active` is `account-1` and one "RPC is back on …"
   message is stored.
6. Two slots with the same RPC URL stop startup with a message naming both properties and no value.
7. No response, log line or message contains an RPC URL, an API key or a project id (asserted in the integration test).
8. `./gradlew test` passes with `SOLANA_RPC_URL` exported on the machine and makes no request to Helius.
9. The Dashboard shows one row per configured account with credits used, limit, left and cycle end, and a total; the
   Solana page shows one card per account; with no account in use both show the hold.

## Open Questions

1. **The new variables** (new secrets need your approval): `SOLANA_RPC_URL_<n>`, `HELIUS_PROJECT_ID_<n>`,
   `HELIUS_PROJECT_NAME_<n>`. Recommendation: these names. Slots 1 and 2 keep reading the variables the server has, so
   nothing has to change there before the deploy.
2. **A URL or a token per account?** Recommendation: the URL, built once by hand as
   `https://mainnet.helius-rpc.com/?api-key=<token>`. A token property would make the bot build a Helius address
   itself and would add a second secret shape beside the two URLs already on the server.
3. **How many accounts do you have?** Recommendation: six slots. Tell me the number if it is more; it changes one YAML
   block and nothing else.
4. **May the project name be shown** on the console and in Telegram messages? Recommendation: yes. It is a label you
   chose, not a credential, and it is what makes the cards and messages readable. Leaving the variable unset shows
   "account 2" instead.
5. **A usage history per account** (credits used per day, as a chart)? Recommendation: not in this change. It needs a
   new table of daily readings; the current balance and cycle end answer "how much is left and until when".
6. **The per-product breakdown** Helius reports (`rpc`, `das`, `webhooks`, …)? Recommendation: no. The bot only makes
   RPC calls, so the breakdown would repeat the total.
7. **The daily cap.** `max-requests-per-24h` is 200,000 and global. With more accounts the monthly credits grow, but
   the cap is a runaway guard, not a budget. Recommendation: leave it.

## Delivered

2026-12-10, uncommitted in the working tree; backend and frontend must be pushed to `develop` together.

Superseded in part before deployment by the [console-managed RPC accounts plan](20261210-console-managed-rpc-accounts.md): the variable slots (Key Decisions 2, 4 and 5) gave way to accounts stored in the database and managed on a console page.

**What shipped**

- **A1–A4 (backend):** six account slots `trenching.solana.accounts[0..5]` with the legacy fallbacks for slots 1 and 2;
  `RpcAccountKey(slot)` (label `account-<slot>`) in place of `RpcAccountName`; failover across the list with every
  account but the first verified as mainnet (Rule 9); messages naming the project name and position;
  `GET /api/solana/accounts` with `slot`, `projectName` and `totals`. ADR
  [20261209-ordered-rpc-account-list](../../adr/20261209-ordered-rpc-account-list.md); README, deploy notes and
  `IMPLEMENTATION_STATUS.md` updated.
- **B (frontend, its own session):** one card per account on the Solana page and an RPC accounts panel on the Dashboard,
  built on this contract and checked against the mocks at desktop and phone width.

**Where it differs from the plan**

- `RpcAccountState` and `RpcAccountStatus` carry `key`, not `name`; `RpcAccountStatus.host` is non-null (only configured
  accounts are listed).
- A slot with a project id or name but no URL takes no part in the duplicate checks (it is ignored with the startup
  WARN of Rule 5).
- **Rule 16, position:** "account n of m" is the slot out of the highest configured slot, so slots 1 and 3 read
  "account 3 of 3", matching the console's "Account 3" and `SOLANA_RPC_URL_3`. Without gaps it is the plan's reading.
- **Rule 14, restart:** after a restart the account the last message named is a guess from credits. If that account
  turns out to be on another network or cannot be checked, the guess moves silently to the next account with credits,
  so a restart on account 3 sends nothing. With no later account, the "No RPC account has credits" message is still
  sent.
- A move from no account counts as a move, not a return.

**Review:** one blocker, a binding test that read the machine's real environment and could echo an exported value
into test reports. It was rebuilt on an isolated environment and proven with fake values exported. Five minor findings
were fixed: the two above, a stale property name in `SolanaProbeException`, deploy-notes wording and `RpcAccountKey`
as a data class.

**Verification:** `./gradlew build` BUILD SUCCESSFUL, 2941 tests, 0 failures. Frontend test, lint, format and build
pass. Not yet run against a real backend with real accounts.

**Schema:** none. `rpc_accounts.name` holds `account-<slot>`; the old `primary` and `backup` rows stay unread and may be
removed by hand with `delete from rpc_accounts where name in ('primary', 'backup');`.

**Noticed, not changed**

- The capture CLI commands (`CaptureReplayMarketsCommand`, `CaptureWalletHistoryCommand`) still read `SOLANA_RPC_URL`
  only.
- `README.md`'s `refresh-interval` row says the first read is one interval after startup; it is 30 seconds.
- `SchemaDriftConfigurationTest` and `AutomationConfigurationTest` load the real `application.yml` through the
  initializer; they assert no Solana values.
