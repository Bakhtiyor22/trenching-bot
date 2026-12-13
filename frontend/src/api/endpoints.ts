import {
  API_BASE,
  deleteRequest,
  getJson,
  patchJson,
  postForm,
  postJson,
  putJson,
  withQuery,
} from './client';
import { normalizeRunPage, normalizeRunSummary, type RawRunPage } from './runSummary';
import type {
  ActuatorHealth,
  AddressCheck,
  ChartRequest,
  ChartResponse,
  ConfigDefaults,
  Dashboard,
  Dataset,
  DatasetRegistration,
  Observation,
  Page,
  Pair,
  RpcAccount,
  RpcAccountAddRequest,
  RpcAccounts,
  RunDetail,
  RunEvent,
  RunOrder,
  RunPosition,
  RunQuery,
  RunStart,
  RunStartRequest,
  RunUsdtView,
  SolanaCheck,
  SolanaStatus,
  SolUsdtPrice,
} from './types';

/** The bundled sample dataset id in `POST /api/datasets/samples/{sample}`. */
export const SAMPLE_DATASET = 'dip-sample-v3';

const enc = encodeURIComponent;

export function pairKey(pair: Pair): string {
  return `${pair.base}/${pair.quote}`;
}

function chartUrl(path: string, request: ChartRequest): string {
  const { wallet, ...query } = request;
  const url = withQuery(path, query);
  if (!wallet?.length) return url;
  const params = new URLSearchParams();
  wallet.forEach((address) => params.append('wallet', address));
  return `${url}${url.includes('?') ? '&' : '?'}${params.toString()}`;
}

/** A backend process may still serve the previous contract until its next restart. */
function chartResponse(response: ChartResponse): ChartResponse {
  return {
    ...response,
    millisPerSlot: response.millisPerSlot ?? null,
    coverage: response.coverage ?? [],
    ticks: response.ticks ?? { included: false, total: 0, items: [] },
    markers: {
      ...response.markers,
      items: response.markers.items.map((marker) => ({
        ...marker,
        estimatedTime: marker.estimatedTime ?? marker.time,
      })),
    },
    paperFills: response.paperFills.map((fill) => ({
      ...fill,
      estimatedTime: fill.estimatedTime ?? fill.time,
    })),
  };
}

export const api = {
  datasets: (page: number, size: number, signal?: AbortSignal) =>
    getJson<Page<Dataset>>(withQuery(`${API_BASE}/datasets`, { page, size }), signal),
  /** Datasets whose name contains `q` (case-insensitive) or whose id starts with it; `q` is 2–100 characters. */
  searchDatasets: (q: string, size: number, signal?: AbortSignal) =>
    getJson<Page<Dataset>>(withQuery(`${API_BASE}/datasets`, { page: 0, size, q }), signal),
  dataset: (id: string, signal?: AbortSignal) =>
    getJson<Dataset>(`${API_BASE}/datasets/${enc(id)}`, signal),
  datasetChart: (id: string, request: ChartRequest, signal?: AbortSignal) =>
    getJson<ChartResponse>(chartUrl(`${API_BASE}/datasets/${enc(id)}/chart`, request), signal).then(
      chartResponse,
    ),
  deleteDataset: (id: string) => deleteRequest(`${API_BASE}/datasets/${enc(id)}`),
  datasetObservations: (id: string, pair: string | null, signal?: AbortSignal) =>
    getJson<Observation[]>(
      withQuery(`${API_BASE}/datasets/${enc(id)}/observations`, { pair }),
      signal,
    ),
  uploadDataset: (file: File, name?: string) => {
    const form = new FormData();
    form.append('file', file, file.name);
    if (name && name.trim()) form.append('name', name.trim());
    return postForm<DatasetRegistration>(`${API_BASE}/datasets`, form);
  },
  importSample: (sample: string = SAMPLE_DATASET) =>
    postJson<DatasetRegistration>(`${API_BASE}/datasets/samples/${enc(sample)}`),

  configDefaults: (signal?: AbortSignal) =>
    getJson<ConfigDefaults>(`${API_BASE}/config/defaults`, signal),

  startRun: (body: RunStartRequest) =>
    postJson<RunStart>(`${API_BASE}/runs`, body).then((start) => ({
      ...start,
      run: normalizeRunSummary(start.run),
    })),
  runs: (query: RunQuery, signal?: AbortSignal) => {
    const requestedAsOf = query.asOf ?? new Date().toISOString();
    return getJson<RawRunPage>(withQuery(`${API_BASE}/runs`, { ...query }), signal).then((page) =>
      normalizeRunPage(page, requestedAsOf),
    );
  },
  run: (id: string, signal?: AbortSignal) =>
    getJson<RunDetail>(`${API_BASE}/runs/${enc(id)}`, signal).then((detail) => ({
      ...detail,
      run: normalizeRunSummary(detail.run),
    })),
  runChart: (id: string, request: ChartRequest, signal?: AbortSignal) =>
    getJson<ChartResponse>(chartUrl(`${API_BASE}/runs/${enc(id)}/chart`, request), signal).then(
      chartResponse,
    ),
  runEvents: (id: string, signal?: AbortSignal) =>
    getJson<RunEvent[]>(`${API_BASE}/runs/${enc(id)}/events`, signal),
  runObservations: (id: string, signal?: AbortSignal) =>
    getJson<Observation[]>(`${API_BASE}/runs/${enc(id)}/observations`, signal),
  runOrders: (id: string, signal?: AbortSignal) =>
    getJson<RunOrder[]>(`${API_BASE}/runs/${enc(id)}/orders`, signal),
  runPositions: (id: string, signal?: AbortSignal) =>
    getJson<RunPosition[]>(`${API_BASE}/runs/${enc(id)}/positions`, signal),
  runReportUrl: (id: string) => `${API_BASE}/runs/${enc(id)}/report`,
  runUsdt: (id: string, signal?: AbortSignal) =>
    getJson<RunUsdtView>(`${API_BASE}/runs/${enc(id)}/usdt`, signal),
  solUsdtPrice: (signal?: AbortSignal) =>
    getJson<SolUsdtPrice>(`${API_BASE}/market/sol-usdt`, signal),

  dashboard: (signal?: AbortSignal) => getJson<Dashboard>(`${API_BASE}/dashboard`, signal),
  actuatorHealth: (signal?: AbortSignal) => getJson<ActuatorHealth>('/actuator/health', signal),

  solanaStatus: (signal?: AbortSignal) =>
    getJson<SolanaStatus>(`${API_BASE}/solana/status`, signal),
  solanaAccounts: (signal?: AbortSignal) =>
    getJson<RpcAccounts>(`${API_BASE}/solana/accounts`, signal),
  /** Checks the key with the provider and stores the account last; the key is never sent back. */
  addRpcAccount: (body: RpcAccountAddRequest) =>
    postJson<RpcAccount>(`${API_BASE}/solana/accounts`, body),
  renameRpcAccount: (name: string, projectName: string) =>
    patchJson<RpcAccount>(`${API_BASE}/solana/accounts/${enc(name)}`, { projectName }),
  /** A 404 means it is already gone, which a confirmed removal treats as done. */
  removeRpcAccount: (name: string) => deleteRequest(`${API_BASE}/solana/accounts/${enc(name)}`),
  /** `names` is every current account exactly once, in the new failover order. */
  reorderRpcAccounts: (names: string[]) =>
    putJson<RpcAccounts>(`${API_BASE}/solana/accounts/order`, { names }),
  solanaCheck: () => postJson<SolanaCheck>(`${API_BASE}/solana/check`),
  addressCheck: (address: string) =>
    postJson<AddressCheck>(`${API_BASE}/solana/address-check`, { address }),
};
