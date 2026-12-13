package com.trenching.bot.console.config

import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class SolanaRpcPropertiesTest {
    private val first = "https://first.example.test/?api-key=FIRST-SECRET-1"
    private val second = "https://second.example.test/?api-key=SECOND-SECRET-2"

    private fun failure(create: () -> Any): String = assertFailsWith<IllegalArgumentException> { create() }.message.orEmpty()

    @Test
    fun `nothing is configured by default and the helius address is the documented one`() {
        val none = SolanaRpcProperties()

        assertNull(none.import.primaryRpcUrl)
        assertNull(none.import.backupRpcUrl)
        assertNull(none.import.primaryProjectId)
        assertNull(none.import.backupProjectId)
        assertEquals("https://mainnet.helius-rpc.com", none.heliusRpcUrl)
    }

    @Test
    fun `the import values are stored trimmed and blank means not set`() {
        val import = SolanaImportProperties(" $first ", "   ", " P1 ", "")

        assertEquals(first, import.primaryRpcUrl)
        assertNull(import.backupRpcUrl)
        assertEquals("P1", import.primaryProjectId)
        assertNull(import.backupProjectId)
    }

    @Test
    fun `the same url or project id for both import accounts fails naming both properties and never a value`() {
        val sameUrl = failure { SolanaImportProperties(first, " $first ") }
        val sameProject = failure { SolanaImportProperties(first, second, "PROJECT-ID-ONE", "PROJECT-ID-ONE") }

        assertTrue(sameUrl.contains("primary-rpc-url") && sameUrl.contains("backup-rpc-url"), sameUrl)
        assertTrue(sameProject.contains("primary-project-id") && sameProject.contains("backup-project-id"), sameProject)
        assertFalse(sameUrl.contains("SECRET") || sameUrl.contains("example") || sameProject.contains("PROJECT-ID-ONE"))
    }

    @Test
    fun `each import url is checked with the transport's rule and a failure names its own property`() {
        listOf("http://rpc.example.test/k", "https://user:pw@rpc.example.test/k", "https://rpc.example.test/k#frag", "ftp://rpc.example.test", "not a url").forEach { bad ->
            val primary = failure { SolanaImportProperties(primaryRpcUrl = bad) }
            val backup = failure { SolanaImportProperties(primaryRpcUrl = first, backupRpcUrl = bad) }

            assertTrue(primary.startsWith("trenching.solana.import.primary-rpc-url "), primary)
            assertTrue(backup.startsWith("trenching.solana.import.backup-rpc-url "), backup)
            assertFalse(primary.contains("example") || backup.contains("example"))
        }
        SolanaImportProperties(" http://localhost:8899/ ", "http://127.0.0.1:8900")
    }

    @Test
    fun `the helius address is trimmed, loses a trailing slash and must be https unless it is this machine`() {
        assertEquals("https://helius.example.test", SolanaRpcProperties(heliusRpcUrl = " https://helius.example.test/ ").heliusRpcUrl)
        SolanaRpcProperties(heliusRpcUrl = "http://localhost:8899")
        listOf("http://helius.example.test", "ftp://helius.example.test", "not a url", "  ").forEach { bad ->
            val message = failure { SolanaRpcProperties(heliusRpcUrl = bad) }

            assertTrue(message.startsWith("trenching.solana.helius-rpc-url "), message)
            assertFalse(message.contains("example"), message)
        }
    }

    @Test
    fun `printing the properties shows no url, project id or key`() {
        val properties = SolanaRpcProperties(import = SolanaImportProperties(first, second, "PROJECT-ID-ONE", "PROJECT-ID-TWO"))

        listOf(properties.toString(), properties.import.toString(), properties.usage.toString()).forEach {
            assertFalse(it.contains("SECRET") || it.contains("PROJECT-ID") || it.contains("example"), it)
        }
    }

    @Test
    fun `the usage defaults are the documented ones`() {
        val usage = SolanaUsageProperties()

        assertEquals("https://admin-api.helius.xyz", usage.baseUrl)
        assertEquals(Duration.ofMinutes(15), usage.refreshInterval)
        assertEquals(10, usage.lowBalancePercent)
        assertEquals(1_000L, usage.resumeCredits)
    }

    @Test
    fun `a usage base url is stored trimmed and must be https unless it is this machine`() {
        assertEquals("https://admin.example.test", SolanaUsageProperties(baseUrl = "  https://admin.example.test \n").baseUrl)
        listOf("http://localhost:8080", "http://127.0.0.1:1", "http://[::1]:9").forEach { SolanaUsageProperties(baseUrl = it) }
        listOf("http://admin.example.test", "http://localhost.example.test", "http://127.0.0.2").forEach { remote ->
            val failure = assertFailsWith<IllegalArgumentException> { SolanaUsageProperties(baseUrl = remote) }

            assertTrue(failure.message.orEmpty().contains("trenching.solana.usage.base-url"), failure.message)
            assertFalse(failure.message.orEmpty().contains("example"))
        }
    }

    @Test
    fun `usage values that make no sense fail naming the property`() {
        listOf(
            "refresh-interval" to { SolanaUsageProperties(refreshInterval = Duration.ZERO) },
            "low-balance-percent" to { SolanaUsageProperties(lowBalancePercent = 101) },
            "low-balance-percent" to { SolanaUsageProperties(lowBalancePercent = -1) },
            "resume-credits" to { SolanaUsageProperties(resumeCredits = 0) },
            "base-url" to { SolanaUsageProperties(baseUrl = "ftp://example.test") },
            "base-url" to { SolanaUsageProperties(baseUrl = "not a url") },
        ).forEach { (name, create) ->
            val failure = assertFailsWith<IllegalArgumentException> { create() }

            assertTrue(failure.message.orEmpty().contains("trenching.solana.usage.$name"), failure.message)
        }
    }
}
