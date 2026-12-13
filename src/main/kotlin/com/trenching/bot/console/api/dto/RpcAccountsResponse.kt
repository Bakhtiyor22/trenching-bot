package com.trenching.bot.console.api.dto

import java.time.Instant
import java.time.LocalDate

/**
 * The stored RPC accounts in position order, the one in use (`account-<id>`, or null while none has credits) and the credits across them.
 * Never an endpoint, key or project id. [canEdit] is false while the server has no secrets key: accounts can then be neither added nor changed.
 */
data class RpcAccountsResponse(
    val active: String?,
    val accounts: List<RpcAccountResponse>,
    val totals: RpcAccountTotalsResponse,
    val canEdit: Boolean,
)

/**
 * One account: [name] is `account-<id>`; [position] is its place in the failover order, from 1 without gaps; [projectName] is its display name;
 * [keyHint] is the last four characters of its API key (empty when there is none to show); [addedAt] is when it was stored; [state] is ACTIVE,
 * STANDBY, OUT_OF_CREDITS, WRONG_NETWORK or UNREADABLE; [host] is the endpoint's host name only; the credits are the last balance read.
 */
data class RpcAccountResponse(
    val name: String,
    val position: Int,
    val projectName: String,
    val keyHint: String,
    val addedAt: Instant,
    val state: String,
    val host: String,
    val creditsRemaining: Long?,
    val creditsUsed: Long?,
    val creditsLimit: Long?,
    val cycleEndsOn: LocalDate?,
    val plan: String?,
    val balanceCheckedAt: Instant?,
    val balanceProblem: String?,
    val outOfCreditsSince: Instant?,
)

/** Credits left and the limit summed over the accounts with a balance read that are not on another network; [accountsCounted] is how many that is. */
data class RpcAccountTotalsResponse(
    val creditsRemaining: Long,
    val creditsLimit: Long,
    val accountsCounted: Int,
)
