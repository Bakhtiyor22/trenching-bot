package com.trenching.bot.console.config

import java.util.Base64
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * The key that seals the provider credentials stored in the database: 32 random bytes in base64, from `TRENCHING_SECRETS_KEY`. Blank means
 * none ([keyBytes] is null). Not a data class: a failed check names the property and never quotes the value, and nothing prints it.
 */
@ConfigurationProperties("trenching.secrets")
class EncryptionKeyProperties(key: String = "") {
    val keyBytes: ByteArray? = key.trim().takeIf { it.isNotEmpty() }?.let(::decode)

    override fun toString(): String = "EncryptionKeyProperties(configured=${keyBytes != null})"

    private companion object {
        const val PROPERTY = "trenching.secrets.key"
        const val KEY_BYTES = 32

        fun decode(text: String): ByteArray {
            val bytes = try {
                Base64.getDecoder().decode(text)
            } catch (_: IllegalArgumentException) {
                null
            }
            require(bytes != null && bytes.size == KEY_BYTES) { "$PROPERTY must be $KEY_BYTES random bytes in base64" }
            return bytes
        }
    }
}
