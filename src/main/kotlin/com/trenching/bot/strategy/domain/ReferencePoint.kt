package com.trenching.bot.strategy.domain

/**
 * Where P0, the price the dip is measured from, is taken under [PriceMeasure.POST_TRADE]. [WALLET_BUY] is the curve's price
 * right after the tracked wallet's own buy (spec P4). [BUY_SLOT_CLOSE] is the price after the last trade of the buy's slot,
 * which is known only when the slot's reserve chain proves the order its trades executed in.
 */
enum class ReferencePoint {
    WALLET_BUY,
    BUY_SLOT_CLOSE,
}
