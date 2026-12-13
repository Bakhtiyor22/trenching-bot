package com.trenching.bot.console.solana.accounts.domain

/** The accounts the bot can use, in position order. */
class RpcAccountConfigs(configured: List<RpcAccountConfig>) {
    val configured: List<RpcAccountConfig> = configured.sortedBy { it.position }

    init {
        require(this.configured.map { it.key }.toSet().size == this.configured.size) { "An RPC account is configured once" }
        require(this.configured.map { it.position }.toSet().size == this.configured.size) { "An RPC account position is used once" }
    }

    operator fun get(key: RpcAccountKey): RpcAccountConfig? = configured.firstOrNull { it.key == key }

    fun getValue(key: RpcAccountKey): RpcAccountConfig = requireNotNull(get(key)) { "The account is configured account=${key.label}" }

    companion object {
        val NONE = RpcAccountConfigs(emptyList())
    }
}
