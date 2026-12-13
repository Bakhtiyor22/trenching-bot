package com.trenching.bot.console.solana.accounts.application

/** What [RpcAccountImport] did at startup. */
sealed interface ImportOutcome {
    data class Imported(val accounts: Int) : ImportOutcome

    /** The table has held an account before, so the variables are not read again. */
    data object AlreadyDone : ImportOutcome

    data object NothingToImport : ImportOutcome

    /** The variables are set but the server has no secrets key to seal them with. */
    data object NoSecretsKey : ImportOutcome
}
