package com.trenching.bot.console.solana.accounts.infrastructure.crypto

import com.trenching.bot.console.solana.accounts.application.CredentialCipher

/** The cipher of a server with no encryption key: it seals nothing and opens nothing. */
object NoCredentialCipher : CredentialCipher {
    const val MESSAGE = "No encryption key is configured"

    override val ready: Boolean = false

    override fun encrypt(value: String): ByteArray = throw IllegalStateException(MESSAGE)

    override fun decrypt(sealed: ByteArray): String? = null

    override fun fingerprint(value: String): String = throw IllegalStateException(MESSAGE)

    override fun toString(): String = "NoCredentialCipher"
}
