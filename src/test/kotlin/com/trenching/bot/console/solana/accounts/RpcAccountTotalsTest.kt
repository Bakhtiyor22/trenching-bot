package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.RpcAccountTestData.NOW
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.balance
import com.trenching.bot.console.solana.accounts.application.RpcAccountStanding
import com.trenching.bot.console.solana.accounts.application.RpcAccountStatus
import com.trenching.bot.console.solana.accounts.application.RpcAccountTotals
import com.trenching.bot.console.solana.accounts.domain.RpcAccountBalance
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class RpcAccountTotalsTest {
    private fun status(slot: Int, standing: RpcAccountStanding, balance: RpcAccountBalance?): RpcAccountStatus {
        val key = RpcAccountKey(slot.toLong())
        return RpcAccountStatus(key, slot, standing, "Account $slot", "account$slot.example.test", "", java.time.Instant.EPOCH, RpcAccountState.fresh(key, NOW).copy(balance = balance))
    }

    @Test
    fun `no account gives zero`() {
        assertEquals(RpcAccountTotals(0, 0, 0), RpcAccountTotals.of(emptyList()))
    }

    @Test
    fun `credits left and limits are summed over the accounts that hold a balance, gaps in the slots included`() {
        val totals = RpcAccountTotals.of(
            listOf(
                status(1, RpcAccountStanding.OUT_OF_CREDITS, balance(0, limit = 1_000_000)),
                status(3, RpcAccountStanding.ACTIVE, balance(640_000, limit = 1_000_000)),
                status(6, RpcAccountStanding.STANDBY, balance(10_000, limit = 500_000)),
            ),
        )

        assertEquals(RpcAccountTotals(650_000, 2_500_000, 3), totals)
    }

    @Test
    fun `an account on another network and an account without a balance are left out`() {
        val totals = RpcAccountTotals.of(
            listOf(
                status(1, RpcAccountStanding.ACTIVE, balance(100, limit = 1_000)),
                status(2, RpcAccountStanding.WRONG_NETWORK, balance(900, limit = 5_000)),
                status(3, RpcAccountStanding.STANDBY, null),
            ),
        )

        assertEquals(RpcAccountTotals(100, 1_000, 1), totals)
    }

    @Test
    fun `a sum past the largest Long stays at it`() {
        val totals = RpcAccountTotals.of(
            listOf(
                status(1, RpcAccountStanding.ACTIVE, balance(Long.MAX_VALUE - 1, limit = Long.MAX_VALUE)),
                status(2, RpcAccountStanding.STANDBY, balance(5, limit = 10)),
            ),
        )

        assertEquals(RpcAccountTotals(Long.MAX_VALUE, Long.MAX_VALUE, 2), totals)
    }
}
