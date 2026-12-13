package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.RpcAccountTestData.NOW
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.balance
import com.trenching.bot.console.solana.accounts.domain.AccountNetwork
import com.trenching.bot.console.solana.accounts.domain.BalanceProblem
import com.trenching.bot.console.solana.accounts.domain.BalanceRead
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountRules
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class RpcAccountRulesTest {
    private val fresh = RpcAccountState.fresh(RpcAccountKey(1), NOW)
    private val later = NOW.plusSeconds(900)

    @Test
    fun `the first configured account with credits is active and the lowest slot wins when both have`() {
        val configs = RpcAccountTestData.both()
        val states = mapOf(RpcAccountKey(1) to fresh, RpcAccountKey(2) to RpcAccountState.fresh(RpcAccountKey(2), NOW))

        val mainnet = configs.configured.associate { it.key to AccountNetwork.MAINNET }

        assertEquals(RpcAccountKey(1), RpcAccountRules.active(configs, states, mainnet))
        assertEquals(RpcAccountKey(2), RpcAccountRules.active(configs, states + (RpcAccountKey(1) to fresh.copy(outOfCreditsSince = NOW)), mainnet))
        assertNull(RpcAccountRules.active(configs, states.mapValues { it.value.copy(outOfCreditsSince = NOW) }, mainnet))
    }

    @Test
    fun `an account that is not verified as mainnet is never active, though it has credits`() {
        val configs = RpcAccountTestData.both()
        val states = mapOf(RpcAccountKey(1) to fresh.copy(outOfCreditsSince = NOW), RpcAccountKey(2) to RpcAccountState.fresh(RpcAccountKey(2), NOW))
        val networks = mapOf(RpcAccountKey(1) to AccountNetwork.MAINNET, RpcAccountKey(2) to AccountNetwork.UNVERIFIED)

        assertNull(RpcAccountRules.active(configs, states, networks))
        assertNull(RpcAccountRules.active(configs, states, networks + (RpcAccountKey(2) to AccountNetwork.WRONG_NETWORK)))
        assertEquals(RpcAccountKey(2), RpcAccountRules.withCredits(configs, states))
        assertEquals(RpcAccountKey(2), RpcAccountRules.active(configs, states, networks + (RpcAccountKey(2) to AccountNetwork.MAINNET)))
    }

    @Test
    fun `a read of zero credits marks the account out and keeps the time it first ran out`() {
        val out = RpcAccountRules.afterRead(fresh, BalanceRead.Read(balance(0)), NOW, resumeCredits = 1_000)
        val again = RpcAccountRules.afterRead(out, BalanceRead.Read(balance(0)), later, resumeCredits = 1_000)

        assertEquals(NOW, out.outOfCreditsSince)
        assertEquals(NOW, again.outOfCreditsSince)
        assertEquals(later, again.balanceCheckedAt)
    }

    @ParameterizedTest
    @CsvSource("999, false", "1000, true", "1001, true", "500000, true")
    fun `an account that is out returns exactly when the read reaches the resume credits`(remaining: Long, returns: Boolean) {
        val out = fresh.copy(outOfCreditsSince = NOW)

        val after = RpcAccountRules.afterRead(out, BalanceRead.Read(balance(remaining)), later, resumeCredits = 1_000)

        assertEquals(returns, after.hasCredits)
    }

    @Test
    fun `a read with credits changes nothing about an account that is not out`() {
        val after = RpcAccountRules.afterRead(fresh, BalanceRead.Read(balance(5)), later, resumeCredits = 1_000)

        assertTrue(after.hasCredits)
        assertEquals(5, after.balance?.creditsRemaining)
    }

    @Test
    fun `a failed read keeps the balance and the out-of-credits mark and records the problem`() {
        val before = RpcAccountRules.afterRead(fresh.copy(outOfCreditsSince = NOW), BalanceRead.Read(balance(400)), NOW, resumeCredits = 1_000)

        val after = RpcAccountRules.afterRead(before, BalanceRead.Unavailable(BalanceProblem.RATE_LIMITED), later, resumeCredits = 1_000)

        assertEquals(before.balance, after.balance)
        assertEquals(NOW, after.outOfCreditsSince)
        assertEquals(BalanceProblem.RATE_LIMITED, after.balanceProblem)
        assertEquals(later, after.balanceCheckedAt)
    }

    @Test
    fun `a good read clears the problem`() {
        val failed = RpcAccountRules.afterRead(fresh, BalanceRead.Unavailable(BalanceProblem.MALFORMED), NOW, resumeCredits = 1_000)

        assertNull(RpcAccountRules.afterRead(failed, BalanceRead.Read(balance(10_000)), later, resumeCredits = 1_000).balanceProblem)
    }

    @ParameterizedTest
    @CsvSource(
        "99999, 1000000, 10, true",
        "100000, 1000000, 10, false",
        "0, 1000000, 10, true",
        "5, 0, 10, false",
        "1, 100, 0, false",
        "9223372036854775807, 9223372036854775807, 100, false",
    )
    fun `low means remaining times 100 below limit times the percent, in integers`(remaining: Long, limit: Long, percent: Int, low: Boolean) {
        assertEquals(low, RpcAccountRules.isLow(balance(remaining, limit = limit, used = 0), percent))
    }

    @Test
    fun `an account out of credits that answers is back, and one that is not out is left alone`() {
        assertTrue(RpcAccountRules.afterAnswer(fresh.copy(outOfCreditsSince = NOW), later).hasCredits)
        assertEquals(fresh, RpcAccountRules.afterAnswer(fresh, later))
        assertFalse(RpcAccountRules.afterExhausted(fresh, later).hasCredits)
        assertEquals(NOW, RpcAccountRules.afterExhausted(fresh.copy(outOfCreditsSince = NOW), later).outOfCreditsSince)
    }

    private fun accounts(vararg slots: Int) = RpcAccountConfigs(slots.map { RpcAccountTestData.account(it.toLong()) })

    private fun states(configs: RpcAccountConfigs, vararg out: Int) =
        configs.configured.associate { it.key to RpcAccountState.fresh(it.key, NOW).copy(outOfCreditsSince = NOW.takeIf { _ -> it.key.id.toInt() in out }) }

    private fun networks(configs: RpcAccountConfigs, vararg unverified: Int) =
        configs.configured.associate { it.key to if (it.key.id.toInt() in unverified) AccountNetwork.UNVERIFIED else AccountNetwork.MAINNET }

    @Test
    fun `over three accounts the active one is the first in slot order with credits on mainnet`() {
        val configs = accounts(1, 2, 3)

        assertEquals(RpcAccountKey(1), RpcAccountRules.active(configs, states(configs), networks(configs)))
        assertEquals(RpcAccountKey(2), RpcAccountRules.active(configs, states(configs, 1), networks(configs)))
        assertEquals(RpcAccountKey(3), RpcAccountRules.active(configs, states(configs, 1, 2), networks(configs)))
        assertNull(RpcAccountRules.active(configs, states(configs, 1, 2, 3), networks(configs)))
        assertEquals(RpcAccountKey(1), RpcAccountRules.active(configs, states(configs, 2), networks(configs)), "an earlier account with credits is preferred again")
    }

    @Test
    fun `an unverified account in the middle is skipped for the next one that is mainnet`() {
        val configs = accounts(1, 2, 3)

        assertEquals(RpcAccountKey(3), RpcAccountRules.active(configs, states(configs, 1), networks(configs, 2)))
        assertEquals(RpcAccountKey(2), RpcAccountRules.withCredits(configs, states(configs, 1)))
    }

    @Test
    fun `over six accounts with gaps only the configured slots count`() {
        val configs = accounts(2, 3, 6)

        assertEquals(RpcAccountKey(2), RpcAccountRules.active(configs, states(configs), networks(configs)))
        assertEquals(RpcAccountKey(6), RpcAccountRules.active(configs, states(configs, 2, 3), networks(configs)))
        assertNull(RpcAccountRules.active(configs, states(configs, 2, 3, 6), networks(configs)))
        assertEquals(RpcAccountKey(6), RpcAccountRules.withCredits(configs, states(configs, 2, 3)))
    }

    @Test
    fun `with no account configured nothing is active`() {
        assertNull(RpcAccountRules.active(RpcAccountConfigs.NONE, emptyMap(), emptyMap()))
        assertNull(RpcAccountRules.withCredits(RpcAccountConfigs.NONE, emptyMap()))
    }
}
