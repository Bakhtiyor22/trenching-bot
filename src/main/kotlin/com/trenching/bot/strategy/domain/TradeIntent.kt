package com.trenching.bot.strategy.domain

import com.trenching.bot.common.*
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant

/**
 * The dip-entry decision for one mint, made from the tracked wallet's first buy of it at [creationSlot].
 * [referencePrice] is that buy's price (P0) and [dipPrice] the level a trade must reach. [trigger] is set exactly when
 * [watch] is [DipWatchOutcome.TRIGGERED]; [targetSlot] is the trigger's slot, or the first watched slot without one. [t0] is
 * that buy's block time, which the timed clocks count from; null when the buy recorded none. [wallet] is the buy's wallet.
 *
 * Under [PriceMeasure.POST_TRADE], [referencePrice] is the spot price after the buy, read from the market observation
 * [referenceObservationId] that records it: the wallet buy's own observation under [ReferencePoint.WALLET_BUY], the slot's last
 * trade (possibly another trader's) under [ReferencePoint.BUY_SLOT_CLOSE]; without a provable such observation [watch] is
 * [DipWatchOutcome.REFERENCE_UNAVAILABLE], no observation is named, and [referencePrice] keeps the buy's average for the record
 * only. [walletSell] is set exactly when [watch] is [DipWatchOutcome.WALLET_SOLD].
 *
 * [signalLamports] is the buy's fee-inclusive size ([SignalSize]), set when [SimulationConfig.minSignalSol] is set and the buy's
 * market observation records its trade; null without a minimum, and whenever [watch] is [DipWatchOutcome.SIGNAL_SIZE_UNAVAILABLE].
 */
data class TradeIntent(
    val id: String,
    val runId: String,
    val sourceEventId: String,
    val wallet: WalletAddress,
    val pair: MarketPair,
    val strategyName: String,
    val strategyVersion: String,
    val configurationHash: String,
    val entryOffset: Int,
    val creationSlot: Slot,
    val t0: Instant?,
    val targetSlot: Slot,
    val notional: BigDecimal,
    val referencePrice: BigDecimal,
    val dipPrice: BigDecimal,
    val horizonEndSlot: Slot,
    val watch: DipWatchOutcome,
    val trigger: DipTrigger?,
    val referenceObservationId: String?,
    val walletSell: WalletSellSignal?,
    val signalLamports: BigInteger?,
)

/** The tracked wallet's sell that ended a dip watch: [eventId] is the sell's market observation id. */
data class WalletSellSignal(val eventId: String, val slot: Slot)

/** The trade that met the dip, with the market cap and the SOL/USDT rate it was judged at. */
data class DipTrigger(
    val observationId: String,
    val slot: Slot,
    val price: BigDecimal,
    val marketCapUsd: BigDecimal,
    val rate: BigDecimal,
)

enum class DipWatchOutcome {
    TRIGGERED,
    NO_DIP,
    // Engine dip-paper-v2 only: it checked the minimum market cap at the dip. Kept so its stored runs still read.
    DIP_BELOW_MIN_MARKET_CAP,
    REFERENCE_BELOW_MIN_MARKET_CAP,
    MIGRATED_BEFORE_ENTRY,
    UNSUPPORTED_SUPPLY,
    WALLET_SOLD,
    REFERENCE_UNAVAILABLE,
    SIGNAL_BELOW_MIN_SIZE,
    SIGNAL_SIZE_UNAVAILABLE,
}

/** The intents of a run, plus the source events of buys that started no cycle because an earlier buy of the mint did. */
data class DipPlan(val intents: List<TradeIntent>, val laterBuys: List<String>)
