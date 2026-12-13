package com.trenching.bot.console.solana.accounts.infrastructure.crypto

import com.trenching.bot.console.solana.accounts.application.CredentialCipher
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM with the JDK only. Two subkeys come from the master key, so the sealing key and the fingerprint key are never the same.
 * A sealed value is a version byte, a 12-byte nonce from the injected [random] and the ciphertext with its 128-bit tag.
 * Not a data class: nothing here prints key material.
 */
class AesGcmCredentialCipher(masterKey: ByteArray, private val random: SecureRandom) : CredentialCipher {
    init {
        require(masterKey.size == MASTER_KEY_BYTES) { "The master key must be $MASTER_KEY_BYTES bytes" }
    }

    private val encryptionKey = SecretKeySpec(derive(masterKey, ENCRYPTION_LABEL), AES)
    private val fingerprintKey = SecretKeySpec(derive(masterKey, FINGERPRINT_LABEL), HMAC)

    override val ready: Boolean = true

    override fun encrypt(value: String): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey, GCMParameterSpec(TAG_BITS, nonce))
        return byteArrayOf(VERSION) + nonce + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
    }

    override fun decrypt(sealed: ByteArray): String? {
        if (sealed.size < MIN_SEALED_BYTES || sealed[0] != VERSION) return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey, GCMParameterSpec(TAG_BITS, sealed.copyOfRange(1, 1 + NONCE_BYTES)))
            String(cipher.doFinal(sealed, 1 + NONCE_BYTES, sealed.size - 1 - NONCE_BYTES), Charsets.UTF_8)
        } catch (_: RuntimeException) {
            null
        } catch (_: java.security.GeneralSecurityException) {
            null
        }
    }

    override fun fingerprint(value: String): String {
        val mac = Mac.getInstance(HMAC).apply { init(fingerprintKey) }
        return mac.doFinal(value.toByteArray(Charsets.UTF_8)).toHex()
    }

    override fun toString(): String = "AesGcmCredentialCipher"

    private companion object {
        const val AES = "AES"
        const val HMAC = "HmacSHA256"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val ENCRYPTION_LABEL = "trenching/rpc-accounts/encrypt/v1"
        const val FINGERPRINT_LABEL = "trenching/rpc-accounts/fingerprint/v1"
        const val VERSION: Byte = 1
        const val MASTER_KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        const val MIN_SEALED_BYTES = 1 + NONCE_BYTES + TAG_BITS / 8

        fun derive(masterKey: ByteArray, label: String): ByteArray {
            val mac = Mac.getInstance(HMAC)
            mac.init(SecretKeySpec(masterKey, HMAC))
            return mac.doFinal(label.toByteArray(Charsets.UTF_8))
        }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
