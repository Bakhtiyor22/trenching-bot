package com.trenching.bot.console.solana.accounts.domain

import java.time.Instant

/**
 * One account the bot can use. [endpoint] embeds an API key and [projectId] is private, so [toString] names the account only; [host],
 * [projectName] and [keyHint] (the last four characters of the API key, empty when the endpoint has none) are the only parts ever shown.
 * [position] is the account's place in the failover order, from 1; [addedAt] is when it was stored.
 */
class RpcAccountConfig(
    val key: RpcAccountKey,
    val position: Int,
    val endpoint: String,
    val host: String,
    val projectId: String?,
    val projectName: String,
    val keyHint: String,
    val addedAt: Instant,
) {
    override fun toString(): String = "RpcAccountConfig(key=${key.label})"
}
