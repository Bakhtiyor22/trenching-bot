import { http, HttpResponse } from 'msw';
import type { ApiErrorBody, RpcAccount, RpcAccountAddRequest, RpcAccounts } from '../api/types';
import { mockState } from './previewState';
import {
  FREE_LIMIT,
  HELIUS_HOST,
  MOCK_MAX_ACCOUNTS,
  RPC_ACCOUNTS_ERROR_STATE,
  RPC_ACCOUNTS_REMOTE_STATE,
  rpcAccountId,
  rpcAccountName,
  rpcAccountsAnswer,
  rpcAccountsFixture,
  type RpcAccountScenario,
} from './rpcAccountFixtures';

/**
 * API keys and project ids the mock answers with a refusal, the way Helius or the backend would. Any other key of 16
 * to 128 characters of `[A-Za-z0-9_-]` is accepted. These are made-up values, never a real key.
 */
export const MOCK_REFUSED_KEY = 'refused-key-000000';
export const MOCK_DEVNET_KEY = 'devnet-key-0000000';
export const MOCK_UNREACHABLE_KEY = 'offline-key-000000';
export const MOCK_TAKEN_KEY = 'taken-key-00000000';
export const MOCK_MISMATCHED_PROJECT = 'mismatched-project';
export const MOCK_TAKEN_PROJECT = 'taken-project';
/** A project whose Admin API is off: the account is stored, with the balance problem. */
export const MOCK_ADMIN_DISABLED_PROJECT = 'admin-disabled-project';

const NAME_MAX = 64;
const PROJECT_ID_MAX = 128;
const KEY_PATTERN = /^[A-Za-z0-9_-]{16,128}$/;
// eslint-disable-next-line no-control-regex
const CONTROL_CHARS = /[\u0000-\u001f\u007f]/;
const DAY = 86_400_000;

/**
 * The mock's stored accounts. Keys and project ids are kept only as a short digest, so the same key cannot be added
 * twice, and are never kept or answered in plain.
 */
interface Store {
  scenario: string;
  data: RpcAccounts;
  nextId: number;
  keyDigests: Set<string>;
  projectDigests: Set<string>;
}

let store: Store | null = null;

/** Forgets every change, so the next request starts again from its scenario. */
export function resetRpcAccountMocks(): void {
  store = null;
}

function digest(value: string): string {
  let hash = 0;
  for (const char of value) hash = (Math.imul(hash, 31) + char.charCodeAt(0)) | 0;
  return `${value.length}:${hash >>> 0}`;
}

function current(scenario: RpcAccountScenario): Store {
  if (store?.scenario !== scenario) {
    const data = rpcAccountsFixture(scenario);
    const ids = data.accounts.map((a) => rpcAccountId(a.name) ?? 0);
    store = {
      scenario,
      data,
      nextId: Math.max(0, ...ids) + 1,
      keyDigests: new Set(),
      projectDigests: new Set(),
    };
  }
  return store;
}

function error(status: number, code: string, message: string, fields: Record<string, string> = {}) {
  const body: ApiErrorBody = { code, message, fields };
  return HttpResponse.json(body, { status });
}

/**
 * Positions 1 to n in list order, and the first account that can take requests (has credits, is not on the wrong
 * network and can be read) in use. A rough stand-in for the backend's directory after a change.
 */
function settle(accounts: RpcAccount[], canEdit: boolean): RpcAccounts {
  let activeSet = false;
  const settled = accounts.map((account, index): RpcAccount => {
    const usable =
      (account.state === 'ACTIVE' || account.state === 'STANDBY') && account.creditsRemaining !== 0;
    const state: RpcAccount['state'] =
      usable && !activeSet ? 'ACTIVE' : account.state === 'ACTIVE' ? 'STANDBY' : account.state;
    if (state === 'ACTIVE') activeSet = true;
    return { ...account, position: index + 1, state };
  });
  return rpcAccountsAnswer(settled, canEdit);
}

/** The field errors of an add, as the backend words them: the field is named, its value never. */
function addFieldErrors(body: Partial<RpcAccountAddRequest>): Record<string, string> {
  const fields: Record<string, string> = {};
  const name = (body.projectName ?? '').trim();
  const projectId = (body.projectId ?? '').trim();
  const apiKey = (body.apiKey ?? '').trim();
  if (name.length < 1 || name.length > NAME_MAX) fields.projectName = 'must be 1 to 64 characters';
  else if (CONTROL_CHARS.test(name)) fields.projectName = 'must not contain control characters';
  if (projectId.length < 1 || projectId.length > PROJECT_ID_MAX)
    fields.projectId = 'must be 1 to 128 characters';
  if (!KEY_PATTERN.test(apiKey))
    fields.apiKey = 'must be 16 to 128 letters, digits, hyphens or underscores';
  return fields;
}

const nameTaken = (data: RpcAccounts, name: string, except?: string) =>
  data.accounts.some(
    (a) => a.name !== except && a.projectName.toLowerCase() === name.trim().toLowerCase(),
  );

const notFound = (name: string) =>
  error(404, 'NOT_FOUND', `RPC account not found name=${name}`, {});

/** `POST`, `PATCH`, `PUT` and `DELETE` under `/api/solana/accounts`, stateful until the mocks are reset. */
export function createRpcAccountHandlers(
  scenario: () => RpcAccountScenario,
  wait: () => Promise<void>,
) {
  const remote = () =>
    mockState() === RPC_ACCOUNTS_REMOTE_STATE
      ? error(
          403,
          'LOCAL_ACCESS_REQUIRED',
          'This action is only available from a browser on the server',
        )
      : null;

  return [
    http.get('/api/solana/accounts', async () => {
      await wait();
      if (mockState() === RPC_ACCOUNTS_ERROR_STATE)
        return error(503, 'UNAVAILABLE', 'Backend unreachable');
      return HttpResponse.json(current(scenario()).data);
    }),

    http.post('/api/solana/accounts', async ({ request }) => {
      await wait();
      const refused = remote();
      if (refused) return refused;
      const state = current(scenario());
      const { data } = state;
      if (!data.canEdit)
        return error(503, 'SECRETS_KEY_NOT_CONFIGURED', 'The server has no secrets key');
      const body = (await request.json()) as Partial<RpcAccountAddRequest>;
      const fields = addFieldErrors(body);
      if (Object.keys(fields).length > 0)
        return error(400, 'VALIDATION', 'The account is not valid', fields);
      const projectName = body.projectName!.trim();
      const projectId = body.projectId!.trim();
      const apiKey = body.apiKey!.trim();
      if (data.accounts.length >= MOCK_MAX_ACCOUNTS)
        return error(409, 'ACCOUNT_LIMIT_REACHED', 'At most 20 accounts');
      if (nameTaken(data, projectName))
        return error(409, 'ACCOUNT_NAME_TAKEN', 'The name is taken', { projectName: 'taken' });
      if (apiKey === MOCK_TAKEN_KEY || state.keyDigests.has(digest(apiKey)))
        return error(409, 'ACCOUNT_KEY_TAKEN', 'The key belongs to another account', {
          apiKey: 'taken',
        });
      if (projectId === MOCK_TAKEN_PROJECT || state.projectDigests.has(digest(projectId)))
        return error(409, 'ACCOUNT_PROJECT_TAKEN', 'The project belongs to another account', {
          projectId: 'taken',
        });
      if (apiKey === MOCK_REFUSED_KEY)
        return error(422, 'ACCOUNT_KEY_REFUSED', 'The provider refused the key');
      if (apiKey === MOCK_DEVNET_KEY)
        return error(422, 'ACCOUNT_WRONG_NETWORK', 'The endpoint is not Solana mainnet');
      if (apiKey === MOCK_UNREACHABLE_KEY)
        return error(502, 'PROVIDER_UNAVAILABLE', 'The provider could not be reached');
      if (projectId === MOCK_MISMATCHED_PROJECT)
        return error(422, 'ACCOUNT_PROJECT_MISMATCH', 'The project does not belong to the key');

      const now = Date.now();
      const adminDisabled = projectId === MOCK_ADMIN_DISABLED_PROJECT;
      const added: RpcAccount = {
        name: rpcAccountName(state.nextId),
        position: data.accounts.length + 1,
        projectName,
        keyHint: apiKey.slice(-4),
        addedAt: new Date(now).toISOString(),
        state: 'STANDBY',
        host: HELIUS_HOST,
        creditsRemaining: adminDisabled ? null : FREE_LIMIT,
        creditsUsed: adminDisabled ? null : 0,
        creditsLimit: adminDisabled ? null : FREE_LIMIT,
        cycleEndsOn: adminDisabled ? null : new Date(now + 30 * DAY).toISOString().slice(0, 10),
        plan: adminDisabled ? null : 'free',
        balanceCheckedAt: new Date(now).toISOString(),
        balanceProblem: adminDisabled ? 'ADMIN_API_DISABLED' : null,
        outOfCreditsSince: null,
      };
      state.nextId += 1;
      state.keyDigests.add(digest(apiKey));
      state.projectDigests.add(digest(projectId));
      state.data = settle([...data.accounts, added], data.canEdit);
      return HttpResponse.json(
        state.data.accounts.find((a) => a.name === added.name),
        { status: 201 },
      );
    }),

    http.put('/api/solana/accounts/order', async ({ request }) => {
      await wait();
      const refused = remote();
      if (refused) return refused;
      const state = current(scenario());
      if (!state.data.canEdit)
        return error(503, 'SECRETS_KEY_NOT_CONFIGURED', 'The server has no secrets key');
      const { names } = (await request.json()) as { names?: string[] };
      const byName = new Map(state.data.accounts.map((a) => [a.name, a]));
      const exact =
        Array.isArray(names) &&
        names.length === byName.size &&
        new Set(names).size === names.length &&
        names.every((name) => byName.has(name));
      if (!exact)
        return error(
          409,
          'ACCOUNT_ORDER_MISMATCH',
          'The order must name every current account once',
        );
      state.data = settle(
        names.map((name) => byName.get(name)!),
        state.data.canEdit,
      );
      return HttpResponse.json(state.data);
    }),

    http.patch('/api/solana/accounts/:name', async ({ params, request }) => {
      await wait();
      const refused = remote();
      if (refused) return refused;
      const state = current(scenario());
      if (!state.data.canEdit)
        return error(503, 'SECRETS_KEY_NOT_CONFIGURED', 'The server has no secrets key');
      const name = String(params.name);
      if (!state.data.accounts.some((a) => a.name === name)) return notFound(name);
      const { projectName = '' } = (await request.json()) as { projectName?: string };
      const fields = addFieldErrors({ projectName, projectId: 'x', apiKey: MOCK_TAKEN_KEY });
      if (fields.projectName)
        return error(400, 'VALIDATION', 'The name is not valid', {
          projectName: fields.projectName,
        });
      if (nameTaken(state.data, projectName, name))
        return error(409, 'ACCOUNT_NAME_TAKEN', 'The name is taken', { projectName: 'taken' });
      state.data = {
        ...state.data,
        accounts: state.data.accounts.map((a) =>
          a.name === name ? { ...a, projectName: projectName.trim() } : a,
        ),
      };
      return HttpResponse.json(state.data.accounts.find((a) => a.name === name));
    }),

    http.delete('/api/solana/accounts/:name', async ({ params }) => {
      await wait();
      const refused = remote();
      if (refused) return refused;
      const state = current(scenario());
      if (!state.data.canEdit)
        return error(503, 'SECRETS_KEY_NOT_CONFIGURED', 'The server has no secrets key');
      const name = String(params.name);
      if (!state.data.accounts.some((a) => a.name === name)) return notFound(name);
      state.data = settle(
        state.data.accounts.filter((a) => a.name !== name),
        state.data.canEdit,
      );
      return new HttpResponse(null, { status: 204 });
    }),
  ];
}
