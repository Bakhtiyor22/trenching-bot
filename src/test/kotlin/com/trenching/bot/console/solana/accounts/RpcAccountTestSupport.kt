package com.trenching.bot.console.solana.accounts

import com.trenching.bot.chaincapture.RpcEndpointChoice
import com.trenching.bot.chaincapture.RpcEndpointSource
import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.application.RpcAccountNetworkCheck
import com.trenching.bot.console.solana.accounts.application.RpcAccountRows
import com.trenching.bot.console.solana.accounts.application.RpcAccountStore
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.RpcAccountBalance
import com.trenching.bot.console.solana.accounts.domain.StoredRpcAccounts
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.NetworkCheck
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.notification.OutboundNotification
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

object RpcAccountTestData {
    const val PRIMARY_KEY = "PRIMARY-KEY-0001"
    const val BACKUP_KEY = "BACKUP-KEY-0002"
    const val PRIMARY_PROJECT = "11111111-aaaa-bbbb-cccc-primaryproject"
    const val BACKUP_PROJECT = "22222222-aaaa-bbbb-cccc-backupproject0"
    const val PRIMARY_URL = "https://primary.example.test/?api-key=$PRIMARY_KEY"
    const val BACKUP_URL = "https://backup.example.test/?api-key=$BACKUP_KEY"
    const val THIRD_KEY = "THIRD-KEY-0003"
    const val THIRD_PROJECT = "33333333-aaaa-bbbb-cccc-thirdproject00"
    const val THIRD_URL = "https://third.example.test/?api-key=$THIRD_KEY"
    val NOW: Instant = Instant.parse("2026-11-22T10:00:00Z")
    val CYCLE_END: LocalDate = LocalDate.parse("2026-12-05")

    fun primary(url: String = PRIMARY_URL, projectId: String? = PRIMARY_PROJECT, name: String = "Alpha") =
        RpcAccountConfig(RpcAccountKey(1), 1, url, "primary.example.test", projectId, name, "0001", NOW)

    fun backup(url: String = BACKUP_URL, projectId: String? = BACKUP_PROJECT, name: String = "Beta") =
        RpcAccountConfig(RpcAccountKey(2), 2, url, "backup.example.test", projectId, name, "0002", NOW)

    fun third(url: String = THIRD_URL, projectId: String? = THIRD_PROJECT, name: String = "Gamma") =
        RpcAccountConfig(RpcAccountKey(3), 3, url, "third.example.test", projectId, name, "0003", NOW)

    fun key(id: Long) = RpcAccountKey(id)

    fun account(id: Long, projectName: String = "Account $id", position: Int = id.toInt()) =
        RpcAccountConfig(RpcAccountKey(id), position, "https://account$id.example.test/?api-key=KEY-$id", "account$id.example.test", "project-$id", projectName, "Y-$id", NOW)

    /** The accounts as the settings table gives them: the first is trusted as mainnet, as an imported primary is. */
    fun stored(configs: RpcAccountConfigs) = StoredRpcAccounts(configs, configs.configured.take(1).associate { it.key to AccountNetwork.MAINNET })

    fun three() = RpcAccountConfigs(listOf(primary(), backup(), third()))

    fun both() = RpcAccountConfigs(listOf(primary(), backup()))

    fun balance(remaining: Long, limit: Long = 1_000_000, used: Long = limit - remaining, cycleEnd: LocalDate = CYCLE_END, plan: String = "Free") =
        RpcAccountBalance(remaining, used, limit, cycleEnd, plan)
}

class TestClock(var now: Instant = RpcAccountTestData.NOW) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = this
    override fun instant(): Instant = now
}

/** The rows in memory, as the store the directory writes to and as the state rows a change to the settings writes; [failing] makes the next saves throw, as a database that is down would. */
class InMemoryRpcAccountStore(initial: List<RpcAccountState> = emptyList()) : RpcAccountStore, RpcAccountRows {
    val rows = initial.associateBy { it.key }.toMutableMap()
    val published = mutableListOf<OutboundNotification>()
    /** The saves of a changed state; a network found for an account is in [networks]. */
    val saves = mutableListOf<RpcAccountState>()
    val networks = mutableMapOf<RpcAccountKey, AccountNetwork>()
    @Volatile var failing = false
    /** Makes [load] throw, as a database that went down after a change was committed would. */
    @Volatile var failingLoad = false
    @Volatile var loads = 0

    @Synchronized
    override fun load(): List<RpcAccountState> {
        loads++
        check(!failingLoad) { "database is down" }
        return rows.values.toList()
    }

    override fun all(): List<RpcAccountState> = rows.values.toList()

    @Synchronized
    override fun write(state: RpcAccountState) {
        rows[state.key] = state
    }

    @Synchronized
    override fun delete(key: RpcAccountKey) {
        rows.remove(key)
    }

    @Synchronized
    override fun save(state: RpcAccountState, notifications: List<OutboundNotification>, network: AccountNetwork?) {
        check(!failing) { "database is down" }
        rows[state.key] = state
        if (network == null) saves += state else networks[state.key] = network
        notifications.filter { n -> published.none { it.key == n.key } }.forEach(published::add)
    }

    @Synchronized
    override fun publish(notifications: List<OutboundNotification>) {
        check(!failing) { "database is down" }
        notifications.filter { n -> published.none { it.key == n.key } }.forEach(published::add)
    }
}

/** An [RpcEndpointSource] the test sets; remembers the accounts reported exhausted. */
class ScriptedRpcEndpoints(@Volatile var choice: RpcEndpointChoice) : RpcEndpointSource {
    val exhaustedAccounts = mutableListOf<String>()

    override fun choose(): RpcEndpointChoice = choice

    override fun exhausted(account: String) {
        exhaustedAccounts += account
    }
}

/** Answers every network check with [result], unless [perAccount] says otherwise, and remembers which accounts were asked. */
class ScriptedNetworkCheck(@Volatile var result: NetworkCheck = NetworkCheck.Mainnet) : RpcAccountNetworkCheck {
    val asked = java.util.concurrent.CopyOnWriteArrayList<RpcAccountKey>()
    val perAccount = java.util.concurrent.ConcurrentHashMap<RpcAccountKey, NetworkCheck>()

    override fun check(account: RpcAccountConfig): NetworkCheck {
        asked += account.key
        return perAccount[account.key] ?: result
    }
}

fun directory(
    configs: RpcAccountConfigs = RpcAccountTestData.both(),
    accounts: StoredRpcAccounts = RpcAccountTestData.stored(configs),
    store: InMemoryRpcAccountStore = InMemoryRpcAccountStore(),
    clock: Clock = TestClock(),
    lowBalancePercent: Int = 10,
    resumeCredits: Long = 1_000,
    network: RpcAccountNetworkCheck = ScriptedNetworkCheck(),
    zone: ZoneId = ZoneOffset.UTC,
) = RpcAccountDirectory(accounts, store.load(), store, network, clock, lowBalancePercent, resumeCredits, zone)

/** Balances that are set by hand, whatever account is asked, so an account being added can be checked without a provider. */
class ScriptedBalances(@Volatile var read: BalanceRead = BalanceRead.Read(RpcAccountTestData.balance(500_000))) : com.trenching.bot.console.solana.accounts.application.RpcAccountBalances {
    override fun read(account: RpcAccountConfig): BalanceRead = read
}
