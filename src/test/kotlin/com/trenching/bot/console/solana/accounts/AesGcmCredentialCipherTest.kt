package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.infrastructure.crypto.NoCredentialCipher
import com.trenching.bot.notification.LogCapture
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class AesGcmCredentialCipherTest {
    private val cipher = TestCredentialCipher.create()
    private val value = "https://rpc.example.test/?api-key=KEY-0001-abcdefgh"

    @Test
    fun `a value seals and opens again`() {
        assertTrue(cipher.ready)
        assertEquals(value, cipher.decrypt(cipher.encrypt(value)))
        assertEquals("", cipher.decrypt(cipher.encrypt("")))
    }

    @Test
    fun `sealing the same value twice gives two different results`() {
        assertFalse(cipher.encrypt(value).contentEquals(cipher.encrypt(value)))
    }

    @Test
    fun `the sealed value does not contain the text`() {
        assertFalse(String(cipher.encrypt(value), Charsets.ISO_8859_1).contains("api-key"))
    }

    @Test
    fun `the fingerprint is 64 lowercase hex characters, stable, and differs by value and by key`() {
        val fingerprint = cipher.fingerprint(value)

        assertTrue(Regex("[0-9a-f]{64}").matches(fingerprint))
        assertEquals(fingerprint, cipher.fingerprint(value))
        assertEquals(fingerprint, TestCredentialCipher.create(seed = 99L).fingerprint(value))
        assertNotEquals(fingerprint, cipher.fingerprint("$value-other"))
        assertNotEquals(fingerprint, TestCredentialCipher.create(ByteArray(32) { 5 }).fingerprint(value))
    }

    @Test
    fun `a changed byte anywhere reads as cannot be read`() {
        val sealed = cipher.encrypt(value)

        sealed.indices.forEach { index ->
            val changed = sealed.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertNull(cipher.decrypt(changed), "byte $index")
        }
    }

    @Test
    fun `an unknown version, a truncated value and an empty value read as cannot be read`() {
        val sealed = cipher.encrypt(value)

        assertNull(cipher.decrypt(sealed.copyOf().also { it[0] = 2 }))
        assertNull(cipher.decrypt(sealed.copyOf(sealed.size - 1)))
        assertNull(cipher.decrypt(sealed.copyOf(10)))
        assertNull(cipher.decrypt(ByteArray(0)))
    }

    @Test
    fun `another key reads as cannot be read`() {
        assertNull(TestCredentialCipher.create(ByteArray(32) { 5 }).decrypt(cipher.encrypt(value)))
    }

    @Test
    fun `a key that is not 32 bytes is refused without printing it`() {
        val failure = assertFailsWith<IllegalArgumentException> { TestCredentialCipher.create(ByteArray(16) { 9 }) }

        assertFalse(failure.message.orEmpty().contains("9"))
    }

    @Test
    fun `nothing logged or printed carries the value or the key`() {
        LogCapture().use { logs ->
            cipher.decrypt(cipher.encrypt(value).also { it[it.size - 1] = 0 })
            assertTrue(logs.events.isEmpty(), logs.everything())
        }
        assertEquals("AesGcmCredentialCipher", cipher.toString())
        assertFalse(cipher.toString().contains(TestCredentialCipher.KEY_BASE64))
    }

    @Test
    fun `several threads can seal and open at once`() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val results = (1..64).map { n -> pool.submit(Callable { "$value-$n".let { v -> v == cipher.decrypt(cipher.encrypt(v)) && cipher.fingerprint(v).length == 64 } }) }
            assertTrue(results.all { it.get(10, TimeUnit.SECONDS) })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `with no key nothing is sealed, fingerprinted or opened`() {
        assertFalse(NoCredentialCipher.ready)
        assertNull(NoCredentialCipher.decrypt(cipher.encrypt(value)))
        assertEquals(NoCredentialCipher.MESSAGE, assertFailsWith<IllegalStateException> { NoCredentialCipher.encrypt(value) }.message)
        assertEquals(NoCredentialCipher.MESSAGE, assertFailsWith<IllegalStateException> { NoCredentialCipher.fingerprint(value) }.message)
    }
}
