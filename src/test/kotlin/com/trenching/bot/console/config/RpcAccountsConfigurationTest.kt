package com.trenching.bot.console.config

import com.trenching.bot.console.solana.accounts.TestCredentialCipher
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment

class RpcAccountsConfigurationTest {
    private val configuration = RpcAccountsConfiguration()

    @Test
    fun `a secrets key makes a cipher that seals and opens`() {
        val cipher = configuration.credentialCipher(EncryptionKeyProperties(TestCredentialCipher.KEY_BASE64), MockEnvironment())

        assertTrue(cipher.ready)
        assertEquals("value", cipher.decrypt(cipher.encrypt("value")))
    }

    @Test
    fun `with no secrets key the cipher is not ready and opens nothing`() {
        val cipher = configuration.credentialCipher(EncryptionKeyProperties(), MockEnvironment())
        val sealed = TestCredentialCipher.create().encrypt("value")

        assertFalse(cipher.ready)
        assertEquals(null, cipher.decrypt(sealed))
    }

    @Test
    fun `under the prod profile a missing key fails startup naming the property`() {
        val prod = MockEnvironment().also { it.setActiveProfiles("prod") }

        val failure = assertFailsWith<IllegalStateException> { configuration.credentialCipher(EncryptionKeyProperties(), prod) }

        assertTrue(failure.message.orEmpty().contains("trenching.secrets.key"))
        assertTrue(configuration.credentialCipher(EncryptionKeyProperties(TestCredentialCipher.KEY_BASE64), prod).ready)
    }
}
