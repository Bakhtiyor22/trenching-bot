package com.trenching.bot.console.solana.accounts.application

import com.trenching.bot.console.solana.accounts.domain.HeliusApiKeys

/**
 * What is stored of one account's credentials: the endpoint and project id sealed, the fingerprints that let the database refuse a
 * duplicate, and the hint that tells accounts apart. [endpointFingerprint] is the fingerprint of the API key inside the endpoint, so the
 * same key written as another URL (a slash more, another Helius host) is the same account; an endpoint with no key falls back to the
 * whole endpoint. Nothing here prints a value.
 */
class SealedCredentials(cipher: CredentialCipher, endpoint: String, projectId: String?) {
    private val apiKey: String? = HeliusApiKeys.fromRpcUrl(endpoint)

    val endpointSecret: ByteArray = cipher.encrypt(endpoint)
    val endpointFingerprint: String = cipher.fingerprint(apiKey ?: endpoint)
    val projectIdSecret: ByteArray? = projectId?.let(cipher::encrypt)
    val projectIdFingerprint: String? = projectId?.let(cipher::fingerprint)
    val keyHint: String = apiKey?.takeLast(KEY_HINT_LENGTH).orEmpty()

    override fun toString(): String = "SealedCredentials"

    private companion object {
        const val KEY_HINT_LENGTH = 4
    }
}
