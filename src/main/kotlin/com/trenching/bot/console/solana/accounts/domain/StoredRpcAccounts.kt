package com.trenching.bot.console.solana.accounts.domain

/**
 * What the settings table holds: the accounts that can be used, the network each is known to serve (a missing entry is
 * [AccountNetwork.UNVERIFIED]) and the ones that cannot be read.
 */
class StoredRpcAccounts(
    val configs: RpcAccountConfigs,
    private val networks: Map<RpcAccountKey, AccountNetwork> = emptyMap(),
    val unreadable: List<UnreadableRpcAccount> = emptyList(),
) {
    fun networkOf(key: RpcAccountKey): AccountNetwork = networks[key] ?: AccountNetwork.UNVERIFIED

    companion object {
        val NONE = StoredRpcAccounts(RpcAccountConfigs.NONE)
    }
}
