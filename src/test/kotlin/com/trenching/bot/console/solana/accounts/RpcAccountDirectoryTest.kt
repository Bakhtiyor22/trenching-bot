package com.trenching.bot.console.solana.accounts

import ch.qos.logback.classic.Level
import com.trenching.bot.chaincapture.RpcEndpointChoice
import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.application.RpcAccountStanding
import com.trenching.bot.console.solana.accounts.domain.BalanceProblem
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.NetworkCheck
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.CYCLE_END
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.NOW
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.balance
import com.trenching.bot.notification.LogCapture
import com.trenching.bot.notification.NotificationKind
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class RpcAccountDirectoryTest {
    private val clock = TestClock()
    private val store = InMemoryRpcAccountStore()
    private val network = ScriptedNetworkCheck()
    private val directory = directory(store = store, clock = clock, network = network)

    private fun chosen(directory: RpcAccountDirectory = this.directory): String? =
        (directory.choose() as? RpcEndpointChoice.Use)?.target?.account

    @Test
    fun `the primary is chosen while it has credits, whatever the backup holds`() {
        assertEquals("account-1", chosen())
        val target = assertIs<RpcEndpointChoice.Use>(directory.choose()).target
        assertEquals(RpcAccountTestData.PRIMARY_URL, target.endpoint)
        assertEquals("account-2", directory.snapshot().accounts.last().key.label)
    }

    @Test
    fun `with no primary configured nothing is chosen and the choice says so`() {
        val none = directory(configs = RpcAccountConfigs.NONE)

        assertEquals(RpcEndpointChoice.NotConfigured, none.choose())
        assertNull(none.snapshot().active)
        assertEquals(emptyList(), none.snapshot().accounts)
    }

    @Test
    fun `a primary that ran out moves the choice to the backup, stores the change and publishes one message`() {
        LogCapture().use { logs ->
            directory.exhausted("account-1")

            assertEquals("account-2", chosen())
            assertEquals(NOW, store.rows.getValue(RpcAccountKey(1)).outOfCreditsSince)
            assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|account-2|$NOW"), store.published.map { it.key })
            assertEquals(NotificationKind.RPC_ACCOUNT_SWITCHED, store.published.single().kind)
            assertEquals(1, logs.at(Level.WARN).size)
        }
    }

    @Test
    fun `reporting the same exhaustion again stores nothing and publishes nothing`() {
        directory.exhausted("account-1")
        clock.now = NOW.plusSeconds(30)

        directory.exhausted("account-1")

        assertEquals(1, store.saves.size)
        assertEquals(1, store.published.size)
        assertEquals(NOW, store.rows.getValue(RpcAccountKey(1)).outOfCreditsSince)
    }

    @Test
    fun `concurrent reports of one exhaustion store one change and publish one message`() {
        val callers = 16
        val pool = Executors.newFixedThreadPool(callers)
        val start = CountDownLatch(1)
        try {
            val done = (1..callers).map { pool.submit { start.await(); directory.exhausted("account-1") } }
            start.countDown()
            done.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(1, store.saves.size)
        assertEquals(1, store.published.size)
        assertEquals("account-2", chosen())
        assertEquals(listOf(RpcAccountKey(2)), network.asked.toList(), "the backup is verified once however many callers report")
    }

    @Test
    fun `with the backup out as well no account has credits, one message says so, and choosing reports it`() {
        directory.exhausted("account-1")
        directory.exhausted("account-2")

        assertEquals(RpcEndpointChoice.OutOfCredits, directory.choose())
        assertNull(directory.snapshot().active)
        assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|account-2|$NOW", "RPC_ACCOUNT_SWITCHED|account-2|none|$NOW"), store.published.map { it.key })
        assertTrue(store.published.last().title.contains("No RPC account has credits"))
    }

    @Test
    fun `without a backup an exhausted primary leaves nothing to choose`() {
        val alone = directory(configs = RpcAccountConfigs(listOf(RpcAccountTestData.primary())), store = store)

        alone.exhausted("account-1")

        assertEquals(RpcEndpointChoice.OutOfCredits, alone.choose())
        assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|none|$NOW"), store.published.map { it.key })
    }

    @Test
    fun `a backup that runs out while the primary is active changes the stored state but sends no switch message`() {
        directory.exhausted("account-2")

        assertEquals("account-1", chosen())
        assertEquals(NOW, store.rows.getValue(RpcAccountKey(2)).outOfCreditsSince)
        assertTrue(store.published.isEmpty())
    }

    @Test
    fun `an account the directory does not know is ignored`() {
        directory.exhausted("account-9")
        val noBackup = directory(configs = RpcAccountConfigs(listOf(RpcAccountTestData.primary())))
        noBackup.exhausted("account-2")

        assertEquals("account-1", chosen(noBackup))
        assertTrue(store.saves.isEmpty())
    }

    @Test
    fun `a balance read of zero marks the account out and moves the choice`() {
        directory.verifyNetworks()
        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(balance(remaining = 0)))

        assertEquals("account-2", chosen())
        assertEquals(NOW, directory.snapshot().accounts.first().state.outOfCreditsSince)
        assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|account-2|$NOW", "RPC_BALANCE_LOW|account-1|$CYCLE_END"), store.published.map { it.key })
    }

    @Test
    fun `the primary returns when a read shows at least the resume credits and one message says so`() {
        directory.exhausted("account-1")
        clock.now = NOW.plus(Duration.ofHours(2))

        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(balance(remaining = 1_000)))

        assertEquals("account-1", chosen())
        assertNull(store.rows.getValue(RpcAccountKey(1)).outOfCreditsSince)
        assertEquals("RPC_ACCOUNT_SWITCHED|account-2|account-1|${NOW.plus(Duration.ofHours(2))}", store.published.last { it.kind == NotificationKind.RPC_ACCOUNT_SWITCHED }.key)
        assertEquals(2, store.published.count { it.kind == NotificationKind.RPC_ACCOUNT_SWITCHED })
    }

    @Test
    fun `an account out of credits stays out while a read shows fewer credits than the resume threshold`() {
        directory.exhausted("account-1")

        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(balance(remaining = 999)))

        assertEquals("account-2", chosen())
        assertEquals(NOW, directory.snapshot().accounts.first().state.outOfCreditsSince)
    }

    @Test
    fun `an account that answers again although its balance cannot be read is back`() {
        directory.exhausted("account-1")

        directory.answered(RpcAccountKey(1))

        assertEquals("account-1", chosen())
        assertEquals(2, store.published.size)
    }

    @Test
    fun `a low balance is published once per account and cycle however often it is read`() {
        repeat(3) {
            clock.now = clock.now.plusSeconds(900)
            directory.recordBalance(RpcAccountKey(2), BalanceRead.Read(balance(remaining = 99_999)))
        }
        clock.now = clock.now.plusSeconds(900)
        directory.recordBalance(RpcAccountKey(2), BalanceRead.Read(balance(remaining = 100_000)))

        assertEquals(listOf("RPC_BALANCE_LOW|account-2|$CYCLE_END"), store.published.map { it.key })
        assertTrue(store.published.single().lines.single().contains("99,999 of 1,000,000"), store.published.single().lines.toString())
    }

    @Test
    fun `a limit of zero never reads as low`() {
        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(balance(remaining = 5, limit = 0, used = 0)))

        assertTrue(store.published.isEmpty())
    }

    @Test
    fun `a failed read keeps the last balance, stores the problem and logs once per change of problem`() {
        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(balance(remaining = 500_000)))
        LogCapture().use { logs ->
            repeat(3) {
                clock.now = clock.now.plusSeconds(900)
                directory.recordBalance(RpcAccountKey(1), BalanceRead.Unavailable(BalanceProblem.ADMIN_API_DISABLED))
            }
            directory.recordBalance(RpcAccountKey(1), BalanceRead.Unavailable(BalanceProblem.AUTHENTICATION))

            val state = directory.snapshot().accounts.first().state
            assertEquals(500_000, state.balance?.creditsRemaining)
            assertEquals(BalanceProblem.AUTHENTICATION, state.balanceProblem)
            assertEquals(2, logs.at(Level.WARN).size, logs.at(Level.WARN).toString())
            assertFalse(logs.everything().contains("api-key"))
        }
    }

    @Test
    fun `a restart while on the backup loads the stored state and neither re-sends the message nor forgets the account`() {
        directory.exhausted("account-1")
        val sent = store.published.size

        val restarted = directory(store = store, clock = clock)

        assertEquals(RpcEndpointChoice.OutOfCredits, restarted.choose(), "the backup is not offered before its network was verified in this process")
        restarted.verifyNetworks()
        assertEquals("account-2", chosen(restarted))
        assertEquals(sent, store.published.size)
        assertEquals(1, store.saves.size)
    }

    @Test
    fun `a stored state of an account that is no longer configured is not shown and does not block the active one`() {
        val old = RpcAccountState.fresh(RpcAccountKey(2), NOW).copy(outOfCreditsSince = NOW.minusSeconds(60))
        val alone = directory(configs = RpcAccountConfigs(listOf(RpcAccountTestData.primary())), store = InMemoryRpcAccountStore(listOf(old)))

        assertEquals("account-1", chosen(alone))
        assertEquals(listOf(RpcAccountKey(1)), alone.snapshot().accounts.map { it.key })
        assertNull(alone.snapshot().accounts.single().state.outOfCreditsSince)
    }

    @Test
    fun `a store that fails keeps the change in memory and logs an error without a url or key`() {
        store.failing = true
        LogCapture().use { logs ->
            directory.exhausted("account-1")

            assertEquals("account-2", chosen())
            assertEquals(2, logs.at(Level.ERROR).size, "one for the network just found for the backup, one for the exhaustion")
            assertFalse(logs.everything().contains(RpcAccountTestData.PRIMARY_KEY))
        }
    }

    @Test
    fun `the snapshot names each account's standing and host and never an endpoint`() {
        directory.exhausted("account-1")

        val snapshot = directory.snapshot()

        assertEquals(RpcAccountKey(2), snapshot.active)
        assertEquals(listOf(RpcAccountStanding.OUT_OF_CREDITS, RpcAccountStanding.ACTIVE), snapshot.accounts.map { it.standing })
        assertEquals(listOf("primary.example.test", "backup.example.test"), snapshot.accounts.map { it.host })
        assertFalse(snapshot.toString().contains(RpcAccountTestData.PRIMARY_KEY))
        assertFalse(snapshot.toString().contains(RpcAccountTestData.PRIMARY_PROJECT))
    }

    @Test
    fun `the primary returning is read as standby for the backup`() {
        directory.exhausted("account-1")
        directory.answered(RpcAccountKey(1))

        assertEquals(listOf(RpcAccountStanding.ACTIVE, RpcAccountStanding.STANDBY), directory.snapshot().accounts.map { it.standing })
    }

    private fun three(
        stored: List<RpcAccountState> = emptyList(),
        check: ScriptedNetworkCheck = ScriptedNetworkCheck(),
        keep: InMemoryRpcAccountStore = InMemoryRpcAccountStore(stored),
    ) = directory(configs = RpcAccountTestData.three(), store = keep, clock = clock, network = check)

    private fun out(slot: Long) = RpcAccountState.fresh(RpcAccountKey(slot), NOW).copy(outOfCreditsSince = NOW.minusSeconds(60))

    @Test
    fun `with three accounts the choice walks 1, 2, 3, none and one message is stored for each change`() {
        val check = ScriptedNetworkCheck()
        val keep = InMemoryRpcAccountStore()
        val list = three(check = check, keep = keep)

        assertEquals("account-1", chosen(list))
        list.exhausted("account-1")
        assertEquals("account-2", chosen(list))
        list.exhausted("account-2")
        assertEquals("account-3", chosen(list))
        list.exhausted("account-3")

        assertEquals(RpcEndpointChoice.OutOfCredits, list.choose())
        assertNull(list.snapshot().active)
        assertEquals(
            listOf("RPC_ACCOUNT_SWITCHED|account-1|account-2|$NOW", "RPC_ACCOUNT_SWITCHED|account-2|account-3|$NOW", "RPC_ACCOUNT_SWITCHED|account-3|none|$NOW"),
            keep.published.map { it.key },
        )
        assertEquals(listOf(RpcAccountKey(2), RpcAccountKey(3)), check.asked.toList(), "each account is verified once")
    }

    @Test
    fun `an earlier account that has credits again takes over from account 3 with one message`() {
        val keep = InMemoryRpcAccountStore()
        val list = three(keep = keep)
        list.exhausted("account-1")
        list.exhausted("account-2")
        clock.now = NOW.plus(Duration.ofHours(2))

        list.recordBalance(RpcAccountKey(1), BalanceRead.Read(balance(remaining = 500_000)))

        assertEquals("account-1", chosen(list))
        assertEquals(listOf(RpcAccountStanding.ACTIVE, RpcAccountStanding.OUT_OF_CREDITS, RpcAccountStanding.STANDBY), list.snapshot().accounts.map { it.standing })
        assertEquals("RPC_ACCOUNT_SWITCHED|account-3|account-1|${NOW.plus(Duration.ofHours(2))}", keep.published.last().key)
        assertTrue(keep.published.last().title.contains("back"), keep.published.last().title)
        assertEquals(3, keep.published.size)
    }

    @Test
    fun `the same exhaustion reported twice with three accounts changes and sends once`() {
        val check = ScriptedNetworkCheck()
        val keep = InMemoryRpcAccountStore()
        val list = three(check = check, keep = keep)

        list.exhausted("account-1")
        list.exhausted("account-1")

        assertEquals(1, keep.saves.size)
        assertEquals(1, keep.published.size)
        assertEquals(listOf(RpcAccountKey(2)), check.asked.toList())
    }

    @Test
    fun `an account on another network between 1 and 3 is skipped, shown WRONG_NETWORK and never chosen`() {
        val check = ScriptedNetworkCheck().apply { perAccount[RpcAccountKey(2)] = NetworkCheck.OtherNetwork }
        val keep = InMemoryRpcAccountStore()
        val list = three(check = check, keep = keep)

        list.exhausted("account-1")

        assertEquals("account-3", chosen(list))
        assertEquals(listOf(RpcAccountKey(2), RpcAccountKey(3)), check.asked.toList())
        assertEquals(listOf(RpcAccountStanding.OUT_OF_CREDITS, RpcAccountStanding.WRONG_NETWORK, RpcAccountStanding.ACTIVE), list.snapshot().accounts.map { it.standing })
        assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|account-3|$NOW"), keep.published.map { it.key })
    }

    @Test
    fun `an account that cannot be checked at the switch is passed over and tried again later`() {
        val check = ScriptedNetworkCheck().apply { perAccount[RpcAccountKey(2)] = NetworkCheck.Unknown }
        val list = three(check = check)

        list.exhausted("account-1")

        assertEquals("account-3", chosen(list))
        assertEquals(RpcAccountStanding.STANDBY, list.snapshot().accounts[1].standing)

        check.perAccount[RpcAccountKey(2)] = NetworkCheck.Mainnet
        list.verifyNetworks()

        assertEquals(listOf(RpcAccountKey(2), RpcAccountKey(3), RpcAccountKey(2)), check.asked.toList())
        assertEquals("account-2", chosen(list))
    }

    @Test
    fun `no account is verified when an earlier one already is mainnet and has credits`() {
        val check = ScriptedNetworkCheck()
        val list = three(check = check)

        list.exhausted("account-3")

        assertEquals(emptyList(), check.asked.toList())
        assertEquals("account-1", chosen(list))
    }

    @Test
    fun `a restart while on account 3 announces nothing and the stored rows of unknown accounts are ignored`() {
        val unknown = RpcAccountState.fresh(RpcAccountKey(5), NOW).copy(outOfCreditsSince = NOW)
        val keep = InMemoryRpcAccountStore(listOf(out(1), out(2), unknown))
        val restarted = three(keep = keep)

        assertEquals(RpcEndpointChoice.OutOfCredits, restarted.choose(), "account 3 is not offered before it was verified in this process")
        restarted.verifyNetworks()

        assertEquals("account-3", chosen(restarted))
        assertTrue(keep.published.isEmpty())
        assertTrue(keep.saves.isEmpty())
        assertEquals(listOf(1L, 2L, 3L), restarted.snapshot().accounts.map { it.key.id })
    }

    @Test
    fun `only slot 3 configured is the one account, trusted as mainnet from the start`() {
        val check = ScriptedNetworkCheck()
        val only = directory(configs = RpcAccountConfigs(listOf(RpcAccountTestData.third())), network = check)

        assertEquals("account-3", chosen(only))
        assertEquals(emptyList(), check.asked.toList())
    }

    @Test
    fun `with slots 1 and 3 configured account 2 is never named`() {
        val gap = directory(configs = RpcAccountConfigs(listOf(RpcAccountTestData.primary(), RpcAccountTestData.third())), store = store, clock = clock, network = network)

        gap.exhausted("account-2")
        gap.exhausted("account-1")

        assertEquals("account-3", chosen(gap))
        assertEquals(listOf(RpcAccountKey(3)), network.asked.toList())
        assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|account-3|$NOW"), store.published.map { it.key })
    }

    @Test
    fun `no log line or message of a switch carries a url, key or project id`() {
        LogCapture().use { logs ->
            val keep = InMemoryRpcAccountStore()
            val list = three(keep = keep)
            list.exhausted("account-1")
            list.exhausted("account-2")

            val text = logs.everything() + keep.published.joinToString { it.title + it.lines + it.key }
            listOf(RpcAccountTestData.PRIMARY_KEY, RpcAccountTestData.BACKUP_KEY, RpcAccountTestData.THIRD_KEY, RpcAccountTestData.PRIMARY_PROJECT, RpcAccountTestData.THIRD_PROJECT, "example.test").forEach {
                assertFalse(text.contains(it), it)
            }
        }
    }
}
