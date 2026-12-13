package com.trenching.bot.console.solana.accounts.application

/** How adding an account ended. Every refusal stores nothing. */
sealed interface AddAccountResult {
    data class Added(val account: RpcAccountStatus) : AddAccountResult

    /** [fields] names each invalid field and why, never its value. */
    data class Invalid(val fields: Map<String, String>) : AddAccountResult

    data object NameTaken : AddAccountResult

    data object KeyTaken : AddAccountResult

    data object ProjectTaken : AddAccountResult

    data object LimitReached : AddAccountResult

    /** The provider turned the API key away. */
    data object KeyRefused : AddAccountResult

    data object WrongNetwork : AddAccountResult

    /** The provider says the project id does not belong to the key. */
    data object ProjectMismatch : AddAccountResult

    data object ProviderUnavailable : AddAccountResult

    data object SecretsKeyMissing : AddAccountResult

    /** The accounts changed while this one was being added, in a way the stored accounts do not explain; nothing was stored and trying again is safe. */
    data object ChangedMeanwhile : AddAccountResult
}
