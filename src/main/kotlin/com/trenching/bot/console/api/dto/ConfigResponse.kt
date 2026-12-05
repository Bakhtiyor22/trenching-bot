package com.trenching.bot.console.api.dto

/**
 * The timed clocks are whole milliseconds, null when the run is untimed. [priceMeasure] is the trade price the rules compare,
 * `TRADE_AVERAGE` or `POST_TRADE`; [followWalletSells] ends a cycle with no entry, or exits a position, when the tracked wallet
 * sells the mint. [minSignalSol] is the SOL the wallet's buy must pay more than, fees included, as a decimal string; null applies
 * no minimum. [referencePoint] is where the dip's P0 is read under the post-trade price: `WALLET_BUY` or `BUY_SLOT_CLOSE`.
 */
data class ConfigResponse(
    val strategyName: String,
    val strategyVersion: String,
    val notional: String,
    val maxAgeSlots: Long,
    val dipBps: Int,
    val dipPercent: String,
    val takeProfitBps: Int,
    val takeProfitPercent: String,
    val stopLossBps: Int,
    val stopLossPercent: String,
    val minMarketCapUsd: String,
    val horizonSlots: Long,
    val latencySlots: Long,
    val transactionCostSol: String,
    val quoteMint: String,
    val dipWindowMs: Long?,
    val maxHoldMs: Long?,
    val hardExitStartMs: Long?,
    val priceMeasure: String,
    val followWalletSells: Boolean,
    val minSignalSol: String?,
    val referencePoint: String,
)

data class ConfigDefaultsResponse(
    val defaults: ConfigResponse,
    val limits: ConfigLimitsResponse,
)

/**
 * Inclusive ranges; a null `max` is unbounded above. Each level's percent range is its basis point range as exact percent
 * strings. A notional has at most [notionalScale] decimals (whole lamports)
 * and [notionalPrecision] digits; a transaction cost is rounded to [transactionCostScale] decimals. The timed clocks' ranges
 * are milliseconds and bound a value only when it is set. [priceMeasure] lists every accepted price measure name. A minimum signal
 * size has at most [minSignalSolScale] decimals (whole lamports) and bounds a run only when it is set.
 * [referencePoint] lists every accepted reference point name.
 */
data class ConfigLimitsResponse(
    val notionalScale: Int,
    val notionalPrecision: Int,
    val maxAgeSlots: RangeResponse,
    val dipBps: RangeResponse,
    val dipPercent: DecimalRangeResponse,
    val takeProfitBps: RangeResponse,
    val takeProfitPercent: DecimalRangeResponse,
    val stopLossBps: RangeResponse,
    val stopLossPercent: DecimalRangeResponse,
    val minMarketCapUsd: RangeResponse,
    val horizonSlots: RangeResponse,
    val latencySlots: RangeResponse,
    val transactionCostScale: Int,
    val transactionCostSol: DecimalRangeResponse,
    val dipWindowMs: RangeResponse,
    val maxHoldMs: RangeResponse,
    val hardExitStartMs: RangeResponse,
    val priceMeasure: List<String>,
    val minSignalSolScale: Int,
    val minSignalSol: DecimalRangeResponse,
    val referencePoint: List<String>,
)

data class RangeResponse(
    val min: Long,
    val max: Long?,
)

/** Inclusive decimal bounds as exact decimal strings. */
data class DecimalRangeResponse(
    val min: String,
    val max: String,
)
