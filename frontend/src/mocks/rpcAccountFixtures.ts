import type { RpcAccount, RpcAccountTotals, RpcAccounts } from '../api/types';

/**
 * The states `GET /api/solana/accounts` is mocked in. In the browser, reload the Accounts page or the Dashboard with
 * `?mockState=rpc-<scenario>` (for example `?mockState=rpc-all-out`); `?mockState=rpc-accounts-error` fails the read
 * and `?mockState=rpc-accounts-remote` refuses every change as from a browser that is not local. `mixed` is the
 * default: four accounts, one in each state.
 */
export const RPC_ACCOUNT_SCENARIOS = [
  'mixed',
  'healthy',
  'low-balance',
  'all-out',
  'awaiting-check',
  'single',
  'full',
  'balance-problem',
  'unreadable',
  'read-only',
  'unconfigured',
] as const;
export type RpcAccountScenario = (typeof RPC_ACCOUNT_SCENARIOS)[number];

export const RPC_SCENARIO_PREFIX = 'rpc-';
/** The mock state that makes the accounts read fail, to see the error state. */
export const RPC_ACCOUNTS_ERROR_STATE = 'rpc-accounts-error';
/** The mock state that answers every change 403 `LOCAL_ACCESS_REQUIRED`, as the public preview tunnel does. */
export const RPC_ACCOUNTS_REMOTE_STATE = 'rpc-accounts-remote';

/** The backend's limit of stored accounts. */
export const MOCK_MAX_ACCOUNTS = 20;

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;
/** A free Helius plan's monthly credits. */
export const FREE_LIMIT = 1_000_000;
export const HELIUS_HOST = 'mainnet.helius-rpc.com';

const iso = (time: number) => new Date(time).toISOString();
const day = (time: number) => iso(time).slice(0, 10);

/** `account-<id>`, the backend's key for an account. */
export const rpcAccountName = (id: number) => `account-${id}`;

/** The id in `account-<id>`, or null for any other name. */
export function rpcAccountId(name: string): number | null {
  const match = /^account-(\d+)$/.exec(name);
  return match ? Number(match[1]) : null;
}

interface AccountSeed {
  id: number;
  name: string;
  keyHint: string;
}

/**
 * A stored account at `position` with `remaining` of the free limit left, its balance read four minutes before `now`,
 * added `position` weeks before `now` and its cycle ending a week later per position, so the cycle ends differ.
 */
function account(
  position: number,
  seed: AccountSeed,
  state: RpcAccount['state'],
  remaining: number,
  now: number,
  overrides: Partial<RpcAccount> = {},
): RpcAccount {
  return {
    name: rpcAccountName(seed.id),
    position,
    projectName: seed.name,
    keyHint: seed.keyHint,
    addedAt: iso(now - 7 * position * DAY),
    state,
    host: HELIUS_HOST,
    creditsRemaining: remaining,
    creditsUsed: FREE_LIMIT - remaining,
    creditsLimit: FREE_LIMIT,
    cycleEndsOn: day(now + (1 + 7 * position) * DAY),
    plan: 'free',
    balanceCheckedAt: iso(now - 4 * MINUTE),
    balanceProblem: null,
    outOfCreditsSince: null,
    ...overrides,
  };
}

const MAIN: AccountSeed = { id: 1, name: 'Trenching main', keyHint: 'a1b2' };
const RESEARCH: AccountSeed = { id: 2, name: 'Research', keyHint: 'c3d4' };
const SPARE: AccountSeed = { id: 3, name: 'Spare', keyHint: 'e5f6' };
/** Added after an account was removed, so its id (5) is not its position: ids are never reused. */
const DEVNET: AccountSeed = { id: 5, name: 'Devnet test', keyHint: '' };

/**
 * The backend's totals rule: credits summed over the accounts that hold a balance read and are not on the wrong
 * network. Credits used are not summed.
 */
export function rpcAccountTotals(accounts: RpcAccount[]): RpcAccountTotals {
  const counted = accounts.filter(
    (a) => a.creditsRemaining != null && a.state !== 'WRONG_NETWORK' && a.state !== 'UNREADABLE',
  );
  return {
    creditsRemaining: counted.reduce((sum, a) => sum + (a.creditsRemaining ?? 0), 0),
    creditsLimit: counted.reduce((sum, a) => sum + (a.creditsLimit ?? 0), 0),
    accountsCounted: counted.length,
  };
}

/** The answer for `accounts`, with `active` the one whose state is ACTIVE and the totals worked out from them. */
export function rpcAccountsAnswer(accounts: RpcAccount[], canEdit = true): RpcAccounts {
  return {
    active: accounts.find((a) => a.state === 'ACTIVE')?.name ?? null,
    accounts,
    totals: rpcAccountTotals(accounts),
    canEdit,
  };
}

/** The accounts answer of `scenario`, with every time relative to `now` so "4 min ago" reads right in the browser. */
export function rpcAccountsFixture(scenario: RpcAccountScenario, now = Date.now()): RpcAccounts {
  const out = (position: number, seed: AccountSeed, since: number) =>
    account(position, seed, 'OUT_OF_CREDITS', 0, now, { outOfCreditsSince: iso(now - since) });
  const mixed = () => [
    out(1, MAIN, 3 * HOUR),
    account(2, RESEARCH, 'ACTIVE', 412_300, now),
    account(3, DEVNET, 'WRONG_NETWORK', FREE_LIMIT, now, { host: 'devnet.helius-rpc.com' }),
    account(4, SPARE, 'STANDBY', 874_112, now),
  ];
  switch (scenario) {
    case 'mixed':
      return rpcAccountsAnswer(mixed());
    case 'read-only':
      return rpcAccountsAnswer(mixed(), false);
    case 'healthy':
      return rpcAccountsAnswer([
        account(1, MAIN, 'ACTIVE', 412_300, now),
        account(2, RESEARCH, 'STANDBY', FREE_LIMIT, now),
      ]);
    case 'low-balance':
      return rpcAccountsAnswer([
        account(1, MAIN, 'ACTIVE', 62_480, now),
        account(2, RESEARCH, 'STANDBY', FREE_LIMIT, now),
      ]);
    case 'all-out':
      return rpcAccountsAnswer([
        out(1, MAIN, 2 * DAY),
        out(2, RESEARCH, 6 * HOUR),
        out(3, SPARE, 40 * MINUTE),
      ]);
    case 'awaiting-check':
      // An imported second account has credits but its one-time mainnet check has not passed yet.
      return rpcAccountsAnswer([
        out(1, MAIN, 3 * HOUR),
        account(2, RESEARCH, 'STANDBY', 874_112, now),
      ]);
    case 'single':
      return rpcAccountsAnswer([account(1, MAIN, 'ACTIVE', 412_300, now)]);
    case 'full': {
      const names = [
        'Trenching main',
        'Research',
        'Spare',
        'Night shift',
        'Backfill',
        'Reserve',
        'Overflow',
        'Weekend',
        'Archive',
        'Calibration',
      ];
      return rpcAccountsAnswer(
        Array.from({ length: MOCK_MAX_ACCOUNTS }, (_, index) => {
          const position = index + 1;
          const seed = {
            id: position,
            name: names[index] ?? `Pool ${position}`,
            keyHint: position.toString(16).padStart(4, '0'),
          };
          return position === 1
            ? account(position, seed, 'ACTIVE', 96_000, now)
            : account(position, seed, 'STANDBY', FREE_LIMIT - 1_000 * position, now);
        }),
      );
    }
    case 'balance-problem':
      return rpcAccountsAnswer([
        // Imported without a project id, so there is no balance at all.
        account(1, MAIN, 'ACTIVE', 0, now, {
          creditsRemaining: null,
          creditsUsed: null,
          creditsLimit: null,
          cycleEndsOn: null,
          plan: null,
          balanceProblem: 'NO_PROJECT_ID',
        }),
        // Read before, then rate limited: the last balance is kept beside the problem.
        account(2, RESEARCH, 'STANDBY', 874_112, now, { balanceProblem: 'RATE_LIMITED' }),
        account(3, SPARE, 'STANDBY', FREE_LIMIT, now, { balanceProblem: 'ADMIN_API_DISABLED' }),
      ]);
    case 'unreadable':
      return rpcAccountsAnswer([
        account(1, MAIN, 'ACTIVE', 412_300, now),
        account(2, RESEARCH, 'UNREADABLE', 0, now, {
          creditsRemaining: null,
          creditsUsed: null,
          creditsLimit: null,
          cycleEndsOn: null,
          plan: null,
          balanceCheckedAt: null,
        }),
      ]);
    case 'unconfigured':
      return rpcAccountsAnswer([]);
  }
}

/** The scenario a `?mockState=` value names, or null when it names none. */
export function rpcScenarioOf(state: string | null): RpcAccountScenario | null {
  if (!state?.startsWith(RPC_SCENARIO_PREFIX)) return null;
  const name = state.slice(RPC_SCENARIO_PREFIX.length);
  return (RPC_ACCOUNT_SCENARIOS as readonly string[]).includes(name)
    ? (name as RpcAccountScenario)
    : null;
}
