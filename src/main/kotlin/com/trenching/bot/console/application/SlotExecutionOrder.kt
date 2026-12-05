package com.trenching.bot.console.application

import com.trenching.bot.marketdata.domain.SlotTradeChain

/** A chart point with its place among its slot's trades, and whether that place is proven by the curve or only the id order. */
data class OrderedPoint(val point: ChartPoint, val indexInSlot: Int, val proven: Boolean)

/**
 * The order the trades of one slot executed in. Block time and slot cannot tell them apart and an id order is arbitrary, but a
 * bonding-curve trade's reserves before it are exactly the previous trade's reserves after it ([SlotTradeChain]). A slot whose
 * trades form one such chain is put in that order; any other slot keeps the order it was given.
 */
object SlotExecutionOrder {
    /** [points] in [ChartPosition.ORDER], so a slot's points are adjacent and slots stay in order. */
    fun order(points: List<ChartPoint>): List<OrderedPoint> =
        points.groupBy { it.observation.slot.value }.values.flatMap { slot ->
            val chained = chain(slot)
            (chained ?: slot).mapIndexed { index, point -> OrderedPoint(point, index, chained != null) }
        }

    private fun chain(points: List<ChartPoint>): List<ChartPoint>? {
        if (points.size == 1) return points
        val byObservation = points.associateBy { it.observation }
        return SlotTradeChain.order(points.map { it.observation })?.map { byObservation.getValue(it) }
    }
}
