package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsRows
import com.trenching.bot.console.solana.accounts.application.RpcAccountSettingsTransaction
import com.trenching.bot.console.solana.accounts.application.SealedCredentials
import com.trenching.bot.console.solana.accounts.application.StoredRpcAccount
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** The order of what one removal touches: the row is locked before anything is checked or deleted. */
class RpcAccountSettingsTransactionTest {
    private val calls = mutableListOf<String>()
    private val rows = InMemoryRpcAccountSettingsRows()
    private val states = InMemoryRpcAccountStore()
    private val clock = TestClock()

    private val recordingSettings = object : RpcAccountSettingsRows by rows {
        override fun lockActive(key: RpcAccountKey): Boolean = rows.lockActive(key).also { calls += "lock ${key.label} $it" }

        override fun remove(key: RpcAccountKey, at: Instant): Boolean = rows.remove(key, at).also { calls += "remove ${key.label}" }
    }

    private val recordingStates = object : com.trenching.bot.console.solana.accounts.application.RpcAccountRows by states {
        override fun delete(key: RpcAccountKey) {
            states.delete(key)
            calls += "delete state ${key.label}"
        }
    }

    private val transaction = RpcAccountSettingsTransaction(recordingSettings, recordingStates)

    private fun seed(id: Long) {
        val sealed = SealedCredentials(TestCredentialCipher.create(), "https://rpc.example.test/?api-key=KEY-000$id", null)
        rows.insert(
            StoredRpcAccount(
                RpcAccountKey(id), id.toInt(), "Account $id", sealed.endpointSecret, sealed.endpointFingerprint, null, null, sealed.keyHint, "rpc.example.test",
                AccountNetwork.MAINNET, false, clock.now,
            ),
        )
        states.write(RpcAccountState.fresh(RpcAccountKey(id), clock.now))
    }

    @Test
    fun `a removal locks the account's row before it checks or deletes anything`() {
        seed(1)
        seed(2)

        assertTrue(transaction.remove(RpcAccountKey(1), clock.now))

        assertEquals(listOf("lock account-1 true", "remove account-1", "delete state account-1"), calls)
        assertEquals(listOf(2L to 1), rows.active().map { it.key.id to it.position })
    }

    @Test
    fun `an account that is not there, or already removed, is locked for nothing and no state is touched`() {
        seed(1)
        transaction.remove(RpcAccountKey(1), clock.now)
        calls.clear()

        assertFalse(transaction.remove(RpcAccountKey(1), clock.now))
        assertFalse(transaction.remove(RpcAccountKey(9), clock.now))

        assertEquals(listOf("lock account-1 false", "lock account-9 false"), calls)
    }
}
