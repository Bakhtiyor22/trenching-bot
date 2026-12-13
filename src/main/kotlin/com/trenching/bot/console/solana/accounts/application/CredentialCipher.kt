package com.trenching.bot.console.solana.accounts.application

/**
 * Seals the provider credentials stored in the database. [ready] is false when the server has no encryption key; then nothing can be
 * sealed or fingerprinted and every stored value reads as unreadable.
 */
interface CredentialCipher {
    val ready: Boolean

    fun encrypt(value: String): ByteArray

    /** The value, or null when it cannot be read: another key, a changed or truncated value, an unknown version, or no key at all. */
    fun decrypt(sealed: ByteArray): String?

    /** 64 lowercase hex characters that are the same for the same value under one key, so the database can refuse a duplicate. */
    fun fingerprint(value: String): String
}
