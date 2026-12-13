package com.trenching.bot.console.solana.accounts.infrastructure.fixture

import com.trenching.bot.console.solana.accounts.application.RpcAccountBalances
import com.trenching.bot.console.solana.accounts.domain.BalanceProblem
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.util.concurrent.ConcurrentHashMap

/** Balances that are set by hand, for tests and for running the bot with no provider: an account with no entry reads as having no project id. */
class FixtureRpcAccountBalances(initial: Map<RpcAccountKey, BalanceRead> = emptyMap()) : RpcAccountBalances {
    private val reads = ConcurrentHashMap(initial)

    fun set(account: RpcAccountKey, read: BalanceRead) {
        reads[account] = read
    }

    override fun read(account: RpcAccountConfig): BalanceRead = reads[account.key] ?: BalanceRead.Unavailable(BalanceProblem.NO_PROJECT_ID)
}
