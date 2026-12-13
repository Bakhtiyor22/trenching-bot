package com.trenching.bot.console.solana.accounts.application

sealed interface RemoveAccountResult {
    data object Removed : RemoveAccountResult

    data object NotFound : RemoveAccountResult

    data object SecretsKeyMissing : RemoveAccountResult
}
