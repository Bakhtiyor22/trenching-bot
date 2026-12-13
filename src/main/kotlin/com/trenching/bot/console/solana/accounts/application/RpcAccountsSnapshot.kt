package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import java.time.Instant

/**
 * How an account stands: [ACTIVE] takes the requests, [STANDBY] has credits and waits behind the active one, [WRONG_NETWORK] answers for a
 * network other than mainnet and is never used, [UNREADABLE] is stored but its secrets cannot be decrypted, so it is never used.
 */
enum class RpcAccountStanding { ACTIVE, STANDBY, OUT_OF_CREDITS, WRONG_NETWORK, UNREADABLE }

/** One stored account as the console shows it. [host] is the endpoint's host name only; [keyHint] the last characters of its API key. */
data class RpcAccountStatus(
    val key: RpcAccountKey,
    val position: Int,
    val standing: RpcAccountStanding,
    val projectName: String,
    val host: String,
    val keyHint: String,
    val addedAt: Instant,
    val state: RpcAccountState,
)

/** The stored accounts in position order, the one in use (null when none has credits) and the credits across them. */
data class RpcAccountsSnapshot(val active: RpcAccountKey?, val accounts: List<RpcAccountStatus>, val totals: RpcAccountTotals)
