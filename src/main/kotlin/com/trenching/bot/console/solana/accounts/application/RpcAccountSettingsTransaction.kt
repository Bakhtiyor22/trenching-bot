package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import java.time.Instant
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The transaction boundary of a change to the accounts: each function is one short transaction that makes the settings row and the state
 * row agree. The rules are decided by [RpcAccountSettingsService]; the unique keys of the table are what refuse a duplicate when two
 * changes race. Nothing here calls the provider.
 */
@Service
class RpcAccountSettingsTransaction(
    private val settings: RpcAccountSettingsRows,
    private val states: RpcAccountRows,
) {
    @Transactional(readOnly = true)
    fun current(): CurrentAccounts = CurrentAccounts(settings.active(), settings.highestId())

    @Transactional
    fun add(account: StoredRpcAccount, state: RpcAccountState) {
        settings.insert(account)
        states.write(state)
    }

    /**
     * Erases the account, deletes its state and closes the positions up; false when it is not an account. The row is locked first, so a
     * balance save that is racing this removal waits and then finds the account gone, instead of inserting a state row after it was deleted.
     */
    @Transactional
    fun remove(key: RpcAccountKey, at: Instant): Boolean {
        if (!settings.lockActive(key)) return false
        if (!settings.remove(key, at)) return false
        states.delete(key)
        settings.writePositions(settings.active().map { it.key }, at)
        return true
    }

    @Transactional
    fun rename(key: RpcAccountKey, name: String, at: Instant): Boolean = settings.rename(key, name, at)

    @Transactional
    fun reorder(order: List<RpcAccountKey>, at: Instant) {
        settings.writePositions(order, at)
    }
}
