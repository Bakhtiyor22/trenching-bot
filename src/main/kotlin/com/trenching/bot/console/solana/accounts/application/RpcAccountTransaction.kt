package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.notification.NotificationPublisher
import com.trenching.bot.notification.OutboundNotification
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The account store's transaction boundary: a state, the network just found for it and the messages its change causes are written
 * together, so a change that is not stored reports nothing, and an account that was removed meanwhile is not stored again, nor reported, and a message that repeats is stored once because the publisher is
 * idempotent on its key.
 */
@Service
class RpcAccountTransaction(
    private val rows: RpcAccountRows,
    private val settings: RpcAccountSettingsRows,
    private val publisher: NotificationPublisher,
) : RpcAccountStore {
    @Transactional(readOnly = true)
    override fun load(): List<RpcAccountState> = rows.all()

    @Transactional
    override fun save(state: RpcAccountState, notifications: List<OutboundNotification>, network: AccountNetwork?) {
        if (!settings.lockActive(state.key)) return
        rows.write(state)
        if (network != null) settings.writeNetwork(state.key, network, state.updatedAt)
        notifications.forEach(publisher::publish)
    }

    @Transactional
    override fun publish(notifications: List<OutboundNotification>) {
        notifications.forEach(publisher::publish)
    }
}
