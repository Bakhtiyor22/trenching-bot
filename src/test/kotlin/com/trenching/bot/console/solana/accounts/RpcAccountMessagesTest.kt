package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.RpcAccountTestData.NOW
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.balance
import com.trenching.bot.console.solana.accounts.RpcAccountTestData.account
import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.RpcAccountMessages
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.notification.NotificationKind
import com.trenching.bot.notification.NotificationLink
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class RpcAccountMessagesTest {
    private companion object {
        val UTC: ZoneId = ZoneOffset.UTC
        val TASHKENT: ZoneId = ZoneOffset.ofHours(5)
    }

    private val configs = RpcAccountConfigs(listOf(account(1, "Alpha"), account(2, "Beta"), account(3), account(4, "Delta")))
    private val fresh = configs.configured.associate { it.key to RpcAccountState.fresh(it.key, NOW) }

    private fun states(vararg changes: Pair<Int, (RpcAccountState) -> RpcAccountState>): Map<RpcAccountKey, RpcAccountState> =
        fresh + changes.associate { (slot, change) -> RpcAccountKey(slot.toLong()) to change(fresh.getValue(RpcAccountKey(slot.toLong()))) }

    private fun out(state: RpcAccountState) = state.copy(outOfCreditsSince = NOW)
    private fun read(remaining: Long) = { state: RpcAccountState -> state.copy(balance = balance(remaining), balanceCheckedAt = NOW) }

    private fun switched(from: Int?, to: Int?, states: Map<RpcAccountKey, RpcAccountState> = fresh, zone: ZoneId = UTC, at: Instant = NOW) =
        RpcAccountMessages.switched(from?.let { RpcAccountKey(it.toLong()) }, to?.let { RpcAccountKey(it.toLong()) }, at, configs, states, zone)

    @Test
    fun `a move forward names the project, its position and every account in position order, and links the Solana page`() {
        val message = switched(1, 2, states(1 to ::out, 2 to read(450_000)))

        assertEquals("RPC_ACCOUNT_SWITCHED|account-1|account-2|2026-11-22T10:00:00Z", message.key)
        assertEquals(NotificationKind.RPC_ACCOUNT_SWITCHED, message.kind)
        assertEquals("RPC moved to Beta (account 2 of 4)", message.title)
        assertEquals(
            listOf(
                "Capture now uses Beta.",
                "Alpha: out of credits since 22 Nov 10:00",
                "Beta: 450,000 of 1,000,000 credits left, the cycle ends 2026-12-05 (UTC)",
                "Account 3: credits not known",
                "Delta: credits not known",
            ),
            message.lines,
        )
        assertEquals(listOf(NotificationLink("Solana page", "/solana")), message.links)
    }

    @Test
    fun `an account is named by its project name, whatever it is`() {
        assertEquals("RPC moved to Account 3 (account 3 of 4)", switched(2, 3).title)
    }

    @Test
    fun `times read in the zone the caller passes, not in UTC`() {
        val message = switched(1, 2, states(1 to ::out), TASHKENT)

        assertEquals("Alpha: out of credits since 22 Nov 15:00", message.lines[1])
    }

    @Test
    fun `a move to a lower position is a return, and the loss of every account has its own title and key`() {
        val back = switched(3, 1)
        val none = switched(2, null, states(1 to ::out, 2 to ::out), at = Instant.parse("2026-11-23T00:00:00Z"))

        assertEquals("RPC is back on Alpha (account 1 of 4)", back.title)
        assertEquals("RPC_ACCOUNT_SWITCHED|account-3|account-1|2026-11-22T10:00:00Z", back.key)
        assertEquals("No RPC account has credits", none.title)
        assertEquals("RPC_ACCOUNT_SWITCHED|account-2|none|2026-11-23T00:00:00Z", none.key)
        assertEquals("Capture is held until an account has credits again.", none.lines.first())
    }

    @Test
    fun `a move from none to an account is a move, not a return`() {
        val message = switched(null, 1)

        assertEquals("RPC moved to Alpha (account 1 of 4)", message.title)
        assertEquals("RPC_ACCOUNT_SWITCHED|none|account-1|2026-11-22T10:00:00Z", message.key)
    }

    @Test
    fun `the position is the account's place out of the number of accounts, whatever its id`() {
        val gapped = RpcAccountConfigs(listOf(account(1, "Alpha"), account(7, "Gamma", position = 2)))
        val message = RpcAccountMessages.switched(
            RpcAccountKey(1), RpcAccountKey(7), NOW, gapped, gapped.configured.associate { it.key to RpcAccountState.fresh(it.key, NOW) }, UTC,
        )

        assertEquals("RPC moved to Gamma (account 2 of 2)", message.title)
    }

    @Test
    fun `a project name with markup characters stays plain text in the notification`() {
        val risky = RpcAccountConfigs(listOf(account(1, "A<b>&Co"), account(2, "B&B <x>")))
        val message = RpcAccountMessages.switched(
            RpcAccountKey(1), RpcAccountKey(2), NOW, risky, risky.configured.associate { it.key to RpcAccountState.fresh(it.key, NOW) }, UTC,
        )

        assertEquals("RPC moved to B&B <x> (account 2 of 2)", message.title)
        assertEquals("A<b>&Co: credits not known", message.lines[1])
    }

    @Test
    fun `no message carries an endpoint, a key or a project id`() {
        val everything = listOf(switched(1, 2, states(1 to ::out)), RpcAccountMessages.lowBalance(configs.configured[1], fresh.getValue(RpcAccountKey(2)).let(read(90_000))))
            .joinToString { it.toString() }

        assertFalse(everything.contains("http"))
        assertFalse(everything.contains("KEY-"))
        assertFalse(everything.contains("project-"))
    }

    @Test
    fun `a low balance is keyed by slot label and cycle end, names the project and says how much is left of the limit`() {
        val state = read(90_000)(fresh.getValue(RpcAccountKey(2)))
        val message = RpcAccountMessages.lowBalance(configs.configured[1], state)

        assertEquals("RPC_BALANCE_LOW|account-2|2026-12-05", message.key)
        assertEquals("RPC credits are low on Beta", message.title)
        assertEquals(listOf("Beta: 90,000 of 1,000,000 credits left, the cycle ends 2026-12-05 (UTC)"), message.lines)
        assertEquals("/solana", message.links.single().path)
        assertNull(message.lines.firstOrNull { it.contains("api-key") })
    }

    @Test
    fun `a low balance names the account by its project name`() {
        val message = RpcAccountMessages.lowBalance(configs.configured[2], read(90_000)(fresh.getValue(RpcAccountKey(3))))

        assertEquals("RPC credits are low on Account 3", message.title)
        assertEquals("RPC_BALANCE_LOW|account-3|2026-12-05", message.key)
    }

    @Test
    fun `with no account stored the message says so and points to the Accounts page, not at credits`() {
        val message = RpcAccountMessages.switched(RpcAccountKey(1), null, NOW, RpcAccountConfigs.NONE, emptyMap(), UTC)

        assertEquals("No RPC account is stored", message.title)
        assertEquals(listOf("Capture is held until an account is added on the Accounts page."), message.lines)
        assertEquals(listOf(NotificationLink("Accounts page", "/accounts")), message.links)
        assertEquals("RPC_ACCOUNT_SWITCHED|account-1|none|2026-11-22T10:00:00Z", message.key)
    }

    @Test
    fun `with accounts stored but none with credits the message still talks about credits`() {
        val message = switched(1, null, states(1 to ::out, 2 to ::out, 3 to ::out, 4 to ::out))

        assertEquals("No RPC account has credits", message.title)
        assertEquals("Capture is held until an account has credits again.", message.lines.first())
        assertEquals(listOf(NotificationLink("Solana page", "/solana")), message.links)
    }
}
