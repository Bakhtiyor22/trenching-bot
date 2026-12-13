package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.infrastructure.persistence.RpcAccountSettingsEntity
import com.trenching.bot.console.solana.accounts.infrastructure.persistence.RpcAccountSettingsRecords
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class RpcAccountSettingsRecordsTest {
    private fun entity(position: Int? = 1, endpoint: ByteArray? = byteArrayOf(1, 2, 3), fingerprint: String? = "f".repeat(64)) = RpcAccountSettingsEntity(
        7, position, "Alpha", "alpha", endpoint, fingerprint, null, null, "0001", "rpc.example.test", AccountNetwork.UNVERIFIED, false, Instant.EPOCH, Instant.EPOCH, null,
    )

    @Test
    fun `a whole row maps as it is`() {
        val stored = RpcAccountSettingsRecords.toStored(entity())

        assertEquals(listOf(7L, 1, "Alpha"), listOf(stored.key.id, stored.position, stored.projectName))
        assertEquals(listOf<Byte>(1, 2, 3), stored.endpointSecret.toList())
    }

    @Test
    fun `a row that lost its endpoint or its position is still an account, with nothing a key could open`() {
        val noEndpoint = RpcAccountSettingsRecords.toStored(entity(endpoint = null, fingerprint = null))
        val noPosition = RpcAccountSettingsRecords.toStored(entity(position = null))

        assertEquals(0, noEndpoint.endpointSecret.size)
        assertEquals("", noEndpoint.endpointFingerprint)
        assertEquals(Int.MAX_VALUE, noPosition.position)
        assertNull(TestCredentialCipher.create().decrypt(noEndpoint.endpointSecret))
        assertEquals("Alpha", noEndpoint.projectName)
    }
}
