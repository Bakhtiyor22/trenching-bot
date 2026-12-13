package com.trenching.bot.console.mapper

import com.trenching.bot.console.api.dto.RpcAccountResponse
import com.trenching.bot.console.solana.accounts.RpcAccountTestData
import com.trenching.bot.console.solana.accounts.application.RpcAccountStanding
import com.trenching.bot.console.solana.accounts.application.RpcAccountStatus
import com.trenching.bot.console.solana.accounts.application.RpcAccountTotals
import com.trenching.bot.console.solana.accounts.application.RpcAccountsSnapshot
import com.trenching.bot.console.solana.accounts.domain.BalanceProblem
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class RpcAccountsMapperTest {
    private val mapper = RpcAccountsMapperImpl()
    private val now = RpcAccountTestData.NOW

    @Test
    fun `an account's balance, standing and problem reach the response, and a wrong network keeps its own state`() {
        val read = RpcAccountState.fresh(RpcAccountKey(1), now).copy(balance = RpcAccountTestData.balance(640_000, plan = "Developer"), balanceCheckedAt = now)
        val unread = RpcAccountState.fresh(RpcAccountKey(2), now).copy(balanceProblem = BalanceProblem.NO_PROJECT_ID, balanceCheckedAt = now)
        val snapshot = RpcAccountsSnapshot(
            RpcAccountKey(1),
            listOf(
                RpcAccountStatus(RpcAccountKey(1), 1, RpcAccountStanding.ACTIVE, "Alpha", "primary.example.test", "a1b2", java.time.Instant.parse("2026-12-01T09:00:00Z"), read),
                RpcAccountStatus(RpcAccountKey(3), 3, RpcAccountStanding.WRONG_NETWORK, "Gamma", "backup.example.test", "", java.time.Instant.EPOCH, unread.copy(key = RpcAccountKey(3))),
            ),
            RpcAccountTotals(640_000, 1_000_000, 1),
        )

        val response = mapper.toResponse(snapshot, canEdit = true)

        assertEquals("account-1", response.active)
        val primary = response.accounts[0]
        assertEquals(listOf("account-1", 1, "Alpha", "ACTIVE"), listOf(primary.name, primary.position, primary.projectName, primary.state))
        assertEquals(listOf(640_000L, 360_000L, 1_000_000L), listOf(primary.creditsRemaining, primary.creditsUsed, primary.creditsLimit))
        assertEquals(LocalDate.parse("2026-12-05"), primary.cycleEndsOn)
        assertEquals("Developer", primary.plan)
        assertNull(primary.balanceProblem)
        assertEquals("a1b2", primary.keyHint)
        assertEquals(java.time.Instant.parse("2026-12-01T09:00:00Z"), primary.addedAt)
        assertEquals(true, response.canEdit)
        val backup = response.accounts[1]
        assertEquals(listOf("account-3", 3, "Gamma", "WRONG_NETWORK"), listOf(backup.name, backup.position, backup.projectName, backup.state))
        assertEquals("NO_PROJECT_ID", backup.balanceProblem)
        assertNull(backup.creditsRemaining)
    }

    @Test
    fun `the totals are copied and the response has no configured flag`() {
        val response = mapper.toResponse(RpcAccountsSnapshot(null, emptyList(), RpcAccountTotals(640_000, 1_000_000, 1)), canEdit = false)

        assertNull(response.active)
        assertEquals(false, response.canEdit)
        assertEquals(listOf<Number>(640_000L, 1_000_000L, 1), listOf(response.totals.creditsRemaining, response.totals.creditsLimit, response.totals.accountsCounted))
        assertEquals(emptyList(), RpcAccountResponse::class.java.declaredFields.filter { it.name == "configured" || it.name == "slot" })
    }
}
