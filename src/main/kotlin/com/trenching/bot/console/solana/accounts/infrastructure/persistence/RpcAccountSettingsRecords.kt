package com.trenching.bot.console.solana.accounts.infrastructure.persistence

import com.trenching.bot.console.solana.accounts.application.StoredRpcAccount
import com.trenching.bot.console.solana.accounts.domain.RpcAccountInput
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.time.Instant

/**
 * Translates between a settings row and a stored account; it decides nothing. A row that lost its position or its endpoint is still an
 * account (it keeps its unique name and its place in the list): it maps with an empty endpoint that no key can open, so it is listed as
 * unreadable, never dropped. Only rows that are not removed come here.
 */
object RpcAccountSettingsRecords {
    private val NO_ENDPOINT = ByteArray(0)

    fun toStored(entity: RpcAccountSettingsEntity): StoredRpcAccount = StoredRpcAccount(
        key = RpcAccountKey(entity.id),
        position = entity.position ?: Int.MAX_VALUE,
        projectName = entity.projectName,
        endpointSecret = entity.endpointSecret ?: NO_ENDPOINT,
        endpointFingerprint = entity.endpointFingerprint.orEmpty(),
        projectIdSecret = entity.projectIdSecret,
        projectIdFingerprint = entity.projectIdFingerprint,
        keyHint = entity.keyHint,
        host = entity.host,
        network = entity.network,
        imported = entity.imported,
        createdAt = entity.createdAt,
    )

    /** A removed row keeps its id, display name, host and times; everything that identifies the provider account goes. */
    fun erase(entity: RpcAccountSettingsEntity, at: Instant) {
        entity.position = null
        entity.projectNameKey = null
        entity.endpointSecret = null
        entity.endpointFingerprint = null
        entity.projectIdSecret = null
        entity.projectIdFingerprint = null
        entity.keyHint = ""
        entity.updatedAt = at
        entity.removedAt = at
    }

    fun rename(entity: RpcAccountSettingsEntity, name: String, at: Instant) {
        entity.projectName = name
        entity.projectNameKey = RpcAccountInput.nameKey(name)
        entity.updatedAt = at
    }

    fun newEntity(account: StoredRpcAccount): RpcAccountSettingsEntity = RpcAccountSettingsEntity(
        id = account.key.id,
        position = account.position,
        projectName = account.projectName,
        projectNameKey = account.projectNameKey,
        endpointSecret = account.endpointSecret,
        endpointFingerprint = account.endpointFingerprint,
        projectIdSecret = account.projectIdSecret,
        projectIdFingerprint = account.projectIdFingerprint,
        keyHint = account.keyHint,
        host = account.host,
        network = account.network,
        imported = account.imported,
        createdAt = account.createdAt,
        updatedAt = account.createdAt,
        removedAt = null,
    )
}
