# An ordered list of RPC accounts

Superseded in part (Decisions 2, 4 and 5) by [RPC accounts managed on a console page](20261210-console-managed-rpc-accounts.md), before either was deployed.

Accepted 2026-12-09 with the approved [ordered RPC account list plan](../plans/archive/20261209-ordered-rpc-account-list.md) (Key Decisions 1 to 10). It supersedes Decision 1 and generalizes Decision 10 of [RPC account failover and provider balances](20261122-rpc-account-failover-and-provider-balances.md); the rest of that record stands, with "primary" and "backup" read as "the first account" and "the other accounts".

## Context

Since 22 November the bot had exactly two Helius accounts, a primary and a backup, named by an enum whose label was the `rpc_accounts` key, the account in logs, the notification keys and the API. The user now has more accounts, each with a token (the `api-key` of its RPC URL), a project id and a project name. Helius offers no endpoint that returns a project's name, so the name has to be configured. The two-account limit sat in the enum, four properties, three rules of the directory (`choose`, `exhausted`, initial networks), the message wording, the API values and the console.

What the change must not do: change a simulation result (the account that served a request is recorded nowhere, and every operation still checks the genesis hash of its own account), put a request on the database's path, or show a URL, key or project id anywhere.

## Decision

1. **An ordered list replaces the pair; the rule is unchanged.** The active account is the first in slot order that has credits and is verified as mainnet. The bot moves 1, 2, 3 as each runs out and goes back to an earlier account as soon as it has credits again. Supersedes Decision 1 of the 22 Nov record.
2. **An account is a numbered slot.** The enum becomes `RpcAccountKey(slot)`, 1-based, with the label `account-<slot>` as the key everywhere the enum label was (`rpc_accounts` primary key, logs, notification keys, API). The project name is a display name and never a key, so renaming a project loses nothing.
3. **An account is still an RPC URL, a project id and a project name.** The URL keeps `chaincapture` vendor-free and keeps one secret per account.
4. **Six fixed slots in `application.yml`, each a placeholder** (`trenching.solana.accounts[0..5]`: `rpc-url`, `project-id`, `project-name`). A blank slot is skipped. Placeholders, not Spring's own indexed binding from the environment, let the `test` profile empty the list whatever the machine exports. More slots are a YAML-only change.
5. **The variables the server has keep working.** Slot 1 reads `SOLANA_RPC_URL_1`, else `SOLANA_RPC_URL`; slot 2 reads `SOLANA_RPC_URL_2`, else `SOLANA_RPC_BACKUP_URL`; the project ids the same way (`HELIUS_PROJECT_ID`, `HELIUS_BACKUP_PROJECT_ID`). A deploy with the environment untouched behaves as before. Slots 3 to 6 and the project names are new variables.
6. **Every account but the first is verified as mainnet before it is used.** This generalizes Decision 10 of the 22 Nov record. When an account is reported out of credits, the directory verifies, in slot order, each other account that has credits and is not yet verified, and stops at the first that is mainnet. The first configured account is trusted from the start.
7. **The stored state starts fresh at the deploy.** The rows `primary` and `backup` are no longer read and may be deleted by hand. Reading them as slots 1 and 2 would be code that is dead after one start.
8. **The project name is shown; the project id and the URL are not.** The name appears on the console and in Telegram messages (as plain text, escaped by the formatter). Logs keep the slot label only.
9. **The accounts endpoint carries the list.** `GET /api/solana/accounts` answers `active` and `name` as `account-<slot>`, each account with `slot` and `projectName`, and `totals` (credits left and limit summed over the accounts that hold a balance read and are not on another network, saturating at the largest `Long`; credits used are not summed because the cycles end on different days). `configured` and the `NOT_CONFIGURED` state are gone: only configured accounts are listed.
10. **No change in `chaincapture`, `notification`, `apiusage` or the automation's `RPC_CREDITS` hold.**

## Alternatives considered

- **Staying on the current account until it runs out.** Reads the same in the first month but leaves a refilled account 1 idle behind account 3, and is a second rule to test for no gain.
- **A token property with the URL built by the bot.** The bot would build a Helius address itself and add a second secret shape beside the two URLs already on the server.
- **Spreading requests across accounts at once (round robin).** Not needed: one account is used at a time and the daily cap is a runaway guard, not a budget.
- **Keeping the names `primary` and `backup` for slots 1 and 2.** Two naming schemes for one list.
- **A project name as the key.** A rename would lose the stored state.
- **Reading the old stored rows as slots 1 and 2.** Dead code after one start.

## Consequences

- The console API changed (breaking for the frontend, which ships in the same push). The notification wording changed: titles name the display name and the position, the slot out of the highest configured slot, so a gap in the slots shows ("RPC moved to X (account 2 of 4)", "RPC is back on X (account 1 of 4)", "No RPC account has credits"); the keys keep their shape with slot labels.
- At the deploy, if account 1 is out of credits, its first request (or the balance read 30 seconds after start) marks it out again and one switch message is repeated.
- With several unverified accounts, a switch can make the request thread wait for one read timeout per unverified account.
- No schema change: `rpc_accounts.name varchar(16)` holds `account-<slot>` (10 characters at most).
- Rollback is a redeploy of the previous commit; it reads `primary` and `backup` again and ignores the `account-...` rows.

## Revisit trigger

Revisit if more than six accounts are needed (the slot block and `RpcAccountKey.LAST_SLOT`), if accounts of another provider with a different usage API are added, if a per-account usage history or a per-account request count (`api_usage_buckets` has no account in its key) is wanted, or if Helius documents the out-of-credits answer or returns a project name from its API.
