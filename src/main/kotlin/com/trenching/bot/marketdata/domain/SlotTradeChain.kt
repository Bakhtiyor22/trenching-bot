package com.trenching.bot.marketdata.domain

import java.math.BigInteger

/**
 * The order the trades of one pair in one slot executed in. Block time and slot cannot tell them apart and an observation id
 * order is arbitrary, but a bonding-curve trade's reserves before it are exactly the previous trade's reserves after it, so
 * trades that record their amounts can be put in a chain, in exact integers.
 */
object SlotTradeChain {
    /**
     * [observations] of one pair in one slot, in any order, in executed order when every one records its trade and they form
     * exactly one chain: no two trades start from the same reserves, one trade starts the chain and none closes a cycle.
     * Otherwise null, as for no observations; nothing is guessed.
     */
    fun order(observations: List<MarketObservation>): List<MarketObservation>? {
        val groups = observations.mapTo(HashSet()) { it.pair to it.slot }
        require(groups.size <= 1) { "Observations of one pair and one slot only groups=${groups.map { (pair, slot) -> "${pair.base.value}@${slot.value}" }.sorted()}" }
        val links = observations.map { observation -> link(observation) ?: return null }
        val byBefore = links.associateBy { it.before }
        if (byBefore.size != links.size) return null
        val afters = links.mapTo(HashSet()) { it.after }
        val first = links.singleOrNull { it.before !in afters } ?: return null
        // A cycle never ends, so one link more than there are shows it.
        val ordered = generateSequence(first) { byBefore[it.after] }.take(links.size + 1).toList()
        return if (ordered.size == links.size) ordered.map { it.observation } else null
    }

    private fun link(observation: MarketObservation): Link? {
        val trade = observation.trade ?: return null
        val after = Reserves(observation.curve.reserves.virtualSol, observation.curve.reserves.virtualToken)
        val sign = if (trade.side == TradeSide.BUY) BigInteger.ONE else BigInteger.ONE.negate()
        val before = Reserves(after.sol - sign * trade.solLamports, after.token + sign * trade.tokenRaw)
        return Link(observation, before, after)
    }

    private data class Reserves(val sol: BigInteger, val token: BigInteger)

    private data class Link(val observation: MarketObservation, val before: Reserves, val after: Reserves)
}
