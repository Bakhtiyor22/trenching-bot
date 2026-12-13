package com.trenching.bot.console.config

import com.trenching.bot.apiusage.ApiUsageRecorder
import com.trenching.bot.config.SimulationClock
import com.trenching.bot.console.solana.SolanaRestClients
import com.trenching.bot.console.solana.SolanaRpcEndpoint
import com.trenching.bot.console.solana.accounts.application.ImportCandidate
import com.trenching.bot.console.solana.accounts.application.RpcAccountBalances
import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.application.RpcAccountImport
import com.trenching.bot.console.solana.accounts.application.RpcAccountNetworkCheck
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsLoader
import com.trenching.bot.console.solana.accounts.application.RpcAccountStore
import com.trenching.bot.console.solana.accounts.application.CredentialCipher
import com.trenching.bot.console.solana.accounts.infrastructure.crypto.AesGcmCredentialCipher
import com.trenching.bot.console.solana.accounts.infrastructure.crypto.NoCredentialCipher
import com.trenching.bot.console.solana.accounts.infrastructure.helius.HeliusRestClients
import com.trenching.bot.console.solana.accounts.infrastructure.helius.HeliusUsageClient
import com.trenching.bot.console.solana.accounts.infrastructure.rpc.JsonRpcAccountNetworkCheck
import java.security.SecureRandom
import java.time.Clock
import java.time.ZoneId
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import tools.jackson.databind.ObjectMapper

/**
 * The ordered list of RPC accounts: their shared state and the check of each account's network. The directory exists wherever the
 * application does, since the probe and every capture read it; the balance reads and their timed refresh are in [RpcAccountRefreshConfiguration].
 * The accounts are stored in the database, sealed with the secrets key; at startup the server's own variables are stored once as the first two
 * (README, Solana RPC accounts), before the directory loads the list. With no account stored nothing is read and nothing is sent.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SolanaRpcProperties::class, EncryptionKeyProperties::class)
class RpcAccountsConfiguration {
    @Bean
    fun credentialCipher(encryptionKey: EncryptionKeyProperties, environment: Environment): CredentialCipher {
        val keyBytes = encryptionKey.keyBytes
        check(keyBytes != null || !environment.acceptsProfiles(Profiles.of(PROD_PROFILE))) { "trenching.secrets.key is required under the $PROD_PROFILE profile" }
        return keyBytes?.let { AesGcmCredentialCipher(it, SecureRandom()) } ?: NoCredentialCipher
    }

    @Bean
    fun rpcAccountNetworkCheck(properties: SolanaRpcProperties, mapper: ObjectMapper, recorder: ApiUsageRecorder): RpcAccountNetworkCheck =
        JsonRpcAccountNetworkCheck(SolanaRestClients.create(properties.connectTimeout, properties.readTimeout), mapper, recorder)

    @Bean
    fun rpcAccountBalances(properties: SolanaRpcProperties, mapper: ObjectMapper, recorder: ApiUsageRecorder): RpcAccountBalances =
        HeliusUsageClient(properties.usage.baseUrl, HeliusRestClients.create(), mapper, recorder)

    /** [zone] is the automation's own, so every message reads times the same way; the accounts do not depend on the automation's classes. */
    @Bean
    fun rpcAccountDirectory(
        accountImport: RpcAccountImport,
        loader: RpcAccountSettingsLoader,
        store: RpcAccountStore,
        networkCheck: RpcAccountNetworkCheck,
        properties: SolanaRpcProperties,
        @Qualifier(SimulationClock.NAME) clock: Clock,
        @Value("\${trenching.automation.zone:+05:00}") zone: ZoneId,
    ): RpcAccountDirectory {
        accountImport.importOnce(candidates(properties.import))
        return RpcAccountDirectory(loader.load(), store.load(), store, networkCheck, clock, properties.usage.lowBalancePercent, properties.usage.resumeCredits, zone)
    }

    private fun candidates(variables: SolanaImportProperties): List<ImportCandidate> = listOfNotNull(
        candidate(variables.primaryRpcUrl, variables.primaryProjectId, trusted = true),
        candidate(variables.backupRpcUrl, variables.backupProjectId, trusted = false),
    )

    private fun candidate(url: String?, projectId: String?, trusted: Boolean): ImportCandidate? {
        val endpoint = url ?: return null
        val host = requireNotNull(SolanaRpcEndpoint.from(endpoint)) { "An imported RPC URL has a host" }.host
        return ImportCandidate(endpoint, host, projectId, trusted)
    }

    private companion object {
        const val PROD_PROFILE = "prod"
    }
}
