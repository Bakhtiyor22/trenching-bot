package com.trenching.bot.console

import com.trenching.bot.console.solana.accounts.TestCredentialCipher
import com.trenching.bot.support.PostgresTestDatabaseConfiguration
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.json.JsonMapper

/**
 * The local-only routes through the real port, with the raw request line the client sends: the filter must read the path the way the
 * router does, so an encoded name, a path parameter or a dot segment cannot reach a protected route from a foreign origin.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["trenching.console.enabled=true", "trenching.secrets.key=${TestCredentialCipher.KEY_BASE64}"],
)
@Tag("integration")
@ActiveProfiles("test")
@Import(PostgresTestDatabaseConfiguration::class)
class LocalAccessFilterIntegrationTest {
    @LocalServerPort private var port: Int = 0

    private val client = HttpClient.newHttpClient()
    private val json = JsonMapper.builder().build()

    private fun send(method: String, rawPath: String, origin: String?): Pair<Int, String> {
        val body = if (method == "GET") HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString("{}")
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$rawPath")).method(method, body).header("Content-Type", "application/json")
        origin?.let { request.header("Origin", it) }
        val response = client.send(request.build(), HttpResponse.BodyHandlers.ofString())
        return response.statusCode() to json.readTree(response.body().ifBlank { "{}" }).path("code").asString()
    }

    @Test
    fun `a foreign origin is refused on every spelling of a protected route`() {
        listOf(
            "POST" to "/api/solana/accounts",
            "POST" to "/api/solana/%61ccounts",
            "POST" to "/api/solana/accounts;x",
            "DELETE" to "/api/solana/accounts;x/account-1",
            "DELETE" to "/api/solana;x/accounts/account-1",
            "PATCH" to "/api/solana/%61ccounts/account-1",
            "PUT" to "/api/solana/accounts/%6frder",
            "PUT" to "/api/solana/status/../accounts/order",
            "POST" to "/api/%73olana/accounts",
            "DELETE" to "/api/%64atasets/abc",
            "DELETE" to "/api/datasets;x/abc",
            "GET" to "/api/%63aptures",
            "GET" to "/api/captures;x",
            "GET" to "/api/wallets;x/abc/activity",
        ).forEach { (method, path) ->
            assertEquals(403 to "LOCAL_ACCESS_REQUIRED", send(method, path, FOREIGN), "$method $path")
        }
    }

    @Test
    fun `a local origin still reaches the same routes, and reading the accounts stays open`() {
        val local = "http://localhost:$port"

        assertEquals(404, send("DELETE", "/api/solana/accounts/account-99", local).first)
        assertEquals(404, send("DELETE", "/api/solana/%61ccounts/account-99", local).first)
        assertEquals(200, send("GET", "/api/solana/accounts", local).first)
        assertEquals(200, send("GET", "/api/solana/accounts", FOREIGN).first)
        assertEquals(200, send("GET", "/api/solana/%61ccounts", FOREIGN).first)
    }

    private companion object {
        const val FOREIGN = "https://evil.example"
    }
}
