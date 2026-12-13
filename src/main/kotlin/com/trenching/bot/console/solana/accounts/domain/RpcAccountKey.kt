package com.trenching.bot.console.solana.accounts.domain

/**
 * One account's identity: a number from the settings table that is never given to another account. The [label] (`account-<id>`) is the
 * account's key everywhere it is named outside this process: the `rpc_accounts` primary key, logs, notification keys and the API. The
 * key says nothing about order; the failover order is the account's position.
 */
data class RpcAccountKey(val id: Long) {
    init {
        require(id >= FIRST_ID) { "An RPC account id is at least $FIRST_ID" }
    }

    val label: String get() = "$PREFIX$id"

    override fun toString(): String = label

    companion object {
        const val FIRST_ID = 1L
        private const val PREFIX = "account-"
        private val LABEL = Regex("""account-([1-9][0-9]{0,17})""")

        /** The key named by [label], or null when [label] is not exactly `account-<id>` with a positive id and no leading zero. */
        fun ofLabel(label: String): RpcAccountKey? = LABEL.matchEntire(label)?.groupValues?.get(1)?.toLong()?.let(::RpcAccountKey)
    }
}
