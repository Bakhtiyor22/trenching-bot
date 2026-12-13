package com.trenching.bot.console

import com.trenching.bot.console.config.web.LocalAccessFilter
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class LocalAccessFilterTest {
    private val filter = LocalAccessFilter()

    private fun status(uri: String = "/api/captures", host: String = "localhost", peer: String = "127.0.0.1", origin: String? = null, method: String = "GET"): Int {
        val request = MockHttpServletRequest(method, uri).apply {
            serverName = host
            serverPort = 8081
            remoteAddr = peer
            origin?.let { addHeader("Origin", it) }
        }
        val response = MockHttpServletResponse()
        filter.doFilter(request, response, MockFilterChain())
        return response.status
    }

    @Test
    fun `local browsers on the backend or vite origin reach capture routes`() {
        assertEquals(200, status())
        assertEquals(200, status("/api/captures/abc", origin = "http://localhost:5173"))
        assertEquals(200, status(origin = "http://127.0.0.1:8081"))
    }

    @Test
    fun `remote peers foreign origins and tunnel hosts are refused`() {
        assertEquals(403, status(peer = "10.0.0.7"))
        assertEquals(403, status(origin = "https://evil.example"))
        assertEquals(403, status(host = "console.jprq.app"))
    }

    @Test
    fun `other console routes are not affected`() {
        assertEquals(200, status("/api/datasets", host = "console.jprq.app", peer = "10.0.0.7"))
        assertEquals(200, status("/api/datasets/abc", host = "console.jprq.app", peer = "10.0.0.7"))
        assertEquals(200, status("/api/datasets", host = "console.jprq.app", peer = "10.0.0.7", method = "POST"))
    }

    @Test
    fun `wallet activity is refused through the tunnel and served to a local browser`() {
        assertEquals(403, status("/api/wallets/4vw54BmAogeRV3vPKWyFet5yf8DTLcREzdSzx4rw9Ud9/activity", host = "console.jprq.app"))
        assertEquals(200, status("/api/wallets/4vw54BmAogeRV3vPKWyFet5yf8DTLcREzdSzx4rw9Ud9/activity", origin = "http://localhost:5173"))
    }

    @Test
    fun `dataset deletion is refused through the tunnel, a remote peer or a foreign origin`() {
        assertEquals(403, status("/api/datasets/abc", host = "console.jprq.app", method = "DELETE"))
        assertEquals(403, status("/api/datasets/abc", peer = "10.0.0.7", method = "DELETE"))
        assertEquals(403, status("/api/datasets/abc", origin = "https://evil.example", method = "DELETE"))
        assertEquals(200, status("/api/datasets/abc", origin = "http://localhost:5173", method = "DELETE"))
    }

    @Test
    fun `every change to the RPC accounts is refused through the tunnel, a remote peer or a foreign origin and served to a local browser`() {
        listOf("POST" to "/api/solana/accounts", "PATCH" to "/api/solana/accounts/account-1", "PUT" to "/api/solana/accounts/order", "DELETE" to "/api/solana/accounts/account-1")
            .forEach { (method, uri) ->
                assertEquals(403, status(uri, host = "console.jprq.app", method = method), "$method $uri through the tunnel")
                assertEquals(403, status(uri, peer = "10.0.0.7", method = method), "$method $uri from a remote peer")
                assertEquals(403, status(uri, origin = "https://evil.example", method = method), "$method $uri from a foreign origin")
                assertEquals(200, status(uri, origin = "http://localhost:5173", method = method), "$method $uri from a local browser")
            }
    }

    @Test
    fun `reading the RPC accounts is not limited to a local browser`() {
        assertEquals(200, status("/api/solana/accounts", host = "console.jprq.app", peer = "10.0.0.7"))
        assertEquals(200, status("/api/solana/status", host = "console.jprq.app", peer = "10.0.0.7", method = "POST"))
        assertEquals(200, status("/api/solana/accounts-other", host = "console.jprq.app", peer = "10.0.0.7", method = "POST"))
    }

    @Test
    fun `an encoded name, a path parameter, a dot segment or a repeated slash cannot slip past the match`() {
        listOf(
            "POST" to "/api/solana/%61ccounts",
            "POST" to "/api/solana/accounts;x",
            "DELETE" to "/api/solana/accounts;x/account-1",
            "DELETE" to "/api/solana;x/accounts/account-1",
            "PATCH" to "/api/solana//accounts/account-1",
            "PUT" to "/api/solana/./accounts/order",
            "PUT" to "/api/solana/status/../accounts/order",
            "POST" to "/api/%73olana/accounts",
            "POST" to "/%61pi/solana/accounts",
            "GET" to "/api/%63aptures",
            "GET" to "/api/capt%75res/abc",
            "GET" to "/api/wallets;x/abc/activity",
            "DELETE" to "/api/%64atasets/abc",
            "DELETE" to "/api/datasets;x/abc",
            "DELETE" to "/api/datasets/abc;x",
        ).forEach { (method, uri) ->
            assertEquals(403, status(uri, host = "console.jprq.app", method = method), "$method $uri through the tunnel")
            assertEquals(403, status(uri, origin = "https://evil.example", method = method), "$method $uri from a foreign origin")
            assertEquals(200, status(uri, origin = "http://localhost:5173", method = method), "$method $uri from a local browser")
        }
    }

    @Test
    fun `an ambiguous path under api is treated as protected, whatever the method`() {
        listOf("/api/runs;x", "/api/runs/%2e%2e/captures", "/api/runs%2Fabc", "/api/runs%5Cabc", "/api/runs/%zz", "/api/runs%00")
            .forEach { uri -> assertEquals(403, status(uri, host = "console.jprq.app"), uri) }
    }

    @Test
    fun `an encoded character in a path that is not ambiguous keeps the route's own rule`() {
        assertEquals(200, status("/api/runs/a%20b", host = "console.jprq.app"))
        assertEquals(200, status("/assets/app;v=1.js", host = "console.jprq.app"))
        assertEquals(200, status("/api/solana/%61ccounts", host = "console.jprq.app"))
        assertEquals(200, status("/api/solana/accounts-other", host = "console.jprq.app", method = "POST"))
    }
}
