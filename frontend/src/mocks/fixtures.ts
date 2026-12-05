/**
 * Mock data mirroring the backend's bundled dip sample (`dip-sample-v3`), engine `dip-paper-v2`. The sample run has three
 * tokens: one closes at take profit (P&L 0.028260434000), one gaps through its stop loss (-0.041748258000) and one never
 * dips, for a total of -0.013487824000, at the defaults (0.1 SOL notional, latency 1, 0.001 SOL per transaction). Each
 * fill and close is the curve's: 125 bps of fees (95 protocol + 30 creator, rounded up), our own price impact, and the
 * transaction cost on top. A second "edge" dataset/run covers a position left open at the horizon and cycles with no entry.
 */
import type {
  Close,
  ChartResponse,
  Config,
  ConfigDefaults,
  Dashboard,
  Dataset,
  Fill,
  Observation,
  ObservationTrade,
  Pair,
  RunDetail,
  RunEvent,
  RunOrder,
  RunPosition,
  RunSummary,
  RunUsdtView,
  Scenario,
  SolanaStatus,
  SolUsdtPrice,
} from '../api/types';
import { bpsToPercent } from '../lib/percent';

export const SOL_MINT = 'So11111111111111111111111111111111111111112';
export const BASE_MINT = '11111111111111111111111111111112';
export const STOP_LOSS_MINT = '11111111111111111111111111111113';
export const NO_DIP_MINT = '11111111111111111111111111111114';
export const WALLET = '11111111111111111111111111111111';
export const WATCHED_WALLET = '11111111111111111111111111111115';
export const SIGNATURE = '1'.repeat(64);
export const PAIR: Pair = { base: BASE_MINT, quote: SOL_MINT };
const STOP_LOSS_PAIR: Pair = { base: STOP_LOSS_MINT, quote: SOL_MINT };
const NO_DIP_PAIR: Pair = { base: NO_DIP_MINT, quote: SOL_MINT };

export const SAMPLE_DATASET_ID = '06103b0faebf5d3e95468fc250232c333a0e6b665612c977fc76441883eac765';
export const EDGE_DATASET_ID = 'b3f1c2d4e5a6978812ab34cd56ef7890a1b2c3d4e5f60718293a4b5c6d7e8f90';
export const SAMPLE_RUN_ID = '4f0c9a7e2b1d3c5e6f708192a3b4c5d6e7f8091a2b3c4d5e6f708192a3b4c5d6';
export const V4_DATASET_ID = 'cafef00d1234567890abcdef1234567890abcdef1234567890abcdef12345678';
export const EDGE_RUN_ID = '9a8b7c6d5e4f30211203f4e5d6c7b8a9f0e1d2c3b4a5968778695a4b3c2d1e0f';
/** The take-profit cycle's P&L. */
export const SAMPLE_PNL = '0.028260434000';
export const STOP_LOSS_PNL = '-0.041748258000';
export const SAMPLE_TOTAL_PNL = '-0.013487824000';
export const ENGINE_VERSION = 'dip-paper-v2';
/** The take-profit cycle's entry: 100000000 lamports buy 1160584892249 raw tokens from slot 1003's curve. */
export const TAKE_PROFIT_ENTRY_PRICE = '0.00000008616345143543821057475551350438';
export const TAKE_PROFIT_QUANTITY = '1160584.892249000000';
/** Pe × 1.3 and Pe × 0.85, at the price scale. */
export const TAKE_PROFIT_LEVEL = '0.00000011201248686606967374718216755569';
export const STOP_LOSS_LEVEL = '0.00000007323893372012247898854218647872';
/** The sale of those tokens into slot 1006's curve: 133175124 lamports. */
export const TAKE_PROFIT_EXIT_PRICE = '0.00000011474828329182461687631176780630';
export const TAKE_PROFIT_NET_PROCEEDS = '0.130510434000';
/** The stop-loss cycle's gap sale of 1247541616895 raw tokens into slot 2005's curve: 62280246 lamports. */
export const STOP_LOSS_EXIT_PRICE = '0.00000004992237946739523467462528718257';
/** Every entry's fees (125 bps of 0.1 SOL), transaction cost and cost basis (notional + fees + transaction cost). */
export const ENTRY_FEE = '0.001250000000';
export const TRANSACTION_COST = '0.001000000000';
export const COST_BASIS = '0.102250000000';
export const CONFIG_HASH = 'c0ffee00112233445566778899aabbccddeeff00112233445566778899aabbcc';

const CREATED_AT = '2026-10-02T09:15:30Z';
const OBSERVED_AT = '2026-10-01T00:00:00Z';

export const sampleDataset: Dataset = {
  id: SAMPLE_DATASET_ID,
  name: 'dip-sample-v3',
  trackedWallet: WALLET,
  schemaVersion: 3,
  transactionCount: 11,
  observationCount: 31,
  firstSlot: 1000,
  lastSlot: 11501,
  pairs: [PAIR, STOP_LOSS_PAIR, NO_DIP_PAIR],
  createdAt: CREATED_AT,
};

export const edgeDataset: Dataset = {
  id: EDGE_DATASET_ID,
  name: 'edge-cases',
  trackedWallet: WALLET,
  schemaVersion: 3,
  transactionCount: 1,
  observationCount: 2,
  firstSlot: 200,
  lastSlot: 201,
  pairs: [PAIR],
  createdAt: '2026-10-01T18:02:11Z',
};

function observation(
  slot: number,
  price: string,
  quality = 'LAST_TRADE',
  pair: Pair = PAIR,
): Observation {
  return {
    id: `observation-${slot}`,
    pair,
    slot,
    priceSlot: slot,
    observedTime: OBSERVED_AT,
    price,
    liquidityQuote: null,
    source: 'pumpfun-bonding-curve-trade/v1',
    sourceEventId: `market-${slot}`,
    commitment: 'CONFIRMED',
    quality,
  };
}

/** Take-profit token: dip at 1002, fill at 1003, take-profit trigger at 1005 and exit at 1006. */
export const sampleObservations: Observation[] = [
  observation(1001, '0.000000095'),
  observation(1002, '0.000000084'),
  observation(1003, '0.000000086'),
  observation(1005, '0.000000113'),
  observation(1006, '0.000000115'),
  observation(2001, '0.00000008', 'LAST_TRADE', STOP_LOSS_PAIR),
  observation(2002, '0.00000008', 'LAST_TRADE', STOP_LOSS_PAIR),
  observation(2004, '0.00000006', 'LAST_TRADE', STOP_LOSS_PAIR),
  observation(2005, '0.00000005', 'LAST_TRADE', STOP_LOSS_PAIR),
  observation(3001, '0.000000095', 'LAST_TRADE', NO_DIP_PAIR),
];

export const edgeObservations: Observation[] = [
  { ...observation(201, '0.00000000001234'), liquidityQuote: '10000' },
  { ...observation(203, '0.00000000001301', 'INVALID'), priceSlot: 199, liquidityQuote: '10000' },
];

/** `SimulationConfigBounds.LEVEL_BASIS_POINTS`, the range of the dip, take profit and stop loss levels. */
const LEVEL_BPS = { min: 1, max: 9999 };
/** `PercentMapper.percentRange`: a level's basis point range as exact percent strings. */
const LEVEL_PERCENT = { min: bpsToPercent(LEVEL_BPS.min), max: bpsToPercent(LEVEL_BPS.max) };

/** `GET /api/config/defaults`: `SimulationConfig.mvp()` and the current limits, each level with its percent twin. */
export const configDefaults: ConfigDefaults = {
  defaults: {
    strategyName: 'dip-entry',
    strategyVersion: '1',
    notional: '0.1',
    maxAgeSlots: 2,
    dipBps: 1500,
    dipPercent: '15',
    takeProfitBps: 3000,
    takeProfitPercent: '30',
    stopLossBps: 1500,
    stopLossPercent: '15',
    minMarketCapUsd: '10000',
    horizonSlots: 4500,
    latencySlots: 1,
    transactionCostSol: TRANSACTION_COST,
    quoteMint: SOL_MINT,
    dipWindowMs: null,
    maxHoldMs: null,
    hardExitStartMs: null,
    priceMeasure: 'TRADE_AVERAGE',
    followWalletSells: false,
    minSignalSol: null,
    referencePoint: 'WALLET_BUY',
  },
  limits: {
    notionalScale: 9,
    notionalPrecision: 35,
    maxAgeSlots: { min: 0, max: 1000 },
    dipBps: LEVEL_BPS,
    dipPercent: LEVEL_PERCENT,
    takeProfitBps: LEVEL_BPS,
    takeProfitPercent: LEVEL_PERCENT,
    stopLossBps: LEVEL_BPS,
    stopLossPercent: LEVEL_PERCENT,
    minMarketCapUsd: { min: 0, max: 1000000000 },
    horizonSlots: { min: 1, max: 4500 },
    latencySlots: { min: 1, max: 150 },
    transactionCostScale: 12,
    transactionCostSol: { min: '0', max: '0.1' },
    dipWindowMs: { min: 1000, max: 600000 },
    maxHoldMs: { min: 1000, max: 3600000 },
    hardExitStartMs: { min: 1000, max: 3600000 },
    priceMeasure: ['TRADE_AVERAGE', 'POST_TRADE'],
    minSignalSolScale: 9,
    minSignalSol: { min: '0.000000001', max: '1000' },
    referencePoint: ['WALLET_BUY', 'BUY_SLOT_CLOSE'],
  },
};

const mvpConfig: Config = configDefaults.defaults;

/** A 0.1 SOL entry at the defaults: 125 bps of fees and the 0.001 SOL transaction cost on top. */
function fill(
  id: string,
  dipSlot: number,
  slot: number,
  executionPrice: string,
  quantity: string,
  priceImpactBps: number,
): Fill {
  return {
    orderId: `order-${id}`,
    targetSlot: dipSlot,
    actualSlot: slot,
    observationId: `observation-${slot}`,
    executionPrice,
    quantity,
    fee: ENTRY_FEE,
    costBasis: COST_BASIS,
    feeBps: 125,
    slippageBps: 0,
    priceSource: 'pumpfun-bonding-curve-trade/v1',
    priceAssumption: 'LAST_TRADE',
    priorityFee: TRANSACTION_COST,
    priceImpactBps,
  };
}

const takeProfitFill = fill(
  'sample-tp',
  1002,
  1003,
  TAKE_PROFIT_ENTRY_PRICE,
  TAKE_PROFIT_QUANTITY,
  19,
);
/** Gross 0.133175124 less 0.00166469 in fees and the transaction cost; P&L = net - cost basis. */
const takeProfitClose: Close = {
  slot: 1006,
  observationId: 'observation-1006',
  executionPrice: TAKE_PROFIT_EXIT_PRICE,
  grossProceeds: '0.133175124000',
  fee: '0.001664690000',
  feeBps: 125,
  transactionCost: TRANSACTION_COST,
  priceImpactBps: -22,
  netProceeds: TAKE_PROFIT_NET_PROCEEDS,
  realizedPnl: SAMPLE_PNL,
  reason: 'TAKE_PROFIT',
  priceAssumption: 'NEXT_TRADE',
};
const stopLossFill = fill(
  'sample-sl',
  2001,
  2002,
  '0.00000008015764656323810068866023294541',
  '1247541.616895000000',
  20,
);
const stopLossClose: Close = {
  slot: 2005,
  observationId: 'observation-2005',
  executionPrice: STOP_LOSS_EXIT_PRICE,
  grossProceeds: '0.062280246000',
  fee: '0.000778504000',
  feeBps: 125,
  transactionCost: TRANSACTION_COST,
  priceImpactBps: -16,
  netProceeds: '0.060501742000',
  realizedPnl: STOP_LOSS_PNL,
  reason: 'STOP_LOSS',
  priceAssumption: 'NEXT_TRADE',
};

function cycle(id: string, sourceSlot: number, pair: Pair, overrides: Partial<Scenario>): Scenario {
  return {
    intentId: `intent-${id}`,
    sourceEventId: `event-${id}-buy-${sourceSlot}`,
    sourceSlot,
    entryOffset: 0,
    targetSlot: sourceSlot + 1,
    pair,
    notional: '0.100000000000',
    referencePrice: '0.0000001',
    dipPrice: '0.000000085',
    horizonEndSlot: sourceSlot + 4500,
    watch: 'NO_DIP',
    trigger: null,
    referenceObservationId: null,
    walletSell: null,
    status: 'REJECTED',
    rejectionReason: 'NO_DIP',
    fill: null,
    selectedObservation: null,
    position: null,
    exitUnavailableReason: null,
    ...overrides,
  };
}

export const sampleScenarios: Scenario[] = [
  cycle('sample-tp', 1000, PAIR, {
    targetSlot: 1002,
    watch: 'TRIGGERED',
    trigger: {
      observationId: 'observation-1002',
      slot: 1002,
      price: '0.000000084',
      marketCapUsd: '16800.000000000000',
      rate: '200',
    },
    status: 'FILLED',
    rejectionReason: null,
    fill: takeProfitFill,
    selectedObservation: sampleObservations[2] ?? null,
    position: {
      id: 'position-sample-tp',
      state: 'CLOSED',
      close: takeProfitClose,
      takeProfitPrice: TAKE_PROFIT_LEVEL,
      stopLossPrice: STOP_LOSS_LEVEL,
      exitTrigger: {
        observationId: 'observation-1005',
        slot: 1005,
        time: OBSERVED_AT,
        reason: 'TAKE_PROFIT',
      },
      exitStart: null,
    },
  }),
  cycle('sample-sl', 2000, STOP_LOSS_PAIR, {
    targetSlot: 2001,
    watch: 'TRIGGERED',
    trigger: {
      observationId: 'observation-2001',
      slot: 2001,
      price: '0.00000008',
      marketCapUsd: '16000.000000000000',
      rate: '200',
    },
    status: 'FILLED',
    rejectionReason: null,
    fill: stopLossFill,
    selectedObservation: sampleObservations[6] ?? null,
    position: {
      id: 'position-sample-sl',
      state: 'CLOSED',
      close: stopLossClose,
      takeProfitPrice: '0.00000010420494053220953089525830282903',
      stopLossPrice: '0.00000006813399957875238558536119800360',
      exitTrigger: {
        observationId: 'observation-2004',
        slot: 2004,
        time: OBSERVED_AT,
        reason: 'STOP_LOSS',
      },
      exitStart: null,
    },
  }),
  cycle('sample-nodip', 3000, NO_DIP_PAIR, {}),
];

/**
 * A timed cycle (agreed clocks) closed by its time exit against the standing curve: the take-profit cycle's entry, with
 * the exit start 3 minutes after the fill and the sale priced from the last trade before it.
 */
export const timeExitScenario: Scenario = {
  ...(sampleScenarios[0] as Scenario),
  intentId: 'intent-sample-time',
  position: {
    id: 'position-sample-time',
    state: 'CLOSED',
    close: {
      ...takeProfitClose,
      reason: 'TIME_EXIT',
      observationId: 'observation-1004',
      priceAssumption: 'STANDING_CURVE',
    },
    takeProfitPrice: TAKE_PROFIT_LEVEL,
    stopLossPrice: STOP_LOSS_LEVEL,
    exitTrigger: {
      observationId: 'observation-1004',
      slot: 1007,
      time: '2026-10-01T00:03:00Z',
      reason: 'TIME_EXIT',
    },
    exitStart: '2026-10-01T00:03:00Z',
  },
};

/** A take profit whose next trade came more than 60 s after its trigger, sold against the standing curve. */
export const standingTakeProfitScenario: Scenario = {
  ...(sampleScenarios[0] as Scenario),
  intentId: 'intent-sample-standing-tp',
  position: {
    ...((sampleScenarios[0] as Scenario).position as NonNullable<Scenario['position']>),
    id: 'position-sample-standing-tp',
    close: {
      ...takeProfitClose,
      observationId: 'observation-1005',
      priceAssumption: 'STANDING_CURVE',
    },
  },
};

export const sampleRun: RunSummary = {
  id: SAMPLE_RUN_ID,
  datasetId: SAMPLE_DATASET_ID,
  engineVersion: ENGINE_VERSION,
  configurationHash: CONFIG_HASH,
  resultChecksum: 'aa11bb22cc33dd44ee55ff6600778899aabbccddeeff00112233445566778899',
  quoteMint: SOL_MINT,
  scenarioCount: 3,
  filledCount: 2,
  rejectedCount: 1,
  openCount: 0,
  closedCount: 2,
  realizedPnl: SAMPLE_TOTAL_PNL,
  createdAt: '2026-10-02T09:20:00Z',
  status: 'LOSS',
  datasetName: 'dip-sample-v3',
  mints: [BASE_MINT, STOP_LOSS_MINT, NO_DIP_MINT],
  anchorBlockTime: null,
  variations: [],
  outcomes: [
    { code: 'STOP_LOSS', stage: 'SOLD', count: 1 },
    { code: 'TAKE_PROFIT', stage: 'SOLD', count: 1 },
    { code: 'NO_DIP', stage: 'NOT_BOUGHT', count: 1 },
  ],
};

/** Fields a backend from before server-side run search leaves out of a run summary (and `variations`, newer still). */
const PHASE1_RUN_FIELDS = [
  'status',
  'datasetName',
  'mints',
  'anchorBlockTime',
  'variations',
  'outcomes',
] as const;

/** A run as an old backend sends it, without the Phase 1 fields: for tests of the console against it. */
export function oldShapeRun(run: RunSummary): Omit<RunSummary, (typeof PHASE1_RUN_FIELDS)[number]> {
  const old: Partial<RunSummary> = { ...run };
  for (const key of PHASE1_RUN_FIELDS) delete old[key];
  return old as Omit<RunSummary, (typeof PHASE1_RUN_FIELDS)[number]>;
}

export const sampleRunDetail: RunDetail = {
  run: sampleRun,
  config: mvpConfig,
  scenarios: sampleScenarios,
};

const edgeFill: Fill = {
  ...fill('edge-1', 200, 201, '0.0000000000124017', '8063409210.959469', 1),
};

export const edgeScenarios: Scenario[] = [
  cycle('edge-1', 199, PAIR, {
    sourceEventId: 'event-edge-buy-200',
    targetSlot: 200,
    referencePrice: '0.0000000000145',
    dipPrice: '0.000000000012325',
    watch: 'TRIGGERED',
    trigger: {
      observationId: 'observation-200',
      slot: 200,
      price: '0.00000000001234',
      marketCapUsd: '12340.000000000000',
      rate: '1000000',
    },
    status: 'FILLED',
    rejectionReason: null,
    fill: edgeFill,
    selectedObservation: edgeObservations[0] ?? null,
    position: {
      id: 'position-edge-1',
      state: 'OPEN',
      close: null,
      takeProfitPrice: '0.00000000001612221',
      stopLossPrice: '0.000000000010541445',
      exitTrigger: null,
      exitStart: null,
    },
    exitUnavailableReason: 'HORIZON_REACHED',
  }),
  cycle(
    'edge-2',
    199,
    { base: STOP_LOSS_MINT, quote: SOL_MINT },
    {
      sourceEventId: 'event-edge-buy-200',
      watch: 'DIP_BELOW_MIN_MARKET_CAP',
      rejectionReason: 'DIP_BELOW_MIN_MARKET_CAP',
    },
  ),
  cycle(
    'edge-3',
    199,
    { base: NO_DIP_MINT, quote: SOL_MINT },
    {
      sourceEventId: 'event-edge-buy-200',
      watch: 'MIGRATED_BEFORE_ENTRY',
      rejectionReason: 'MIGRATED_BEFORE_ENTRY',
    },
  ),
];

export const edgeRun: RunSummary = {
  id: EDGE_RUN_ID,
  datasetId: EDGE_DATASET_ID,
  engineVersion: ENGINE_VERSION,
  configurationHash: CONFIG_HASH,
  resultChecksum: '0011223344556677889900aabbccddeeff00112233445566778899aabbccddee',
  quoteMint: SOL_MINT,
  scenarioCount: 3,
  filledCount: 1,
  rejectedCount: 2,
  openCount: 1,
  closedCount: 0,
  realizedPnl: '0.000000000000',
  createdAt: '2026-10-01T18:05:00Z',
  status: 'OPEN',
  datasetName: 'edge-cases',
  mints: [BASE_MINT],
  anchorBlockTime: null,
  variations: [],
  outcomes: [
    { code: 'HORIZON_REACHED', stage: 'HELD', count: 1 },
    { code: 'DIP_BELOW_MIN_MARKET_CAP', stage: 'NOT_BOUGHT', count: 1 },
    { code: 'MIGRATED_BEFORE_ENTRY', stage: 'NOT_BOUGHT', count: 1 },
  ],
};

export const edgeRunDetail: RunDetail = {
  run: edgeRun,
  config: mvpConfig,
  scenarios: edgeScenarios,
};

function event(
  slot: number,
  index: number,
  side: 'BUY' | 'SELL' | null,
  ignoredReason: string | null,
  overrides: Partial<RunEvent> = {},
): RunEvent {
  const buy = side !== 'SELL';
  return {
    eventId: `event-sample-${slot}-${index}`,
    signature: SIGNATURE,
    instructionIndex: index,
    slot,
    blockTime: OBSERVED_AT,
    wallet: WALLET,
    pair: PAIR,
    baseDelta: buy ? '1000000000000' : '-1000000000000',
    quoteDelta: buy ? '-100000000' : '110000000',
    baseDecimals: 6,
    quoteDecimals: 9,
    successful: true,
    supportedRoute: true,
    signer: true,
    source: 'curated-fixture',
    commitment: 'CONFIRMED',
    outcome: ignoredReason ? 'IGNORED' : 'ACCEPTED',
    side: ignoredReason ? null : side,
    ignoredReason,
    ...overrides,
  };
}

export const sampleEvents: RunEvent[] = [
  { ...event(1000, 0, 'BUY', null), eventId: 'event-sample-tp-buy-1000' },
  event(1004, 0, null, 'LATER_BUY_SAME_MINT'),
  { ...event(2000, 0, 'BUY', null, { pair: STOP_LOSS_PAIR }), eventId: 'event-sample-sl-buy-2000' },
  { ...event(3000, 0, 'BUY', null, { pair: NO_DIP_PAIR }), eventId: 'event-sample-nodip-buy-3000' },
  event(3100, 1, null, 'FAILED', { successful: false }),
];

export const edgeEvents: RunEvent[] = [
  { ...event(199, 0, 'BUY', null), eventId: 'event-edge-buy-200' },
];

function ordersOf(scenarios: Scenario[]): RunOrder[] {
  return scenarios.map((s) => ({
    orderId: s.fill?.orderId ?? `order-${s.intentId}`,
    intentId: s.intentId,
    entryOffset: s.entryOffset,
    targetSlot: s.targetSlot,
    status: s.status,
    rejectionReason: s.rejectionReason,
    fill: s.fill,
  }));
}

function positionsOf(scenarios: Scenario[]): RunPosition[] {
  return scenarios.flatMap((s) =>
    s.position && s.fill
      ? [
          {
            id: s.position.id,
            intentId: s.intentId,
            pair: s.pair,
            entryOffset: s.entryOffset,
            state: s.position.state,
            fill: s.fill,
            close: s.position.close,
            exitUnavailableReason: s.exitUnavailableReason,
            takeProfitPrice: s.position.takeProfitPrice,
            stopLossPrice: s.position.stopLossPrice,
            exitTrigger: s.position.exitTrigger,
            exitStart: s.position.exitStart,
          },
        ]
      : [],
  );
}

export interface MockRunRecords {
  detail: RunDetail;
  events: RunEvent[];
  observations: Observation[];
  orders: RunOrder[];
  positions: RunPosition[];
}

export const runRecords: Record<string, MockRunRecords> = {
  [SAMPLE_RUN_ID]: {
    detail: sampleRunDetail,
    events: sampleEvents,
    observations: sampleObservations,
    orders: ordersOf(sampleScenarios),
    positions: positionsOf(sampleScenarios),
  },
  [EDGE_RUN_ID]: {
    detail: edgeRunDetail,
    events: edgeEvents,
    observations: edgeObservations,
    orders: ordersOf(edgeScenarios),
    positions: positionsOf(edgeScenarios),
  },
};

export const datasetObservations: Record<string, Observation[]> = {
  [SAMPLE_DATASET_ID]: sampleObservations,
  [EDGE_DATASET_ID]: edgeObservations,
};

/**
 * A run over a recorded Pump.fun capture: real public signatures and mint, so market links apply. Its one cycle reuses the
 * sample's take-profit economics; only identities differ. It is served by id but not listed, so list and dashboard counts
 * stay unchanged.
 */
export const REAL_RUN_ID = '0bad5eed1234567890abcdef1234567890abcdef1234567890abcdef12345678';
export const REAL_BUY_SIGNATURE =
  '35Vnpu9DSwADxy77FBQV8seGitMXuQRPB575AKXv1Jhh3NQSuZRKtuppUkiyLkYszxxi9HaKcmNN7fywqJ9R3mNA';
export const REAL_MINT = '5bYUihkPWGph9BLyG4uUbNV634UTwjf3Ly5JEsnokbDs';
/** The dip trade, then the entry fill. */
export const REAL_FILL_SIGNATURES = [
  '2YHkUxxjxax3y2f8efvMgzboRQ6XDMQpqck7pNpBbEawhFhgAzB32Lh7eRX7RhfkvgjARf2kHgQJWz7rZPDnhvxM',
  '3dGw1o8DFaMd1SMLz7PA9uWm54m9ByaKNLAH35m26owRWiDDWQKAdE1siqiLtUXnW3Dj4AsGrU1cKR8UjH21qYM6',
];
/** The take-profit trigger, then the exit fill. */
export const REAL_EXIT_SIGNATURES = [
  '42ZQzji2uBf1KsTGsgb98XtNFzmCyGxLekWZcWMjQzvmBR15BUJ3BRbm7v3W5mpG4FoxjG2wPqdFmgj18Tow5tr4',
  '3j8c4wYcaRvusJSzUuzmXbb8ox7TcVpceqD7UHu8ntarADjA5u19S1kmw7akD5MRXvNy4xsNBSnDcqiBFRuUDZZu',
];
export const USDT_PNL = '5.652086800000';
export const USDT_TOTAL_PNL = '5.652086800000';
/** The take-profit cycle at 200 USDT per SOL: amounts at scale 12, prices at the price scale. */
export const USDT_COST_BASIS = '20.450000000000';
export const USDT_TRANSACTION_COST = '0.200000000000';
export const USDT_ENTRY_PRICE = '0.00001723269028708764211495110270087600';
export const USDT_NET_PROCEEDS = '26.102086800000';
const REAL_PAIR: Pair = { base: REAL_MINT, quote: SOL_MINT };
const REAL_SOURCE_EVENT = `${REAL_BUY_SIGNATURE}:1`;
const MINUTE = '2026-10-01T00:00:00Z';

function tradeId(signature: string): string {
  return `pumpfun-bonding-curve-trade/v1:${signature}:1:7:${REAL_MINT}`;
}

const REAL_TRADES = [...REAL_FILL_SIGNATURES, ...REAL_EXIT_SIGNATURES];
const realObservations: Observation[] = REAL_TRADES.map((signature, index) => ({
  ...(sampleObservations[index + 1] as Observation),
  id: tradeId(signature),
  pair: REAL_PAIR,
  sourceEventId: `${signature}:1:7`,
  trade: {
    trader: index % 2 === 0 ? WALLET : WATCHED_WALLET,
    side: index < 2 ? 'BUY' : 'SELL',
    solLamports: '1000000000',
    tokenRaw: '123456789012345',
  },
}));

const sampleTakeProfit = sampleScenarios[0] as Scenario;
const realScenarios: Scenario[] = [
  {
    ...sampleTakeProfit,
    intentId: 'intent-real',
    sourceEventId: REAL_SOURCE_EVENT,
    pair: REAL_PAIR,
    trigger: { ...sampleTakeProfit.trigger!, observationId: tradeId(REAL_FILL_SIGNATURES[0]!) },
    fill: { ...(sampleTakeProfit.fill as Fill), observationId: tradeId(REAL_FILL_SIGNATURES[1]!) },
    selectedObservation: realObservations[1] ?? null,
    position: {
      ...(sampleTakeProfit.position as NonNullable<Scenario['position']>),
      exitTrigger: {
        observationId: tradeId(REAL_EXIT_SIGNATURES[0]!),
        slot: 1005,
        time: OBSERVED_AT,
        reason: 'TAKE_PROFIT',
      },
      close: { ...takeProfitClose, observationId: tradeId(REAL_EXIT_SIGNATURES[1]!) },
    },
  },
];

export const realRunDetail: RunDetail = {
  run: {
    ...sampleRun,
    id: REAL_RUN_ID,
    datasetId: '37c664414b32697c7718ea082d49b7613bcc69ad1d862edc8ba35120636fa4a4',
    scenarioCount: 1,
    filledCount: 1,
    rejectedCount: 0,
    closedCount: 1,
    realizedPnl: SAMPLE_PNL,
    status: 'PROFIT',
    datasetName: null,
    mints: [REAL_MINT],
    anchorBlockTime: null,
  },
  config: mvpConfig,
  scenarios: realScenarios,
};

/**
 * A run of the agreed strategy (post-trade prices, Decu's sells followed) on a schema-4 capture: a take profit, an exit
 * because Decu sold after we decided to buy but before our buy landed (so the trigger is dated at our fill, slot 2003,
 * while his sell is at slot 2002), a cycle Decu sold before the dip, and one whose market lacks Decu's buy.
 */
export const WALLET_SELL_RUN_ID =
  '5e11dec05e11dec05e11dec05e11dec05e11dec05e11dec05e11dec05e11dec0';
export const REFERENCE_UNAVAILABLE_MINT = '11111111111111111111111111111116';
/** Decu's buys of the take-profit, sold-while-holding and sold-before-dip tokens, then his two sells. */
export const WALLET_SELL_SIGNATURES = [
  '2kRoaxuB1wKqseT2zFJpQFixtYEXP3FMqcqXwtEcj6pHTsXfDxW7G97A4yu7NT16skS3tXdt8fVtx8GgRXpyuDo1',
  'aJU1zSpRbhXCRMd7RFoGZV7oaYvFyzbsDDGDsqiEVQA3TEdnLWdm8n31ktEe9Vhve8PKc5ZuAz69YhoLAQ6yvWx',
  'i2AsxWzNrpbpreKRbvrbmqA8WLpa4X4FkfQ24uZy73oSpDq4EKk8yVK6sa1mBnK5hVJYa4DE1qMF2SqWfB8qdFt',
  '2JH6QsrW3QZqF15u2NeLoQzm5K9MLy9sncKBckFwhwFBXGfRAujUNNjCSdnZDZhqtStsWe3BNSmTab1BrEnFsuRp',
  '5PxdW6c8RDHmYLSg6r5tD86nMf8Gkxc32SErm36eAzJXgGRq4Lvs4cDKTwQpnwF3Tw7VTHZWmmJsCcU8vHV8Fzjg',
] as const;
/** The P0 placeholder of the REFERENCE_UNAVAILABLE cycle: Decu's average, never shown as the reference. */
export const REFERENCE_PLACEHOLDER = '0.00000007940000000000000000000000000000';

function recordedTradeId(signature: string, mint: string): string {
  return `pumpfun-bonding-curve-trade/v1:${signature}:0:-:${mint}`;
}
/** One minute per slot from slot 1000, as `withRunSetup` dates the cycle stages. */
function slotTime(slot: number): string {
  return new Date(Date.parse(OBSERVED_AT) + (slot - 1000) * 60_000).toISOString();
}

const [tpBuy, soldBuy, beforeDipBuy, holdingSell, beforeDipSell] = WALLET_SELL_SIGNATURES;
export const HOLDING_SELL_ID = recordedTradeId(holdingSell, STOP_LOSS_MINT);
export const BEFORE_DIP_SELL_ID = recordedTradeId(beforeDipSell, NO_DIP_MINT);
export const HOLDING_SELL_TIME = slotTime(2002);
const REFERENCE_UNAVAILABLE_PAIR: Pair = { base: REFERENCE_UNAVAILABLE_MINT, quote: SOL_MINT };
const DECU_SELL: ObservationTrade = {
  trader: WALLET,
  side: 'SELL',
  solLamports: '50000000',
  tokenRaw: '600000000000',
};

const walletSellObservations: Observation[] = [
  ...sampleObservations
    .filter((o) => o.pair.base === BASE_MINT)
    .map((o) => ({ ...o, observedTime: slotTime(o.slot) })),
  ...[2001, 2003, 2004].map((slot) => ({
    ...observation(slot, '0.00000008', 'LAST_TRADE', STOP_LOSS_PAIR),
    observedTime: slotTime(slot),
  })),
  {
    ...observation(2002, '0.000000079', 'LAST_TRADE', STOP_LOSS_PAIR),
    id: HOLDING_SELL_ID,
    observedTime: HOLDING_SELL_TIME,
    trade: DECU_SELL,
  },
  ...[3001, 3008].map((slot) => ({
    ...observation(slot, '0.000000095', 'LAST_TRADE', NO_DIP_PAIR),
    observedTime: slotTime(slot),
  })),
  {
    ...observation(3005, '0.000000093', 'LAST_TRADE', NO_DIP_PAIR),
    id: BEFORE_DIP_SELL_ID,
    observedTime: slotTime(3005),
    trade: DECU_SELL,
  },
];

export const WALLET_SOLD_PNL = '-0.002248500000';
const walletSellScenarios: Scenario[] = [
  {
    ...sampleTakeProfit,
    intentId: 'intent-sell-tp',
    referenceObservationId: recordedTradeId(tpBuy, BASE_MINT),
  },
  cycle('sell-holding', 2000, STOP_LOSS_PAIR, {
    targetSlot: 2001,
    watch: 'TRIGGERED',
    trigger: {
      observationId: 'observation-2001',
      slot: 2001,
      price: '0.00000008',
      marketCapUsd: '16000.000000000000',
      rate: '200',
    },
    referenceObservationId: recordedTradeId(soldBuy, STOP_LOSS_MINT),
    status: 'FILLED',
    rejectionReason: null,
    fill: fill(
      'sell-holding',
      2001,
      2003,
      '0.00000008015764656323810068866023294541',
      '1247541.616895000000',
      20,
    ),
    selectedObservation: walletSellObservations.find((o) => o.slot === 2003) ?? null,
    position: {
      id: 'position-sell-holding',
      state: 'CLOSED',
      close: {
        slot: 2004,
        observationId: 'observation-2004',
        executionPrice: '0.00000008198000000000000000000000000000',
        grossProceeds: '0.102280000000',
        fee: '0.001278500000',
        feeBps: 125,
        transactionCost: TRANSACTION_COST,
        priceImpactBps: -18,
        netProceeds: '0.100001500000',
        realizedPnl: WALLET_SOLD_PNL,
        reason: 'WALLET_SOLD',
        priceAssumption: 'NEXT_TRADE',
      },
      takeProfitPrice: '0.00000012424435217301905606742336106539',
      stopLossPrice: '0.00000004809458793794286041319613976725',
      // Decu sold at slot 2002, before our buy landed at 2003: the trigger is dated at the fill.
      exitTrigger: {
        observationId: HOLDING_SELL_ID,
        slot: 2003,
        time: slotTime(2003),
        reason: 'WALLET_SOLD',
      },
      exitStart: slotTime(2006),
    },
  }),
  cycle('sell-before-dip', 3000, NO_DIP_PAIR, {
    targetSlot: 3001,
    watch: 'WALLET_SOLD',
    rejectionReason: 'WALLET_SOLD',
    referenceObservationId: recordedTradeId(beforeDipBuy, NO_DIP_MINT),
    walletSell: { eventId: BEFORE_DIP_SELL_ID, slot: 3005 },
  }),
  cycle('reference-unavailable', 4000, REFERENCE_UNAVAILABLE_PAIR, {
    watch: 'REFERENCE_UNAVAILABLE',
    rejectionReason: 'REFERENCE_UNAVAILABLE',
    referencePrice: REFERENCE_PLACEHOLDER,
    dipPrice: '0.00000006352000000000000000000000000000',
  }),
];
export const [, walletSoldScenario, soldBeforeDipScenario, referenceUnavailableScenario] =
  walletSellScenarios as [Scenario, Scenario, Scenario, Scenario];

export const walletSellRunDetail: RunDetail = {
  run: {
    ...sampleRun,
    id: WALLET_SELL_RUN_ID,
    datasetId: V4_DATASET_ID,
    engineVersion: 'dip-paper-v5',
    scenarioCount: 4,
    filledCount: 2,
    rejectedCount: 2,
    closedCount: 2,
    realizedPnl: '0.026011934000',
    status: 'PROFIT',
    datasetName: 'chart-capture-v4',
  },
  config: {
    ...mvpConfig,
    dipBps: 2000,
    dipPercent: '20',
    takeProfitBps: 5500,
    takeProfitPercent: '55',
    stopLossBps: 4000,
    stopLossPercent: '40',
    dipWindowMs: 30000,
    maxHoldMs: 180000,
    hardExitStartMs: 240000,
    priceMeasure: 'POST_TRADE',
    followWalletSells: true,
  },
  scenarios: walletSellScenarios,
  millisPerSlot: 400,
};

/** The agreed strategy's run above again, with P0 read at the end of Decu's slot (engine dip-paper-v7). */
export const SLOT_CLOSE_RUN_ID = '51071c105e51071c105e51071c105e51071c105e51071c105e51071c105e5107';
export const slotCloseRunDetail: RunDetail = {
  ...walletSellRunDetail,
  run: { ...walletSellRunDetail.run, id: SLOT_CLOSE_RUN_ID, engineVersion: 'dip-paper-v7' },
  config: { ...walletSellRunDetail.config, referencePoint: 'BUY_SLOT_CLOSE' },
};

const walletSellRecords: Omit<MockRunRecords, 'detail'> = {
  events: walletSellScenarios.map((s) => ({
    ...event(s.sourceSlot, 0, 'BUY', null, { pair: s.pair }),
    eventId: s.sourceEventId,
  })),
  observations: walletSellObservations,
  orders: ordersOf(walletSellScenarios),
  positions: positionsOf(walletSellScenarios),
};

/** Not listed by `/api/runs`; served only by id. */
export const recordedRunRecords: Record<string, MockRunRecords> = {
  [WALLET_SELL_RUN_ID]: { detail: walletSellRunDetail, ...walletSellRecords },
  [SLOT_CLOSE_RUN_ID]: { detail: slotCloseRunDetail, ...walletSellRecords },
  [REAL_RUN_ID]: {
    detail: realRunDetail,
    events: [
      {
        ...event(1000, 1, 'BUY', null),
        eventId: REAL_SOURCE_EVENT,
        signature: REAL_BUY_SIGNATURE,
        pair: REAL_PAIR,
        source: 'pumpfun-bonding-curve-buy/v1',
      },
    ],
    observations: realObservations,
    orders: ordersOf(realScenarios),
    positions: positionsOf(realScenarios),
  },
};

/** The real trades' prices at 200 USDT per SOL, at the price scale. */
const REAL_PRICES_USDT = ['0.0000168', '0.0000172', '0.0000226', '0.000023'].map((price) =>
  price.padEnd(40, '0'),
);

/** The real run at a rate of 200 USDT per SOL; every other run is reported as not configured. */
export const realRunUsdt: RunUsdtView = {
  runId: REAL_RUN_ID,
  rateSource: 'binance:SOLUSDT:1m:open',
  unavailableReason: null,
  observations: realObservations.map((o, index) => ({
    id: o.id,
    minute: MINUTE,
    rate: '200',
    priceUsdt: REAL_PRICES_USDT[index] ?? null,
    unavailableReason: null,
  })),
  scenarios: realScenarios.map((s) => ({
    intentId: s.intentId,
    fill: {
      minute: MINUTE,
      rate: '200',
      executionPriceUsdt: USDT_ENTRY_PRICE,
      costBasisUsdt: USDT_COST_BASIS,
      feeUsdt: '0.250000000000',
      priorityFeeUsdt: USDT_TRANSACTION_COST,
      unavailableReason: null,
    },
    close: {
      minute: MINUTE,
      rate: '200',
      executionPriceUsdt: '0.00002294965665836492337526235356126000',
      grossProceedsUsdt: '26.635024800000',
      feeUsdt: '0.332938000000',
      transactionCostUsdt: USDT_TRANSACTION_COST,
      netProceedsUsdt: USDT_NET_PROCEEDS,
      realizedPnlUsdt: USDT_PNL,
      unavailableReason: null,
    },
  })),
  realizedPnlUsdt: USDT_TOTAL_PNL,
  realizedPnlUnavailableReason: null,
};

export const v4Dataset: Dataset = {
  ...edgeDataset,
  id: V4_DATASET_ID,
  name: 'chart-capture-v4',
  schemaVersion: 4,
  observationCount: 6,
};

const CHART_TIMES = [0, 1, 3, 60, 61, 62].map((second) =>
  new Date(Date.parse(MINUTE) + second * 1000).toISOString(),
);
const CHART_PRICES = [
  '0.0000001',
  '0.00000008',
  '0.00000012',
  '0.00000011',
  '0.00000009',
  '0.00000013',
];
const CHART_MCAPS = ['20000', '16000', '24000', '22000', '18000', '26000'];

/** Static decimal strings remain exact; the deliberate empty seconds exercise real chart gaps. */
export const v4Chart: ChartResponse = {
  millisPerSlot: null,
  coverage: [{ fromSlot: 1000, throughSlot: 1005 }],
  ticks: {
    included: true,
    total: CHART_TIMES.length,
    items: CHART_TIMES.map((time, index) => ({
      observationId: `v4-observation-${index}`,
      slot: 1000 + index,
      indexInSlot: 0,
      slotOrderProven: true,
      time,
      estimatedTime: time,
      price: CHART_PRICES[index]!,
      mcap: CHART_MCAPS[index]!,
      curvePrice: CHART_PRICES[index]!,
      curveMcap: CHART_MCAPS[index]!,
      side: index % 2 === 0 ? 'BUY' : 'SELL',
      trader: index % 2 === 0 ? WALLET : WATCHED_WALLET,
      isTrackedWallet: index % 2 === 0,
      solLamports: '1234567890',
      tokenRaw: '123456789012345',
    })),
  },
  bucketSeconds: 1,
  range: { from: CHART_TIMES[0]!, to: CHART_TIMES.at(-1)! },
  trackedWallet: WALLET,
  valuationBasis: {
    label: 'Fully diluted Mcap (USDT)',
    supply: '1000000000',
    supplySource: 'pumpfun-standard-supply',
    quoteCurrency: 'USDT',
    rateSource: 'recorded:SOLUSDT:1m:open',
    rateGranularity: '1m',
    available: true,
    unavailableReason: null,
  },
  candles: CHART_TIMES.map((bucketStart, index) => ({
    bucketStart,
    observationCount: 1,
    price: {
      open: CHART_PRICES[index]!,
      high: CHART_PRICES[index]!,
      low: CHART_PRICES[index]!,
      close: CHART_PRICES[index]!,
    },
    mcap: {
      open: CHART_MCAPS[index]!,
      high: CHART_MCAPS[index]!,
      low: CHART_MCAPS[index]!,
      close: CHART_MCAPS[index]!,
    },
    mcapMissingPoints: 0,
    mcapUnsupportedPoints: 0,
  })),
  markers: {
    available: true,
    unavailableReason: null,
    mode: 'ITEMS',
    total: CHART_TIMES.length,
    nextCursor: null,
    clusters: [],
    items: CHART_TIMES.map((time, index) => ({
      kind: 'OBSERVED',
      observationId: `v4-observation-${index}`,
      trader: index % 2 === 0 ? WALLET : WATCHED_WALLET,
      isTrackedWallet: index % 2 === 0,
      side: index % 2 === 0 ? 'BUY' : 'SELL',
      solLamports: '1234567890',
      tokenRaw: '123456789012345',
      price: CHART_PRICES[index]!,
      mcap: CHART_MCAPS[index]!,
      slot: 1000 + index,
      time,
      estimatedTime: time,
      signature: index === 0 ? null : SIGNATURE,
      source: 'pumpfun-bonding-curve-trade/v1',
    })),
  },
  paperFills: [
    {
      kind: 'PAPER',
      phase: 'ENTRY',
      side: 'BUY',
      intentId: 'chart-paper-entry',
      slot: 1001,
      time: CHART_TIMES[1]!,
      estimatedTime: CHART_TIMES[1]!,
      price: TAKE_PROFIT_ENTRY_PRICE,
      mcap: CHART_MCAPS[1]!,
      quantity: TAKE_PROFIT_QUANTITY,
      reason: null,
    },
    {
      kind: 'PAPER',
      phase: 'EXIT',
      side: 'SELL',
      intentId: 'chart-paper-entry',
      slot: 1002,
      time: CHART_TIMES[2]!,
      estimatedTime: CHART_TIMES[2]!,
      price: TAKE_PROFIT_EXIT_PRICE,
      mcap: CHART_MCAPS[2]!,
      quantity: TAKE_PROFIT_QUANTITY,
      reason: 'TAKE_PROFIT',
    },
  ],
};

export const v3Chart: ChartResponse = {
  ...v4Chart,
  markers: {
    available: false,
    unavailableReason: 'NOT_RECORDED_BEFORE_SCHEMA_V4',
    mode: 'ITEMS',
    total: 0,
    items: [],
    nextCursor: null,
    clusters: [],
  },
};

/** Sanitized reference values from the handoff's missing first-slot example. */
export const firstSlotGapChart: ChartResponse = {
  ...v4Chart,
  millisPerSlot: 216.2,
  coverage: [{ fromSlot: 459490744, throughSlot: 459495064 }],
  range: { from: '2026-10-21T04:10:18Z', to: '2026-10-21T04:10:23Z' },
  markers: {
    ...v4Chart.markers,
    total: 1,
    items: [
      {
        ...v4Chart.markers.items[0]!,
        observationId: 'reference-first-buy',
        slot: 459490743,
        time: '2026-10-21T04:10:18Z',
        estimatedTime: '2026-10-21T04:10:18.284Z',
        price: '0.000000088971',
        mcap: '9429',
        solLamports: '1955555555',
        tokenRaw: '21979703232124',
      },
    ],
  },
  ticks: {
    included: true,
    total: 1,
    items: [
      {
        ...v4Chart.ticks.items[0]!,
        observationId: 'reference-first-tick',
        slot: 459490744,
        time: '2026-10-21T04:10:18Z',
        estimatedTime: '2026-10-21T04:10:18.500Z',
        price: '0.000000124505',
        mcap: '13195',
        curvePrice: '0.000000125',
        curveMcap: '13247.5',
      },
    ],
  },
  candles: [],
  paperFills: [],
};

/** A six-minute run window for checking range controls and every scenario instant. */
export const expandedRunChart: ChartResponse = (() => {
  const seconds = [0, 120, 180, 240, 300, 360];
  const timeAt = (index: number) =>
    new Date(Date.parse(MINUTE) + (seconds[index] ?? 0) * 1000).toISOString();
  return {
    ...v4Chart,
    range: { from: timeAt(0), to: timeAt(5) },
    ticks: {
      ...v4Chart.ticks,
      items: v4Chart.ticks.items.map((item, index) => ({
        ...item,
        time: timeAt(index),
        estimatedTime: timeAt(index),
      })),
    },
    candles: v4Chart.candles.map((candle, index) => ({ ...candle, bucketStart: timeAt(index) })),
    markers: {
      ...v4Chart.markers,
      items: v4Chart.markers.items.map((item, index) => ({
        ...item,
        time: timeAt(index),
        estimatedTime: timeAt(index),
      })),
    },
    paperFills: v4Chart.paperFills.map((fill) => ({
      ...fill,
      time: fill.phase === 'ENTRY' ? timeAt(2) : timeAt(5),
      estimatedTime: fill.phase === 'ENTRY' ? timeAt(2) : timeAt(5),
    })),
  };
})();

export const v4Observations: Observation[] = v4Chart.markers.items.map((item) => ({
  id: item.observationId,
  pair: PAIR,
  slot: item.slot,
  priceSlot: item.slot,
  observedTime: item.time,
  price: item.price,
  liquidityQuote: null,
  source: item.source,
  sourceEventId: item.signature ?? `v4-event-${item.slot}`,
  commitment: 'CONFIRMED',
  quality: 'LAST_TRADE',
  trade: {
    trader: item.trader,
    side: item.side,
    solLamports: item.solLamports,
    tokenRaw: item.tokenRaw,
  },
}));

export const clusteredChart: ChartResponse = {
  ...v4Chart,
  markers: {
    ...v4Chart.markers,
    mode: 'CLUSTERED',
    items: v4Chart.markers.items.filter((item) => item.isTrackedWallet),
    clusters: v4Chart.markers.items
      .filter((item) => !item.isTrackedWallet)
      .map((item) => ({
        bucketStart: item.time,
        count: 1,
        buyCount: item.side === 'BUY' ? 1 : 0,
        sellCount: item.side === 'SELL' ? 1 : 0,
        firstSlot: item.slot,
        lastSlot: item.slot,
        firstTime: item.time,
        lastTime: item.time,
      })),
  },
};

export const rateGapChart: ChartResponse = {
  ...v4Chart,
  ticks: {
    ...v4Chart.ticks,
    items: v4Chart.ticks.items.map((item, index) =>
      index === 1 || index === 2 ? { ...item, mcap: null, curveMcap: null } : item,
    ),
  },
  candles: v4Chart.candles.map((candle, index) =>
    index === 1
      ? { ...candle, mcap: null, mcapMissingPoints: 1 }
      : index === 2
        ? { ...candle, mcap: null, mcapUnsupportedPoints: 1 }
        : candle,
  ),
  markers: {
    ...v4Chart.markers,
    items: v4Chart.markers.items.map((item, index) =>
      index === 1 || index === 2 ? { ...item, mcap: null } : item,
    ),
  },
};

export const unavailableChart: ChartResponse = {
  ...v4Chart,
  ticks: {
    ...v4Chart.ticks,
    items: v4Chart.ticks.items.map((item) => ({ ...item, mcap: null, curveMcap: null })),
  },
  valuationBasis: {
    ...v4Chart.valuationBasis,
    available: false,
    unavailableReason: 'RATES_UNAVAILABLE',
    rateSource: null,
  },
  candles: v4Chart.candles.map((candle) => ({
    ...candle,
    mcap: null,
    mcapMissingPoints: candle.observationCount,
  })),
  markers: {
    ...v4Chart.markers,
    items: v4Chart.markers.items.map((item) => ({ ...item, mcap: null })),
  },
  paperFills: v4Chart.paperFills.map((fill) => ({ ...fill, mcap: null })),
};

export const solUsdtPrice: SolUsdtPrice = {
  rate: '212.34000000',
  asOf: '2026-10-05T12:00:00Z',
  source: 'binance:SOLUSDT:ticker',
  unavailableReason: null,
};

export const runForDataset: Record<string, string> = {
  [SAMPLE_DATASET_ID]: SAMPLE_RUN_ID,
  [EDGE_DATASET_ID]: EDGE_RUN_ID,
};

export const REJECTION_REASONS = [
  'NO_DIP',
  'DIP_BELOW_MIN_MARKET_CAP',
  'MIGRATED_BEFORE_ENTRY',
  'UNSUPPORTED_SUPPLY',
  'NO_FILL_AFTER_TRIGGER',
  'EXCEEDS_CURVE',
  'INVALID_QUALITY',
  'ZERO_QUANTITY',
];

export function dashboardFixture(now: Date = new Date()): Dashboard {
  return {
    generatedAt: now.toISOString(),
    health: { status: 'UP', database: 'UP' },
    runs: {
      total: 2,
      last24h: 2,
      recent: [sampleRun, edgeRun].map((r) => ({
        id: r.id,
        createdAt: r.createdAt,
        quoteMint: r.quoteMint,
        realizedPnl: r.realizedPnl,
      })),
    },
    scenarios: { filled: 3, rejected: 3 },
    positions: { open: 1, closed: 2 },
    realizedPnlByQuoteMint: [{ quoteMint: SOL_MINT, realizedPnl: SAMPLE_TOTAL_PNL }],
    rejectionsByReason: REJECTION_REASONS.map((reason) => ({
      reason,
      count:
        reason === 'NO_DIP' ||
        reason === 'DIP_BELOW_MIN_MARKET_CAP' ||
        reason === 'MIGRATED_BEFORE_ENTRY'
          ? 1
          : 0,
    })),
    gauges: {
      heapUsedBytes: 182_452_224 + Math.round(Math.random() * 20_000_000),
      heapMaxBytes: 4_253_024_256,
      uptimeMs: 3_725_000,
      httpRequestCount: 1_204,
      cpuUsage: 0.034,
      httpMeanLatencyMs: 12.4,
    },
  };
}

export const solanaUnconfigured: SolanaStatus = {
  configured: false,
  host: null,
  cluster: null,
  lastCheck: null,
};
