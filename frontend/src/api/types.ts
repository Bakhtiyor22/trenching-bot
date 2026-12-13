/**
 * Hand-written mirror of the backend `/api` JSON (console module DTOs).
 *
 * Decimal amounts (prices, P&L, fees, quantities, notional, liquidity, raw token amounts) are
 * `DecimalString`: exact decimal strings, never JSON numbers. Slots and counts are JSON numbers.
 * Timestamps are ISO-8601 UTC strings.
 */

/** An exact decimal value as sent by the backend, e.g. "8.696567164180". Never parse for display. */
export type DecimalString = string;
/** ISO-8601 UTC timestamp, e.g. "2026-09-23T00:00:00Z". */
export type IsoInstant = string;

export interface ApiErrorBody {
  code: ApiErrorCode | string;
  message: string;
  fields: Record<string, string>;
  suggestion?: string;
  retryAfterSeconds?: number;
}

export type ApiErrorCode =
  | 'DATASET_INVALID'
  | 'DATASET_NOT_FOUND'
  | 'SAMPLE_NOT_FOUND'
  | 'RUN_NOT_FOUND'
  | 'RUN_CONFLICT'
  | 'CONFIG_INVALID'
  | 'INVALID_REQUEST'
  | 'UPLOAD_TOO_LARGE'
  | 'INVALID_ADDRESS'
  | 'SOLANA_NOT_CONFIGURED';

export interface Page<T> {
  items: T[];
  /** 0-based. */
  page: number;
  size: number;
  total: number;
}

export interface Pair {
  base: string;
  quote: string;
}

export interface Dataset {
  source?: DatasetSource;
  id: string;
  name: string;
  trackedWallet: string;
  schemaVersion: number;
  transactionCount: number;
  observationCount: number;
  firstSlot: number | null;
  lastSlot: number | null;
  pairs: Pair[];
  createdAt: IsoInstant;
}

export interface DatasetRegistration {
  dataset: Dataset;
  created: boolean;
}

export type ObservationQuality = 'LAST_TRADE' | 'MIDPOINT' | 'INVALID';

export interface Observation {
  id: string;
  pair: Pair;
  slot: number;
  priceSlot: number;
  observedTime: IsoInstant;
  price: DecimalString;
  liquidityQuote: DecimalString | null;
  source: string;
  sourceEventId: string;
  commitment: string;
  quality: ObservationQuality | string;
  /** Absent in older recordings; null when this observation has no captured trade. */
  trade?: ObservationTrade | null;
}

export interface ObservationTrade {
  trader: string;
  side: 'BUY' | 'SELL';
  solLamports: DecimalString;
  tokenRaw: DecimalString;
}

export interface ChartRequest {
  pair?: string | null;
  from?: IsoInstant;
  to?: IsoInstant;
  maxBuckets?: number;
  /** 0–5000; zero omits individual market trades. */
  tickLimit?: number;
  markerLimit?: number;
  wallet?: string[];
  /** Opaque backend token. */
  cursor?: string;
}

export interface ChartOhlc {
  open: DecimalString;
  high: DecimalString;
  low: DecimalString;
  close: DecimalString;
}

export interface ChartCandle {
  bucketStart: IsoInstant;
  observationCount: number;
  price: ChartOhlc;
  mcap: ChartOhlc | null;
  mcapMissingPoints: number;
  mcapUnsupportedPoints: number;
}

export interface ObservedChartMarker extends ObservationTrade {
  kind: 'OBSERVED';
  observationId: string;
  isTrackedWallet: boolean;
  price: DecimalString;
  mcap: DecimalString | null;
  slot: number;
  time: IsoInstant;
  estimatedTime: IsoInstant;
  signature: string | null;
  source: string;
}

export interface PaperChartFill {
  kind: 'PAPER';
  phase: 'ENTRY' | 'EXIT';
  side: 'BUY' | 'SELL';
  intentId: string;
  slot: number;
  time: IsoInstant;
  estimatedTime: IsoInstant;
  price: DecimalString;
  mcap: DecimalString | null;
  quantity: DecimalString;
  reason: string | null;
}

export interface ChartCluster {
  bucketStart: IsoInstant;
  count: number;
  buyCount: number;
  sellCount: number;
  firstSlot: number;
  lastSlot: number;
  firstTime: IsoInstant;
  lastTime: IsoInstant;
}

export interface ChartResponse {
  millisPerSlot: number | null;
  coverage: { fromSlot: number; throughSlot: number }[];
  ticks: { included: boolean; total: number; items: ChartTick[] };
  extent?: {
    firstTime: IsoInstant;
    lastTime: IsoInstant;
    firstSlot: number;
    lastSlot: number;
  } | null;
  bucketSeconds: number;
  /**
   * Each bound is the requested one, else the first or last recorded time in the chart. A bound is null when it was
   * not requested and nothing was recorded, as for a pair the run or dataset has no observations of.
   */
  range: { from: IsoInstant | null; to: IsoInstant | null };
  trackedWallet: string | null;
  valuationBasis: {
    label: string;
    supply: DecimalString | null;
    supplySource: string | null;
    quoteCurrency: 'USDT';
    rateSource: string | null;
    rateGranularity: string | null;
    available: boolean;
    unavailableReason: 'UNSUPPORTED_TOKEN' | 'NOT_SOL_QUOTED' | 'RATES_UNAVAILABLE' | null;
  };
  candles: ChartCandle[];
  markers: {
    available: boolean;
    unavailableReason: 'NOT_RECORDED_BEFORE_SCHEMA_V4' | null;
    mode: 'ITEMS' | 'CLUSTERED';
    total: number;
    items: ObservedChartMarker[];
    nextCursor: string | null;
    clusters: ChartCluster[];
  };
  paperFills: PaperChartFill[];
}

export interface ChartTick {
  observationId: string;
  slot: number;
  indexInSlot: number;
  slotOrderProven: boolean;
  time: IsoInstant;
  estimatedTime: IsoInstant;
  price: DecimalString;
  mcap: DecimalString | null;
  curvePrice: DecimalString | null;
  curveMcap: DecimalString | null;
  side: 'BUY' | 'SELL' | null;
  trader: string | null;
  isTrackedWallet: boolean;
  solLamports: string | null;
  tokenRaw: string | null;
}

export interface Config {
  strategyName: string;
  strategyVersion: string;
  notional: DecimalString;
  maxAgeSlots: number;
  /** Entry once a trade is this far below the wallet's first price P0. */
  dipBps: number;
  dipPercent?: DecimalString;
  takeProfitBps: number;
  takeProfitPercent?: DecimalString;
  stopLossBps: number;
  stopLossPercent?: DecimalString;
  /** Plain decimal US dollars. */
  minMarketCapUsd: DecimalString;
  /** Slots after the wallet's first buy that are watched; nominally 0.4 s each, often faster on mainnet. */
  horizonSlots: number;
  /** Slots between a trigger and the trade that fills it; 1 fills at the next slot. */
  latencySlots: number;
  /** SOL charged per transaction (network plus priority fee or tip), on entry and on exit. */
  transactionCostSol: DecimalString;
  quoteMint: string;
  /** Optional block-time clocks in milliseconds; null when the run is untimed. */
  dipWindowMs: number | null;
  maxHoldMs: number | null;
  hardExitStartMs: number | null;
  /** Which price the reference, the minimum market cap, the dip and take profit / stop loss compare. */
  priceMeasure: PriceMeasure;
  /** No entry once Decu sells before the dip, and a 100% exit when he sells while we hold. */
  followWalletSells: boolean;
  /**
   * The SOL Decu's buy must pay more than, curve payment plus protocol and creator fees (engine dip-paper-v6); null
   * applies no minimum. Absent from a backend before v6.
   */
  minSignalSol?: DecimalString | null;
  /**
   * Where the dip's reference price P0 is read under the post-trade price (engine dip-paper-v7). Absent from an older
   * backend, which reads as WALLET_BUY.
   */
  referencePoint?: ReferencePoint;
}

/** TRADE_AVERAGE: each trade's own average price. POST_TRADE: the curve's price right after each trade (spec Section 5). */
export type PriceMeasure = 'TRADE_AVERAGE' | 'POST_TRADE';

/**
 * WALLET_BUY: P0 is the curve's price right after Decu's own buy (spec P4). BUY_SLOT_CLOSE: P0 is the price after the
 * last trade in Decu's slot; it needs the POST_TRADE price measure.
 */
export type ReferencePoint = 'WALLET_BUY' | 'BUY_SLOT_CLOSE';

/** Inclusive range; a null `max` is unbounded above. */
export interface Range {
  min: number;
  max: number | null;
}

/** Inclusive decimal range, as exact decimal strings. */
export interface DecimalRange {
  min: DecimalString;
  max: DecimalString;
}

/**
 * A notional has at most `notionalScale` decimals (whole lamports; never rounded) and `notionalPrecision` digits at that
 * scale; a transaction cost has at most `transactionCostScale` decimals.
 */
export interface ConfigLimits {
  dipPercent?: DecimalRange;
  takeProfitPercent?: DecimalRange;
  stopLossPercent?: DecimalRange;
  notionalScale: number;
  notionalPrecision: number;
  maxAgeSlots: Range;
  dipBps: Range;
  takeProfitBps: Range;
  stopLossBps: Range;
  minMarketCapUsd: Range;
  horizonSlots: Range;
  latencySlots: Range;
  transactionCostScale: number;
  transactionCostSol: DecimalRange;
  /** Milliseconds. */
  dipWindowMs: Range;
  maxHoldMs: Range;
  hardExitStartMs: Range;
  /** The accepted price measures, in display order. */
  priceMeasure: PriceMeasure[];
  /** A minimum signal size has at most this many decimals (whole lamports); absent before engine dip-paper-v6. */
  minSignalSolScale?: number;
  minSignalSol?: DecimalRange;
  /** The accepted reference points, in display order; absent before engine dip-paper-v7, which knows only WALLET_BUY. */
  referencePoint?: ReferencePoint[];
}

export interface ConfigDefaults {
  defaults: Config;
  limits: ConfigLimits;
}

/** Body of `POST /api/runs`; a missing config (or field) uses the MVP default. */
export interface RunStartRequest {
  presetId?: string;
  datasetId: string;
  config?: {
    /** Plain decimal string; the backend rejects a JSON number. */
    notional?: DecimalString;
    maxAgeSlots?: number;
    dipBps?: number;
    dipPercent?: DecimalString;
    takeProfitBps?: number;
    takeProfitPercent?: DecimalString;
    stopLossBps?: number;
    stopLossPercent?: DecimalString;
    /** Plain decimal string, like notional. */
    minMarketCapUsd?: DecimalString;
    horizonSlots?: number;
    latencySlots?: number;
    /** Plain decimal string, like notional. */
    transactionCostSol?: DecimalString;
    quoteMint?: string;
    /** Whole milliseconds as JSON integers; null means untimed. */
    dipWindowMs?: number | null;
    maxHoldMs?: number | null;
    hardExitStartMs?: number | null;
    /** A JSON string; absent or null for TRADE_AVERAGE. */
    priceMeasure?: PriceMeasure | null;
    /** A JSON boolean; absent or null for false. */
    followWalletSells?: boolean | null;
    /** Plain decimal string of whole lamports; absent or null applies no minimum signal size. */
    minSignalSol?: DecimalString | null;
    /** A JSON string; absent or null for WALLET_BUY. BUY_SLOT_CLOSE needs `priceMeasure` POST_TRADE, or the answer is 400. */
    referencePoint?: ReferencePoint | null;
  };
}

export interface RunSummary {
  id: string;
  datasetId: string;
  engineVersion: string;
  configurationHash: string;
  resultChecksum: string;
  quoteMint: string;
  scenarioCount: number;
  filledCount: number;
  rejectedCount: number;
  openCount: number;
  closedCount: number;
  /** Exact sum over closed positions, in units of `quoteMint`. */
  realizedPnl: DecimalString;
  createdAt: IsoInstant;
  /**
   * COPY: the run keeps its own copy of the dataset. DATASET_REFERENCE: it reads the catalog dataset (automation sweep
   * runs), which therefore cannot be deleted. Absent from an older backend, which only copies.
   */
  storage?: RunStorage;
  /** Derived on the server from the counts: no fill, then any open position, then the sign of `realizedPnl`. */
  status: RunStatus;
  /** The dataset's name; null when it has none or was deleted. */
  datasetName: string | null;
  /** The tokens the run's dataset holds, sorted; empty when unknown. */
  mints: string[];
  /** Block time of the buy the dataset was captured around; null for a dataset without one. */
  anchorBlockTime: IsoInstant | null;
  /**
   * The labels of the configured sweep plan whose sweep produced this run, ordered by number (V02, V10, V100); empty
   * when none did (a run started by hand). Absent from an older backend, which reads as unknown.
   */
  variations?: string[];
  /**
   * What happened to the run's tokens, by reason and counted: SOLD with a close reason, HELD with why a position never
   * exited, NOT_BOUGHT with the rejection reason. Ordered SOLD, HELD, NOT_BOUGHT, then by count, then by code. A token
   * stored without a reason is left out, so the summary counts stay the authority. Absent from an older backend.
   */
  outcomes?: RunOutcome[];
}

export type RunOutcomeStage = 'SOLD' | 'HELD' | 'NOT_BOUGHT';

export interface RunOutcome {
  code: string;
  stage: RunOutcomeStage;
  count: number;
}

/** Realized P&L summed over every run the filters match (the status included), for one quote mint. */
export interface RunTotal {
  quoteMint: string;
  runs: number;
  realizedPnl: DecimalString;
}

export type RunStorage = 'COPY' | 'DATASET_REFERENCE';

/** `RunStatus` in `GET /api/runs`: exactly one per run. */
export type RunStatus = 'PROFIT' | 'LOSS' | 'FLAT' | 'NO_ENTRY' | 'OPEN';
export const RUN_STATUSES: readonly RunStatus[] = ['PROFIT', 'LOSS', 'FLAT', 'NO_ENTRY', 'OPEN'];

/**
 * `GET /api/runs`: one page cut from the snapshot `asOf` (runs created at or before it), so later pages never shift
 * while new runs arrive. `statusCounts` has every status, counted with every filter except `status`; it is null from a
 * backend that predates server-side run search, which also ignores every filter but `datasetId`.
 */
export interface RunPage extends Page<RunSummary> {
  asOf: IsoInstant;
  statusCounts: Record<RunStatus, number> | null;
  /** One per quote mint, ordered by mint; empty when nothing matches. Absent from an older backend. */
  totals?: RunTotal[];
}

/** Query of `GET /api/runs`. Every filter is optional and they combine with AND; ranges are half-open `[from, to)`. */
export interface RunQuery {
  page: number;
  size: number;
  datasetId?: string | null;
  status?: RunStatus | null;
  mint?: string | null;
  anchorFrom?: IsoInstant | null;
  anchorTo?: IsoInstant | null;
  createdFrom?: IsoInstant | null;
  createdTo?: IsoInstant | null;
  /** A variation's label: runs with one of the configurations it ran with, identical settings from elsewhere included. */
  variation?: string | null;
  /** 2–100 characters after trim. */
  q?: string | null;
  asOf?: IsoInstant | null;
}

export interface RunStart {
  run: RunSummary;
  created: boolean;
}

/**
 * An entry on the bonding curve. `fee` is the protocol and creator fees, charged at `feeBps`; `priorityFee` is the
 * configured transaction cost; `priceImpactBps` is the buy's move against the curve (positive); `slippageBps` is always 0.
 * `costBasis` = notional + fee + priorityFee.
 */
export interface Fill {
  feePercent?: DecimalString;
  priceImpactPercent?: DecimalString;
  orderId: string;
  targetSlot: number;
  actualSlot: number;
  observationId: string;
  executionPrice: DecimalString;
  quantity: DecimalString;
  fee: DecimalString;
  costBasis: DecimalString;
  feeBps: number;
  slippageBps: number;
  priceSource: string;
  priceAssumption: string;
  priorityFee: DecimalString;
  priceImpactBps: number;
}

/** An exit: `netProceeds` = `grossProceeds` − `fee` (at `feeBps`) − `transactionCost`; `priceImpactBps` is negative for the sale. */
export interface Close {
  feePercent?: DecimalString;
  priceImpactPercent?: DecimalString;
  slot: number;
  observationId: string;
  executionPrice: DecimalString;
  grossProceeds: DecimalString;
  fee: DecimalString;
  feeBps: number;
  transactionCost: DecimalString;
  priceImpactBps: number;
  netProceeds: DecimalString;
  realizedPnl: DecimalString;
  reason: string;
  /**
   * NEXT_TRADE: sold into a later trade's curve. STANDING_CURVE: sold against the curve as it stood (at the exit start
   * for a time exit; for a take profit or stop loss, no trade landed within 60 s of the trigger).
   */
  priceAssumption: 'NEXT_TRADE' | 'STANDING_CURVE';
}

export type ScenarioStatus = 'FILLED' | 'REJECTED';
export type PositionState = 'OPEN' | 'CLOSED';

/**
 * What started the exit: the trade that crossed take profit or stop loss, or, for a TIME_EXIT, the exit start (then
 * `observationId` is the trade whose curve stood at that moment). For WALLET_SOLD, `observationId` is Decu's sell, but
 * `slot` and `time` may be our fill's: a sell that landed before our buy is dated at the fill. `time` is null on runs
 * stored before dip-paper-v4.
 */
export interface ExitTrigger {
  observationId: string;
  slot: number;
  time: IsoInstant | null;
  reason: string;
}

export interface ScenarioPosition {
  id: string;
  state: PositionState;
  close: Close | null;
  takeProfitPrice: DecimalString;
  stopLossPrice: DecimalString;
  exitTrigger: ExitTrigger | null;
  /** When the time exit starts; null for an untimed run. */
  exitStart: IsoInstant | null;
}

/** The trade that reached the dip level, with the market cap and SOL/USDT rate it was judged at. */
export interface DipTrigger {
  observationId: string;
  slot: number;
  price: DecimalString;
  marketCapUsd: DecimalString;
  rate: DecimalString;
}

/** Decu's sell of the token that ended the dip watch; `eventId` is the sell's market observation id. */
export interface WalletSell {
  eventId: string;
  slot: number;
}

/** One dip-entry cycle: the tracked wallet's first buy of a token, then the dip entry, if any, and its exit. */
export interface Scenario {
  timeline?: {
    firstBuyAt: IsoInstant | null;
    dipAt: IsoInstant | null;
    entryAt: IsoInstant | null;
    exitTriggerAt: IsoInstant | null;
    exitAt: IsoInstant | null;
  };
  intentId: string;
  sourceEventId: string;
  sourceSlot: number;
  entryOffset: number;
  targetSlot: number;
  pair: Pair;
  notional: DecimalString;
  /**
   * P0: Decu's average price on his first buy, or under POST_TRADE the price right after it; a placeholder when watch is
   * REFERENCE_UNAVAILABLE.
   */
  referencePrice: DecimalString;
  dipPrice: DecimalString;
  horizonEndSlot: number;
  /**
   * TRIGGERED, NO_DIP, DIP_BELOW_MIN_MARKET_CAP, REFERENCE_BELOW_MIN_MARKET_CAP, MIGRATED_BEFORE_ENTRY,
   * UNSUPPORTED_SUPPLY, WALLET_SOLD or REFERENCE_UNAVAILABLE.
   */
  watch: string;
  trigger: DipTrigger | null;
  /** Under POST_TRADE, the observation of Decu's buy that the reference was read from; else null. */
  referenceObservationId: string | null;
  /** Set exactly when watch is WALLET_SOLD. */
  walletSell: WalletSell | null;
  status: ScenarioStatus;
  rejectionReason: string | null;
  fill: Fill | null;
  selectedObservation: Observation | null;
  position: ScenarioPosition | null;
  exitUnavailableReason: string | null;
}

export interface RunDetail {
  source?: DatasetSource;
  run: RunSummary;
  config: Config;
  scenarios: Scenario[];
  /** Milliseconds per slot while the run's market was recorded; null when too short to measure. */
  millisPerSlot?: number | null;
}

export interface DatasetSource {
  datasetId: string;
  datasetName: string | null;
  captureId: string | null;
  captureDisplayName: string | null;
  caseId: string | null;
}

/** A run's values in USDT for display. Each converted value is null when its rate is unavailable, with the reason. */
export interface RunUsdtView {
  runId: string;
  rateSource: string | null;
  /** Set when nothing could be converted, e.g. NOT_CONFIGURED or NOT_SOL_QUOTED. */
  unavailableReason: string | null;
  observations: UsdtObservation[];
  scenarios: UsdtScenario[];
  realizedPnlUsdt: DecimalString | null;
  realizedPnlUnavailableReason: string | null;
}

export interface UsdtObservation {
  id: string;
  minute: IsoInstant;
  rate: DecimalString | null;
  priceUsdt: DecimalString | null;
  unavailableReason: string | null;
}

export interface UsdtScenario {
  intentId: string;
  fill: UsdtFill | null;
  close: UsdtClose | null;
}

export interface UsdtFill {
  minute: IsoInstant;
  rate: DecimalString | null;
  executionPriceUsdt: DecimalString | null;
  costBasisUsdt: DecimalString | null;
  feeUsdt: DecimalString | null;
  priorityFeeUsdt: DecimalString | null;
  unavailableReason: string | null;
}

export interface UsdtClose {
  minute: IsoInstant;
  rate: DecimalString | null;
  executionPriceUsdt: DecimalString | null;
  grossProceedsUsdt: DecimalString | null;
  feeUsdt: DecimalString | null;
  transactionCostUsdt: DecimalString | null;
  netProceedsUsdt: DecimalString | null;
  realizedPnlUsdt: DecimalString | null;
  unavailableReason: string | null;
}

export interface SolUsdtPrice {
  rate: DecimalString | null;
  asOf: IsoInstant | null;
  source: string | null;
  unavailableReason: string | null;
}

export interface RunEvent {
  eventId: string;
  signature: string;
  instructionIndex: number;
  slot: number;
  blockTime: IsoInstant | null;
  wallet: string;
  pair: Pair;
  baseDelta: DecimalString;
  quoteDelta: DecimalString;
  baseDecimals: number;
  quoteDecimals: number;
  successful: boolean;
  supportedRoute: boolean;
  signer: boolean;
  source: string;
  commitment: string;
  outcome: 'ACCEPTED' | 'IGNORED';
  side: 'BUY' | 'SELL' | null;
  ignoredReason: string | null;
}

export interface RunOrder {
  orderId: string;
  intentId: string;
  entryOffset: number;
  targetSlot: number;
  status: ScenarioStatus;
  rejectionReason: string | null;
  fill: Fill | null;
}

export interface RunPosition {
  id: string;
  intentId: string;
  pair: Pair;
  entryOffset: number;
  state: PositionState;
  fill: Fill;
  close: Close | null;
  exitUnavailableReason: string | null;
  takeProfitPrice: DecimalString;
  stopLossPrice: DecimalString;
  exitTrigger: ExitTrigger | null;
  exitStart: IsoInstant | null;
}

export interface RecentRun {
  id: string;
  createdAt: IsoInstant;
  quoteMint: string;
  realizedPnl: DecimalString;
}

export interface QuoteMintPnl {
  quoteMint: string;
  realizedPnl: DecimalString;
}

export interface RejectionCount {
  reason: string;
  count: number;
}

/** Telemetry, not money: plain numbers. Each may be null when its meter is unavailable. */
export interface Gauges {
  heapUsedBytes: number | null;
  heapMaxBytes: number | null;
  uptimeMs: number | null;
  httpRequestCount: number | null;
  /** 0..1 */
  cpuUsage: number | null;
  httpMeanLatencyMs: number | null;
}

/**
 * `GET /api/dashboard`. `runs.last24h`, `scenarios`, `positions` and `realizedPnlByQuoteMint` are
 * newer additions, so they are optional here and the UI copes with their absence.
 */
export interface Dashboard {
  generatedAt: IsoInstant;
  health: { status: string; database: string | null };
  runs: { total: number; last24h?: number; recent: RecentRun[] };
  scenarios?: { filled: number; rejected: number };
  positions?: { open: number; closed: number };
  realizedPnlByQuoteMint?: QuoteMintPnl[];
  rejectionsByReason: RejectionCount[];
  gauges: Gauges;
}

export type SolanaCheckOutcome =
  'OK' | 'NOT_CONFIGURED' | 'RATE_LIMITED' | 'TIMEOUT' | 'RPC_ERROR' | 'UNAVAILABLE';

export type SolanaClusterName = 'devnet' | 'testnet' | 'mainnet-beta' | 'unknown';

export interface SolanaCheck {
  outcome: SolanaCheckOutcome;
  cached: boolean;
  checkedAt: IsoInstant;
  latencyMs: number | null;
  version: string | null;
  slot: number | null;
  cluster: SolanaClusterName | null;
  rpcErrorCode: number | null;
  message: string | null;
}

export interface SolanaStatus {
  configured: boolean;
  /** Host only; the RPC URL is a secret and never returned. */
  host: string | null;
  cluster: SolanaClusterName | string | null;
  lastCheck: SolanaCheck | null;
}

/**
 * An RPC account's key: `account-<id>`, for example `account-5`. The id is never reused and says nothing about the
 * order; `position` does.
 */
export type RpcAccountName = string;

/**
 * How an account stands: `ACTIVE` takes the requests, `STANDBY` has credits and waits behind the active one,
 * `WRONG_NETWORK` answers for a network other than mainnet and `UNREADABLE` is stored with a key the server can no
 * longer decrypt; neither of the last two is ever used.
 */
export type RpcAccountState =
  'ACTIVE' | 'STANDBY' | 'OUT_OF_CREDITS' | 'WRONG_NETWORK' | 'UNREADABLE';

/** Why an account's balance could not be read. */
export type RpcBalanceProblem =
  | 'NO_PROJECT_ID'
  | 'NO_API_KEY'
  | 'INVALID_PROJECT'
  | 'AUTHENTICATION'
  | 'ADMIN_API_DISABLED'
  | 'RATE_LIMITED'
  | 'UNAVAILABLE'
  | 'MALFORMED';

/**
 * One stored RPC account. Credits are whole credits from the last balance read that worked; a failed read keeps them
 * and sets `balanceProblem`. `balanceCheckedAt` is the time of the last read, failed or not. `cycleEndsOn` is a UTC
 * date. The endpoint, the API key and the project id are never returned.
 */
export interface RpcAccount {
  name: RpcAccountName;
  /** 1 to n without gaps: the order the bot uses the accounts in. */
  position: number;
  projectName: string;
  /** The last four characters of the API key, to tell accounts apart; empty when there is none to show. */
  keyHint: string;
  addedAt: IsoInstant;
  state: RpcAccountState;
  /** Host only. */
  host: string | null;
  creditsRemaining: number | null;
  creditsUsed: number | null;
  creditsLimit: number | null;
  /** `YYYY-MM-DD`. */
  cycleEndsOn: string | null;
  plan: string | null;
  balanceCheckedAt: IsoInstant | null;
  balanceProblem: RpcBalanceProblem | null;
  outOfCreditsSince: IsoInstant | null;
}

/**
 * Credits summed over the accounts that hold a balance read and are not on the wrong network; `accountsCounted` is how
 * many those are. Credits used are not summed: the accounts' cycles end on different days.
 */
export interface RpcAccountTotals {
  creditsRemaining: number;
  creditsLimit: number;
  accountsCounted: number;
}

/**
 * `GET /api/solana/accounts`. `accounts` lists the stored accounts by position and is empty when there is none.
 * `active` is null while no account can take requests, which holds capture. `canEdit` is false while the server has
 * no secrets key: accounts can then be neither added nor changed.
 */
export interface RpcAccounts {
  active: RpcAccountName | null;
  accounts: RpcAccount[];
  totals: RpcAccountTotals;
  canEdit: boolean;
}

/** `POST /api/solana/accounts`. The key is checked with the provider, stored encrypted and never returned. */
export interface RpcAccountAddRequest {
  projectName: string;
  projectId: string;
  apiKey: string;
}

export type AddressCheckOutcome =
  | 'CHECKED'
  | 'NO_SUCCESSFUL_TRANSACTION'
  | 'RATE_LIMITED'
  | 'TIMEOUT'
  | 'RPC_ERROR'
  | 'UNAVAILABLE'
  | 'NOT_CONFIGURED';

export interface AddressCheck {
  address: string;
  outcome: AddressCheckOutcome;
  cached: boolean;
  checkedAt: IsoInstant;
  signature: string | null;
  slot: number | null;
  transactionVersion: 'legacy' | '0' | '1' | null;
  presentFields: string[];
  missingFields: string[];
  signaturesExamined: number | null;
  rpcErrorCode: number | null;
  message: string | null;
}

/** `GET /actuator/health` (details may be hidden). */
export interface ActuatorHealth {
  status: string;
}
