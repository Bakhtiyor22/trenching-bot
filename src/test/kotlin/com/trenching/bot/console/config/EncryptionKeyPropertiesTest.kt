package com.trenching.bot.console.config

import com.trenching.bot.console.solana.accounts.TestCredentialCipher
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class EncryptionKeyPropertiesTest {
    @Test
    fun `a blank value means no key`() {
        assertNull(EncryptionKeyProperties().keyBytes)
        assertNull(EncryptionKeyProperties("   ").keyBytes)
    }

    @Test
    fun `32 bytes in base64 decode, trimmed`() {
        assertEquals(TestCredentialCipher.KEY.toList(), EncryptionKeyProperties(" ${TestCredentialCipher.KEY_BASE64} ").keyBytes?.toList())
    }

    @Test
    fun `a wrong length or not base64 fails naming the property and never quoting the value`() {
        val tooShort = Base64.getEncoder().encodeToString(ByteArray(16) { 3 })
        listOf(tooShort, "not-base64-at-all!!", TestCredentialCipher.KEY_BASE64 + "AA").forEach { value ->
            val message = assertFailsWith<IllegalArgumentException> { EncryptionKeyProperties(value) }.message.orEmpty()

            assertTrue(message.contains("trenching.secrets.key"), message)
            assertFalse(message.contains(value), message)
        }
    }

    @Test
    fun `toString shows no key material`() {
        val text = EncryptionKeyProperties(TestCredentialCipher.KEY_BASE64).toString()

        assertFalse(text.contains(TestCredentialCipher.KEY_BASE64))
        assertFalse(text.contains("AQID"))
        assertEquals(32, TestCredentialCipher.KEY.size)
    }
}
