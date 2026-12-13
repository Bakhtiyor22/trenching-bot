package com.trenching.bot.console

import com.trenching.bot.console.solana.SolanaConsoleHttp
import com.trenching.bot.console.solana.accounts.RpcAccountTestData
import com.trenching.bot.console.solana.accounts.TestCredentialCipher
import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsLoader
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsRows
import com.trenching.bot.console.solana.accounts.application.SealedCredentials
import com.trenching.bot.console.solana.accounts.application.StoredRpcAccount
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.support.PostgresTestDatabaseConfiguration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.ObjectMapper

/** A server with no encryption key: every change is refused with 503, and the accounts stored earlier are listed as unreadable and never used. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["trenching.console.enabled=true"],
)
@Tag("integration")
@ActiveProfiles("test")
@Import(PostgresTestDatabaseConfiguration::class)
class SolanaAccountsNoKeyIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var settings: RpcAccountSettingsRows
    @Autowired private lateinit var loader: RpcAccountSettingsLoader
    @Autowired private lateinit var directory: RpcAccountDirectory

    private val http by lazy { SolanaConsoleHttp(port, objectMapper) }

    @BeforeEach
    fun storeTwoAccountsSealedUnderAnotherKey() {
        jdbc.update("delete from rpc_account_settings")
        val sealing = TestCredentialCipher.create()
        listOf(RpcAccountTestData.primary(), RpcAccountTestData.backup()).forEach { account ->
            val sealed = SealedCredentials(sealing, account.endpoint, account.projectId)
            settings.insert(
                StoredRpcAccount(
                    account.key, account.position, account.projectName, sealed.endpointSecret, sealed.endpointFingerprint, sealed.projectIdSecret,
                    sealed.projectIdFingerprint, account.keyHint, account.host, AccountNetwork.MAINNET, true, Instant.EPOCH,
                ),
            )
        }
        directory.replaceAccounts(loader.load(), emptyList())
    }

    @Test
    fun `all four changes answer 503 and store nothing`() {
        val replies = listOf(
            http.post("/api/solana/accounts", """{"projectName":"Delta","projectId":"project-4","apiKey":"test-key-dddddddddddddddd"}"""),
            http.patch("/api/solana/accounts/account-1", """{"projectName":"Renamed"}"""),
            http.put("/api/solana/accounts/order", """{"names":["account-2","account-1"]}"""),
            http.delete("/api/solana/accounts/account-1"),
        )

        assertEquals(List(4) { 503 }, replies.map { it.first })
        assertEquals(List(4) { "SECRETS_KEY_NOT_CONFIGURED" }, replies.map { it.second.path("code").asString() })
        assertEquals(2, jdbc.queryForObject("select count(*) from rpc_account_settings where removed_at is null", Int::class.java))
    }

    @Test
    fun `reading says the accounts cannot be edited, lists the stored ones as unreadable and has no active account`() {
        val (status, body) = http.get("/api/solana/accounts")

        assertEquals(200, status)
        assertFalse(body.path("canEdit").asBoolean())
        assertTrue(body.path("active").isNull)
        val accounts = (0 until body.path("accounts").size()).map { body.path("accounts").get(it) }
        assertEquals(listOf(RpcAccountKey(1).label, RpcAccountKey(2).label), accounts.map { it.path("name").asString() })
        assertEquals(listOf("UNREADABLE", "UNREADABLE"), accounts.map { it.path("state").asString() })
    }
}
