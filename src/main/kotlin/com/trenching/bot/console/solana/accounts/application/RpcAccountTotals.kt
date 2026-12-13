package com.trenching.bot.console.solana.accounts.application

/**
 * Credits left and the limit across the accounts that hold a balance read, are readable and are not on another network; [accountsCounted] is how many that
 * is. Credits used are not summed: the accounts' billing cycles end on different days.
 */
data class RpcAccountTotals(val creditsRemaining: Long, val creditsLimit: Long, val accountsCounted: Int) {
    companion object {
        fun of(accounts: List<RpcAccountStatus>): RpcAccountTotals {
            val counted = accounts.filter { it.standing != RpcAccountStanding.WRONG_NETWORK && it.standing != RpcAccountStanding.UNREADABLE }.mapNotNull { it.state.balance }
            return RpcAccountTotals(
                creditsRemaining = counted.fold(0L) { sum, balance -> saturatingAdd(sum, balance.creditsRemaining) },
                creditsLimit = counted.fold(0L) { sum, balance -> saturatingAdd(sum, balance.creditsLimit) },
                accountsCounted = counted.size,
            )
        }

        private fun saturatingAdd(sum: Long, credits: Long): Long = if (sum > Long.MAX_VALUE - credits) Long.MAX_VALUE else sum + credits
    }
}
