package com.trenching.bot.console.config.web

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Which requests the console serves to a local browser only. The match is on the path as the router sees it: each segment is
 * percent-decoded and loses its `;parameters`, dot segments are resolved and repeated slashes collapse. A path that needed more than
 * plain decoding to read (parameters, an encoded slash, backslash or NUL, a dot segment, a broken escape) is ambiguous, and an ambiguous
 * path under `/api` counts as local-only whatever its method, so no spelling of a protected route can reach it from outside.
 */
object LocalOnlyRoutes {
    private const val API = "/api"
    private const val DATASETS = "/api/datasets"
    private const val ACCOUNTS = "/api/solana/accounts"
    private val MUTATING_METHODS = setOf("POST", "PATCH", "PUT", "DELETE")
    private val LOCAL_ONLY_PREFIXES = listOf("/api/captures", "/api/wallets")
    private val UNSAFE_IN_SEGMENT = setOf('/', '\\', '\u0000')
    private val DOT_SEGMENTS = setOf(".", "..")

    fun applies(method: String, requestUri: String): Boolean {
        val path = ReadPath.of(requestUri)
        return when {
            path.ambiguous && under(path.value, API) -> true
            LOCAL_ONLY_PREFIXES.any { under(path.value, it) } -> true
            method == "DELETE" && path.value.startsWith("$DATASETS/") -> true
            else -> method in MUTATING_METHODS && under(path.value, ACCOUNTS)
        }
    }

    private fun under(path: String, prefix: String): Boolean = path == prefix || path.startsWith("$prefix/")

    private class ReadPath(val value: String, val ambiguous: Boolean) {
        companion object {
            fun of(requestUri: String): ReadPath {
                var ambiguous = false
                val segments = ArrayDeque<String>()
                for (raw in requestUri.split('/')) {
                    val withoutParameters = raw.substringBefore(';')
                    val decoded = decode(withoutParameters)
                    val segment = decoded ?: withoutParameters
                    ambiguous = ambiguous || withoutParameters.length != raw.length || decoded == null ||
                        segment.any { it in UNSAFE_IN_SEGMENT } || segment in DOT_SEGMENTS
                    when (segment) {
                        "", "." -> Unit
                        ".." -> segments.removeLastOrNull()
                        else -> segments.addLast(segment)
                    }
                }
                return ReadPath("/" + segments.joinToString("/"), ambiguous)
            }

            private fun decode(segment: String): String? {
                if ('%' !in segment) return segment
                return try {
                    URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8)
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        }
    }
}
