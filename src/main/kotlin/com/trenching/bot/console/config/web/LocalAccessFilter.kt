package com.trenching.bot.console.config.web

import com.trenching.bot.console.config.ConditionalOnConsoleEnabled
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.net.URI

/**
 * Restricts destructive, evidence-touching or paid console routes to a local browser: every capture route (they only exist in the local and prod
 * profiles), wallet activity (it spends provider requests and names captures), dataset deletion and every change to the RPC accounts (a key is typed there)
 * in any profile, so none of them works through the public preview tunnel. Which requests those are is [LocalOnlyRoutes].
 */
@Component
@ConditionalOnConsoleEnabled
class LocalAccessFilter : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean = !LocalOnlyRoutes.applies(request.method, request.requestURI)

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (!fromLocalBrowser(request)) {
            response.status = HttpServletResponse.SC_FORBIDDEN
            response.contentType = "application/json"
            response.writer.write(REFUSAL)
            return
        }
        chain.doFilter(request, response)
    }

    private fun fromLocalBrowser(request: HttpServletRequest): Boolean {
        // A same-origin GET carries no Origin header, so the Host also has to be local: the public preview
        // tunnel reaches the backend from a loopback peer but keeps its own Host.
        if (request.remoteAddr !in LOOPBACK_PEERS || request.serverName !in LOCAL_HOSTS) return false
        if (request.getHeader("Sec-Fetch-Site") == "cross-site") return false
        val origin = request.getHeader("Origin") ?: return true
        val uri = runCatching { URI(origin) }.getOrNull() ?: return false
        val plainOrigin = uri.host in ORIGIN_HOSTS && uri.scheme in ORIGIN_SCHEMES && uri.userInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null && uri.path.isNullOrEmpty()
        val allowedPort = uri.port == VITE_PORT || (uri.port == request.serverPort && uri.scheme == request.scheme)
        return plainOrigin && allowedPort
    }

    private companion object {
        const val VITE_PORT = 5173
        const val REFUSAL = "{\"code\":\"LOCAL_ACCESS_REQUIRED\",\"message\":\"This action requires a local browser origin and peer\",\"fields\":{}}"
        val LOOPBACK_PEERS = setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1")
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")
        val ORIGIN_HOSTS = setOf("localhost", "127.0.0.1", "[::1]")
        val ORIGIN_SCHEMES = setOf("http", "https")
    }
}
