package com.trenching.bot.console.solana.accounts.application

sealed interface ReorderAccountsResult {
    /** [accounts] is the list as it stands after the change. */
    data class Reordered(val accounts: RpcAccountsSnapshot) : ReorderAccountsResult

    /** The keys were not exactly the current accounts, each once. */
    data object OrderMismatch : ReorderAccountsResult

    data object SecretsKeyMissing : ReorderAccountsResult
}
