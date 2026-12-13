package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.infrastructure.crypto.AesGcmCredentialCipher
import java.security.SecureRandom
import java.util.Base64

/** A real cipher on a fixed fake key and a seeded random, so a test's ciphertexts repeat from run to run. */
object TestCredentialCipher {
    /** A constant, so a test annotation can use it; [KEY] is its decoded form. */
    const val KEY_BASE64 = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA="
    val KEY: ByteArray = Base64.getDecoder().decode(KEY_BASE64)

    fun create(key: ByteArray = KEY, seed: Long = 7L): AesGcmCredentialCipher = AesGcmCredentialCipher(key, seededRandom(seed))

    private fun seededRandom(seed: Long): SecureRandom = SecureRandom.getInstance("SHA1PRNG").also { it.setSeed(seed) }
}
