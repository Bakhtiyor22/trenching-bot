package com.trenching.bot.console.config

import com.trenching.bot.chaincapture.RpcEndpointRules
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Not a data class: a generated toString must never print a value that may embed an API key. A failed check names the property and never
 * quotes a value. The accounts themselves are not here: they are stored in the database and added on the console's Accounts page; only
 * [import] reads the server's own variables, once, and [heliusRpcUrl] is the address an added account's endpoint is built on.
 */
@ConfigurationProperties("trenching.solana")
class SolanaRpcProperties(
    heliusRpcUrl: String = DEFAULT_HELIUS_RPC_URL,
    val connectTimeout: Duration = Duration.ofSeconds(5),
    val readTimeout: Duration = Duration.ofSeconds(10),
    val cacheTtl: Duration = Duration.ofSeconds(30),
    val usage: SolanaUsageProperties = SolanaUsageProperties(),
    val import: SolanaImportProperties = SolanaImportProperties(),
) {
    val heliusRpcUrl: String = heliusRpcUrl.trim().trimEnd('/')

    init {
        require(connectTimeout.isPositive) { "trenching.solana.connect-timeout must be positive" }
        require(readTimeout.isPositive) { "trenching.solana.read-timeout must be positive" }
        require(!cacheTtl.isNegative) { "trenching.solana.cache-ttl must not be negative" }
        require(this.heliusRpcUrl.isNotEmpty() && RpcEndpointRules.violation(this.heliusRpcUrl) == null) {
            "trenching.solana.helius-rpc-url must be an https address, or an http address on localhost"
        }
    }

    override fun toString(): String = "SolanaRpcProperties(usage=$usage)"

    companion object {
        const val DEFAULT_HELIUS_RPC_URL = "https://mainnet.helius-rpc.com"
    }
}
