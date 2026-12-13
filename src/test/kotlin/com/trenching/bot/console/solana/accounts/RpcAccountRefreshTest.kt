package com.trenching.bot.console.solana.accounts

import com.trenching.bot.chaincapture.RpcEndpointChoice
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.balance
import com.trenching.bot.console.solana.accounts.application.RpcAccountBalances
import com.trenching.bot.console.solana.accounts.application.RpcAccountHealth
import com.trenching.bot.console.solana.accounts.application.RpcAccountRefresh
import com.trenching.bot.console.solana.accounts.domain.BalanceProblem
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.infrastructure.fixture.FixtureRpcAccountBalances
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.jupiter.api.Test

class RpcAccountRefreshTest {
    private val clock = TestClock()
    private val store = InMemoryRpcAccountStore()
    private val directory = directory(store = store, clock = clock)
    private val balances = FixtureRpcAccountBalances()
    private val asked = mutableListOf<RpcAccountKey>()
    private var answers = false
    private val refresh = RpcAccountRefresh(directory, balances, { asked += it.key; answers }, clock)

    private fun active() = (directory.choose() as? RpcEndpointChoice.Use)?.target?.account

    @Test
    fun `a refresh reads every configured account and stores its balance`() {
        balances.set(RpcAccountKey(1), BalanceRead.Read(balance(800_000)))
        balances.set(RpcAccountKey(2), BalanceRead.Read(balance(300_000, limit = 500_000)))

        refresh.refresh()

        val states = directory.snapshot().accounts.map { it.state }
        assertEquals(listOf(800_000L, 300_000L), states.map { it.balance?.creditsRemaining })
        assertEquals(listOf(clock.now, clock.now), states.map { it.balanceCheckedAt })
        assertEquals(2, store.saves.size)
    }

    @Test
    fun `zero credits found by a refresh move the active account and a later refill brings it back`() {
        balances.set(RpcAccountKey(1), BalanceRead.Read(balance(0)))
        balances.set(RpcAccountKey(2), BalanceRead.Read(balance(900_000)))
        refresh.refresh()
        assertEquals("account-2", active())

        clock.now = clock.now.plus(Duration.ofDays(20))
        balances.set(RpcAccountKey(1), BalanceRead.Read(balance(1_000_000)))
        refresh.refresh()

        assertEquals("account-1", active())
    }

    @Test
    fun `an account out of credits whose balance cannot be read is asked once an hour and returns when it answers`() {
        directory.exhausted("account-1")
        balances.set(RpcAccountKey(1), BalanceRead.Unavailable(BalanceProblem.ADMIN_API_DISABLED))
        balances.set(RpcAccountKey(2), BalanceRead.Read(balance(700_000)))

        refresh.refresh()
        clock.now = clock.now.plus(Duration.ofMinutes(15))
        refresh.refresh()
        clock.now = clock.now.plus(Duration.ofMinutes(15))
        refresh.refresh()
        assertEquals(listOf(RpcAccountKey(1)), asked)
        assertEquals("account-2", active())

        clock.now = clock.now.plus(Duration.ofMinutes(30))
        answers = true
        refresh.refresh()

        assertEquals(listOf(RpcAccountKey(1), RpcAccountKey(1)), asked)
        assertEquals("account-1", active())
    }

    @Test
    fun `an account whose balance reads fine is never asked with a health request`() {
        directory.exhausted("account-1")
        balances.set(RpcAccountKey(1), BalanceRead.Read(balance(10)))
        balances.set(RpcAccountKey(2), BalanceRead.Read(balance(10_000)))

        refresh.refresh()

        assertEquals(emptyList(), asked)
        assertEquals("account-2", active())
    }

    @Test
    fun `an account with credits whose balance cannot be read is not asked either`() {
        refresh.refresh()

        assertEquals(emptyList(), asked)
        assertIs<RpcEndpointChoice.Use>(directory.choose())
    }

    @Test
    fun `a refresh checks the backup's network before reading balances, and a backup that could not be checked is asked again next time`() {
        val check = ScriptedNetworkCheck(com.trenching.bot.console.solana.accounts.domain.NetworkCheck.Unknown)
        val checked = directory(store = store, clock = clock, network = check)
        val withCheck = RpcAccountRefresh(checked, balances, { false }, clock)
        balances.set(RpcAccountKey(1), BalanceRead.Read(balance(0)))
        balances.set(RpcAccountKey(2), BalanceRead.Read(balance(900_000)))

        withCheck.refresh()
        assertEquals(RpcEndpointChoice.OutOfCredits, checked.choose())

        check.result = com.trenching.bot.console.solana.accounts.domain.NetworkCheck.Mainnet
        withCheck.refresh()

        assertEquals(listOf(RpcAccountKey(2), RpcAccountKey(2)), check.asked.toList())
        assertEquals("account-2", (checked.choose() as RpcEndpointChoice.Use).target.account)
    }

    @Test
    fun `an unexpected failure is logged by its class name alone, never its message`() {
        val secret = "https://rpc.example.test/?api-key=LEAKED-KEY-123"
        val failing = RpcAccountBalances { error(secret) }
        val isolated = RpcAccountRefresh(directory, failing, RpcAccountHealth { false }, clock)

        com.trenching.bot.notification.LogCapture().use { logs ->
            isolated.refresh()

            assertEquals(2, logs.at(ch.qos.logback.classic.Level.WARN).size)
            assertEquals(false, logs.everything().contains("LEAKED-KEY-123"))
            assertEquals(true, logs.everything().contains("IllegalStateException"))
        }
    }

    @Test
    fun `one account failing unexpectedly does not stop the other`() {
        val failing = RpcAccountBalances { account -> if (account == RpcAccountKey(1)) error("boom") else BalanceRead.Read(balance(42)) }
        val isolated = RpcAccountRefresh(directory, failing, RpcAccountHealth { false }, clock)

        isolated.refresh()

        assertEquals(42L, directory.snapshot().accounts.last().state.balance?.creditsRemaining)
    }

    private val threeStore = InMemoryRpcAccountStore()
    private val threeDirectory = directory(configs = RpcAccountTestData.three(), store = threeStore, clock = clock)

    private fun threeRefresh(reads: RpcAccountBalances) = RpcAccountRefresh(threeDirectory, reads, { asked += it.key; answers }, clock)

    @Test
    fun `a refresh reads every one of three accounts, and a failed read of one does not stop the others`() {
        balances.set(RpcAccountKey(1), BalanceRead.Unavailable(BalanceProblem.AUTHENTICATION))
        balances.set(RpcAccountKey(2), BalanceRead.Read(balance(300_000)))
        balances.set(RpcAccountKey(3), BalanceRead.Read(balance(600_000)))

        threeRefresh(balances).refresh()

        val states = threeDirectory.snapshot().accounts.map { it.state }
        assertEquals(listOf(null, 300_000L, 600_000L), states.map { it.balance?.creditsRemaining })
        assertEquals(listOf(BalanceProblem.AUTHENTICATION, null, null), states.map { it.balanceProblem })
    }

    @Test
    fun `the hourly health question is kept per account`() {
        threeDirectory.exhausted("account-1")
        threeDirectory.exhausted("account-2")
        val unreadable = FixtureRpcAccountBalances(
            mapOf(
                RpcAccountKey(1) to BalanceRead.Unavailable(BalanceProblem.NO_PROJECT_ID),
                RpcAccountKey(2) to BalanceRead.Unavailable(BalanceProblem.NO_PROJECT_ID),
                RpcAccountKey(3) to BalanceRead.Read(balance(500_000)),
            ),
        )
        val three = threeRefresh(unreadable)

        three.refresh()
        clock.now = clock.now.plus(Duration.ofMinutes(30))
        three.refresh()
        assertEquals(listOf(RpcAccountKey(1), RpcAccountKey(2)), asked, "each out account is asked once, the one with a readable balance never")

        clock.now = clock.now.plus(Duration.ofMinutes(31))
        answers = true
        three.refresh()

        assertEquals(listOf(RpcAccountKey(1), RpcAccountKey(2), RpcAccountKey(1), RpcAccountKey(2)), asked)
        assertEquals("account-1", (threeDirectory.choose() as RpcEndpointChoice.Use).target.account)
    }

    @Test
    fun `a refresh first asks for the accounts to be loaded again, and goes on when that fails`() {
        var reloads = 0
        val reloading = RpcAccountRefresh(directory, balances, { _ -> false }, clock) { reloads++; error("database is down") }
        balances.set(RpcAccountKey(1), BalanceRead.Read(balance(800_000)))

        reloading.refresh()

        assertEquals(1, reloads)
        assertEquals(800_000L, directory.snapshot().accounts.first().state.balance?.creditsRemaining)
    }
}
