package com.trenching.bot.strategy

import com.trenching.bot.common.Base58
import com.trenching.bot.common.Commitment
import com.trenching.bot.common.MarketPair
import com.trenching.bot.common.MintAddress
import com.trenching.bot.common.Slot
import com.trenching.bot.common.TokenAmount
import com.trenching.bot.common.TransactionSignature
import com.trenching.bot.common.WalletAddress
import com.trenching.bot.marketdata.ReferenceRate
import com.trenching.bot.marketdata.domain.CurveState
import com.trenching.bot.marketdata.domain.MarketObservation
import com.trenching.bot.marketdata.domain.ObservationQuality
import com.trenching.bot.marketdata.domain.ObservedTrade
import com.trenching.bot.marketdata.domain.OrderedMarketData
import com.trenching.bot.marketdata.domain.OrderedReferenceRates
import com.trenching.bot.marketdata.domain.TradeSide
import com.trenching.bot.protocol.pumpfun.BondingCurve
import com.trenching.bot.protocol.pumpfun.CurveReserves
import com.trenching.bot.protocol.pumpfun.PumpFunLayout
import com.trenching.bot.strategy.application.DipEntryStrategy
import com.trenching.bot.strategy.domain.DipWatchOutcome
import com.trenching.bot.strategy.domain.PriceMeasure
import com.trenching.bot.strategy.domain.ReferencePoint
import com.trenching.bot.strategy.domain.SimulationConfig
import com.trenching.bot.strategy.domain.TradeIntent
import com.trenching.bot.strategy.domain.WalletSellSignal
import com.trenching.bot.walletactivity.domain.WalletEventIdentity
import com.trenching.bot.walletactivity.domain.WalletTradeObserved
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
import com.trenching.bot.walletactivity.domain.TradeSide as WalletSide

/**
 * A slot shaped like mainnet slot 473408511: the wallet's buy executes first, a large buy, a small buy and a small sell follow, though
 * the observation ids order the large buy before it. Every curve starts at 30 SOL and 300M tokens, so its spot is its virtual
 * SOL over its virtual tokens (in raw units, times 1,000): 1.3077e-7 right after the wallet's buy, 2e-7 at the slot's close.
 * At 200 USDT per SOL the slot close is worth $40,000 and the wallet's buy $26,154.
 */
class DipEntryStrategyReferencePointTest {
    private val wallet = WalletAddress.of(Base58.encode(ByteArray(32) { 7 }))
    private val otherTrader = Base58.encode(ByteArray(32) { 8 })
    private val pair = MarketPair.of(MintAddress.of(Base58.encode(ByteArray(32) { 5 })), MintAddress.WRAPPED_SOL)
    private val buySignature = signature(9)
    private val rates = OrderedReferenceRates(listOf(ReferenceRate(T0, BigDecimal("200"), "test")))

    private val buy = WalletTradeObserved(WalletEventIdentity.of(buySignature, BUY_INDEX), wallet, buySignature, BUY_INDEX, Slot.of(BUY_SLOT),
        T0, WalletSide.BUY, pair, TokenAmount.of(BigInteger.valueOf(1_000_000_000_000), PumpFunLayout.TOKEN_DECIMALS),
        TokenAmount.of(BigInteger.valueOf(100_000_000), PumpFunLayout.SOL_AMOUNT_DECIMALS), PumpFunLayout.BUY_SOURCE, Commitment.CONFIRMED)

    private val walletBuyStep = Step("o-b", TradeSide.BUY, 4_000_000_000, 40_000_000_000_000, wallet.value, "${buySignature.value}:$BUY_INDEX:-")
    private val largeBuyStep = Step("o-a", TradeSide.BUY, 8_000_000_000, 60_000_000_000_000)
    private val smallBuyStep = Step("o-c", TradeSide.BUY, 1_000_000_000, 4_000_000_000_000)
    private val smallSellStep = Step("o-d", TradeSide.SELL, 3_000_000_000, 4_000_000_000_000)

    /** The slot as it executed: the wallet's buy, a large buy, a small buy and a sell that closes the slot lower. */
    private val slot = tape(walletBuyStep, largeBuyStep, smallBuyStep, smallSellStep)

    private val dipLater = later(1003, 50_000_000_000)
    private val deepDipLater = later(1010, 30_000_000_000)

    private class Step(
        val id: String,
        val side: TradeSide,
        val lamports: Long,
        val tokens: Long,
        val trader: String? = null,
        val sourceEventId: String? = null,
    )

    private fun signature(byte: Int): TransactionSignature = TransactionSignature.of(Base58.encode(ByteArray(64) { byte.toByte() }))

    /** The buy slot's observations, each trade leaving the curve where the next one starts, in the order the steps executed. */
    private fun tape(vararg steps: Step): List<MarketObservation> {
        var sol = START_SOL
        var token = START_TOKEN
        return steps.mapIndexed { index, step ->
            val sign = if (step.side == TradeSide.BUY) 1 else -1
            sol += sign * step.lamports
            token -= sign * step.tokens
            val trade = ObservedTrade.of(step.trader ?: otherTrader, step.side, BigInteger.valueOf(step.lamports), BigInteger.valueOf(step.tokens))
            MarketObservation(step.id, pair, Slot.of(BUY_SLOT), Slot.of(BUY_SLOT), T0, BondingCurve.price(trade.solLamports, trade.tokenRaw),
                null, PumpFunLayout.TRADE_SOURCE, step.sourceEventId ?: "${signature(20 + index).value}:0:-", Commitment.CONFIRMED,
                ObservationQuality.LAST_TRADE, false, curve(sol, token), trade)
        }
    }

    private fun curve(virtualSol: Long, virtualToken: Long) = CurveState(CurveReserves(BigInteger.valueOf(virtualSol),
        BigInteger.valueOf(virtualToken), BigInteger.valueOf(1_000_000_000), BigInteger.valueOf(100_000_000_000_000)), 95, 30)

    /** A trade of a later slot leaving the curve at [virtualSol] and the starting 300M tokens. */
    private fun later(slot: Long, virtualSol: Long): MarketObservation = MarketObservation("later-$slot", pair, Slot.of(slot), Slot.of(slot),
        T0.plusSeconds(slot - BUY_SLOT), BigDecimal("0.0000002"), null, PumpFunLayout.TRADE_SOURCE, "later:$slot", Commitment.CONFIRMED,
        ObservationQuality.LAST_TRADE, false, curve(virtualSol, START_TOKEN))

    private fun config(
        referencePoint: ReferencePoint = ReferencePoint.BUY_SLOT_CLOSE,
        followWalletSells: Boolean = false,
        minMarketCapUsd: String = "10000",
        minSignalSol: String? = null,
    ) = SimulationConfig.of(BigDecimal("0.1"), 2, 1500, 3000, 1500, BigDecimal(minMarketCapUsd), 4500, 1, BigDecimal("0.001"),
        priceMeasure = PriceMeasure.POST_TRADE, followWalletSells = followWalletSells, minSignalSol = minSignalSol?.let(::BigDecimal),
        referencePoint = referencePoint)

    private fun intent(config: SimulationConfig, observations: List<MarketObservation>): TradeIntent =
        DipEntryStrategy().plan(listOf(buy), "run", "hash", config, OrderedMarketData(observations), rates).intents.single()

    private fun assertPrice(expected: String, actual: BigDecimal?) = assertEquals(0, BigDecimal(expected).compareTo(assertNotNull(actual)), "$actual")

    private fun assertReferenceUnavailable(intent: TradeIntent, message: String) {
        assertEquals(DipWatchOutcome.REFERENCE_UNAVAILABLE, intent.watch, message)
        assertNull(intent.referenceObservationId, message)
        assertNull(intent.trigger, message)
        assertPrice("0.0000001", intent.referencePrice)
    }

    @Test
    fun `the reference is the price after the last trade of the buy's slot, in the order the trades executed`() {
        val intent = intent(config(), slot + dipLater + deepDipLater)

        assertPrice("0.0000002", intent.referencePrice)
        assertEquals(0, BondingCurve.spotPrice(slot.last().curve.reserves).compareTo(intent.referencePrice))
        assertEquals("o-d", intent.referenceObservationId)
        assertPrice("0.00000017", intent.dipPrice)
    }

    @Test
    fun `the slot close triggers earlier than the wallet's buy on the same tape`() {
        val observations = slot + dipLater + deepDipLater

        val slotClose = intent(config(), observations)
        val walletBuy = intent(config(ReferencePoint.WALLET_BUY), observations)

        assertEquals(DipWatchOutcome.TRIGGERED, slotClose.watch)
        assertEquals("later-1003", slotClose.trigger?.observationId)
        assertEquals(Slot.of(1003), slotClose.targetSlot)
        assertEquals(DipWatchOutcome.TRIGGERED, walletBuy.watch)
        assertEquals("later-1010", walletBuy.trigger?.observationId)
        assertEquals("o-b", walletBuy.referenceObservationId)
        assertPrice("0.00000013076923", walletBuy.referencePrice.setScale(14, RoundingMode.DOWN))
    }

    @Test
    fun `no trade of the buy's own slot can trigger, even one below the slot-close dip level`() {
        val intent = intent(config(), slot)

        assertEquals(DipWatchOutcome.NO_DIP, intent.watch)
        assertEquals("o-d", intent.referenceObservationId)
    }

    @Test
    fun `when the wallet's buy is the last trade of its slot the reference is the same as the wallet buy's`() {
        val observations = tape(smallBuyStep, walletBuyStep)

        val slotClose = intent(config(), observations)
        val walletBuy = intent(config(ReferencePoint.WALLET_BUY), observations)

        assertEquals("o-b", slotClose.referenceObservationId)
        assertEquals(walletBuy.referenceObservationId, slotClose.referenceObservationId)
        assertEquals(0, walletBuy.referencePrice.compareTo(slotClose.referencePrice))
        assertEquals(0, walletBuy.dipPrice.compareTo(slotClose.dipPrice))
    }

    @Test
    fun `a sell after the wallet's buy can leave the slot-close reference below the buy's own price`() {
        val sell = Step("o-s", TradeSide.SELL, 3_000_000_000, 30_000_000_000_000)
        val observations = tape(walletBuyStep, sell)

        val slotClose = intent(config(), observations)
        val walletBuy = intent(config(ReferencePoint.WALLET_BUY), observations)

        assertEquals("o-s", slotClose.referenceObservationId)
        assertEquals(-1, slotClose.referencePrice.compareTo(walletBuy.referencePrice))
        assertPrice("0.00000010689655", slotClose.referencePrice.setScale(14, RoundingMode.DOWN))
    }

    @Test
    fun `the minimum market cap is judged at the slot-close reference`() {
        val rising = slot + dipLater

        assertEquals(DipWatchOutcome.REFERENCE_BELOW_MIN_MARKET_CAP, intent(config(ReferencePoint.WALLET_BUY, minMarketCapUsd = "30000"), rising).watch)
        assertEquals(DipWatchOutcome.TRIGGERED, intent(config(minMarketCapUsd = "30000"), rising).watch)

        val falling = tape(walletBuyStep, Step("o-s", TradeSide.SELL, 3_000_000_000, 30_000_000_000_000))
        assertEquals(DipWatchOutcome.NO_DIP, intent(config(ReferencePoint.WALLET_BUY, minMarketCapUsd = "24000"), falling).watch)
        assertEquals(DipWatchOutcome.REFERENCE_BELOW_MIN_MARKET_CAP, intent(config(minMarketCapUsd = "24000"), falling).watch)
    }

    @Test
    fun `the signal is still sized from the wallet's own buy`() {
        assertEquals(DipWatchOutcome.SIGNAL_BELOW_MIN_SIZE, intent(config(minSignalSol = "6"), slot).watch)
        assertEquals("o-d", intent(config(minSignalSol = "3.5"), slot).referenceObservationId)
    }

    @Test
    fun `a wallet sell after the buy in the same slot still ends the cycle as wallet sold`() {
        val walletSell = Step("o-s", TradeSide.SELL, 1_000_000_000, 10_000_000_000_000, wallet.value)
        val observations = tape(walletBuyStep, walletSell) + dipLater

        val intent = intent(config(followWalletSells = true), observations)

        assertEquals(DipWatchOutcome.WALLET_SOLD, intent.watch)
        assertEquals(WalletSellSignal("o-s", Slot.of(BUY_SLOT)), intent.walletSell)
        assertEquals("o-s", intent.referenceObservationId)
        assertNull(intent.trigger)
    }

    @Test
    fun `a slot that is not one proven chain leaves the reference unavailable, without falling back to the buy's own price`() {
        val cycle = tape(walletBuyStep, Step("o-u", TradeSide.SELL, 4_000_000_000, 40_000_000_000_000))
        val unproven = mapOf(
            "an observation without a trade record" to slot.map { if (it.id == "o-c") it.copy(trade = null) else it },
            "two trades from the same reserves" to slot + slot.single { it.id == "o-c" }.copy(id = "o-e"),
            "an unrecorded trade in the middle" to slot.filterNot { it.id == "o-a" },
            "trades that undo each other" to cycle,
            "the wallet's buy missing" to slot.filterNot { it.id == "o-b" },
            "the wallet's buy recorded twice" to slot + slot.single { it.id == "o-b" }.copy(id = "o-b2"),
            "no trade recorded at all (schema v3)" to slot.map { it.copy(trade = null) },
        )

        unproven.forEach { (message, observations) -> assertReferenceUnavailable(intent(config(), observations + dipLater), message) }
    }

    @Test
    fun `the last trade of the slot must be an eligible price, and so must the wallet's buy`() {
        val ineligible = mapOf(
            "last invalid" to slot.map { if (it.id == "o-d") it.copy(quality = ObservationQuality.INVALID) else it },
            "last processed" to slot.map { if (it.id == "o-d") it.copy(commitment = Commitment.PROCESSED) else it },
            "last stale" to slot.map { if (it.id == "o-d") it.copy(priceSlot = Slot.of(997)) else it },
            "buy invalid" to slot.map { if (it.id == "o-b") it.copy(quality = ObservationQuality.INVALID) else it },
        )

        ineligible.forEach { (message, observations) -> assertReferenceUnavailable(intent(config(), observations + dipLater), message) }
    }

    @Test
    fun `an ineligible trade that is not the last of the slot does not matter`() {
        val observations = slot.map { if (it.id == "o-a") it.copy(quality = ObservationQuality.INVALID) else it }

        assertEquals("o-d", intent(config(), observations + dipLater).referenceObservationId)
    }

    @Test
    fun `the same tape gives the same intent in any input order and when planned twice`() {
        val observations = slot + dipLater + deepDipLater

        val first = intent(config(), observations)

        assertEquals(first, intent(config(), observations))
        assertEquals(first, intent(config(), observations.reversed()))
    }

    private companion object {
        val T0: Instant = Instant.parse("2026-10-01T00:00:00Z")
        const val BUY_INDEX = 2
        const val BUY_SLOT = 1000L
        const val START_SOL = 30_000_000_000
        const val START_TOKEN = 300_000_000_000_000
    }
}
