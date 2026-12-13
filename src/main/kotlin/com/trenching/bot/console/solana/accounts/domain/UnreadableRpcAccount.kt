package com.trenching.bot.console.solana.accounts.domain

import java.time.Instant

/**
 * An account whose secrets cannot be decrypted, because the secrets key changed or its row was damaged. It is listed and never used. It
 * holds what the table keeps in plain text and nothing of the endpoint or project id.
 */
class UnreadableRpcAccount(
    val key: RpcAccountKey,
    val position: Int,
    val projectName: String,
    val host: String,
    val keyHint: String,
    val addedAt: Instant,
)
