package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.common.LogLine
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.StoredRpcAccounts
import com.trenching.bot.console.solana.accounts.domain.UnreadableRpcAccount
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Reads the settings table and opens each account's secrets. A row whose endpoint or project id cannot be opened becomes an
 * [UnreadableRpcAccount]: it is listed and never used. Positions are expected to run from 1 without gaps; when they do not, one warning
 * says so and the accounts are numbered from 1 in their stored order.
 */
@Service
class RpcAccountSettingsLoader(
    private val rows: RpcAccountSettingsRows,
    private val cipher: CredentialCipher,
) {
    private val log = LoggerFactory.getLogger(RpcAccountSettingsLoader::class.java)

    @Transactional(readOnly = true)
    fun load(): StoredRpcAccounts {
        val stored = rows.active()
        if (stored.map { it.position } != (1..stored.size).toList()) {
            LogLine("The positions of the stored RPC accounts do not run from 1 without a gap.").field("accounts", stored.size).warn(log)
        }
        val configs = mutableListOf<RpcAccountConfig>()
        val unreadable = mutableListOf<UnreadableRpcAccount>()
        val networks = mutableMapOf<RpcAccountKey, AccountNetwork>()
        stored.forEachIndexed { index, account ->
            val position = index + 1
            val config = open(account, position)
            if (config == null) {
                unreadable += UnreadableRpcAccount(account.key, position, account.projectName, account.host, account.keyHint, account.createdAt)
            } else {
                configs += config
                networks[account.key] = account.network
            }
        }
        return StoredRpcAccounts(RpcAccountConfigs(configs), networks, unreadable)
    }

    private fun open(account: StoredRpcAccount, position: Int): RpcAccountConfig? {
        val endpoint = cipher.decrypt(account.endpointSecret) ?: return null
        val projectId = account.projectIdSecret?.let { cipher.decrypt(it) ?: return null }
        return RpcAccountConfig(account.key, position, endpoint, account.host, projectId, account.projectName, account.keyHint, account.createdAt)
    }
}
