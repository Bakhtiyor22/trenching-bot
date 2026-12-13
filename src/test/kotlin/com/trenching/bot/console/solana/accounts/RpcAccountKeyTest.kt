package com.trenching.bot.console.solana.accounts

import com.trenching.bot.console.solana.accounts.domain.RpcAccountConfigs
import com.trenching.bot.console.solana.accounts.domain.RpcAccountKey
import com.trenching.bot.console.solana.accounts.domain.RpcAccountState
import com.trenching.bot.console.solana.accounts.infrastructure.persistence.RpcAccountEntity
import com.trenching.bot.console.solana.accounts.infrastructure.persistence.RpcAccountRecords
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class RpcAccountKeyTest {
    @Test
    fun `the label is account- and the id, and parsing it gives the same key back`() {
        assertEquals("account-1", RpcAccountKey(1).label)
        assertEquals("account-250", RpcAccountKey(250).label)
        assertEquals(RpcAccountKey(7), RpcAccountKey.ofLabel("account-7"))
        assertEquals(RpcAccountKey(42), RpcAccountKey.ofLabel(RpcAccountKey(42).label))
        assertEquals(RpcAccountKey(100), RpcAccountKey.ofLabel("account-100"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["primary", "backup", "account-0", "account-01", "account-", "account-1 ", " account-1", "Account-1", "account-1x", "account--1", "account-9999999999999999999", ""])
    fun `a label that is not exactly account-id with a positive id and no leading zero is no account`(label: String) {
        assertNull(RpcAccountKey.ofLabel(label))
    }

    @Test
    fun `an id below 1 cannot be built`() {
        listOf(0L, -1L).forEach { id -> assertFailsWith<IllegalArgumentException> { RpcAccountKey(id) } }
    }

    @Test
    fun `printing a config names the key only`() {
        val text = RpcAccountTestData.account(2, projectName = "Main project").toString()

        assertEquals("RpcAccountConfig(key=account-2)", text)
    }

    @Test
    fun `the configs are kept in position order, whatever the ids, and an account is configured once`() {
        val configs = RpcAccountConfigs(listOf(RpcAccountTestData.account(3, position = 2), RpcAccountTestData.account(9, position = 1)))

        assertEquals(listOf(9L, 3L), configs.configured.map { it.key.id })
        assertNotNull(configs[RpcAccountKey(3)])
        assertNull(configs[RpcAccountKey(2)])
        assertFailsWith<IllegalArgumentException> { RpcAccountConfigs(listOf(RpcAccountTestData.account(1), RpcAccountTestData.account(1, position = 2))) }
    }

    @Test
    fun `two accounts cannot share a position`() {
        assertFailsWith<IllegalArgumentException> { RpcAccountConfigs(listOf(RpcAccountTestData.account(1), RpcAccountTestData.account(2, position = 1))) }
    }

    @Test
    fun `a stored row is an account state only when its name is account-id`() {
        fun row(name: String) = RpcAccountEntity(name, null, null, null, null, null, null, null, null, Instant.EPOCH)

        assertNull(RpcAccountRecords.toState(row("primary")))
        assertNull(RpcAccountRecords.toState(row("backup")))
        assertEquals(RpcAccountKey(5), RpcAccountRecords.toState(row("account-5"))?.key)
        assertEquals("account-99", RpcAccountRecords.newEntity(RpcAccountState.fresh(RpcAccountKey(99), Instant.EPOCH)).name)
    }
}
