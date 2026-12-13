package com.trenching.bot.console.config

import com.trenching.bot.config.SimulationClock
import com.trenching.bot.console.solana.accounts.application.RpcAccountBalances
import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.application.RpcAccountNetworkCheck
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsLoader
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsService
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsTransaction
import com.trenching.bot.console.solana.accounts.application.RpcAccountStore
import com.trenching.bot.console.solana.accounts.application.CredentialCipher
import java.time.Clock
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** The service that adds, renames, reorders and removes the stored RPC accounts, for the console routes. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnConsoleEnabled
class RpcAccountSettingsConfiguration {
    @Bean
    fun rpcAccountSettingsService(
        cipher: CredentialCipher,
        networkCheck: RpcAccountNetworkCheck,
        balances: RpcAccountBalances,
        transaction: RpcAccountSettingsTransaction,
        loader: RpcAccountSettingsLoader,
        store: RpcAccountStore,
        directory: RpcAccountDirectory,
        properties: SolanaRpcProperties,
        @Qualifier(SimulationClock.NAME) clock: Clock,
    ): RpcAccountSettingsService = RpcAccountSettingsService(
        cipher, networkCheck, balances, transaction, loader, store, directory, clock, properties.heliusRpcUrl, properties.usage.resumeCredits,
    )
}
