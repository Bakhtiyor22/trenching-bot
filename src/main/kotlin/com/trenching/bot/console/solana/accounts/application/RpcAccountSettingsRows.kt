package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.time.Instant

/** The `rpc_account_settings` rows. It opens no transaction of its own: the services that call it do. */
interface RpcAccountSettingsRows {
    /** The rows that are not removed, in position order. */
    fun active(): List<StoredRpcAccount>

    /** True once the table has held any row, removed or not: the one-time import never runs again after that. */
    fun hasEverHeldAnAccount(): Boolean

    fun insert(account: StoredRpcAccount)

    /** The highest id any row ever had, removed rows included, or 0 for an empty table: the next account takes the one after it, so an id is never reused. */
    fun highestId(): Long

    /** Erases the secrets, fingerprints, name key and position of [key] and marks it removed at [at]; false when it is missing or already removed. */
    fun remove(key: RpcAccountKey, at: Instant): Boolean

    /** Changes only the display name of [key] and the key its uniqueness is compared on; false when it is missing or removed. */
    fun rename(key: RpcAccountKey, name: String, at: Instant): Boolean

    /** Numbers the accounts 1 to n in the order given; a row already at its number is left alone. */
    fun writePositions(order: List<RpcAccountKey>, at: Instant)

    /** Locks the row of [key] until the transaction ends and says whether it is still an account: a state is stored for it only then, so a removal and a balance read racing each other never leave a state row of a removed account. */
    fun lockActive(key: RpcAccountKey): Boolean

    /** Stores the network [key] was found to serve; a row that is removed or missing is left alone. */
    fun writeNetwork(key: RpcAccountKey, network: AccountNetwork, at: Instant)
}
