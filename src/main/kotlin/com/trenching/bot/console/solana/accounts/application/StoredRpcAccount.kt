package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountInput
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.time.Instant

/**
 * One row of the settings table that is not removed. The endpoint and the project id are sealed ([CredentialCipher]) and their fingerprints
 * let the database refuse a duplicate; [toString] names the account only.
 */
class StoredRpcAccount(
    val key: RpcAccountKey,
    val position: Int,
    val projectName: String,
    val endpointSecret: ByteArray,
    val endpointFingerprint: String,
    val projectIdSecret: ByteArray?,
    val projectIdFingerprint: String?,
    val keyHint: String,
    val host: String,
    val network: AccountNetwork,
    val imported: Boolean,
    val createdAt: Instant,
) {
    /** The name as the database compares it. */
    val projectNameKey: String get() = RpcAccountInput.nameKey(projectName)

    override fun toString(): String = "StoredRpcAccount(key=${key.label})"
}
