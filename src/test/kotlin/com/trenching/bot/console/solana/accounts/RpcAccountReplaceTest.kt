package com.trenching.bot.console.solana.accounts

import ch.qos.logback.classic.Level
import com.trenching.bot.chaincapture.RpcEndpointChoice
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.NOW
import com.trenching.bot.console.solana.accounts.application.RpcAccountStanding
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.console.solana.accounts.domain.StoredRpcAccounts
import com.trenching.bot.console.solana.accounts.domain.UnreadableRpcAccount
import com.trenching.bot.notification.LogCapture
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** `replaceAccounts`: the list changes under the lock, one message only when the account in use changes, and nothing for an account that is gone. */
class RpcAccountReplaceTest {
    private val clock = TestClock()
    private val store = InMemoryRpcAccountStore()
    private val network = ScriptedNetworkCheck()
    private val primary = RpcAccountTestData.primary()
    private val backup = RpcAccountTestData.backup()
    private val third = RpcAccountTestData.third()

    private fun accounts(vararg ordered: RpcAccountConfig, mainnet: Set<Long> = ordered.map { it.key.id }.toSet()) =
        StoredRpcAccounts(
            RpcAccountConfigs(ordered.mapIndexed { index, config -> config.at(index + 1) }),
            ordered.associate { it.key to if (it.key.id in mainnet) AccountNetwork.MAINNET else AccountNetwork.UNVERIFIED },
            emptyList(),
        )

    private fun RpcAccountConfig.at(position: Int) = RpcAccountConfig(key, position, endpoint, host, projectId, projectName, keyHint, addedAt)

    private fun directoryOf(stored: StoredRpcAccounts) = directory(configs = stored.configs, accounts = stored, store = store, clock = clock, network = network)

    private fun chosen(directory: com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory) =
        (directory.choose() as? RpcEndpointChoice.Use)?.target?.account

    @Test
    fun `an account added at the end changes nothing in use and publishes no message`() {
        val directory = directoryOf(accounts(primary, backup))

        directory.replaceAccounts(accounts(primary, backup, third), emptyList())

        assertEquals("account-1", chosen(directory))
        assertEquals(listOf("account-1", "account-2", "account-3"), directory.configs().configured.map { it.key.label })
        assertTrue(store.published.isEmpty())
    }

    @Test
    fun `removing the account in use moves capture to the next one with one message`() {
        val directory = directoryOf(accounts(primary, backup, third))

        directory.replaceAccounts(accounts(backup, third), emptyList())

        assertEquals("account-2", chosen(directory))
        assertEquals(listOf(1, 2), directory.configs().configured.map { it.position })
        assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|account-2|$NOW"), store.published.map { it.key })
        assertEquals("RPC moved to Beta (account 1 of 2)", store.published.single().title)
    }

    @Test
    fun `removing the last account makes the directory not configured, with one message`() {
        val directory = directoryOf(accounts(primary))

        directory.replaceAccounts(StoredRpcAccounts.NONE, emptyList())

        assertEquals(RpcEndpointChoice.NotConfigured, directory.choose())
        assertFalse(directory.configured())
        assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|none|$NOW"), store.published.map { it.key })
        assertEquals("No RPC account is stored", store.published.single().title)
    }

    @Test
    fun `moving a verified account with credits to the top makes it active with one message, and a move that keeps the active one says nothing`() {
        val directory = directoryOf(accounts(primary, backup, third))

        directory.replaceAccounts(accounts(primary, third, backup), emptyList())
        assertEquals("account-1", chosen(directory))
        assertTrue(store.published.isEmpty())

        directory.replaceAccounts(accounts(third, primary, backup), emptyList())

        assertEquals("account-3", chosen(directory))
        assertEquals(listOf("RPC_ACCOUNT_SWITCHED|account-1|account-3|$NOW"), store.published.map { it.key })
        assertEquals(listOf("account-3", "account-1", "account-2"), directory.snapshot().accounts.map { it.key.label })
    }

    @Test
    fun `an account that stays keeps its state and the network this process knows`() {
        val directory = directoryOf(accounts(primary, backup, mainnet = setOf(1L)))
        directory.exhausted("account-1")
        directory.verifyNetworks()
        store.published.clear()

        directory.replaceAccounts(accounts(backup, primary, mainnet = setOf(1L)), emptyList())

        val standing = directory.snapshot().accounts.associate { it.key.label to it.standing }
        assertEquals(RpcAccountStanding.ACTIVE, standing["account-2"])
        assertEquals(RpcAccountStanding.OUT_OF_CREDITS, standing["account-1"])
        assertTrue(store.published.isEmpty(), "account 2 was already in use")
    }

    @Test
    fun `an exhaustion, a balance or a network report for an account that is gone is ignored`() {
        val directory = directoryOf(accounts(primary, backup))
        directory.replaceAccounts(accounts(backup), emptyList())
        store.saves.clear()
        store.published.clear()

        directory.exhausted("account-1")
        directory.answered(RpcAccountKey(1))

        assertEquals("account-2", chosen(directory))
        assertTrue(store.saves.isEmpty())
        assertTrue(store.published.isEmpty())
    }

    @Test
    fun `the state of a new account comes from the stored rows, or starts fresh`() {
        val directory = directoryOf(accounts(primary))
        val stored = RpcAccountState.fresh(RpcAccountKey(2), NOW).copy(outOfCreditsSince = NOW.minusSeconds(5))

        directory.replaceAccounts(accounts(primary, backup, third), listOf(stored))

        val byKey = directory.snapshot().accounts.associate { it.key.label to it.state.outOfCreditsSince }
        assertEquals(NOW.minusSeconds(5), byKey["account-2"])
        assertNull(byKey["account-3"])
    }

    @Test
    fun `a request that already holds an endpoint is not affected by the removal of its account`() {
        val directory = directoryOf(accounts(primary, backup))
        val inFlight = (directory.choose() as RpcEndpointChoice.Use).target

        directory.replaceAccounts(accounts(backup), emptyList())

        assertEquals(RpcAccountTestData.PRIMARY_URL, inFlight.endpoint)
        assertEquals("account-2", chosen(directory))
    }

    @Test
    fun `a network found for an account is stored with it, so a restart does not check again`() {
        val directory = directoryOf(accounts(primary, backup, mainnet = setOf(1L)))

        directory.verifyNetworks()

        assertEquals(AccountNetwork.MAINNET, store.networks[RpcAccountKey(2)])
        assertEquals(listOf(RpcAccountKey(2)), network.asked.toList())
    }

    @Test
    fun `an unreadable account is listed in position order, never used and logged once with its label only`() {
        val unreadable = UnreadableRpcAccount(RpcAccountKey(9), 2, "Lost", "lost.example.test", "ZZZZ", java.time.Instant.EPOCH)
        LogCapture().use { logs ->
            val stored = StoredRpcAccounts(RpcAccountConfigs(listOf(primary, backup.at(3))), mapOf(primary.key to AccountNetwork.MAINNET), listOf(unreadable))
            val directory = directoryOf(stored)

            assertEquals("account-1", chosen(directory))
            assertEquals(listOf("account-1", "account-9", "account-2"), directory.snapshot().accounts.map { it.key.label })
            assertEquals(RpcAccountStanding.UNREADABLE, directory.snapshot().accounts[1].standing)
            assertEquals(1, logs.at(Level.WARN).size, logs.everything())
            assertTrue(logs.everything().contains("account-9"))
            assertFalse(logs.everything().contains("Lost") || logs.everything().contains("ZZZZ") || logs.everything().contains("example"))
        }
    }

    @Test
    fun `only unreadable accounts means nothing can be used`() {
        val unreadable = UnreadableRpcAccount(RpcAccountKey(1), 1, "Lost", "lost.example.test", "", java.time.Instant.EPOCH)
        val directory = directoryOf(StoredRpcAccounts(RpcAccountConfigs.NONE, emptyMap(), listOf(unreadable)))

        assertEquals(RpcEndpointChoice.NotConfigured, directory.choose())
        assertFalse(directory.configured())
        assertEquals(1, directory.snapshot().accounts.size)
    }
}
