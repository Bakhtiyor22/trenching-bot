package com.trenching.bot.console.solana.accounts

import ch.qos.logback.classic.Level
import com.trenching.bot.console.solana.accounts.application.ImportCandidate
import com.trenching.bot.console.solana.accounts.application.ImportOutcome
import com.trenching.bot.console.solana.accounts.application.RpcAccountImport
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsLoader
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.infrastructure.crypto.NoCredentialCipher
import com.trenching.bot.notification.LogCapture
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class RpcAccountImportTest {
    private val rows = InMemoryRpcAccountSettingsRows()
    private val cipher = TestCredentialCipher.create()
    private val import = RpcAccountImport(rows, cipher, TestClock())

    private val primary = ImportCandidate(RpcAccountTestData.PRIMARY_URL, "primary.example.test", RpcAccountTestData.PRIMARY_PROJECT, trusted = true)
    private val backup = ImportCandidate(RpcAccountTestData.BACKUP_URL, "backup.example.test", RpcAccountTestData.BACKUP_PROJECT, trusted = false)

    @Test
    fun `the two accounts are stored sealed as positions 1 and 2, the first trusted and the second unverified`() {
        assertEquals(ImportOutcome.Imported(2), import.importOnce(listOf(primary, backup)))

        val stored = rows.active()
        assertEquals(listOf(1, 2), stored.map { it.position })
        assertEquals(listOf("Account 1", "Account 2"), stored.map { it.projectName })
        assertEquals(listOf(AccountNetwork.MAINNET, AccountNetwork.UNVERIFIED), stored.map { it.network })
        assertEquals(listOf(true, true), stored.map { it.imported })
        assertEquals(listOf("0001", "0002"), stored.map { it.keyHint })
        assertEquals(RpcAccountTestData.PRIMARY_URL, cipher.decrypt(stored[0].endpointSecret))
        assertEquals(RpcAccountTestData.BACKUP_PROJECT, stored[1].projectIdSecret?.let(cipher::decrypt))
        assertEquals(cipher.fingerprint(RpcAccountTestData.PRIMARY_KEY), stored[0].endpointFingerprint)
        assertFalse(String(stored[0].endpointSecret, Charsets.ISO_8859_1).contains("api-key"))
    }

    @Test
    fun `the stored accounts load back as usable accounts with their networks`() {
        import.importOnce(listOf(primary, backup))

        val loaded = RpcAccountSettingsLoader(rows, cipher).load()

        assertEquals(listOf("account-1", "account-2"), loaded.configs.configured.map { it.key.label })
        assertEquals(RpcAccountTestData.BACKUP_URL, loaded.configs.configured[1].endpoint)
        assertEquals(AccountNetwork.MAINNET, loaded.networkOf(loaded.configs.configured[0].key))
        assertEquals(AccountNetwork.UNVERIFIED, loaded.networkOf(loaded.configs.configured[1].key))
        assertTrue(loaded.unreadable.isEmpty())
    }

    @Test
    fun `a second run stores nothing`() {
        import.importOnce(listOf(primary, backup))

        assertEquals(ImportOutcome.AlreadyDone, import.importOnce(listOf(primary, backup)))
        assertEquals(2, rows.active().size)
    }

    @Test
    fun `after every account was removed the variables are not read again`() {
        import.importOnce(listOf(primary, backup))
        rows.accounts.clear()

        assertEquals(ImportOutcome.AlreadyDone, import.importOnce(listOf(primary, backup)))
        assertTrue(rows.active().isEmpty())
    }

    @Test
    fun `an imported endpoint without an api key has an empty hint, and no project id stores none`() {
        import.importOnce(listOf(ImportCandidate("https://rpc.example.test/", "rpc.example.test", null, trusted = true)))

        val stored = rows.active().single()
        assertEquals("", stored.keyHint)
        assertEquals(cipher.fingerprint("https://rpc.example.test/"), stored.endpointFingerprint)
        assertEquals(null, stored.projectIdSecret)
        assertEquals(null, stored.projectIdFingerprint)
    }

    @Test
    fun `with no variable nothing is stored and a later run may still import`() {
        assertEquals(ImportOutcome.NothingToImport, import.importOnce(emptyList()))
        assertEquals(ImportOutcome.Imported(1), import.importOnce(listOf(primary)))
    }

    @Test
    fun `without a secrets key nothing is imported and one warning says so without a value`() {
        LogCapture().use { logs ->
            val outcome = RpcAccountImport(rows, NoCredentialCipher, TestClock()).importOnce(listOf(primary, backup))

            assertEquals(ImportOutcome.NoSecretsKey, outcome)
            assertTrue(rows.active().isEmpty())
            val warnings = logs.at(Level.WARN)
            assertEquals(1, warnings.size, warnings.toString())
            assertFalse(warnings.joinToString().let { it.contains("example") || it.contains("KEY-000") || it.contains("project") })
        }
    }

    @Test
    fun `an account sealed under another key loads as unreadable and is never offered`() {
        import.importOnce(listOf(primary, backup))
        val otherKey = com.trenching.bot.console.solana.accounts.infrastructure.crypto.AesGcmCredentialCipher(ByteArray(32) { 5 }, java.security.SecureRandom())

        val loaded = RpcAccountSettingsLoader(rows, otherKey).load()

        assertTrue(loaded.configs.configured.isEmpty())
        assertEquals(listOf("account-1", "account-2"), loaded.unreadable.map { it.key.label })
        assertEquals(listOf("Account 1", "Account 2"), loaded.unreadable.map { it.projectName })
    }

    @Test
    fun `the same api key written as another url has the same fingerprint, so one key is one account`() {
        import.importOnce(listOf(ImportCandidate("https://other.example.test?api-key=${RpcAccountTestData.PRIMARY_KEY}", "other.example.test", null, trusted = true)))

        assertEquals(cipher.fingerprint(RpcAccountTestData.PRIMARY_KEY), rows.active().single().endpointFingerprint)
    }
}
