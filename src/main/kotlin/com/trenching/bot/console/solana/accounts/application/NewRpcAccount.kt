package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.SolanaRpcEndpoint
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountInput
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.time.Instant

/** An account being added, with what is derived from what was typed. The endpoint and project id are credentials, so [toString] shows nothing. */
class NewRpcAccount(cipher: CredentialCipher, val name: String, val projectId: String, val endpoint: String) {
    val nameKey: String = RpcAccountInput.nameKey(name)
    val sealed = SealedCredentials(cipher, endpoint, projectId)
    val host: String = requireNotNull(SolanaRpcEndpoint.from(endpoint)) { "The Helius RPC URL has a host" }.host

    /** The account as a provider check sees it: not stored yet, so it has the one key no stored account has. */
    fun probe(at: Instant) = RpcAccountConfig(CANDIDATE_KEY, Int.MAX_VALUE, endpoint, host, projectId, name, sealed.keyHint, at)

    override fun toString(): String = "NewRpcAccount"

    private companion object {
        val CANDIDATE_KEY = RpcAccountKey(Long.MAX_VALUE)
    }
}
