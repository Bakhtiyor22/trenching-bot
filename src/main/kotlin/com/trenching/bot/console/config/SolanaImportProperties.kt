package com.trenching.bot.console.config

import com.trenching.bot.chaincapture.RpcEndpointRules

/**
 * The server's own variables (`SOLANA_RPC_URL`, `SOLANA_RPC_BACKUP_URL`, `HELIUS_PROJECT_ID`, `HELIUS_BACKUP_PROJECT_ID`), read only to
 * store the two accounts they describe once (plan 20261210, Decision 8). Not a data class: the URLs embed API keys and the project ids are
 * private, so nothing here prints a value and a failed check names the property only. A blank value is not set.
 */
class SolanaImportProperties(
    primaryRpcUrl: String? = null,
    backupRpcUrl: String? = null,
    primaryProjectId: String? = null,
    backupProjectId: String? = null,
) {
    val primaryRpcUrl: String? = primaryRpcUrl.clean()
    val backupRpcUrl: String? = backupRpcUrl.clean()
    val primaryProjectId: String? = primaryProjectId.clean()
    val backupProjectId: String? = backupProjectId.clean()

    init {
        requireUsable(this.primaryRpcUrl, PRIMARY_RPC_URL)
        requireUsable(this.backupRpcUrl, BACKUP_RPC_URL)
        require(this.primaryRpcUrl == null || this.primaryRpcUrl != this.backupRpcUrl) { "$PRIMARY_RPC_URL and $BACKUP_RPC_URL must differ" }
        require(this.primaryProjectId == null || this.primaryProjectId != this.backupProjectId) { "$PRIMARY_PROJECT_ID and $BACKUP_PROJECT_ID must differ" }
    }

    override fun toString(): String = "SolanaImportProperties"

    private companion object {
        const val PRIMARY_RPC_URL = "trenching.solana.import.primary-rpc-url"
        const val BACKUP_RPC_URL = "trenching.solana.import.backup-rpc-url"
        const val PRIMARY_PROJECT_ID = "trenching.solana.import.primary-project-id"
        const val BACKUP_PROJECT_ID = "trenching.solana.import.backup-project-id"

        fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

        fun requireUsable(url: String?, property: String) {
            val violation = url?.let(RpcEndpointRules::violation) ?: return
            val meaning = if (violation == RpcEndpointRules.NOT_TLS) "must use https unless it points to this machine"
            else "must be an absolute http(s) URL with a host, no user-info and no fragment"
            throw IllegalArgumentException("$property $meaning")
        }
    }
}
