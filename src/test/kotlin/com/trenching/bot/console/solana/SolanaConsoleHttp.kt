package com.trenching.bot.console.solana

import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

class SolanaConsoleHttp(port: Int, private val objectMapper: ObjectMapper) {
    private val client = RestClient.create("http://localhost:$port")

    fun get(path: String): Pair<Int, JsonNode> = parse(raw(client.get().uri(path)))

    fun post(path: String, json: String? = null, headers: Map<String, String> = emptyMap()): Pair<Int, JsonNode> = send(HttpMethod.POST, path, json, headers)

    fun patch(path: String, json: String? = null): Pair<Int, JsonNode> = send(HttpMethod.PATCH, path, json)

    fun put(path: String, json: String? = null): Pair<Int, JsonNode> = send(HttpMethod.PUT, path, json)

    fun delete(path: String): Pair<Int, JsonNode> = send(HttpMethod.DELETE, path, null)

    fun raw(request: RestClient.RequestHeadersSpec<*>): Pair<Int, String> =
        request.exchange { _, response -> response.statusCode.value() to (response.bodyTo(String::class.java) ?: "") }

    private fun send(method: HttpMethod, path: String, json: String?, headers: Map<String, String> = emptyMap()): Pair<Int, JsonNode> {
        val request = client.method(method).uri(path).contentType(MediaType.APPLICATION_JSON)
        headers.forEach { (name, value) -> request.header(name, value) }
        json?.let { request.body(it) }
        return parse(raw(request))
    }

    private fun parse(response: Pair<Int, String>): Pair<Int, JsonNode> =
        response.first to objectMapper.readTree(response.second.ifEmpty { "{}" })
}
