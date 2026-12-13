package com.trenching.bot.console.solana.accounts.infrastructure.persistence

import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsRows
import com.trenching.bot.console.solana.accounts.application.StoredRpcAccount
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.time.Instant
import org.springframework.stereotype.Component

@Component
class JpaRpcAccountSettingsRows(private val repository: RpcAccountSettingsRepository) : RpcAccountSettingsRows {
    override fun active(): List<StoredRpcAccount> =
        repository.findAllByRemovedAtIsNullOrderByPositionAscIdAsc().map(RpcAccountSettingsRecords::toStored)

    override fun hasEverHeldAnAccount(): Boolean = repository.count() > 0

    override fun insert(account: StoredRpcAccount) {
        repository.save(RpcAccountSettingsRecords.newEntity(account))
    }

    override fun highestId(): Long = repository.highestId()

    override fun remove(key: RpcAccountKey, at: Instant): Boolean {
        val entity = activeEntity(key) ?: return false
        RpcAccountSettingsRecords.erase(entity, at)
        return true
    }

    override fun rename(key: RpcAccountKey, name: String, at: Instant): Boolean {
        val entity = activeEntity(key) ?: return false
        RpcAccountSettingsRecords.rename(entity, name, at)
        return true
    }

    override fun writePositions(order: List<RpcAccountKey>, at: Instant) {
        order.forEachIndexed { index, key ->
            val entity = activeEntity(key) ?: return@forEachIndexed
            if (entity.position != index + 1) {
                entity.position = index + 1
                entity.updatedAt = at
            }
        }
    }

    override fun lockActive(key: RpcAccountKey): Boolean = repository.lockActive(key.id) != null

    private fun activeEntity(key: RpcAccountKey): RpcAccountSettingsEntity? = repository.findById(key.id).orElse(null)?.takeIf { it.removedAt == null }

    override fun writeNetwork(key: RpcAccountKey, network: AccountNetwork, at: Instant) {
        val entity = repository.findById(key.id).orElse(null)?.takeIf { it.removedAt == null } ?: return
        if (entity.network == network) return
        entity.network = network
        entity.updatedAt = at
    }
}
