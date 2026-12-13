package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsLoader
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsRows
import com.trenching.bot.console.solana.accounts.application.CredentialCipher
import com.trenching.bot.console.solana.accounts.application.SealedCredentials
import com.trenching.bot.console.solana.accounts.application.StoredRpcAccount
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import java.time.Instant
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component

/** For an integration test: stores accounts in the settings table sealed as the import does, then tells the running directory. The context needs a secrets key. */
@Component
class RpcAccountSeeder(
    private val jdbc: JdbcTemplate,
    private val settings: RpcAccountSettingsRows,
    private val loader: RpcAccountSettingsLoader,
    private val directory: RpcAccountDirectory,
    private val cipher: CredentialCipher,
) {
    /** Replaces every stored account with [accounts]; the first is trusted as mainnet. */
    fun replaceWith(vararg accounts: RpcAccountConfig) {
        jdbc.update("delete from rpc_account_settings")
        accounts.forEach { account ->
            val sealed = SealedCredentials(cipher, account.endpoint, account.projectId)
            settings.insert(
                StoredRpcAccount(
                    account.key, account.position, account.projectName, sealed.endpointSecret, sealed.endpointFingerprint,
                    sealed.projectIdSecret, sealed.projectIdFingerprint, account.keyHint, account.host,
                    if (account.position == 1) AccountNetwork.MAINNET else AccountNetwork.UNVERIFIED, true, Instant.EPOCH,
                ),
            )
        }
        directory.replaceAccounts(loader.load(), emptyList())
    }
}
