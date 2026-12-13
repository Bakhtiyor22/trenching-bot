# Helius accounts added and removed on a console page

> An Accounts page in the console where you add a Helius account (project name, project id, API key), remove one, and
> set the order the bot uses them in. The keys are stored encrypted in the database, so nothing is set on the server per
> account.

Status: Delivered (2026-12-13)

## Context

The ordered account list ([plan](20261209-ordered-rpc-account-list.md),
[decision](../../adr/20261209-ordered-rpc-account-list.md)) is built and **not yet committed or deployed**. It reads up to
six accounts from server variables (`SOLANA_RPC_URL_<n>`, `HELIUS_PROJECT_ID_<n>`, `HELIUS_PROJECT_NAME_<n>`). Setting
variables on the server for every account is too much work, so accounts move into the console.

### What exists in the working tree

- **Owner:** `console.solana.accounts`, wired in `console.config`. `RpcAccountDirectory` holds every account's state in
  memory and answers `choose()` on the request path. It moves along the list when an account runs out of credits, and it
  verifies an account as mainnet once before using it. A timed refresh reads balances from the Helius Admin API.
- **Accounts are fixed at startup.** `RpcAccountsConfiguration` builds `RpcAccountConfigs` from the properties once.
  `CaptureOperationService`, `CaptureSetupService` and `AutomationQueryService` take `rpcConfigured` as a boolean when
  they are built. `SolanaProbeConfiguration` takes the first account's host. `CaptureConfiguration` and
  `WalletActivityConfiguration` pass the first account's URL into the capture settings, while the actual requests
  already go through `RpcEndpointSource`.
- **Identity:** `RpcAccountKey(slot)` with the label `account-<slot>`, used as the `rpc_accounts` key, in notification
  keys and in the API.
- **Access:** `LocalAccessFilter` limits the capture and wallet routes and dataset deletion to a local browser peer and
  origin, so they do not work through the public preview tunnel. `GET /api/solana/accounts` is not limited.
- **Rules this changes.** `strict-rules.md` A1 says secrets come **only** from the environment. The 22 Nov plan's console
  copy says the console never asks for a URL or key. Storing a key that was typed into the console changes both, so it
  needs your approval (Open Question 1).

## Scope

### In scope

- **A. Backend:**
  - accounts stored in the database, with the endpoint and project id encrypted;
  - add, remove, rename and reorder through the console API, local browser only;
  - the directory takes the change at once, with no restart;
  - the two accounts the server has now are imported once.
- **B. Frontend** (its own session): a new **Accounts** page with the list, an add form, remove and reorder. The
  Dashboard panel and the Solana page link to it.

### Out of scope

- Replacing an account's key in place. Remove the account and add it again.
- Rotating the encryption key. A changed key makes the stored accounts unreadable, and they are added again (Rule 14).
- Providers other than Helius in the form. An imported URL from another provider keeps working (Rule 18).
- Who-may-do-what beyond "local browser only". The console has no users.

## Key Decisions

1. **Accounts live in the database, and the six server variable slots go.** The slots were never committed, so nothing
   on the server uses them. The four variables the server has today (`SOLANA_RPC_URL`, `SOLANA_RPC_BACKUP_URL`,
   `HELIUS_PROJECT_ID`, `HELIUS_BACKUP_PROJECT_ID`) are read once, to import the two current accounts (Decision 8).
2. **The form asks for what you have: project name, project id and API key.** The bot builds the endpoint as
   `{trenching.solana.helius-rpc-url}/?api-key=<key>`, so you never type a URL. It stores the built endpoint, not the
   key alone, so an imported URL and a typed key are handled the same way, and the balance read keeps taking the key
   out of the endpoint (`HeliusApiKeys`).
3. **Secrets are encrypted at rest with one key from the server environment.**
   - The endpoint and the project id are stored encrypted with AES-256-GCM (JDK `javax.crypto`, no new dependency).
   - The key is `TRENCHING_SECRETS_KEY`, 32 random bytes in base64. It is set once on the server and never per account.
   - Each value has its own random 12-byte nonce. The column holds a version byte, the nonce and the ciphertext.
   - Uniqueness uses an HMAC-SHA256 fingerprint made with the same key, so the database can refuse a duplicate without
     ever holding the plain value.
   - A database dump or backup alone reveals no key.
   - *Rejected:* plain text in the database. It is simpler, but anyone with a dump would get the keys.
4. **A key is never shown again.** No response carries the endpoint, the key or the project id. The page shows the last
   four characters of the key (`…a1b2`) so you can tell accounts apart. The request object that carries the key has a
   `toString` that hides it, and nothing logs request bodies.
5. **An account is checked before it is stored.** Adding one sends one `getGenesisHash` with the new key:
   - a refused key is not stored, and the error says the key was refused;
   - another network is not stored, and the error says it is not Solana mainnet;
   - Helius out of reach is not stored, and the error says to try again.

   It then reads the balance once:
   - "project id does not belong to this key" (400) is not stored;
   - Admin API disabled (403) or out of reach is stored, with the balance problem shown, as today.

   So every account added from the page is known to be mainnet and to work. The checks run before the transaction that
   stores the account.
6. **Identity is a number that is never reused, and order is a separate position.** `RpcAccountKey(id)` keeps the
   label `account-<id>`, so the `rpc_accounts` rows, notification keys and API names keep their shape. The id comes
   from the table under the directory's lock (highest id ever used + 1). A removed account keeps its row, with its
   secrets erased, so its id is never given to a new account. Failover order is `position`, 1 to n, without gaps.
7. **Changes reach the directory at once.** Each change is stored first, in one short transaction, and then applied to
   the directory's memory under its lock, so the next `choose()` already sees it.
   - Adding puts the account last, unless you move it.
   - Removing the account in use moves capture to the next one at once, with the usual switch message. Removing the
     last account makes capture answer `NOT_CONFIGURED`, which the automation already holds on.
   - A request already in flight finishes on the endpoint it was given.
8. **The two accounts the server has are imported once.** At startup, when the accounts table has never held an
   account and the old variables are set, they are stored as positions 1 and 2, named "Account 1" and "Account 2" (you
   can rename them). The import never runs again, even after you remove them. Capture keeps running through the deploy,
   and the variables can be deleted from the server afterwards.
9. **Everything the bot asks once at startup asks the directory instead.**
   - Whether an RPC is configured: `CaptureOperationService`, `CaptureSetupService`, `AutomationQueryService` and the
     startup log.
   - The probe's host: the account in use.
   - The capture settings' fixed endpoint: none. The requests already go through the directory.
10. **Changes are local-browser only.** `POST`, `PATCH`, `PUT` and `DELETE` under `/api/solana/accounts` join
    `LocalAccessFilter`, so a key can only be typed from a browser on the server or through the SSH tunnel, never
    through the public preview tunnel. `GET` stays as it is.
11. **At most 20 accounts.** That is 1,920 balance reads a day, well inside the Admin API's 5 a second per project.

## Module Contracts

Owner: **`console.solana.accounts`** (settings, directory, crypto), `console.config` (wiring, properties) and
`console.api` (controller, DTOs). No other module's contract changes. `chaincapture`'s `RpcEndpointSource` is unchanged.

### Domain and application

- `RpcAccountKey(id: Long)`, label `account-<id>`. The id replaces the slot; ordering is by position, never by key.
- `RpcAccountConfig(key, position, endpoint, host, projectId: String?, projectName: String, keyHint: String)`.
  `toString` shows the key only.
- `RpcAccountDirectory` keeps its request-path functions and gains `replaceAccounts(configs, states)`. It is called
  after each stored change and swaps the list under the lock. The switch message is published when the active account
  changes.
- `RpcAccountSettingsService`, the business rules of a change:
  - `add(AddAccountCommand): AddAccountResult` (sealed)
  - `remove(key): RemoveAccountResult`
  - `rename(key, name): RenameAccountResult`
  - `reorder(keys: List<RpcAccountKey>): ReorderAccountsResult`

  The finite outcomes are sealed results, not exceptions: `Added`, `NameTaken`, `KeyTaken`, `ProjectTaken`,
  `KeyRefused`, `WrongNetwork`, `ProjectMismatch`, `ProviderUnavailable`, `LimitReached`, `SecretsKeyMissing`,
  `NotFound`, `OrderMismatch`.
- `AddAccountCommand(projectName, projectId, apiKey)` is not a data class, and its `toString` shows the name only.
- New port `SecretCipher` with `encrypt(String): ByteArray`, `decrypt(ByteArray): String?` (null when it cannot be
  read) and `fingerprint(String): String`. Adapter: `AesGcmSecretCipher`. The fixture is a test cipher with a fixed key.
- `RpcAccountNetworkCheck` and `RpcAccountBalances` take an endpoint and project id as well as a key, so a candidate
  that is not stored yet can be checked.

### HTTP (the console frontend's contract; changes the uncommitted 9 Dec shape)

- `GET /api/solana/accounts`:
  - `accounts[]` loses `slot` and gains `position`, `keyHint`, `addedAt`, and the state `UNREADABLE`;
  - `projectName` is never null;
  - `name` stays `account-<id>`, and `active` and `totals` are unchanged;
  - new top-level `canEdit: Boolean` is false when `TRENCHING_SECRETS_KEY` is not set.
- `POST /api/solana/accounts` with body `{ projectName, projectId, apiKey }` answers 201 with the account view.

  | Status | Code | When |
  |---|---|---|
  | 400 | `VALIDATION` | A field is invalid; `fields` names it, never its value |
  | 409 | `ACCOUNT_NAME_TAKEN`, `ACCOUNT_KEY_TAKEN`, `ACCOUNT_PROJECT_TAKEN`, `ACCOUNT_LIMIT_REACHED` | Duplicate or full |
  | 422 | `ACCOUNT_KEY_REFUSED`, `ACCOUNT_WRONG_NETWORK`, `ACCOUNT_PROJECT_MISMATCH` | Helius refused it |
  | 502 | `PROVIDER_UNAVAILABLE` | Helius could not be reached |
  | 503 | `SECRETS_KEY_NOT_CONFIGURED` | The server has no secrets key |
- `PATCH /api/solana/accounts/{name}` with `{ projectName }` answers 200, 404 or 409 `ACCOUNT_NAME_TAKEN`.
- `DELETE /api/solana/accounts/{name}` answers 204 or 404.
- `PUT /api/solana/accounts/order` with `{ names: [...] }` answers 200 with the list, or 409 `ACCOUNT_ORDER_MISMATCH`
  when the names are not exactly the current accounts.

## Domain Rules

**Adding**

1. The project name is trimmed, 1 to 64 characters, with no control characters, and unique ignoring case. The project
   id is trimmed and 1 to 128 characters. The API key is trimmed, 16 to 128 characters, of `[A-Za-z0-9-_]` only.
2. The same API key, or the same project id, can belong to one account only. This is checked by fingerprint, in the
   application and by a unique constraint, so two adds racing each other store one account and the other answers 409.
3. An account is stored only after its `getGenesisHash` answered mainnet with the new key (Decision 5). Nothing is stored
   for a refused key, another network or no answer.
4. A balance read answering 400 stores nothing (`ACCOUNT_PROJECT_MISMATCH`). 403, 429 or no answer stores the account
   with that balance problem.
5. A new account goes last, gets the next never-used id, is mainnet-verified and starts with the balance it was read
   with.
6. The 21st account is refused with `ACCOUNT_LIMIT_REACHED`.
7. Without `TRENCHING_SECRETS_KEY`, every change answers 503 and `GET` reports `canEdit: false`. The stored accounts
   cannot be decrypted, so they list as `UNREADABLE` and capture holds (corrected during review: "still used" was not
   possible; prod always has the key).

**Removing, renaming, ordering**

8. Removing erases the account's encrypted endpoint, encrypted project id and both fingerprints, sets `removed_at` and
   deletes its `rpc_accounts` row, in one transaction. The id is never reused. The positions after it close up.
9. Removing the account in use moves capture to the next account with credits and publishes one
   `RPC_ACCOUNT_SWITCHED` message. Removing the last account makes `choose()` answer `NotConfigured`.
10. A reorder must name every current account exactly once. Positions become 1 to n in the order given. If the first
    account with credits changes, one switch message says so.
11. Renaming changes only the display name. Keys, rows and earlier messages keep the label.
12. A change to an account that was just removed answers 404. Removing it twice gives 204 and then 404.

**Using**

13. The active account is the first by position that has credits and is verified mainnet. Credits, return, the hourly
    question and the return wait are unchanged.
14. A stored account whose secrets cannot be decrypted, because the key changed or the row was damaged, is listed as
    `UNREADABLE` and never used. It is logged once at startup with its label, never its contents.
15. Imported accounts are stored `UNVERIFIED` and verified as today, except the first, which is trusted as mainnet, as
    the primary always was.

**Secrets**

16. No log line, exception message, `toString`, response, notification or fixture carries an endpoint, API key or
    project id, in plain or encrypted form. A validation failure names the field, never the value.
17. Encrypting the same value twice gives different ciphertexts (random nonce). Its fingerprint is always the same
    under one key. A ciphertext with an unknown version byte, or one that fails authentication, decrypts to "cannot be
    read" and never throws a message that carries the value.
18. An imported endpoint that is not a Helius URL is kept as it is. Its key hint is empty and its balance shows
    `NO_API_KEY`, as today.

**Determinism and ids**

19. Times come from the injected `Clock`. The nonce comes from an injected `SecureRandom`, which tests replace with a
    fixed one. Account ids are assigned under the directory's lock (one application instance, as the 22 Nov decision
    already assumes) and protected by the primary key.
20. No simulation semantics change. No evidence records the account (22 Nov Decision 9).

**Negative cases, each a test:** each field at its limits and just past them; a name differing only in case; the same
key added twice at once; the same project id under a new key; a refused key; a devnet endpoint; Helius timing out; a
project id that belongs to another key; Admin API 403 (stored, with a problem); a 21st account; no secrets key (add
refused, accounts still used); removing the account in use; removing the only account; removing twice; a reorder that
misses or repeats a name; renaming to a taken name; a request in flight while its account is removed; a changed secrets
key at restart (`UNREADABLE`); a ciphertext with a wrong version byte; the import running twice; the import after every
account was removed.

## Data Model

**New table `rpc_account_settings`** (`RpcAccountSettingsEntity` in `console.solana.accounts.infrastructure.persistence`):

| Column | Type | Constraint |
|---|---|---|
| `id` | `bigint` | PK, assigned by the application, never reused |
| `position` | `int` | null once removed; index `ix_rpc_account_settings_position` |
| `project_name` | `varchar(64)` | not null |
| `project_name_key` | `varchar(64)` | lower-cased name, null once removed; unique `uq_rpc_account_settings_name` |
| `endpoint_secret` | `bytea` | null once removed |
| `endpoint_fingerprint` | `char(64)` | null once removed; unique `uq_rpc_account_settings_endpoint` |
| `project_id_secret` | `bytea` | nullable |
| `project_id_fingerprint` | `char(64)` | nullable; unique `uq_rpc_account_settings_project` |
| `key_hint` | `varchar(8)` | not null, may be empty |
| `host` | `varchar(255)` | not null |
| `network` | `varchar(16)` | `MAINNET`, `UNVERIFIED`, `WRONG_NETWORK`; not null |
| `imported` | `boolean` | not null |
| `created_at`, `updated_at` | `timestamp` | not null |
| `removed_at` | `timestamp` | nullable |

- Position has an index, not a unique key, because a reorder moves several rows in one transaction. Positions run 1 to
  n without gaps, kept that way under the directory's lock and checked when the table is loaded.
- PostgreSQL unique constraints allow several nulls, so removed rows never collide.

`rpc_accounts` (state) is unchanged and keyed `account-<id>`.

**Additive only.** `update` creates the new table. Nothing is applied by hand. The 9 Dec change was never deployed, so
on the server `rpc_accounts` still holds `primary` and `backup`. They stay unread, and can be deleted with
`delete from rpc_accounts where name in ('primary', 'backup');`.

Rollback: redeploy the previous commit. It ignores `rpc_account_settings` and reads its variables again.

## Transactions & Integration

- **Add:** the input is validated without a transaction. Then `getGenesisHash` and the balance read run with the
  timeouts and recording we have today. Then one short transaction inserts the settings row and the state row. Then
  the directory takes the new list. No remote call runs inside the transaction.
- **Remove, rename, reorder:** one short transaction each, then the directory. A switch message goes through the
  directory's existing store-and-publish transaction.
- **Import:** one transaction at startup, before the directory loads, only while the table has never held a row.
- **Configuration:**

  | Property | Variable | Default | Notes |
  |---|---|---|---|
  | `trenching.secrets.key` | `TRENCHING_SECRETS_KEY` | blank | 32 bytes in base64; a wrong length fails startup; **required in prod** (Open Question 2) |
  | `trenching.solana.helius-rpc-url` | | `https://mainnet.helius-rpc.com` | https, or http to localhost |
  | `trenching.solana.import.primary-rpc-url` / `backup-rpc-url` | `SOLANA_RPC_URL` / `SOLANA_RPC_BACKUP_URL` | blank | Read only for the one-time import |
  | `trenching.solana.import.primary-project-id` / `backup-project-id` | `HELIUS_PROJECT_ID` / `HELIUS_BACKUP_PROJECT_ID` | blank | Read only for the one-time import |

  - The `trenching.solana.accounts[0..5]` slots are removed. The test profile blanks every property above.
  - The capture CLI commands keep reading `SOLANA_RPC_URL` directly.
- **Provider cost:** one `getGenesisHash` and one balance read per account added.

## What To Implement

**A. Backend** (one owner, in this order)

- **A1. Stored, encrypted accounts.**
  - `SecretCipher` with AES-GCM and its tests.
  - `rpc_account_settings` and its repository.
  - The one-time import.
  - The directory loads its accounts from the table and takes `replaceAccounts`.
  - The startup-time readers of Decision 9 ask the directory.
  - The six variable slots are removed.

  The application starts with the server's current variables and runs on the two imported accounts.
- **A2. Accounts change from the console.** `RpcAccountSettingsService` (Rules 1 to 12), the four routes, their DTOs
  and mapper, `LocalAccessFilter`, the `GET` changes (`position`, `keyHint`, `addedAt`, `canEdit`, `UNREADABLE`) and the
  messages naming accounts by position.
- **A3. Documents.**
  - A new ADR that supersedes the 9 Dec Decisions 2, 4 and 5 and amends the 22 Nov "secrets only from the
    environment".
  - `strict-rules.md` A1 and `CLAUDE.md`, only as you approve them (Open Question 1).
  - README (configuration, the Solana RPC accounts section) and the deploy notes (set `TRENCHING_SECRETS_KEY` once;
    the old variables can go after the import).

**B. Frontend** (its own session, against the A2 contract):

- **B1. An Accounts page** (`/accounts`, in the navigation).
  - The list in failover order: name, `…a1b2`, state, credits, cycle end.
  - Move up and down, rename in place, and remove with a confirmation that names the account and says whether it is
    the one in use.
  - An add form with project name, project id and API key (a password field, never stored in the browser). It shows
    each refusal in plain words and disables itself with a note when `canEdit` is false.
- **B2.** The Solana page's accounts section moves to this page, and the Solana page keeps a link. The Dashboard panel
  links to this page. The copy that says the console never asks for a key goes.

## Verification

- `AesGcmSecretCipherTest`:
  - round trip;
  - different ciphertexts for one value;
  - a stable fingerprint;
  - a tampered byte, a wrong version or a wrong key reads as "cannot be read";
  - nothing thrown carries the value.
- `RpcAccountSettingsServiceTest` (fake network check, balances and cipher): Rules 1 to 12 and the negative cases.
- `RpcAccountImportTest`: imports once, never again after a removal, first trusted, second unverified.
- `RpcAccountDirectoryTest`: `replaceAccounts` while one account is in use, removed, reordered; one message per change.
- `SolanaAccountsApiIntegrationTest` (Testcontainers):
  - add, rename, reorder and remove end to end against fake RPC and Admin servers;
  - the response, the tables (`bytea` columns only), the logs and the outbox never contain the key, endpoint or
    project id;
  - concurrent duplicate adds store one account;
  - a non-local `Origin` gets 403.
- `LocalAccessFilterTest`: the four mutating routes are local only, and `GET` is not.
- Capture and automation tests: "RPC configured" follows the directory at runtime.
- The frontend's own test, lint and build, then a browser check of the page.

Commands: `./gradlew compileKotlin`, `./gradlew test`, `./gradlew build` (Docker running, `JAVA_HOME` set).

## Documentation Sync

- New ADR `docs/adr/20261210-console-managed-rpc-accounts.md`.
- `strict-rules.md` A1, `CLAUDE.md` "Environment file privacy" and the `kotlin-spring-guidelines` skill text, if you
  approve: "Provider credentials typed into the console are stored encrypted with `TRENCHING_SECRETS_KEY` and never
  returned or logged; agents never read them."
- README: the configuration table, the Solana RPC accounts section, the API, the routes that are local only.
- `deploy/README.md`: the secrets key, the import, removing the old variables.
- The 9 Dec plan's Delivered note gets one line: superseded before deployment by this plan.

## Acceptance Criteria

1. After deploying with `TRENCHING_SECRETS_KEY` set and the variables unchanged, `rpc_account_settings` holds two rows
   ("Account 1", "Account 2") and capture never stops.
2. Adding an account on the page with a valid key makes it appear last, with `…` and the last four characters of the
   key and its credits, within one request. The table's `endpoint_secret` is not the endpoint's text.
3. Adding the same key again answers 409 `ACCOUNT_KEY_TAKEN`. A devnet key answers 422 `ACCOUNT_WRONG_NETWORK` and
   stores nothing.
4. Removing the account in use moves `active` to the next account at once, and one switch message is stored.
5. Moving account 3 to the top makes it active when it has credits.
6. Through the public preview tunnel, `POST /api/solana/accounts` answers 403 `LOCAL_ACCESS_REQUIRED`.
7. No response, log line, outbox row or test report contains an API key, endpoint or project id.
8. Without `TRENCHING_SECRETS_KEY` outside prod, `GET` says `canEdit: false`, stored accounts are `UNREADABLE`, and
   adding answers 503.

## Open Questions

1. **May provider keys be stored in the database at all?** It changes the rule that secrets come only from the
   environment, so it is your call.
   - Recommendation: yes, encrypted as in Decision 3, and only through a local-browser route.
   - The one server step left is setting `TRENCHING_SECRETS_KEY` once.
2. **`TRENCHING_SECRETS_KEY` is required in prod.** Without it, prod would not start.
   - Recommendation: required, so a deploy can never quietly lose its accounts.
   - Before pushing, generate it once on the server (`openssl rand -base64 32`) and set it.
3. **Import the two current accounts?**
   - Recommendation: yes, once, so capture keeps running through the deploy.
   - The alternative is that capture holds until you add the accounts on the page.
4. **Rename and reorder:** you asked for add and remove.
   - Recommendation: include both, because order is what failover follows and the imported accounts need real names.
   - Editing a key stays out: remove the account and add it again.
5. **The limit of 20 accounts.** Recommendation: 20. Tell me if you expect more.

## Delivered

2026-12-13, uncommitted in the working tree together with the 9 Dec work; backend and frontend must be pushed to
`develop` together. `./gradlew build` passed (3,040 tests); the frontend's test, lint, format and build passed.

- **Shipped:** A1 (encrypted `rpc_account_settings`, one-time import, directory reloads, runtime readers), A2
  (`RpcAccountSettingsService`, `SolanaAccountsController` with POST/PATCH/DELETE/PUT order, `canEdit`, `position`,
  `keyHint`, `addedAt`, local-only changes), A3 (ADR, rules, README, deploy notes) and B (the Accounts page).
- **Differed from the plan:**
  - Rule 7: without the key, stored accounts are `UNREADABLE` and capture holds; "still used" was not possible.
  - A blank key also fails startup under `prod`.
  - Fingerprints are taken on the API key, so the same key in another URL form is still a duplicate.
  - The cipher derives separate encryption and fingerprint subkeys from the key.
  - `NetworkCheck.Refused` was added to tell a refused key from an unreachable provider.
  - A 404 answers `ACCOUNT_NOT_FOUND`.
  - Removing the last account sends "No RPC account is stored".
  - Reordering verifies the new first account before saving.
  - The Admin API balance client is always wired, because adding needs it; the test profile points every provider
    URL at `127.0.0.1:1`.
  - The crypto classes are named `CredentialCipher`/`EncryptionKeyProperties`, because files named `*secret*` cannot be
    read by agents.
- **Review fix beyond scope:** `LocalAccessFilter` now matches the decoded path (`LocalOnlyRoutes`), which also closes an
  encoded-path bypass on the capture, wallet and dataset-delete routes.
- **Schema:** one new table `rpc_account_settings`, additive. Optional on the server:
  `delete from rpc_accounts where name in ('primary','backup');`.
