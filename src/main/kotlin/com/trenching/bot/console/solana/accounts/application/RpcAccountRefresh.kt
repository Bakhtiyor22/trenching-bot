package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.common.ExceptionCauses
import com.trenching.bot.common.LogLine
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import org.slf4j.LoggerFactory

/**
 * Loads the stored accounts again when the last change could not be loaded into the directory ([reloadAccounts]), verifies the network of
 * any account not yet verified, then reads the balance of every stored account that can be used and hands each read to the
 * [directory]. A failure that escapes is logged by its class name only: its message can quote an address or a key. Nothing here runs in a database transaction: a
 * read is fetched first, and the directory stores its outcome afterwards. An account that is out of credits and whose balance cannot be
 * read is asked once an hour whether it answers a `getHealth` request, and is back when it does.
 */
class RpcAccountRefresh(
    private val directory: RpcAccountDirectory,
    private val balances: RpcAccountBalances,
    private val health: RpcAccountHealth,
    private val clock: Clock,
    private val reloadAccounts: () -> Unit = {},
) {
    private val log = LoggerFactory.getLogger(RpcAccountRefresh::class.java)
    private val lastAsked = mutableMapOf<RpcAccountKey, Instant>()

    fun refresh() {
        guarded(null) { reloadAccounts() }
        guarded(null) { directory.verifyNetworks() }
        directory.configs().configured.forEach { account -> guarded(account.key) { refresh(account) } }
    }

    private fun guarded(account: RpcAccountKey?, action: () -> Unit) {
        try {
            action()
        } catch (e: RuntimeException) {
            LogLine("Refreshing the RPC accounts failed unexpectedly.").field("account", account?.label).field("cause", ExceptionCauses.rootName(e)).warn(log)
        }
    }

    private fun refresh(account: RpcAccountConfig) {
        val read = balances.read(account)
        directory.recordBalance(account.key, read)
        if (read is BalanceRead.Unavailable && isOutOfCredits(account.key) && dueForQuestion(account.key)) askWhetherItAnswers(account)
    }

    private fun isOutOfCredits(key: RpcAccountKey): Boolean =
        directory.snapshot().accounts.firstOrNull { it.key == key }?.state?.outOfCreditsSince != null

    private fun dueForQuestion(key: RpcAccountKey): Boolean {
        val last = lastAsked[key] ?: return true
        return Duration.between(last, clock.instant()) >= HEALTH_INTERVAL
    }

    private fun askWhetherItAnswers(account: RpcAccountConfig) {
        lastAsked[account.key] = clock.instant()
        if (health.answers(account)) directory.answered(account.key)
    }

    companion object {
        val HEALTH_INTERVAL: Duration = Duration.ofHours(1)
    }
}
