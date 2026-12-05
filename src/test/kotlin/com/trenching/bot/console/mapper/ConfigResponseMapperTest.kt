package com.trenching.bot.console.mapper

import com.trenching.bot.console.api.dto.DecimalRangeResponse
import com.trenching.bot.console.domain.ConfigDefaults
import com.trenching.bot.console.domain.SimulationConfigLimits
import com.trenching.bot.strategy.domain.PriceMeasure
import com.trenching.bot.strategy.domain.ReferencePoint
import com.trenching.bot.strategy.domain.SimulationConfig
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class ConfigResponseMapperTest {
    private val mapper = ConfigResponseMapperImpl()

    @Test
    fun `the defaults apply no minimum signal size and the limits give its whole-lamport range`() {
        val response = mapper.toResponse(ConfigDefaults(SimulationConfig.mvp(), SimulationConfigLimits.CURRENT))

        assertNull(response.defaults.minSignalSol)
        assertEquals(9, response.limits.minSignalSolScale)
        assertEquals(DecimalRangeResponse("0.000000001", "1000"), response.limits.minSignalSol)
    }

    @Test
    fun `the defaults take the wallet buy as the reference point and the limits list every reference point`() {
        val response = mapper.toResponse(ConfigDefaults(SimulationConfig.mvp(), SimulationConfigLimits.CURRENT))

        assertEquals("WALLET_BUY", response.defaults.referencePoint)
        assertEquals(listOf("WALLET_BUY", "BUY_SLOT_CLOSE"), response.limits.referencePoint)
    }

    @Test
    fun `a run's reference point crosses as its name`() {
        val slotClose = SimulationConfig.agreed().let {
            SimulationConfig.of(it.notional, it.maxAgeSlots, it.dipBps, it.takeProfitBps, it.stopLossBps, it.minMarketCapUsd, it.horizonSlots,
                it.latencySlots, it.transactionCostSol, quoteMint = it.quoteMint, dipWindowMs = it.dipWindowMs, maxHoldMs = it.maxHoldMs,
                hardExitStartMs = it.hardExitStartMs, priceMeasure = PriceMeasure.POST_TRADE, followWalletSells = it.followWalletSells,
                minSignalSol = it.minSignalSol, referencePoint = ReferencePoint.BUY_SLOT_CLOSE)
        }

        assertEquals("BUY_SLOT_CLOSE", mapper.toResponse(slotClose).referencePoint)
        assertEquals("WALLET_BUY", mapper.toResponse(SimulationConfig.agreed()).referencePoint)
    }

    @Test
    fun `a run's minimum signal size crosses as an exact decimal string`() {
        assertEquals("1.900000000000", mapper.toResponse(SimulationConfig.agreed()).minSignalSol)
    }
}
