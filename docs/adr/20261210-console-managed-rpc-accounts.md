# RPC accounts managed on a console page

Accepted 2026-12-10 with the approved [console-managed RPC accounts plan](../plans/archive/20261210-console-managed-rpc-accounts.md) (Key Decisions 1 to 11). It supersedes Decisions 2, 4 and 5 of [An ordered list of RPC accounts](20261209-ordered-rpc-account-list.md) and amends the rule of [RPC account failover and provider balances](20261122-rpc-account-failover-and-provider-balances.md) that secrets come only from the environment. The rest of both records stands.

## Context

The 9 Dec change read up to six Helius accounts from server variables. Setting variables on the server for every account was too much work for the user, who wants to add and remove accounts from the console. The 9 Dec change was never deployed, so nothing on the server depends on its slots.

What the change must not do: show or log a key, endpoint or project id; let a key be typed from outside a local browser; put the database on a request's path; change a simulation result.

## Decision

1. **Accounts live in the database (`rpc_account_settings`).** The six variable slots go. The four variables the server has today (`SOLANA_RPC_URL`, `SOLANA_RPC_BACKUP_URL`, `HELIUS_PROJECT_ID`, `HELIUS_BACKUP_PROJECT_ID`) are read once, at the first start, to import the two current accounts as "Account 1" (trusted mainnet) and "Account 2" (unverified). The import never runs again, even after every account is removed.
2. **The form asks for project name, project id and API key.** The bot builds the endpoint from `trenching.solana.helius-rpc-url` and stores the endpoint, so imported URLs and typed keys are handled alike.
3. **Secrets are encrypted at rest.** The endpoint and project id are AES-256-GCM encrypted (JDK, no new dependency) with `TRENCHING_SECRETS_KEY` (32 random bytes, base64), a random 12-byte nonce per value and a version byte. Uniqueness uses an HMAC-SHA256 fingerprint under the same key. The key is required in prod (a blank value fails startup); outside prod its absence makes every change answer 503 (`canEdit: false`) and the stored accounts `UNREADABLE`, so capture holds.
4. **A key is never shown again.** Responses carry the last four characters of the key only. No log line, exception, `toString`, response, notification or fixture carries an endpoint, key or project id.
5. **An account is checked before it is stored.** `getGenesisHash` with the new key must answer mainnet; a balance read answering 400 (project id not of this key) stores nothing. Remote calls run before the storing transaction.
6. **Identity is an id that is never reused; order is a position.** `RpcAccountKey(id)` keeps the label `account-<id>`. A removed account keeps its row with secrets erased.
7. **Changes reach the directory at once**, stored first and then applied under the directory's lock. No restart.
8. **Changes are local-browser only.** `POST`, `PATCH`, `PUT` and `DELETE` under `/api/solana/accounts` go through `LocalAccessFilter`.
9. **At most 20 accounts.**

## Alternatives considered

- **Plain text in the database.** Simpler, but a dump or backup would hold every key.
- **Keeping the variable slots.** The user's reason for the change.
- **An external secret manager.** A new dependency and service for one secret on a single server.
- **Storing the key alone, not the endpoint.** Imported URLs from another provider would need a second shape.

## Consequences

- `strict-rules.md` A1, `CLAUDE.md` and the `kotlin-spring-guidelines` skill now say: provider credentials typed into the console are stored encrypted with `TRENCHING_SECRETS_KEY` and never returned or logged; agents never read them.
- The server needs `TRENCHING_SECRETS_KEY` set once before the deploy. Losing or changing it makes the stored accounts `UNREADABLE`; they are added again (no rotation).
- The console API changed again before any deploy (`slot` → `position`, plus `keyHint`, `addedAt`, `canEdit`, `UNREADABLE` and four mutating routes).
- New table only (`update` creates it). The server's old `rpc_accounts` rows `primary` and `backup` stay unread.
- Rollback is a redeploy of the previous commit, which ignores the new table and reads its variables again.

## Revisit when

- More than one application instance runs (ids are assigned under an in-memory lock).
- The encryption key needs rotation.
- A provider other than Helius is added from the form.
