package com.trenching.bot.console

import com.trenching.bot.common.MintAddress
import com.trenching.bot.console.report.RunReportReader
import com.trenching.bot.replay.application.ReplayRunner
import com.trenching.bot.replay.infrastructure.fixture.ReplayDatasetLoader
import com.trenching.bot.strategy.domain.PriceMeasure
import com.trenching.bot.strategy.domain.ReferencePoint
import com.trenching.bot.strategy.domain.SimulationConfig
import com.trenching.bot.support.AgreedDipSample
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule

class RunReportReaderTest {
    private val json = JsonMapper.builder().addModule(kotlinModule()).build()
    private val reader = RunReportReader(json)

    @Test
    fun `reads the configuration of a replay report back exactly`() {
        val dataset = requireNotNull(javaClass.getResourceAsStream("/replay/samples/dip-sample-v3.json")).use {
            ReplayDatasetLoader(json).load(it)
        }
        val config = SimulationConfig.of(BigDecimal("12345678901234.123456789"), 1, 1400, 2500, 1200, BigDecimal("12000.5"), 900, 7,
            BigDecimal("0.012345678901"))
        val report = json.writeValueAsString(ReplayRunner().run(dataset, config))

        val facts = reader.read(report)

        assertEquals(config, facts.config)
        assertEquals("12345678901234.123456789000", facts.config.notional.toPlainString())
        assertEquals("0.012345678901", facts.config.transactionCostSol.toPlainString())
    }

    @Test
    fun `reads the agreed configuration back with its clocks, its price measure, its wallet-sell rule and its minimum signal size`() {
        val config = SimulationConfig.agreed()

        val facts = reader.read(json.writeValueAsString(ReplayRunner().run(AgreedDipSample.dataset(), config)))

        assertEquals(config, facts.config)
        assertEquals(listOf(30_000L, 180_000L, 240_000L), listOf(facts.config.dipWindowMs, facts.config.maxHoldMs, facts.config.hardExitStartMs))
        assertEquals(PriceMeasure.POST_TRADE, facts.config.priceMeasure)
        assertTrue(facts.config.followWalletSells)
        assertEquals("1.900000000000", facts.config.minSignalSol?.toPlainString())
    }

    @Test
    fun `reads a snapshot stored before engine dip-paper-v5, without the price measure or the wallet-sell rule, with their defaults, ignoring scenario fields`() {
        val report = """
            {"runId":"run","configuration":{"latencySlots":1,"maxAgeSlots":2,"dipBps":1500,"takeProfitBps":3000,"stopLossBps":1500,
              "minMarketCapUsd":10000.000000000000,"horizonSlots":4500,
              "notional":0.100000000000,"quoteMint":{"value":"${MintAddress.WRAPPED_SOL.value}"},"transactionCostSol":0.001000000000,
              "strategyName":"dip-entry","strategyVersion":"1"},
             "scenarios":[
              {"intent":{"id":"intent-1","entryOffset":1},"outcome":{},"position":{},"exitUnavailable":"MISSING_OBSERVATION"},
              {"intent":{"id":"intent-2","entryOffset":2},"outcome":{},"position":null,"exitUnavailable":null}]}
        """.trimIndent()

        val facts = reader.read(report)

        assertEquals(SimulationConfig.mvp(), facts.config)
        assertEquals(PriceMeasure.TRADE_AVERAGE, facts.config.priceMeasure)
        assertFalse(facts.config.followWalletSells)
        assertEquals(ReferencePoint.WALLET_BUY, facts.config.referencePoint)
    }

    @Test
    fun `reads a snapshot stored before engine dip-paper-v7, without the reference point, as the wallet buy`() {
        val report = json.writeValueAsString(ReplayRunner().run(AgreedDipSample.dataset(), SimulationConfig.agreed()))
            .replace(Regex(",?\"referencePoint\":\"[A-Z_]+\""), "")

        val facts = reader.read(report)

        assertEquals(SimulationConfig.agreed(), facts.config)
        assertEquals(ReferencePoint.WALLET_BUY, facts.config.referencePoint)
    }

    @Test
    fun `reads the slot-close reference back from a serialized replay report`() {
        val config = SimulationConfig.of(BigDecimal("0.1"), 2, 1500, 3000, 1500, BigDecimal("10000"), 4500, 1, BigDecimal("0.001"),
            priceMeasure = PriceMeasure.POST_TRADE, referencePoint = ReferencePoint.BUY_SLOT_CLOSE)
        val report = json.writeValueAsString(ReplayRunner().run(AgreedDipSample.dataset(), config))

        val facts = reader.read(report)

        assertTrue(report.contains("\"referencePoint\":\"BUY_SLOT_CLOSE\""))
        assertEquals(config, facts.config)
        assertEquals(ReferencePoint.BUY_SLOT_CLOSE, facts.config.referencePoint)
    }

    @Test
    fun `reads the slot-close reference back from a report that carries it`() {
        val report = """
            {"runId":"run","configuration":{"latencySlots":1,"maxAgeSlots":2,"dipBps":1500,"takeProfitBps":3000,"stopLossBps":1500,
              "minMarketCapUsd":10000.000000000000,"horizonSlots":4500,
              "notional":0.100000000000,"quoteMint":{"value":"${MintAddress.WRAPPED_SOL.value}"},"transactionCostSol":0.001000000000,
              "strategyName":"dip-entry","strategyVersion":"1","priceMeasure":"POST_TRADE","referencePoint":"BUY_SLOT_CLOSE"},
             "scenarios":[]}
        """.trimIndent()

        assertEquals(ReferencePoint.BUY_SLOT_CLOSE, reader.read(report).config.referencePoint)
    }
}
