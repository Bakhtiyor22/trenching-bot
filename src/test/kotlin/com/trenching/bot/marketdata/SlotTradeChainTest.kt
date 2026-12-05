package com.trenching.bot.marketdata

import com.trenching.bot.common.Base58
import com.trenching.bot.common.Commitment
import com.trenching.bot.common.MarketPair
import com.trenching.bot.common.MintAddress
import com.trenching.bot.common.Slot
import com.trenching.bot.marketdata.domain.CurveState
import com.trenching.bot.marketdata.domain.MarketObservation
import com.trenching.bot.marketdata.domain.ObservationQuality
import com.trenching.bot.marketdata.domain.ObservedTrade
import com.trenching.bot.marketdata.domain.SlotTradeChain
import com.trenching.bot.marketdata.domain.TradeSide
import com.trenching.bot.protocol.pumpfun.CurveReserves
import com.trenching.bot.protocol.pumpfun.PumpFunLayout
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class SlotTradeChainTest {
    private val pair = MarketPair.of(MintAddress.of(Base58.encode(ByteArray(32) { 5 })), MintAddress.WRAPPED_SOL)
    private val trader = Base58.encode(ByteArray(32) { 1 })

    /** A trade of 1 SOL for 30,000 whole tokens' raw units in [side]'s direction, leaving the curve at [afterSol] and [afterToken]. */
    private fun observation(
        id: String,
        afterSol: Long,
        afterToken: Long,
        side: TradeSide = TradeSide.BUY,
        slot: Long = 10,
        pair: MarketPair = this.pair,
        recordsTrade: Boolean = true,
        lamports: BigInteger = LAMPORTS,
        tokens: BigInteger = TOKENS,
    ): MarketObservation = MarketObservation(id, pair, Slot.of(slot), Slot.of(slot), Instant.parse("2026-10-01T00:00:00Z"),
        BigDecimal("0.0000001"), null, PumpFunLayout.TRADE_SOURCE, "sig:0", Commitment.CONFIRMED, ObservationQuality.LAST_TRADE, false,
        CurveState(CurveReserves(BigInteger.valueOf(afterSol), BigInteger.valueOf(afterToken), BigInteger.ZERO, BigInteger.ZERO), 0, 0),
        if (recordsTrade) ObservedTrade.of(trader, side, lamports, tokens) else null)

    /** Reserves (sol, token) before the first trade, then after each buy: +1 SOL, -30,000 tokens. */
    private fun buyAfter(step: Long) = START_SOL + step * LAMPORTS.toLong() to START_TOKEN - step * TOKENS.toLong()

    private fun buy(id: String, step: Long, slot: Long = 10): MarketObservation {
        val (sol, token) = buyAfter(step)
        return observation(id, sol, token, slot = slot)
    }

    @Test
    fun `the trades come out in the order of their reserve chain, whatever order they went in`() {
        val first = buy("c", 1)
        val second = buy("a", 2)
        val third = buy("b", 3)

        val expected = listOf(first, second, third)

        listOf(listOf(first, second, third), listOf(third, first, second), listOf(second, third, first), listOf(third, second, first))
            .forEach { assertEquals(expected, SlotTradeChain.order(it)) }
    }

    @Test
    fun `a sell continues the chain from the reserves the previous trade left`() {
        val bought = buy("b", 1)
        val (sol, token) = buyAfter(1)
        val sold = observation("a", sol - 500_000_000L, token + 10_000_000_000_000L, TradeSide.SELL, lamports = BigInteger.valueOf(500_000_000L),
            tokens = BigInteger.valueOf(10_000_000_000_000L))

        assertEquals(listOf(bought, sold), SlotTradeChain.order(listOf(sold, bought)))
    }

    @Test
    fun `a single observation that records a trade is its own chain`() {
        val only = buy("a", 1)

        assertEquals(listOf(only), SlotTradeChain.order(listOf(only)))
    }

    @Test
    fun `a single observation without a trade record is no chain`() {
        assertNull(SlotTradeChain.order(listOf(observation("a", START_SOL, START_TOKEN, recordsTrade = false))))
    }

    @Test
    fun `no observations are no chain`() {
        assertNull(SlotTradeChain.order(emptyList()))
    }

    @Test
    fun `an observation without a trade record leaves the slot unproven`() {
        assertNull(SlotTradeChain.order(listOf(buy("a", 1), buy("b", 2).copy(trade = null))))
    }

    @Test
    fun `two trades that start from the same reserves are no chain`() {
        assertNull(SlotTradeChain.order(listOf(buy("a", 1), buy("b", 1), buy("c", 2))))
    }

    @Test
    fun `an unrecorded trade in the middle leaves two chains and no proof`() {
        assertNull(SlotTradeChain.order(listOf(buy("a", 1), buy("c", 3))))
    }

    @Test
    fun `trades that undo each other have no start`() {
        val (sol, token) = buyAfter(0)
        val bought = buy("a", 1)
        val sold = observation("b", sol, token, TradeSide.SELL)

        assertNull(SlotTradeChain.order(listOf(bought, sold)))
    }

    @Test
    fun `a chain that runs into a cycle is no chain`() {
        val start = buy("a", 1)
        val inCycle = buy("b", 2)
        val (sol, token) = buyAfter(1)
        val back = observation("c", sol, token, TradeSide.SELL)

        assertNull(SlotTradeChain.order(listOf(start, inCycle, back)))
    }

    @Test
    fun `observations of different slots or pairs are refused`() {
        val otherPair = MarketPair.of(MintAddress.of(Base58.encode(ByteArray(32) { 6 })), MintAddress.WRAPPED_SOL)

        assertFailsWith<IllegalArgumentException> { SlotTradeChain.order(listOf(buy("a", 1), buy("b", 2, slot = 11))) }
        assertFailsWith<IllegalArgumentException> { SlotTradeChain.order(listOf(buy("a", 1), observation("b", 1, 1, pair = otherPair))) }
    }

    private companion object {
        val LAMPORTS: BigInteger = BigInteger.valueOf(1_000_000_000L)
        val TOKENS: BigInteger = BigInteger.valueOf(30_000_000_000_000L)
        const val START_SOL = 60_000_000_000L
        const val START_TOKEN = 500_000_000_000_000L
    }
}
