package com.trenching.bot.console.solana.accounts

import com.trenching.bot.chaincapture.RpcEndpointChoice
import com.trenching.bot.console.solana.accounts.application.AddAccountCommand
import com.trenching.bot.console.solana.accounts.application.AddAccountResult
import com.trenching.bot.console.solana.accounts.application.RemoveAccountResult
import com.trenching.bot.console.solana.accounts.application.RenameAccountResult
import com.trenching.bot.console.solana.accounts.application.ReorderAccountsResult
import com.trenching.bot.console.solana.accounts.application.RpcAccountBalances
import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.application.RpcAccountNetworkCheck
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsLoader
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsService
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsTransaction
import com.trenching.bot.console.solana.accounts.application.RpcAccountStanding
import com.trenching.bot.console.solana.accounts.application.CredentialCipher
import com.trenching.bot.console.solana.accounts.application.SealedCredentials
import com.trenching.bot.console.solana.accounts.application.StoredRpcAccount
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.BalanceProblem
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.NetworkCheck
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.infrastructure.crypto.NoCredentialCipher
import com.trenching.bot.notification.NotificationLink
import org.springframework.dao.DataIntegrityViolationException
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** Adding, renaming, reordering and removing accounts (plan 20261210, Rules 1 to 12 and 19) against fakes: no database, no provider. */
class RpcAccountSettingsServiceTest {
    private val clock = TestClock()
    private val cipher = TestCredentialCipher.create()
    private val settings = InMemoryRpcAccountSettingsRows()
    private val store = InMemoryRpcAccountStore()
    private val loader = RpcAccountSettingsLoader(settings, cipher)
    private val probes = CopyOnWriteArrayList<RpcAccountConfig>()
    private var network: NetworkCheck = NetworkCheck.Mainnet
    private var balance: BalanceRead = BalanceRead.Read(RpcAccountTestData.balance(500_000))
    private val balanceReads = CopyOnWriteArrayList<RpcAccountConfig>()
    private val networkCheck = RpcAccountNetworkCheck { probe -> probes += probe; network }
    private val balances = RpcAccountBalances { probe -> balanceReads += probe; balance }
    private val directory = RpcAccountDirectory(loader.load(), store.load(), store, networkCheck, clock, 10, 1_000, ZoneOffset.UTC)
    private val service = serviceWith(cipher)

    private fun serviceWith(cipher: CredentialCipher, directory: RpcAccountDirectory = this.directory) = RpcAccountSettingsService(
        cipher, networkCheck, balances, RpcAccountSettingsTransaction(settings, store), RpcAccountSettingsLoader(settings, cipher), store, directory, clock, HELIUS, 1_000,
    )

    private fun add(name: String = "Alpha", projectId: String = "project-1", apiKey: String = KEY_1) = service.add(AddAccountCommand(name, projectId, apiKey))

    private fun addThree() {
        add("Alpha", "project-1", KEY_1)
        add("Beta", "project-2", KEY_2)
        add("Gamma", "project-3", KEY_3)
    }

    private fun added(result: AddAccountResult) = assertIs<AddAccountResult.Added>(result).account

    private fun chosen() = (directory.choose() as? RpcEndpointChoice.Use)?.target?.account

    private fun names() = directory.snapshot().accounts.map { it.projectName }

    private fun switches() = store.published.filter { it.key.startsWith("RPC_ACCOUNT_SWITCHED|") }

    private fun importedAt(
        position: Int,
        network: AccountNetwork = AccountNetwork.UNVERIFIED,
        secret: ByteArray? = null,
        endpoint: String = "https://imported$position.example.test/?api-key=IMPORTED-KEY-000$position",
    ) {
        val sealed = SealedCredentials(cipher, endpoint, null)
        settings.insert(
            StoredRpcAccount(
                RpcAccountKey(position.toLong()), position, "Imported $position", secret ?: sealed.endpointSecret, sealed.endpointFingerprint, null, null,
                sealed.keyHint, "imported$position.example.test", network, true, clock.now,
            ),
        )
    }

    private fun refresh() = directory.replaceAccounts(loader.load(), store.load())

    @Test
    fun `an account is added last with the next id, a hint of its key, the balance it was read with and an endpoint built on the Helius address`() {
        val first = added(add("Alpha", "project-1", KEY_1))
        val second = added(add("Beta", "project-2", KEY_2))

        assertEquals(listOf("account-1", "account-2"), listOf(first.key.label, second.key.label))
        assertEquals(listOf(1, 2), listOf(first.position, second.position))
        assertEquals("aaaa", first.keyHint)
        assertEquals("helius.example.test", first.host)
        assertEquals(clock.now, first.addedAt)
        assertEquals(500_000L, first.state.balance?.creditsRemaining)
        assertEquals(RpcAccountStanding.ACTIVE, first.standing)
        assertEquals(RpcAccountStanding.STANDBY, second.standing)
        assertEquals("$HELIUS/?api-key=$KEY_1", probes.first().endpoint)
        assertEquals("project-1", balanceReads.first().projectId)
        assertEquals(AccountNetwork.MAINNET, settings.active().first().network)
        assertEquals(2, store.rows.size)
    }

    @Test
    fun `the stored secrets are sealed, and capture uses the new account at once`() {
        add()

        val stored = settings.active().single()

        assertFalse(String(stored.endpointSecret, Charsets.ISO_8859_1).contains(KEY_1))
        assertEquals("$HELIUS/?api-key=$KEY_1", cipher.decrypt(stored.endpointSecret))
        assertEquals("project-1", cipher.decrypt(requireNotNull(stored.projectIdSecret)))
        assertEquals("account-1", chosen())
    }

    @Test
    fun `an id is one more than the highest ever used, so a removed account's id is never given again`() {
        addThree()
        service.remove(RpcAccountKey(3))

        assertEquals(RpcAccountKey(4), added(add("Delta", "project-4", KEY_4)).key)
    }

    @Test
    fun `each field is accepted at its limits and refused just past them, naming the field and never its value`() {
        assertIs<AddAccountResult.Added>(add("N", "p", "k".repeat(16)))
        assertIs<AddAccountResult.Added>(add("n".repeat(64) + "", "p".repeat(128), "k".repeat(127) + "-"))
        assertIs<AddAccountResult.Added>(add("Third", "p3", "k".repeat(15) + "_" + "z".repeat(112)))
        assertEquals(3, settings.active().size)

        assertInvalid("projectName", add(" ", "p9", "x".repeat(20)))
        assertInvalid("projectName", add("n".repeat(65), "p9", "x".repeat(20)))
        assertInvalid("projectName", add("bad\nname", "p9", "x".repeat(20)))
        assertInvalid("projectId", add("Ok", "", "x".repeat(20)))
        assertInvalid("projectId", add("Ok", "p".repeat(129), "x".repeat(20)))
        assertInvalid("apiKey", add("Ok", "p9", "k".repeat(15)))
        assertInvalid("apiKey", add("Ok", "p9", "k".repeat(129)))
        assertInvalid("apiKey", add("Ok", "p9", "key with spaces!!"))
        assertEquals(3, settings.active().size)
        assertEquals(3, probes.size)
    }

    private fun assertInvalid(field: String, result: AddAccountResult) {
        val invalid = assertIs<AddAccountResult.Invalid>(result)
        assertEquals(setOf(field), invalid.fields.keys)
    }

    @Test
    fun `a field that is missing, or only spaces, is invalid, and the values are trimmed`() {
        val result = service.add(AddAccountCommand(null, null, null))
        assertEquals(setOf("projectName", "projectId", "apiKey"), assertIs<AddAccountResult.Invalid>(result).fields.keys)

        val trimmed = added(service.add(AddAccountCommand("  Alpha  ", " p ", "  $KEY_1  ")))

        assertEquals("Alpha", trimmed.projectName)
        assertEquals("$HELIUS/?api-key=$KEY_1", probes.last().endpoint)
    }

    @Test
    fun `a refusal never repeats what was typed`() {
        val fields = assertIs<AddAccountResult.Invalid>(add("n".repeat(65), "project-secret-value", "short")).fields

        assertTrue(fields.values.none { it.contains("short") || it.contains("project-secret-value") })
    }

    @Test
    fun `a name that differs only in case is taken`() {
        add("Alpha", "project-1", KEY_1)

        assertEquals(AddAccountResult.NameTaken, add("ALPHA", "project-2", KEY_2))
        assertEquals(1, settings.active().size)
    }

    @Test
    fun `the same key under another name and project is taken, and so is the same project under another key`() {
        add("Alpha", "project-1", KEY_1)

        assertEquals(AddAccountResult.KeyTaken, add("Beta", "project-2", KEY_1))
        assertEquals(AddAccountResult.ProjectTaken, add("Beta", "project-1", KEY_2))
        assertEquals(1, settings.active().size)
    }

    @Test
    fun `a duplicate is found before the provider is asked`() {
        add()
        probes.clear()

        add("Other", "project-2", KEY_1)

        assertTrue(probes.isEmpty())
        assertEquals(1, balanceReads.size)
    }

    @Test
    fun `a key the provider refuses, another network and no answer store nothing and read no balance`() {
        network = NetworkCheck.Refused
        assertEquals(AddAccountResult.KeyRefused, add())
        network = NetworkCheck.OtherNetwork
        assertEquals(AddAccountResult.WrongNetwork, add())
        network = NetworkCheck.Unknown
        assertEquals(AddAccountResult.ProviderUnavailable, add())

        assertTrue(settings.active().isEmpty())
        assertTrue(store.rows.isEmpty())
        assertTrue(balanceReads.isEmpty())
        assertEquals(RpcEndpointChoice.NotConfigured, directory.choose())
    }

    @Test
    fun `a project id that belongs to another key stores nothing`() {
        balance = BalanceRead.Unavailable(BalanceProblem.INVALID_PROJECT)

        assertEquals(AddAccountResult.ProjectMismatch, add())

        assertTrue(settings.active().isEmpty())
        assertTrue(store.rows.isEmpty())
    }

    @Test
    fun `an admin API that is off, rate limited or out of reach stores the account with that problem`() {
        listOf(BalanceProblem.ADMIN_API_DISABLED, BalanceProblem.RATE_LIMITED, BalanceProblem.UNAVAILABLE).forEachIndexed { index, problem ->
            balance = BalanceRead.Unavailable(problem)

            val account = added(add("Account $index", "project-$index", "key-$index".padEnd(20, 'q')))

            assertEquals(problem, account.state.balanceProblem)
            assertNull(account.state.balance)
            assertEquals(clock.now, account.state.balanceCheckedAt)
        }
        assertEquals(3, settings.active().size)
    }

    @Test
    fun `an account read with no credits is added out of credits`() {
        balance = BalanceRead.Read(RpcAccountTestData.balance(0))

        val account = added(add())

        assertEquals(RpcAccountStanding.OUT_OF_CREDITS, account.standing)
        assertEquals(clock.now, account.state.outOfCreditsSince)
    }

    @Test
    fun `the twenty-first account is refused and nothing is asked of the provider`() {
        (1..20).forEach { assertIs<AddAccountResult.Added>(add("Account $it", "project-$it", "key-$it".padEnd(20, 'k'))) }
        probes.clear()

        assertEquals(AddAccountResult.LimitReached, add("Account 21", "project-21", "key-21".padEnd(20, 'k')))

        assertEquals(20, settings.active().size)
        assertTrue(probes.isEmpty())
    }

    @Test
    fun `without a secrets key every change is refused, the stored accounts list as unreadable and capture holds`() {
        addThree()
        val unreadable = RpcAccountDirectory(RpcAccountSettingsLoader(settings, NoCredentialCipher).load(), store.load(), store, networkCheck, clock, 10, 1_000, ZoneOffset.UTC)
        val without = serviceWith(NoCredentialCipher, unreadable)

        assertFalse(without.canEdit())
        assertTrue(service.canEdit())
        assertEquals(AddAccountResult.SecretsKeyMissing, without.add(AddAccountCommand("Delta", "project-4", KEY_4)))
        assertEquals(RenameAccountResult.SecretsKeyMissing, without.rename(RpcAccountKey(1), "Renamed"))
        assertEquals(RemoveAccountResult.SecretsKeyMissing, without.remove(RpcAccountKey(1)))
        assertEquals(ReorderAccountsResult.SecretsKeyMissing, without.reorder(listOf(RpcAccountKey(3), RpcAccountKey(2), RpcAccountKey(1))))

        assertEquals(3, settings.active().size)
        assertEquals(List(3) { RpcAccountStanding.UNREADABLE }, unreadable.snapshot().accounts.map { it.standing })
        assertNull(unreadable.snapshot().active)
        assertEquals(RpcEndpointChoice.NotConfigured, unreadable.choose())
    }

    @Test
    fun `a command and its parts show the project name and never the key`() {
        val command = AddAccountCommand("Alpha", "project-1", KEY_1)

        assertEquals("AddAccountCommand(projectName=Alpha)", command.toString())
        assertFalse(settings.active().toString().contains(KEY_1))
    }

    @Test
    fun `removing the account in use moves capture to the next one with one message, and the positions close up`() {
        addThree()
        store.published.clear()

        assertEquals(RemoveAccountResult.Removed, service.remove(RpcAccountKey(1)))

        assertEquals("account-2", chosen())
        assertEquals(listOf("Beta", "Gamma"), names())
        assertEquals(listOf(1, 2), settings.active().map { it.position })
        assertEquals(listOf(1, 2), directory.configs().configured.map { it.position })
        assertEquals(1, switches().size)
        assertTrue(switches().single().key.startsWith("RPC_ACCOUNT_SWITCHED|account-1|account-2|"))
        assertNull(store.rows[RpcAccountKey(1)])
    }

    @Test
    fun `removing the account in use verifies the one that takes over first, so the message names it`() {
        importedAt(1, AccountNetwork.MAINNET)
        importedAt(2)
        refresh()
        store.published.clear()
        probes.clear()

        service.remove(RpcAccountKey(1))

        assertEquals(listOf(RpcAccountKey(2)), probes.map { it.key })
        assertEquals("account-2", chosen())
        assertEquals(1, switches().size)
        assertTrue(switches().single().title.contains("Imported 2"), switches().single().title)
    }

    @Test
    fun `removing an account that is not in use asks the provider nothing and sends no message`() {
        addThree()
        store.published.clear()
        probes.clear()

        service.remove(RpcAccountKey(3))

        assertTrue(probes.isEmpty())
        assertTrue(store.published.isEmpty())
        assertEquals("account-1", chosen())
    }

    @Test
    fun `removing the only account leaves nothing to capture with`() {
        add()
        store.published.clear()

        assertEquals(RemoveAccountResult.Removed, service.remove(RpcAccountKey(1)))

        assertEquals(RpcEndpointChoice.NotConfigured, directory.choose())
        assertTrue(settings.active().isEmpty())
        assertTrue(store.rows.isEmpty())
        assertEquals(1, switches().size)
        assertEquals("No RPC account is stored", switches().single().title)
        assertEquals(listOf(NotificationLink("Accounts page", "/accounts")), switches().single().links)
        assertTrue(switches().single().lines.none { it.contains("credits again") }, switches().single().lines.toString())
    }

    @Test
    fun `removing twice answers removed and then not found, and an unknown account is not found`() {
        addThree()

        assertEquals(RemoveAccountResult.Removed, service.remove(RpcAccountKey(2)))
        assertEquals(RemoveAccountResult.NotFound, service.remove(RpcAccountKey(2)))
        assertEquals(RemoveAccountResult.NotFound, service.remove(RpcAccountKey(99)))
        assertEquals(listOf("Alpha", "Gamma"), names())
    }

    @Test
    fun `a report from a request that was in flight when its account was removed changes nothing`() {
        addThree()
        service.remove(RpcAccountKey(1))
        store.published.clear()

        directory.exhausted("account-1")
        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(RpcAccountTestData.balance(0)))
        directory.answered(RpcAccountKey(1))

        assertNull(store.rows[RpcAccountKey(1)])
        assertTrue(store.published.isEmpty())
        assertEquals("account-2", chosen())
    }

    @Test
    fun `an account is renamed in place, in any case, and keeps its key and position`() {
        addThree()
        store.published.clear()

        val renamed = assertIs<RenameAccountResult.Renamed>(service.rename(RpcAccountKey(2), "  BETA two "))

        assertEquals("BETA two", renamed.account.projectName)
        assertEquals(listOf("account-2", 2), listOf(renamed.account.key.label, renamed.account.position))
        assertEquals(listOf("Alpha", "BETA two", "Gamma"), names())
        assertEquals("beta two", settings.active()[1].projectNameKey)
        assertTrue(store.published.isEmpty())
        assertIs<RenameAccountResult.Renamed>(service.rename(RpcAccountKey(1), "ALPHA"))
    }

    @Test
    fun `a rename to another account's name, in any case, is taken and an invalid name is refused`() {
        addThree()

        assertEquals(RenameAccountResult.NameTaken, service.rename(RpcAccountKey(1), "gamma"))
        assertEquals(setOf("projectName"), assertIs<RenameAccountResult.Invalid>(service.rename(RpcAccountKey(1), " ")).fields.keys)
        assertEquals(setOf("projectName"), assertIs<RenameAccountResult.Invalid>(service.rename(RpcAccountKey(1), null)).fields.keys)
        assertEquals(listOf("Alpha", "Beta", "Gamma"), names())
    }

    @Test
    fun `a rename of an account that was removed or never existed is not found`() {
        addThree()
        service.remove(RpcAccountKey(2))

        assertEquals(RenameAccountResult.NotFound, service.rename(RpcAccountKey(2), "Back"))
        assertEquals(RenameAccountResult.NotFound, service.rename(RpcAccountKey(77), "Nowhere"))
    }

    @Test
    fun `a reorder numbers the accounts from 1 in the order given and moves capture with one message when the first one changes`() {
        addThree()
        store.published.clear()

        val result = assertIs<ReorderAccountsResult.Reordered>(service.reorder(listOf(RpcAccountKey(3), RpcAccountKey(1), RpcAccountKey(2))))

        assertEquals(listOf("Gamma", "Alpha", "Beta"), result.accounts.accounts.map { it.projectName })
        assertEquals(listOf(1, 2, 3), result.accounts.accounts.map { it.position })
        assertEquals(listOf(3, 1, 2), settings.active().map { it.key.id.toInt() })
        assertEquals("account-3", chosen())
        assertEquals(1, switches().size)
    }

    @Test
    fun `a reorder that keeps the first account sends no message`() {
        addThree()
        store.published.clear()

        service.reorder(listOf(RpcAccountKey(1), RpcAccountKey(3), RpcAccountKey(2)))

        assertEquals(listOf("Alpha", "Gamma", "Beta"), names())
        assertTrue(store.published.isEmpty())
    }

    @Test
    fun `a reorder that misses, repeats or invents a name changes nothing`() {
        addThree()
        store.published.clear()

        listOf(
            listOf(1L, 2L),
            listOf(1L, 2L, 2L),
            listOf(1L, 2L, 3L, 3L),
            listOf(1L, 2L, 4L),
            emptyList(),
        ).forEach { ids ->
            assertEquals(ReorderAccountsResult.OrderMismatch, service.reorder(ids.map(::RpcAccountKey)))
        }

        assertEquals(listOf("Alpha", "Beta", "Gamma"), names())
        assertTrue(store.published.isEmpty())
    }

    @Test
    fun `a reorder names an account that cannot be read too, and fails without it`() {
        add()
        importedAt(2, secret = byteArrayOf(9, 9, 9))
        refresh()
        assertEquals(RpcAccountStanding.UNREADABLE, directory.snapshot().accounts.last().standing)

        assertEquals(ReorderAccountsResult.OrderMismatch, service.reorder(listOf(RpcAccountKey(1))))
        val result = assertIs<ReorderAccountsResult.Reordered>(service.reorder(listOf(RpcAccountKey(2), RpcAccountKey(1))))

        assertEquals(listOf(RpcAccountStanding.UNREADABLE, RpcAccountStanding.ACTIVE), result.accounts.accounts.map { it.standing })
        assertEquals("account-1", chosen())
    }

    @Test
    fun `two adds racing for one key store one account and the other is told the key is taken`() {
        settings.beforeInsert = {
            val sealed = SealedCredentials(cipher, "$HELIUS/?api-key=$KEY_1", null)
            settings.accounts += StoredRpcAccount(
                RpcAccountKey(1), 1, "Rival", sealed.endpointSecret, sealed.endpointFingerprint, null, null, "aaaa", "helius.example.test",
                AccountNetwork.MAINNET, false, clock.now,
            )
        }

        assertEquals(AddAccountResult.KeyTaken, add("Alpha", "project-1", KEY_1))

        assertEquals(listOf("Rival"), settings.active().map { it.projectName })
    }

    @Test
    fun `removing the account in use when the next one cannot be verified publishes nothing, and the message comes once it is verified`() {
        importedAt(1, AccountNetwork.MAINNET)
        importedAt(2)
        refresh()
        store.published.clear()
        network = NetworkCheck.Unknown

        assertEquals(RemoveAccountResult.Removed, service.remove(RpcAccountKey(1)))

        assertTrue(switches().isEmpty(), switches().toString())
        assertEquals(RpcEndpointChoice.OutOfCredits, directory.choose())

        network = NetworkCheck.Mainnet
        directory.verifyNetworks()

        assertEquals("account-2", chosen())
        assertEquals(1, switches().size)
        assertTrue(switches().single().key.startsWith("RPC_ACCOUNT_SWITCHED|account-1|account-2|"), switches().single().key)
        assertTrue(switches().single().title.contains("Imported 2"), switches().single().title)
    }

    @Test
    fun `moving an account that is not verified yet to the top verifies it first, so it is in use at once with one message`() {
        importedAt(1, AccountNetwork.MAINNET)
        importedAt(2)
        refresh()
        store.published.clear()
        probes.clear()

        assertIs<ReorderAccountsResult.Reordered>(service.reorder(listOf(RpcAccountKey(2), RpcAccountKey(1))))

        assertEquals(listOf(RpcAccountKey(2)), probes.map { it.key })
        assertEquals("account-2", chosen())
        assertEquals(1, switches().size)
        assertTrue(switches().single().key.startsWith("RPC_ACCOUNT_SWITCHED|account-1|account-2|"), switches().single().key)
    }

    @Test
    fun `moving an account that cannot be verified to the top changes nothing in use until it can, and a mismatch asks the provider nothing`() {
        importedAt(1, AccountNetwork.MAINNET)
        importedAt(2)
        refresh()
        store.published.clear()
        network = NetworkCheck.Unknown

        service.reorder(listOf(RpcAccountKey(2), RpcAccountKey(1)))

        assertEquals("account-1", chosen())
        assertTrue(switches().isEmpty())
        probes.clear()
        assertEquals(ReorderAccountsResult.OrderMismatch, service.reorder(listOf(RpcAccountKey(2))))
        assertTrue(probes.isEmpty())
    }

    @Test
    fun `the same key as an imported account in another form of its url is taken, whatever the host or the slash`() {
        importedAt(1, AccountNetwork.MAINNET, endpoint = "https://other-host.example.test?api-key=$KEY_1")
        refresh()

        assertEquals(AddAccountResult.KeyTaken, add("Alpha", "project-1", KEY_1))
        assertEquals(1, settings.active().size)
        assertIs<AddAccountResult.Added>(add("Beta", "project-2", KEY_2))
    }

    @Test
    fun `a stored change whose list could not be loaded is answered as stored, and the directory converges on the next reload`() {
        addThree()
        store.published.clear()
        store.failingLoad = true

        assertEquals(RemoveAccountResult.Removed, service.remove(RpcAccountKey(1)))

        assertEquals(listOf(2L, 3L), settings.active().map { it.key.id })
        assertEquals("account-1", chosen())

        store.failingLoad = false
        service.reloadIfStale()

        assertEquals("account-2", chosen())
        assertEquals(listOf("Beta", "Gamma"), names())
        assertEquals(1, switches().size)
    }

    @Test
    fun `an added account whose list could not be loaded is answered as added, and the next change loads it`() {
        add("Alpha", "project-1", KEY_1)
        store.failingLoad = true

        val account = added(add("Beta", "project-2", KEY_2))

        assertEquals(listOf("account-2", 2, "Beta"), listOf(account.key.label, account.position, account.projectName))
        assertEquals(listOf("Alpha"), names())
        assertEquals(2, settings.active().size)

        store.failingLoad = false
        add("Gamma", "project-3", KEY_3)

        assertEquals(listOf("Alpha", "Beta", "Gamma"), names())
    }

    @Test
    fun `a rename and a reorder whose list could not be loaded are answered as stored`() {
        addThree()
        store.failingLoad = true

        val renamed = assertIs<RenameAccountResult.Renamed>(service.rename(RpcAccountKey(2), "Second"))
        val reordered = assertIs<ReorderAccountsResult.Reordered>(service.reorder(listOf(RpcAccountKey(3), RpcAccountKey(2), RpcAccountKey(1))))

        assertEquals("Second", renamed.account.projectName)
        assertEquals(listOf(3, 2, 1), reordered.accounts.accounts.map { it.key.id.toInt() })
        assertEquals(listOf(1, 2, 3), reordered.accounts.accounts.map { it.position })
        assertEquals(listOf(3, 2, 1), settings.active().map { it.key.id.toInt() })
        assertEquals(listOf("Alpha", "Beta", "Gamma"), names())

        store.failingLoad = false
        service.reloadIfStale()

        assertEquals(listOf("Gamma", "Second", "Alpha"), names())
    }

    @Test
    fun `reloading when nothing failed reads nothing`() {
        addThree()
        val before = store.loads

        service.reloadIfStale()

        assertEquals(before, store.loads)
    }

    @Test
    fun `a duplicate the stored accounts do not explain is answered as a change meanwhile, never as an error`() {
        settings.beforeInsert = { throw DataIntegrityViolationException("unique key") }

        assertEquals(AddAccountResult.ChangedMeanwhile, add())

        assertTrue(settings.active().isEmpty())
        assertIs<AddAccountResult.Added>(add())
    }

    @Test
    fun `a row that lost its position or its endpoint is listed as unreadable, holds its name, and can be removed`() {
        importedAt(1, AccountNetwork.MAINNET)
        importedAt(2, secret = ByteArray(0))
        refresh()

        assertEquals(listOf(RpcAccountStanding.ACTIVE, RpcAccountStanding.UNREADABLE), directory.snapshot().accounts.map { it.standing })
        assertEquals(AddAccountResult.NameTaken, add("Imported 2", "project-9", KEY_2))
        assertEquals(RemoveAccountResult.Removed, service.remove(RpcAccountKey(2)))
        assertIs<AddAccountResult.Added>(add("Imported 2", "project-9", KEY_2))
    }

    private companion object {
        const val HELIUS = "https://helius.example.test"
        const val KEY_1 = "test-key-aaaaaaaaaaaaaaaa"
        const val KEY_2 = "test-key-bbbbbbbbbbbbbbbb"
        const val KEY_3 = "test-key-cccccccccccccccc"
        const val KEY_4 = "test-key-dddddddddddddddd"
    }
}
