import { http, HttpResponse } from 'msw';
import type { Recommendation, RunPreset, UsageReport } from '../api/setup';
import type { RunDetail } from '../api/types';
import { bpsToPercent } from '../lib/percent';
import { configDefaults, BASE_MINT, SAMPLE_DATASET_ID, sampleDataset, WALLET } from './fixtures';
import { mockState } from './previewState';

export const runPreset: RunPreset = {
  id: 'decu-dip-v2-on-dip-entry-v1',
  source: {
    document: 'docs/strategy/decu-dip-v2-spec.md',
    strategy: 'decu-dip',
    version: 2,
    updated: '2026-10-24',
  },
  engine: 'dip-entry v1',
  config: {
    ...configDefaults.defaults,
    dipBps: 2000,
    dipPercent: '20',
    takeProfitBps: 5500,
    takeProfitPercent: '55',
    stopLossBps: 4000,
    stopLossPercent: '40',
    notional: '0.100000000000',
    minMarketCapUsd: '10000.000000000000',
    dipWindowMs: 30000,
    maxHoldMs: 180000,
    hardExitStartMs: 240000,
    priceMeasure: 'POST_TRADE',
    followWalletSells: true,
    minSignalSol: '1.900000000',
  },
  fields: [
    { field: 'dipBps', status: 'AGREED', specRef: 'P6', noteCode: null },
    { field: 'dipWindowMs', status: 'AGREED', specRef: 'P7', noteCode: null },
    { field: 'takeProfitBps', status: 'AGREED', specRef: 'P9', noteCode: null },
    { field: 'stopLossBps', status: 'AGREED', specRef: 'P10', noteCode: null },
    { field: 'maxHoldMs', status: 'AGREED', specRef: 'P11', noteCode: null },
    { field: 'hardExitStartMs', status: 'AGREED', specRef: 'P11', noteCode: null },
    { field: 'notional', status: 'AGREED', specRef: 'P12', noteCode: 'CURVE_PAYMENT_FEES_ON_TOP' },
    {
      field: 'transactionCostSol',
      status: 'AGREED',
      specRef: 'entryPriorityFeeSol',
      noteCode: 'NETWORK_FEE_NOT_ADDED',
    },
    { field: 'quoteMint', status: 'AGREED', specRef: 'P15', noteCode: null },
    { field: 'minMarketCapUsd', status: 'AGREED', specRef: 'P5', noteCode: null },
    { field: 'minSignalSol', status: 'AGREED', specRef: 'P3', noteCode: null },
    { field: 'priceMeasure', status: 'AGREED', specRef: 'P4 / Section 5', noteCode: null },
    { field: 'referencePoint', status: 'AGREED', specRef: 'P4', noteCode: null },
    {
      field: 'followWalletSells',
      status: 'AGREED',
      specRef: 'Section 6 / Section 8',
      noteCode: null,
    },
    {
      field: 'latencySlots',
      status: 'ASSUMPTION',
      specRef: null,
      noteCode: 'REPLAY_LATENCY_ASSUMED',
    },
    {
      field: 'horizonSlots',
      status: 'ENGINE_DEFAULT',
      specRef: null,
      noteCode: 'RECORDING_BOUND_ONLY',
    },
    { field: 'maxAgeSlots', status: 'ENGINE_DEFAULT', specRef: null, noteCode: null },
  ],
  unsupportedRules: [
    { specRef: 'P2', code: 'FIRST_EVER_BUY' },
    { specRef: 'P8', code: 'ENTRY_SLIPPAGE_15_PERCENT' },
    { specRef: 'Section 8', code: 'EXIT_RETRY_ECONOMICS' },
    { specRef: 'P13', code: 'ONE_POSITION_INCLUDING_IN_FLIGHT' },
  ],
};
export function withRunSetup(detail: RunDetail): RunDetail {
  const time = (slot: number) =>
    new Date(Date.parse('2026-10-01T00:00:00Z') + (slot - 1000) * 60_000).toISOString();
  return {
    ...detail,
    source: {
      datasetId: detail.run.datasetId,
      datasetName: sampleDataset.name,
      captureId: 'capture-demo',
      captureDisplayName: 'First wallet sample',
      caseId: null,
    },
    config: {
      ...detail.config,
      dipPercent: bpsToPercent(detail.config.dipBps),
      takeProfitPercent: bpsToPercent(detail.config.takeProfitBps),
      stopLossPercent: bpsToPercent(detail.config.stopLossBps),
    },
    scenarios: detail.scenarios.map((scenario) => ({
      ...scenario,
      timeline: {
        firstBuyAt: time(scenario.sourceSlot),
        dipAt: scenario.trigger ? time(scenario.trigger.slot) : null,
        entryAt: scenario.fill ? time(scenario.fill.actualSlot) : null,
        exitTriggerAt: scenario.position?.exitTrigger
          ? time(scenario.position.exitTrigger.slot)
          : null,
        exitAt: scenario.position?.close ? time(scenario.position.close.slot) : null,
      },
    })),
  };
}
export function createSetupHandlers(wait: () => Promise<void>) {
  return [
    http.get('/api/runs/preset', async () => {
      await wait();
      if (mockState() === 'preset-unavailable')
        return HttpResponse.json(
          { code: 'PRESET_UNAVAILABLE', message: 'Preset unavailable', fields: {} },
          { status: 503 },
        );
      // A preset the backend has since replaced, so POST /api/runs refuses its id as unknown.
      if (mockState() === 'preset-retired')
        return HttpResponse.json({ ...runPreset, id: 'decu-dip-v1-on-dip-entry-v1' });
      return HttpResponse.json(runPreset);
    }),
    http.get('/api/runs/recommendations', async () => {
      await wait();
      return HttpResponse.json<Recommendation[]>([
        {
          id: 'USE_AGREED_STRATEGY',
          appliesTo: 'RUN',
          setting: { field: 'presetId', value: runPreset.id },
          facts: { unsupportedRuleCount: 5, missingFieldCount: 0 },
          caveatCode: null,
        },
        {
          id: 'ADD_LEGACY_COMPARISON',
          appliesTo: 'RUN',
          setting: null,
          facts: { dipPercent: '15', takeProfitPercent: '30', stopLossPercent: '15' },
          caveatCode: 'COMPARISON_MAY_NEED_FULL_CAPTURE',
        },
      ]);
    }),
    http.get('/api/captures/recommendations', async () => {
      await wait();
      return HttpResponse.json<Recommendation[]>([
        {
          id: 'SCOPE_WALLET_TOKEN',
          appliesTo: 'CAPTURE',
          setting: { field: 'scope', value: 'wallet-token' },
          facts: { limit: 1000, scanPages: 20 },
          caveatCode: null,
        },
        {
          id: 'CUTOFF_DECIDED',
          appliesTo: 'CAPTURE',
          setting: { field: 'cutoffMode', value: 'DECIDED' },
          facts: {
            dipPercent: '20',
            takeProfitPercent: '55',
            stopLossPercent: '40',
            dipWindowSeconds: 30,
            maxHoldSeconds: 180,
            hardExitStartSeconds: 240,
            minimumRecordingSeconds: 240,
          },
          caveatCode: 'CUTOFF_USES_AGREED_STRATEGY',
        },
        {
          id: 'ENABLE_RECOVERY',
          appliesTo: 'CAPTURE',
          setting: { field: 'recovery', value: 'ENABLED' },
          facts: { requests: 1200, attempts: 3, budget: 1000 },
          caveatCode: null,
        },
      ]);
    }),
    http.get('/api/wallets/:address/activity', async ({ params, request }) => {
      await wait();
      const url = new URL(request.url);
      const state = mockState();
      if (
        [
          'RPC_NOT_CONFIGURED',
          'PROVIDER_RATE_LIMITED',
          'PROVIDER_UNAVAILABLE',
          'NOT_MAINNET',
          'LOCAL_ACCESS_REQUIRED',
        ].includes(state ?? '')
      )
        return HttpResponse.json(
          {
            code: state,
            message: 'Mock provider state',
            fields: {},
            ...(state === 'PROVIDER_RATE_LIMITED' ? { retryAfterSeconds: 5 } : {}),
          },
          { status: state === 'PROVIDER_RATE_LIMITED' ? 429 : 503 },
        );
      return HttpResponse.json({
        wallet: String(params.address),
        source: 'pumpfun-user-volume-accumulator',
        actions:
          url.searchParams.has('before') || state === 'activity-empty'
            ? []
            : [
                {
                  signature: '2'.repeat(64),
                  instructionIndex: 0,
                  innerIndex: null,
                  slot: 1000,
                  blockTime: '2026-10-16T12:00:00Z',
                  side: 'BUY',
                  mint: BASE_MINT,
                  solLamports: '2400000001',
                  tokenRaw: '100000000',
                  tokenDecimals: 6,
                  venue: 'PUMPFUN_CURVE',
                  earlierActionInPage: false,
                  overSignalThreshold: true,
                  signalBasis: 'CURVE_PAYMENT_EXCLUDING_FEES',
                  capturedIn: [],
                },
                {
                  signature: '4'.repeat(64),
                  instructionIndex: 0,
                  innerIndex: null,
                  slot: 998,
                  blockTime: '2026-10-16T11:58:00Z',
                  side: 'BUY',
                  mint: '11111111111111111111111111111113',
                  solLamports: '1900000000',
                  tokenRaw: '100000000',
                  tokenDecimals: 6,
                  venue: 'PUMPFUN_CURVE',
                  earlierActionInPage: false,
                  overSignalThreshold: false,
                  signalBasis: 'CURVE_PAYMENT_EXCLUDING_FEES',
                  capturedIn: [],
                },
                {
                  signature: '5'.repeat(64),
                  instructionIndex: 0,
                  innerIndex: null,
                  slot: 997,
                  blockTime: '2026-10-16T11:57:00Z',
                  side: 'BUY',
                  mint: '11111111111111111111111111111114',
                  solLamports: '3000000000',
                  tokenRaw: '100000000',
                  tokenDecimals: 6,
                  venue: 'PUMPFUN_CURVE',
                  earlierActionInPage: false,
                  overSignalThreshold: true,
                  signalBasis: 'CURVE_PAYMENT_EXCLUDING_FEES',
                  capturedIn: [{ captureId: 'capture-demo', displayName: 'First wallet sample' }],
                },
                {
                  signature: '6'.repeat(64),
                  instructionIndex: 0,
                  innerIndex: null,
                  slot: 996,
                  blockTime: '2026-10-16T11:56:00Z',
                  side: 'BUY',
                  mint: BASE_MINT,
                  solLamports: '2500000000',
                  tokenRaw: '100000000',
                  tokenDecimals: 6,
                  venue: 'PUMPFUN_CURVE',
                  earlierActionInPage: true,
                  overSignalThreshold: true,
                  signalBasis: 'CURVE_PAYMENT_EXCLUDING_FEES',
                  capturedIn: [],
                },
                {
                  signature: '3'.repeat(64),
                  instructionIndex: 1,
                  innerIndex: null,
                  slot: 999,
                  blockTime: '2026-10-16T11:59:00Z',
                  side: 'SELL',
                  mint: BASE_MINT,
                  solLamports: '1000000000',
                  tokenRaw: '100000000',
                  tokenDecimals: 6,
                  venue: 'PUMPFUN_CURVE',
                  earlierActionInPage: false,
                  overSignalThreshold: false,
                  signalBasis: 'CURVE_PAYMENT_EXCLUDING_FEES',
                  capturedIn: [],
                },
              ],
        unreadable: 1,
        scanned: 3,
        nextBefore:
          url.searchParams.has('before') || state === 'activity-empty' ? null : '3'.repeat(64),
        requestsUsed: 3,
        cachedAt: null,
      });
    }),
    http.get('/api/usage', async ({ request }) => {
      await wait();
      const period = new URL(request.url).searchParams.get('period');
      const hours = period === 'LAST_24_HOURS' ? 24 : period === 'LAST_7_DAYS' ? 168 : 1;
      const to = new Date();
      const from = new Date(to.getTime() - hours * 3600_000);
      const empty = mockState() === 'usage-empty';
      const totals = {
        requests: empty ? 0 : 128,
        failedRequests: empty ? 0 : 2,
        rateLimitedResponses: empty ? 0 : 1,
        responseBytes: empty ? 0 : 2_500_000,
        cacheHits: empty ? 0 : 23,
      };
      const quiet = {
        requests: 0,
        failedRequests: 0,
        rateLimitedResponses: 0,
        responseBytes: 0,
        cacheHits: 0,
      };
      return HttpResponse.json<UsageReport>({
        from: from.toISOString(),
        to: to.toISOString(),
        bucketSeconds: 300,
        recordingStartedAt: from.toISOString(),
        totals,
        byCall: empty
          ? []
          : [
              {
                provider: 'SOLANA_RPC',
                operation: 'getTransaction',
                purpose: 'READ_TRANSACTION',
                totals: { ...totals, requests: 101, responseBytes: 2_488_000 },
                sharePercent: '78.9',
                lastCallAt: to.toISOString(),
              },
              {
                provider: 'BINANCE',
                operation: '/api/v3/klines',
                purpose: 'MINUTE_RATES',
                totals: {
                  requests: 16,
                  failedRequests: 0,
                  rateLimitedResponses: 0,
                  responseBytes: 12000,
                  cacheHits: 0,
                },
                sharePercent: '12.5',
                lastCallAt: to.toISOString(),
              },
              {
                provider: 'TELEGRAM',
                operation: 'sendMessage',
                purpose: 'SEND_NOTIFICATION',
                totals: { ...quiet, requests: 3, responseBytes: 900 },
                sharePercent: '2.3',
                lastCallAt: new Date(to.getTime() - 9 * 60_000).toISOString(),
              },
              {
                provider: 'HELIUS_ADMIN',
                operation: 'projectUsage',
                purpose: 'CREDIT_BALANCE',
                totals: { ...quiet, requests: 8, responseBytes: 4_100 },
                sharePercent: '6.3',
                lastCallAt: new Date(to.getTime() - 4 * 60_000).toISOString(),
              },
            ],
        byTask: empty
          ? []
          : [
              { task: 'RATES_STEP', totals: { ...totals, requests: 16 } },
              { task: 'MARKET_STEP', totals: { ...totals, requests: 101 } },
              { task: 'NOTIFICATION', totals: { ...quiet, requests: 3 } },
              { task: 'ACCOUNT_BALANCE', totals: { ...quiet, requests: 8 } },
            ],
        series: empty
          ? []
          : Array.from({ length: 12 }, (_, index) => {
              const bucketStart = new Date(from.getTime() + index * 300_000).toISOString();
              return [
                { bucketStart, provider: 'SOLANA_RPC' as const, requests: index + 1 },
                { bucketStart, provider: 'BINANCE' as const, requests: (index % 3) + 1 },
                // A balance read of both accounts every 15 minutes, and a message now and then.
                ...(index % 3 === 0
                  ? [{ bucketStart, provider: 'HELIUS_ADMIN' as const, requests: 2 }]
                  : []),
                ...(index % 5 === 4
                  ? [{ bucketStart, provider: 'TELEGRAM' as const, requests: 1 }]
                  : []),
              ];
            }).flat(),
        pacing: [
          { provider: 'SOLANA_RPC', minRequestIntervalMillis: 125, maxConcurrentRequests: 4 },
        ],
      });
    }),
  ];
}
export const captureSuggestion = {
  label: 'Decu',
  address: WALLET,
  reasonCode: 'AGREED_STRATEGY_WALLET',
};
export const datasetSource = {
  datasetId: SAMPLE_DATASET_ID,
  datasetName: sampleDataset.name,
  captureId: 'capture-demo',
  captureDisplayName: 'First wallet sample',
  caseId: null,
};
