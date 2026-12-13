package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsRows
import com.trenching.bot.console.solana.accounts.application.StoredRpcAccount
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.time.Instant
import org.springframework.dao.DataIntegrityViolationException

/**
 * The settings rows in memory. Like the table's unique constraints it refuses a second row with the same id, name key, endpoint fingerprint
 * or project fingerprint; a removed account keeps counting as a row that was held and as the highest id.
 */
class InMemoryRpcAccountSettingsRows : RpcAccountSettingsRows {
    val accounts = mutableListOf<StoredRpcAccount>()
    var everHeld = false
    private var highest = 0L

    /** Runs once inside the next insert, before the unique keys are checked: a second writer that got there first. */
    var beforeInsert: (() -> Unit)? = null

    override fun active(): List<StoredRpcAccount> = accounts.sortedBy { it.position }

    override fun hasEverHeldAnAccount(): Boolean = everHeld || accounts.isNotEmpty()

    override fun insert(account: StoredRpcAccount) {
        beforeInsert?.also { beforeInsert = null }?.invoke()
        val clash = accounts.any {
            it.key == account.key || it.projectNameKey == account.projectNameKey || it.endpointFingerprint == account.endpointFingerprint ||
                (account.projectIdFingerprint != null && it.projectIdFingerprint == account.projectIdFingerprint)
        }
        if (clash) throw DataIntegrityViolationException("unique key")
        accounts += account
        everHeld = true
        highest = maxOf(highest, account.key.id)
    }

    override fun highestId(): Long = highest

    override fun remove(key: RpcAccountKey, at: Instant): Boolean = accounts.removeIf { it.key == key }

    override fun rename(key: RpcAccountKey, name: String, at: Instant): Boolean = replace(key) {
        StoredRpcAccount(it.key, it.position, name, it.endpointSecret, it.endpointFingerprint, it.projectIdSecret, it.projectIdFingerprint, it.keyHint, it.host, it.network, it.imported, it.createdAt)
    }

    override fun writePositions(order: List<RpcAccountKey>, at: Instant) {
        order.forEachIndexed { index, key ->
            replace(key) {
                StoredRpcAccount(it.key, index + 1, it.projectName, it.endpointSecret, it.endpointFingerprint, it.projectIdSecret, it.projectIdFingerprint, it.keyHint, it.host, it.network, it.imported, it.createdAt)
            }
        }
    }

    override fun lockActive(key: RpcAccountKey): Boolean = accounts.any { it.key == key }

    override fun writeNetwork(key: RpcAccountKey, network: AccountNetwork, at: Instant) {
        replace(key) {
            StoredRpcAccount(it.key, it.position, it.projectName, it.endpointSecret, it.endpointFingerprint, it.projectIdSecret, it.projectIdFingerprint, it.keyHint, it.host, network, it.imported, it.createdAt)
        }
    }

    private fun replace(key: RpcAccountKey, change: (StoredRpcAccount) -> StoredRpcAccount): Boolean {
        val index = accounts.indexOfFirst { it.key == key }
        if (index < 0) return false
        accounts[index] = change(accounts[index])
        return true
    }
}
