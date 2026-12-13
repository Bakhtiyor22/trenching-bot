package com.trenching.bot.console

import com.trenching.bot.chaincapture.CaptureBudget
import com.trenching.bot.chaincapture.CaptureRpcs
import com.trenching.bot.chaincapture.LocalRpcServer
import com.trenching.bot.chaincapture.RpcEndpointChoice
import com.trenching.bot.chaincapture.TestSettings
import com.trenching.bot.chaincapture.testMapper
import com.trenching.bot.console.solana.SolanaConsoleHttp
import com.trenching.bot.console.solana.SolanaRestClients
import com.trenching.bot.console.solana.accounts.RpcAccountTestData
import com.trenching.bot.console.solana.accounts.TestCredentialCipher
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsLoader
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsRows
import com.trenching.bot.console.solana.accounts.application.CredentialCipher
import com.trenching.bot.console.solana.accounts.application.SealedCredentials
import com.trenching.bot.console.solana.accounts.application.StoredRpcAccount
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.application.RpcAccountDirectory
import com.trenching.bot.console.solana.accounts.domain.BalanceProblem
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfig
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.application.RpcAccountRefresh
import com.trenching.bot.console.solana.accounts.application.RpcAccountStore
import com.trenching.bot.console.solana.accounts.infrastructure.helius.HeliusUsageClient
import com.trenching.bot.console.solana.accounts.ScriptedNetworkCheck
import com.trenching.bot.console.solana.accounts.ScriptedBalances
import com.trenching.bot.console.solana.accounts.domain.NetworkCheck
import com.trenching.bot.console.solana.accounts.TestClock
import com.trenching.bot.config.SimulationClock
import java.time.Duration
import java.time.ZoneOffset
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.junit.jupiter.api.AfterAll
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.test.context.ContextConfiguration
import com.trenching.bot.console.solana.accounts.infrastructure.persistence.RpcAccountRepository
import com.trenching.bot.notification.LogCapture
import com.trenching.bot.support.PostgresTestDatabaseConfiguration
import java.time.Clock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * The accounts end to end against PostgreSQL: the table builds from the entity, the directory stores and publishes in one transaction,
 * and the read endpoint never shows an endpoint, key or project id. The accounts are fake hosts and the balance refresh is an hour
 * away, so nothing here can reach a provider.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "spring.application.name=solana-accounts",
        "trenching.console.enabled=true",
        "trenching.secrets.key=${TestCredentialCipher.KEY_BASE64}",
        "trenching.solana.usage.base-url=http://127.0.0.1:1",
        "trenching.solana.usage.refresh-interval=1h",
        "trenching.notification.telegram.bot-token=123456:FAKE-test-token-value",
        "trenching.notification.telegram.chat-id=-1001234567890",
        "trenching.notification.telegram.api-base-url=http://127.0.0.1:1",
        "trenching.notification.dispatch-interval=1h",
    ],
)
@Tag("integration")
@ActiveProfiles("test")
@ContextConfiguration(initializers = [CaptureStartupLogs::class])
@Import(PostgresTestDatabaseConfiguration::class, SolanaAccountsTestConfiguration::class)
class SolanaAccountsApiIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var directory: RpcAccountDirectory
    @Autowired private lateinit var store: RpcAccountStore
    @Autowired private lateinit var clock: TestClock
    @Autowired private lateinit var network: ScriptedNetworkCheck
    @Autowired private lateinit var repository: RpcAccountRepository
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var settings: RpcAccountSettingsRows
    @Autowired private lateinit var loader: RpcAccountSettingsLoader
    @Autowired private lateinit var cipher: CredentialCipher
    @Autowired private lateinit var balances: ScriptedBalances

    private val http by lazy { SolanaConsoleHttp(port, objectMapper) }

    @BeforeEach
    fun reset() {
        network.result = NetworkCheck.Mainnet
        balances.read = BalanceRead.Read(RpcAccountTestData.balance(500_000))
        clock.now = clock.now.plus(Duration.ofDays(2))
        jdbc.update("delete from rpc_account_settings")
        listOf(RpcAccountTestData.primary(), RpcAccountTestData.backup(), RpcAccountTestData.third()).forEach(::seed)
        directory.replaceAccounts(loader.load(), emptyList())
        listOf(RpcAccountKey(1), RpcAccountKey(2), RpcAccountKey(3)).forEach(directory::answered)
        jdbc.update("delete from rpc_accounts")
        jdbc.update("delete from notification_outbox")
    }

    /** The account as the import stores it: sealed, the first one trusted as mainnet. */
    private fun seed(account: RpcAccountConfig) {
        val sealed = SealedCredentials(cipher, account.endpoint, account.projectId)
        settings.insert(
            StoredRpcAccount(
                account.key, account.position, account.projectName, sealed.endpointSecret, sealed.endpointFingerprint,
                sealed.projectIdSecret, sealed.projectIdFingerprint, account.keyHint, account.host,
                if (account.position == 1) AccountNetwork.MAINNET else AccountNetwork.UNVERIFIED, true, clock.now,
            ),
        )
    }

    private fun switchedKeys() = jdbc.queryForList("select notification_key from notification_outbox where kind = 'RPC_ACCOUNT_SWITCHED' order by notification_key", String::class.java).filterNotNull()

    private fun items(node: JsonNode): List<JsonNode> = (0 until node.size()).map { node.get(it) }

    private fun count(sql: String): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java)) { "count" }

    private fun outboxTitleCount(title: String): Int =
        count("select count(*) from notification_outbox where kind = 'RPC_ACCOUNT_SWITCHED' and payload like '%$title%'")

    @Test
    fun `the accounts endpoint lists the three accounts with slot, project name, host and standing and nothing private`() {
        val (status, body) = http.get("/api/solana/accounts")

        assertEquals(200, status)
        assertEquals("account-1", body.path("active").asString())
        val accounts = items(body.path("accounts"))
        assertEquals(listOf("account-1", "account-2", "account-3"), accounts.map { it.path("name").asString() })
        assertEquals(listOf(1, 2, 3), accounts.map { it.path("position").asInt() })
        assertEquals(listOf("0001", "0002", "0003"), accounts.map { it.path("keyHint").asString() })
        assertTrue(accounts.all { it.path("addedAt").asString().endsWith("Z") })
        assertTrue(accounts.none { it.has("slot") })
        assertTrue(body.path("canEdit").asBoolean())
        assertEquals(listOf("Alpha", "Beta", "Gamma"), accounts.map { it.path("projectName").asString() })
        assertEquals(listOf("ACTIVE", "STANDBY", "STANDBY"), accounts.map { it.path("state").asString() })
        assertEquals(listOf("primary.example.test", "backup.example.test", "third.example.test"), accounts.map { it.path("host").asString() })
        assertTrue(accounts.none { it.has("configured") })
        assertFalse(body.has("configured"))
        assertTrue(accounts.all { it.path("outOfCreditsSince").isNull })
    }


    private fun addBody(name: String = "Delta", projectId: String = "project-4", apiKey: String = NEW_KEY) =
        """{"projectName":"$name","projectId":"$projectId","apiKey":"$apiKey"}"""

    private fun storedRow(id: Long) = jdbc.queryForMap("select * from rpc_account_settings where id = ?", id)

    private fun errorCode(reply: Pair<Int, JsonNode>) = reply.second.path("code").asString()

    @Test
    fun `an account is added last, shown with its hint and credits, stored sealed and never returned`() {
        val (status, body) = http.post("/api/solana/accounts", addBody())

        assertEquals(201, status)
        assertEquals(listOf("account-4", 4, "Delta", "dddd", "STANDBY"), listOf(body.path("name").asString(), body.path("position").asInt(), body.path("projectName").asString(), body.path("keyHint").asString(), body.path("state").asString()))
        assertEquals(500_000L, body.path("creditsRemaining").asLong())
        assertEquals("127.0.0.1", body.path("host").asString())
        assertTrue(body.path("addedAt").asString().endsWith("Z"))
        val listed = items(http.get("/api/solana/accounts").second.path("accounts"))
        assertEquals(listOf("account-1", "account-2", "account-3", "account-4"), listed.map { it.path("name").asString() })
        val row = storedRow(4)
        assertEquals(listOf("MAINNET", 4, false), listOf(row["network"], row["position"], row["imported"]))
        assertEquals("dddd", row["key_hint"])
        assertEquals(1, count("select count(*) from rpc_accounts where name = 'account-4' and credits_remaining = 500000"))
        val sealed = listOf("endpoint_secret", "project_id_secret").joinToString { (row[it] as ByteArray).toString(Charsets.ISO_8859_1) }
        assertFalse(sealed.contains(NEW_KEY) || sealed.contains("project-4") || sealed.contains("127.0.0.1"))
        assertEquals("http://127.0.0.1:1/?api-key=$NEW_KEY", cipher.decrypt(row["endpoint_secret"] as ByteArray))
        assertEquals(64, (row["endpoint_fingerprint"] as String).trim().length)
        assertFalse(body.toString().contains(NEW_KEY) || body.toString().contains("project-4"))
    }

    @Test
    fun `adding answers each refusal with its status and code and stores nothing`() {
        fun add(body: String = addBody()) = http.post("/api/solana/accounts", body)

        assertEquals(409 to "ACCOUNT_NAME_TAKEN", add(addBody(name = "alpha")).let { it.first to errorCode(it) })
        assertEquals(409 to "ACCOUNT_PROJECT_TAKEN", add(addBody(projectId = RpcAccountTestData.PRIMARY_PROJECT)).let { it.first to errorCode(it) })
        assertEquals(201, add().first)
        assertEquals(409 to "ACCOUNT_KEY_TAKEN", add(addBody(name = "Other", projectId = "project-other")).let { it.first to errorCode(it) })
        val fresh = addBody("Fresh", "project-9", "test-key-ffffffffffffffff")
        network.result = NetworkCheck.OtherNetwork
        assertEquals(422 to "ACCOUNT_WRONG_NETWORK", add(fresh).let { it.first to errorCode(it) })
        network.result = NetworkCheck.Refused
        assertEquals(422 to "ACCOUNT_KEY_REFUSED", add(fresh).let { it.first to errorCode(it) })
        network.result = NetworkCheck.Unknown
        assertEquals(502 to "PROVIDER_UNAVAILABLE", add(fresh).let { it.first to errorCode(it) })
        network.result = NetworkCheck.Mainnet
        balances.read = BalanceRead.Unavailable(BalanceProblem.INVALID_PROJECT)
        assertEquals(422 to "ACCOUNT_PROJECT_MISMATCH", add(fresh).let { it.first to errorCode(it) })

        assertEquals(4, count("select count(*) from rpc_account_settings where removed_at is null"))
        assertEquals(4, count("select count(*) from rpc_account_settings"))
    }

    @Test
    fun `an invalid body is a 400 that names the field and never its value, and the key is not echoed anywhere`() {
        val (status, body) = http.post("/api/solana/accounts", addBody(apiKey = "short-key"))

        assertEquals(400, status)
        assertEquals("VALIDATION", body.path("code").asString())
        assertEquals(setOf("apiKey"), body.path("fields").propertyNames().toSet())
        assertFalse(body.toString().contains("short-key"))
        assertEquals(400, http.post("/api/solana/accounts", "{").first)
        assertEquals(400, http.post("/api/solana/accounts", "{}").first)
    }

    @Test
    fun `an account added from a Helius admin answer 403 is stored with that problem`() {
        balances.read = BalanceRead.Unavailable(BalanceProblem.ADMIN_API_DISABLED)

        val (status, body) = http.post("/api/solana/accounts", addBody())

        assertEquals(201, status)
        assertEquals("ADMIN_API_DISABLED", body.path("balanceProblem").asString())
        assertTrue(body.path("creditsRemaining").isNull)
    }

    @Test
    fun `the twenty-first account is refused`() {
        (4..20).forEach { assertEquals(201, http.post("/api/solana/accounts", addBody("Account $it", "project-$it", "test-key-%016d".format(it))).first) }

        val reply = http.post("/api/solana/accounts", addBody("Account 21", "project-21", "test-key-%016d".format(21)))

        assertEquals(409 to "ACCOUNT_LIMIT_REACHED", reply.first to errorCode(reply))
        assertEquals(20, count("select count(*) from rpc_account_settings where removed_at is null"))
    }

    @Test
    fun `an account is renamed in place and a taken or unknown name is refused`() {
        val (status, body) = http.patch("/api/solana/accounts/account-2", """{"projectName":"Beta two"}""")

        assertEquals(200, status)
        assertEquals(listOf("account-2", "Beta two", 2), listOf(body.path("name").asString(), body.path("projectName").asString(), body.path("position").asInt()))
        assertEquals("beta two", storedRow(2)["project_name_key"])
        assertEquals("ACCOUNT_NAME_TAKEN", errorCode(http.patch("/api/solana/accounts/account-2", """{"projectName":"GAMMA"}""")))
        assertEquals(409, http.patch("/api/solana/accounts/account-2", """{"projectName":"gamma"}""").first)
        assertEquals(404, http.patch("/api/solana/accounts/account-99", """{"projectName":"Nowhere"}""").first)
        assertEquals(404, http.patch("/api/solana/accounts/primary", """{"projectName":"Nowhere"}""").first)
        assertEquals(400, http.patch("/api/solana/accounts/account-2", """{"projectName":" "}""").first)
    }

    @Test
    fun `the order is set by naming every account once and the first with credits becomes active with one message`() {
        val (status, body) = http.put("/api/solana/accounts/order", """{"names":["account-3","account-1","account-2"]}""")

        assertEquals(200, status)
        assertEquals("account-3", body.path("active").asString())
        assertEquals(listOf("account-3", "account-1", "account-2"), items(body.path("accounts")).map { it.path("name").asString() })
        assertEquals(listOf(1, 2, 3), items(body.path("accounts")).map { it.path("position").asInt() })
        assertTrue(body.path("canEdit").asBoolean())
        assertEquals(listOf(2, 3, 1), (1..3).map { (storedRow(it.toLong())["position"] as Int) })
        assertEquals(1, switchedKeys().size)
        assertTrue(switchedKeys().single().startsWith("RPC_ACCOUNT_SWITCHED|account-1|account-3|"))
    }

    @Test
    fun `an order that misses, repeats or invents a name is a 409 and changes nothing`() {
        listOf("""["account-1","account-2"]""", """["account-1","account-2","account-2"]""", """["account-1","account-2","account-3","account-4"]""", """["account-1","account-2","gamma"]""", "[]").forEach {
            val reply = http.put("/api/solana/accounts/order", """{"names":$it}""")
            assertEquals(409 to "ACCOUNT_ORDER_MISMATCH", reply.first to errorCode(reply), it)
        }
        assertEquals(409, http.put("/api/solana/accounts/order", "{}").first)

        assertEquals(listOf(1, 2, 3), (1..3).map { (storedRow(it.toLong())["position"] as Int) })
        assertTrue(switchedKeys().isEmpty())
    }

    @Test
    fun `removing the account in use moves capture to the next at once with one message, erases the secrets and closes the positions up`() {
        network.result = NetworkCheck.Mainnet
        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(RpcAccountTestData.balance(500_000)))
        assertEquals(1, count("select count(*) from rpc_accounts where name = 'account-1'"))

        val (status, _) = http.delete("/api/solana/accounts/account-1")

        assertEquals(204, status)
        val (_, body) = http.get("/api/solana/accounts")
        assertEquals("account-2", body.path("active").asString())
        assertEquals(listOf(1, 2), items(body.path("accounts")).map { it.path("position").asInt() })
        val row = storedRow(1)
        assertNull(row["endpoint_secret"])
        assertNull(row["project_id_secret"])
        assertNull(row["endpoint_fingerprint"])
        assertNull(row["project_id_fingerprint"])
        assertNull(row["project_name_key"])
        assertNull(row["position"])
        assertNotNull(row["removed_at"])
        assertEquals(0, count("select count(*) from rpc_accounts where name = 'account-1'"))
        assertEquals(listOf(1, 2), (2..3).map { (storedRow(it.toLong())["position"] as Int) })
        assertEquals(1, switchedKeys().size)
        assertTrue(switchedKeys().single().startsWith("RPC_ACCOUNT_SWITCHED|account-1|account-2|"))
        assertEquals(204 to 404, http.delete("/api/solana/accounts/account-2").first to http.delete("/api/solana/accounts/account-2").first)
    }

    @Test
    fun `a removed account's id is never given to a new one, and a state stored for it after its removal is dropped`() {
        assertEquals(204, http.delete("/api/solana/accounts/account-3").first)

        assertEquals("account-4", http.post("/api/solana/accounts", addBody()).second.path("name").asString())
        assertEquals(204, http.delete("/api/solana/accounts/account-4").first)
        store.save(RpcAccountState.fresh(RpcAccountKey(4), clock.now), emptyList())

        assertEquals(0, count("select count(*) from rpc_accounts where name = 'account-4'"))
        assertEquals("account-5", http.post("/api/solana/accounts", addBody("Epsilon", "project-5", "test-key-eeeeeeeeeeeeeeee")).second.path("name").asString())
    }

    @Test
    fun `two adds of the same account at once store one and the other is a 409`() {
        val callers = 8
        val pool = Executors.newFixedThreadPool(callers)
        val start = CountDownLatch(1)
        val statuses = try {
            (1..callers).map { pool.submit<Int> { start.await(); http.post("/api/solana/accounts", addBody()).first } }.also { start.countDown() }.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(1, statuses.count { it == 201 }, statuses.toString())
        assertEquals(callers - 1, statuses.count { it == 409 }, statuses.toString())
        assertEquals(4, count("select count(*) from rpc_account_settings where removed_at is null"))
        assertEquals(1, count("select count(*) from rpc_account_settings where project_name = 'Delta'"))
    }

    @Test
    fun `a change from a foreign origin is a 403 and stores nothing`() {
        val reply = http.post("/api/solana/accounts", addBody(), mapOf("Origin" to "https://evil.example"))

        assertEquals(403 to "LOCAL_ACCESS_REQUIRED", reply.first to errorCode(reply))
        assertEquals(3, count("select count(*) from rpc_account_settings"))
    }

    @Test
    fun `adding, renaming, ordering and removing leave no key, endpoint or project id in a table, the outbox or the logs`() {
        http.post("/api/solana/accounts", addBody())
        http.post("/api/solana/accounts", addBody(apiKey = "short"))
        http.patch("/api/solana/accounts/account-4", """{"projectName":"Delta two"}""")
        http.put("/api/solana/accounts/order", """{"names":["account-4","account-1","account-2","account-3"]}""")
        http.delete("/api/solana/accounts/account-4")

        val tables = jdbc.queryForList("select * from rpc_account_settings").joinToString { row -> row.values.joinToString { (it as? ByteArray)?.toString(Charsets.ISO_8859_1) ?: it.toString() } } +
            jdbc.queryForList("select * from rpc_accounts").toString() + jdbc.queryForList("select notification_key, payload from notification_outbox").toString()
        val logs = requireNotNull(StartupLogs.capture) { "the capture began with the context" }.everything()

        listOf(NEW_KEY, "project-4", "$NEW_KEY&", "api-key=$NEW_KEY").forEach {
            assertFalse(tables.contains(it), "a table holds $it")
            assertFalse(logs.contains(it), "a log holds $it")
        }
        assertFalse(logs.contains("short"))
    }

    @Test
    fun `the totals sum the credits of the accounts with a balance read and the rows are account-1 to account-3`() {
        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(RpcAccountTestData.balance(500_000)))
        directory.recordBalance(RpcAccountKey(2), BalanceRead.Read(RpcAccountTestData.balance(250_000, limit = 500_000)))
        directory.recordBalance(RpcAccountKey(3), BalanceRead.Read(RpcAccountTestData.balance(300_000)))

        val totals = http.get("/api/solana/accounts").second.path("totals")

        assertEquals(1_050_000L, totals.path("creditsRemaining").asLong())
        assertEquals(2_500_000L, totals.path("creditsLimit").asLong())
        assertEquals(3, totals.path("accountsCounted").asInt())
        assertEquals(listOf("account-1", "account-2", "account-3"), jdbc.queryForList("select name from rpc_accounts order by name", String::class.java))
    }

    @Test
    fun `with accounts 1 and 2 out the third is active, both are stored out and two switch messages are queued`() {
        directory.exhausted("account-1")
        directory.exhausted("account-2")

        val (_, body) = http.get("/api/solana/accounts")
        assertEquals("account-3", body.path("active").asString())
        assertEquals(listOf("OUT_OF_CREDITS", "OUT_OF_CREDITS", "ACTIVE"), items(body.path("accounts")).map { it.path("state").asString() })
        assertEquals(2, count("select count(*) from rpc_accounts where name in ('account-1', 'account-2') and out_of_credits_since is not null"))
        val keys = switchedKeys()
        assertEquals(2, keys.size)
        assertTrue(keys[0].startsWith("RPC_ACCOUNT_SWITCHED|account-1|account-2|"))
        assertTrue(keys[1].startsWith("RPC_ACCOUNT_SWITCHED|account-2|account-3|"))
        assertEquals(1, outboxTitleCount("RPC moved to Gamma (account 3 of 3)"))
    }

    @Test
    fun `with every account out there is no active account and one message says no account has credits`() {
        directory.exhausted("account-1")
        directory.exhausted("account-2")
        directory.exhausted("account-3")

        assertTrue(http.get("/api/solana/accounts").second.path("active").isNull)
        assertEquals(1, outboxTitleCount("No RPC account has credits"))
        assertEquals(1, switchedKeys().count { it.startsWith("RPC_ACCOUNT_SWITCHED|account-3|none|") })
    }

    @Test
    fun `a balance read that shows account 1 above the resume level moves capture back from account 3 with one message`() {
        directory.exhausted("account-1")
        directory.exhausted("account-2")
        clock.now = clock.now.plus(Duration.ofDays(2))

        directory.recordBalance(RpcAccountKey(1), BalanceRead.Read(RpcAccountTestData.balance(500_000)))

        assertEquals("account-1", http.get("/api/solana/accounts").second.path("active").asString())
        assertEquals(1, outboxTitleCount("RPC is back on Alpha (account 1 of 3)"))
    }

    @Test
    fun `an exhausted primary makes the backup active, is stored once and one switch message is queued`() {
        directory.exhausted("account-1")

        val (_, body) = http.get("/api/solana/accounts")
        assertEquals("account-2", body.path("active").asString())
        assertEquals(listOf("OUT_OF_CREDITS", "ACTIVE", "STANDBY"), items(body.path("accounts")).map { it.path("state").asString() })
        assertNotNull(items(body.path("accounts")).first().path("outOfCreditsSince").asString())
        assertEquals(1, count("select count(*) from rpc_accounts where name = 'account-1' and out_of_credits_since is not null"))
        assertEquals(1, switchedKeys().size)
        assertTrue(switchedKeys().single().startsWith("RPC_ACCOUNT_SWITCHED|account-1|account-2|"))
    }

    @Test
    fun `concurrent reports of the same exhaustion queue one message and store one change`() {
        val callers = 12
        val pool = Executors.newFixedThreadPool(callers)
        val start = CountDownLatch(1)
        try {
            (1..callers).map { pool.submit { start.await(); directory.exhausted("account-1") } }.also { start.countDown() }.forEach { it.get(20, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(1, switchedKeys().size)
        assertEquals(1, repository.count())
    }

    @Test
    fun `no response, table or queued message holds a url, key or project id`() {
        directory.exhausted("account-1")
        directory.exhausted("account-2")
        directory.exhausted("account-3")

        val everything = http.get("/api/solana/accounts").second.toString() +
            jdbc.queryForList("select * from rpc_accounts").toString() +
            jdbc.queryForList("select notification_key, payload from notification_outbox").toString()

        listOf(RpcAccountTestData.PRIMARY_KEY, RpcAccountTestData.BACKUP_KEY, RpcAccountTestData.THIRD_KEY, RpcAccountTestData.PRIMARY_PROJECT, RpcAccountTestData.BACKUP_PROJECT, RpcAccountTestData.THIRD_PROJECT, "api-key", "https://").forEach {
            assertFalse(everything.contains(it), "found $it")
        }
        assertTrue(http.get("/api/solana/accounts").second.path("active").isNull)
    }

    @Test
    fun `the status probe still answers while the active account is the backup`() {
        directory.exhausted("account-1")

        val (status, body) = http.get("/api/solana/status")

        assertEquals(200, status)
        assertEquals(true, body.path("configured").asBoolean())
        assertEquals("backup.example.test", body.path("host").asString())
    }

    @Test
    fun `a restart while on the backup keeps it, without a second message`() {
        directory.exhausted("account-1")

        val restarted = RpcAccountDirectory(RpcAccountTestData.stored(RpcAccountTestData.both()), store.load(), store, ScriptedNetworkCheck(), Clock.systemUTC(), 10, 1_000, ZoneOffset.UTC)

        assertEquals(RpcEndpointChoice.OutOfCredits, restarted.choose())
        restarted.verifyNetworks()
        assertEquals("account-2", (restarted.choose() as RpcEndpointChoice.Use).target.account)
        assertEquals(1, switchedKeys().size)
    }

    @Test
    fun `the settings table holds the endpoint and project id sealed, reads them back and refuses a duplicate name, endpoint or project`() {
        val rows = jdbc.queryForList("select project_name, endpoint_secret, project_id_secret from rpc_account_settings order by position")
        val everything = rows.joinToString { row -> (row["endpoint_secret"] as ByteArray).toString(Charsets.ISO_8859_1) + (row["project_id_secret"] as ByteArray).toString(Charsets.ISO_8859_1) }

        assertEquals(listOf("Alpha", "Beta", "Gamma"), rows.map { it["project_name"] })
        assertFalse(everything.contains("api-key") || everything.contains("https://"))
        assertEquals(RpcAccountTestData.PRIMARY_URL, loader.load().configs.configured.first().endpoint)

        fun insert(name: String, endpoint: String, project: String, id: Long = 9L) = jdbc.update(
            "insert into rpc_account_settings (id, position, project_name, project_name_key, endpoint_secret, endpoint_fingerprint, project_id_fingerprint, " +
                "key_hint, host, network, imported, created_at, updated_at) values (?, 9, ?, ?, ?, ?, ?, '', 'h', 'UNVERIFIED', false, now(), now())",
            id, name, name.lowercase(), byteArrayOf(1), endpoint, project,
        )
        val first = cipher.fingerprint(RpcAccountTestData.PRIMARY_KEY)
        val firstProject = cipher.fingerprint(RpcAccountTestData.PRIMARY_PROJECT)
        assertFailsWith<DataIntegrityViolationException> { insert("ALPHA", "e".repeat(64), "p".repeat(64)) }
        assertFailsWith<DataIntegrityViolationException> { insert("Fourth", first, "p".repeat(64)) }
        assertFailsWith<DataIntegrityViolationException> { insert("Fourth", "e".repeat(64), firstProject) }
        assertEquals(1, insert("Fourth", "e".repeat(64), "p".repeat(64)))
        assertEquals(1, jdbc.update("update rpc_account_settings set project_name_key = null, endpoint_fingerprint = null, project_id_fingerprint = null, removed_at = now(), position = null where id = 9"))
        assertEquals(1, insert("Fourth", "e".repeat(64), "p".repeat(64), id = 10L), "a removed row's erased keys never collide")
    }

    @Test
    fun `the table keeps one row per account name`() {
        RpcAccountDirectory(RpcAccountTestData.stored(RpcAccountTestData.both()), emptyList(), store, ScriptedNetworkCheck(), Clock.systemUTC(), 10, 1_000, ZoneOffset.UTC)
            .recordBalance(RpcAccountKey(1), BalanceRead.Read(RpcAccountTestData.balance(500_000)))

        val row = repository.findById("account-1").orElseThrow()

        assertEquals(500_000L, row.creditsRemaining)
        assertEquals("Free", row.plan)
        assertFailsWith<DataIntegrityViolationException> {
            jdbc.update("insert into rpc_accounts (name, updated_at) values ('account-1', now())")
        }
    }

    @Test
    fun `a call whose primary says max usage reached completes on the backup and the state follows`() {
        LocalRpcServer { LocalRpcServer.reply(it, 429, """{"error":{"code":429,"message":"max usage reached"}}""") }.use { primary ->
            LocalRpcServer { LocalRpcServer.reply(it, 200, """{"jsonrpc":"2.0","id":1,"result":"genesis"}""") }.use { backup ->
                val configs = RpcAccountConfigs(listOf(
                    RpcAccountConfig(RpcAccountKey(1), 1, primary.endpoint, "127.0.0.1", null, "Primary", "", java.time.Instant.EPOCH),
                    RpcAccountConfig(RpcAccountKey(2), 2, backup.endpoint, "127.0.0.1", null, "Backup", "", java.time.Instant.EPOCH),
                ))
                val real = RpcAccountDirectory(RpcAccountTestData.stored(configs), store.load(), store, ScriptedNetworkCheck(), Clock.systemUTC(), 10, 1_000, ZoneOffset.UTC)
                val rpc = CaptureRpcs.create(TestSettings(endpoint = primary.endpoint), testMapper, Clock.systemUTC(), endpoints = real)

                val result = rpc.call("getGenesisHash", emptyList(), CaptureBudget(10, 100_000))

                assertEquals("genesis", result.asString())
                assertIs<RpcEndpointChoice.Use>(real.choose())
                assertEquals("account-2", (real.choose() as RpcEndpointChoice.Use).target.account)
                assertEquals(1, count("select count(*) from rpc_accounts where name = 'account-1' and out_of_credits_since is not null"))
                assertEquals(1, switchedKeys().size)
            }
        }
    }

    @Test
    fun `startup and the accounts endpoint log no key`() {
        directory.exhausted("account-1")
        http.get("/api/solana/accounts")

        val startup = requireNotNull(StartupLogs.capture) { "the capture began with the context" }
        assertTrue(startup.events.isNotEmpty(), "the capture holds the logs written while the context started")
        assertFalse(startup.everything().contains(RpcAccountTestData.PRIMARY_KEY))
        assertFalse(startup.everything().contains(RpcAccountTestData.BACKUP_KEY))
        assertFalse(startup.everything().contains(RpcAccountTestData.THIRD_KEY))
        assertFalse(startup.everything().contains(RpcAccountTestData.THIRD_PROJECT))
        assertFalse(startup.everything().contains(RpcAccountTestData.PRIMARY_PROJECT))
        assertFalse(startup.everything().contains(RpcAccountTestData.BACKUP_PROJECT))
    }

    @Test
    fun `after a balance read the endpoint shows credits, limit, cycle end and plan, and an account without a project id shows its problem`() {
        LocalRpcServer {
            LocalRpcServer.reply(it, 200, """{"creditsRemaining":640000.9,"prepaidCreditsRemaining":10,"creditsUsed":359999,"creditCycle":{"start":"2026-11-05","end":"2026-12-05"},"subscriptionDetails":{"creditsLimit":1000000,"plan":"Developer"}}""")
        }.use { admin ->
            val balances = HeliusUsageClient(admin.endpoint, SolanaRestClients.create(Duration.ofSeconds(5), Duration.ofSeconds(5)), objectMapper)
            val noProject = RpcAccountTestData.backup(projectId = null)
            val reads = com.trenching.bot.console.solana.accounts.application.RpcAccountBalances { account -> if (account.key == noProject.key) balances.read(noProject) else balances.read(account) }

            RpcAccountRefresh(directory, reads, { false }, clock).refresh()
        }

        val accounts = items(http.get("/api/solana/accounts").second.path("accounts"))
        val primary = accounts.first { it.path("name").asString() == "account-1" }
        assertEquals(640_010L, primary.path("creditsRemaining").asLong())
        assertEquals(359_999L, primary.path("creditsUsed").asLong())
        assertEquals(1_000_000L, primary.path("creditsLimit").asLong())
        assertEquals("2026-12-05", primary.path("cycleEndsOn").asString())
        assertEquals("Developer", primary.path("plan").asString())
        assertTrue(primary.path("balanceProblem").isNull)
        assertNotNull(primary.path("balanceCheckedAt").asString())
        val backup = accounts.first { it.path("name").asString() == "account-2" }
        assertEquals("NO_PROJECT_ID", backup.path("balanceProblem").asString())
        assertTrue(backup.path("creditsRemaining").isNull)
    }

    @Test
    fun `a low balance read twice in one cycle queues one message in the real outbox`() {
        val low = BalanceRead.Read(RpcAccountTestData.balance(remaining = 50_000))

        directory.recordBalance(RpcAccountKey(1), low)
        clock.now = clock.now.plusSeconds(900)
        directory.recordBalance(RpcAccountKey(1), low)

        assertEquals(1, count("select count(*) from notification_outbox where kind = 'RPC_BALANCE_LOW'"))
    }

    companion object {
        private const val NEW_KEY = "test-key-dddddddddddddddd"

        @JvmStatic
        @AfterAll
        fun stopCapturing() {
            StartupLogs.capture?.close()
            StartupLogs.capture = null
        }
    }
}

/** Where [CaptureStartupLogs] keeps what it captured; the logging system is configured before an initializer runs, so nothing it writes later removes the capture. */
object StartupLogs {
    @Volatile var capture: LogCapture? = null
}

/** Starts capturing logs before any bean is created, so what startup writes is checked too. */
class CaptureStartupLogs : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(applicationContext: ConfigurableApplicationContext) {
        StartupLogs.capture = LogCapture()
    }
}

/** A clock the test moves and a network check it controls, so the real directory is exercised without waiting or reaching a provider. */
@TestConfiguration(proxyBeanMethods = false)
class SolanaAccountsTestConfiguration {
    @Bean
    @Primary
    @Qualifier(SimulationClock.NAME)
    fun testClock(): TestClock = TestClock()

    @Bean
    @Primary
    fun scriptedNetworkCheck(): ScriptedNetworkCheck = ScriptedNetworkCheck()

    @Bean
    @Primary
    fun scriptedBalances(): ScriptedBalances = ScriptedBalances()
}
