package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.notification.OutboundNotification

interface RpcAccountStore {
    fun load(): List<RpcAccountState>

    /**
     * Stores [state] and publishes [notifications] in one transaction: a change that is not stored reports nothing. A [network] that was
     * just checked is stored with it, so a restart does not check the account again.
     */
    fun save(state: RpcAccountState, notifications: List<OutboundNotification>, network: AccountNetwork? = null)

    /** Publishes [notifications] that no account state change caused, such as the switch a removed account makes. */
    fun publish(notifications: List<OutboundNotification>)
}
