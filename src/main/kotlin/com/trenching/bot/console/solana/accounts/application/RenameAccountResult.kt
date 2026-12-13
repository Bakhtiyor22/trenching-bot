package com.trenching.bot.console.solana.accounts.application

sealed interface RenameAccountResult {
    data class Renamed(val account: RpcAccountStatus) : RenameAccountResult

    data class Invalid(val fields: Map<String, String>) : RenameAccountResult

    data object NameTaken : RenameAccountResult

    data object NotFound : RenameAccountResult

    data object SecretsKeyMissing : RenameAccountResult
}
