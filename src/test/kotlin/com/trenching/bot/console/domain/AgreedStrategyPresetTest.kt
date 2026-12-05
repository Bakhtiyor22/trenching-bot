package com.trenching.bot.console.domain

import com.trenching.bot.common.MintAddress
import com.trenching.bot.strategy.domain.PriceMeasure
import com.trenching.bot.strategy.domain.ReferencePoint
import com.trenching.bot.strategy.domain.SimulationConfig
import java.io.StringReader
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.ScalarNode

/** Fails when the agreed spec's engine config drifts from the preset; the backend itself never reads `docs/`. */
class AgreedStrategyPresetTest {
    private val preset = AgreedStrategyPreset.PRESET
    private val specText = Files.readString(Path.of(AgreedStrategyPreset.SOURCE.document))
    private val spec: Map<String, String> = engineConfig(specText)

    @Test
    fun `the spec's levels, size, market cap floor and priority fee are the preset's values`() {
        assertEquals(spec.getValue("dipBps").toInt(), preset.config.dipBps)
        assertEquals(spec.getValue("takeProfitBps").toInt(), preset.config.takeProfitBps)
        assertEquals(spec.getValue("stopLossBps").toInt(), preset.config.stopLossBps)
        assertSameDecimal(spec.getValue("notionalSol"), preset.config.notional)
        assertSameDecimal(spec.getValue("minReferenceMcapUsdExclusive"), preset.config.minMarketCapUsd)
        assertSameDecimal(spec.getValue("entryPriorityFeeSol"), preset.config.transactionCostSol)
        assertSameDecimal(spec.getValue("minSignalSolExclusive"), requireNotNull(preset.config.minSignalSol))
    }

    @Test
    fun `the spec's dip window, maximum hold and hard exit start are the preset's clocks`() {
        assertEquals(spec.getValue("dipWindowMs").toLong(), preset.config.dipWindowMs)
        assertEquals(spec.getValue("maxHoldMs").toLong(), preset.config.maxHoldMs)
        assertEquals(spec.getValue("hardExitStartMs").toLong(), preset.config.hardExitStartMs)
    }

    @Test
    fun `the preset names the spec it was recovered from`() {
        assertEquals(spec.getValue("strategyName"), preset.source.strategy)
        assertEquals(spec.getValue("strategyVersion").toInt(), preset.source.version)
        assertEquals(LocalDate.parse(Regex("Last updated: (\\d{4}-\\d{2}-\\d{2})").find(specText)?.groupValues?.get(1)), preset.source.updated)
        assertEquals("decu-dip-v2-on-dip-entry-v1", preset.id)
        assertEquals("dip-entry v1", preset.engine)
    }

    @Test
    fun `the preset is the strategy's agreed configuration on dip-entry v1, with the engine defaults for what the spec does not set`() {
        val mvp = SimulationConfig.mvp()
        assertEquals(SimulationConfig.agreed(), preset.config)
        assertEquals(SimulationConfig.of(BigDecimal("0.1"), mvp.maxAgeSlots, 2000, 5500, 4000, BigDecimal("10000"), mvp.horizonSlots, 1,
            BigDecimal("0.001"), quoteMint = MintAddress.WRAPPED_SOL, dipWindowMs = 30_000, maxHoldMs = 180_000, hardExitStartMs = 240_000,
            priceMeasure = PriceMeasure.POST_TRADE, followWalletSells = true, minSignalSol = BigDecimal("1.9")),
            preset.config)
        assertEquals(4500L, preset.config.horizonSlots)
    }

    @Test
    fun `every configuration field has its status and spec reference, with the horizon only bounding the recording`() {
        assertEquals(listOf(
            PresetField("dipBps", PresetFieldStatus.AGREED, "P6", null),
            PresetField("dipWindowMs", PresetFieldStatus.AGREED, "P7", null),
            PresetField("takeProfitBps", PresetFieldStatus.AGREED, "P9", null),
            PresetField("stopLossBps", PresetFieldStatus.AGREED, "P10", null),
            PresetField("maxHoldMs", PresetFieldStatus.AGREED, "P11", null),
            PresetField("hardExitStartMs", PresetFieldStatus.AGREED, "P11", null),
            PresetField("notional", PresetFieldStatus.AGREED, "P12", "CURVE_PAYMENT_FEES_ON_TOP"),
            PresetField("transactionCostSol", PresetFieldStatus.AGREED, "entryPriorityFeeSol", "NETWORK_FEE_NOT_ADDED"),
            PresetField("quoteMint", PresetFieldStatus.AGREED, "P15", null),
            PresetField("minSignalSol", PresetFieldStatus.AGREED, "P3", "CURVE_PAYMENT_FEES_ON_TOP"),
            PresetField("minMarketCapUsd", PresetFieldStatus.AGREED, "P5", null),
            PresetField("priceMeasure", PresetFieldStatus.AGREED, "P4 / Section 5", null),
            PresetField("referencePoint", PresetFieldStatus.AGREED, "P4", null),
            PresetField("followWalletSells", PresetFieldStatus.AGREED, "Section 6 / Section 8", null),
            PresetField("latencySlots", PresetFieldStatus.ASSUMPTION, null, "REPLAY_LATENCY_ASSUMED"),
            PresetField("horizonSlots", PresetFieldStatus.ENGINE_DEFAULT, null, "RECORDING_BOUND_ONLY"),
            PresetField("maxAgeSlots", PresetFieldStatus.ENGINE_DEFAULT, null, null),
        ), preset.fields)
    }

    @Test
    fun `the four spec rules dip-entry v1 cannot apply are listed, and neither the price measure nor the signal size is one of them`() {
        assertEquals(listOf("P2", "P8", "Section 8", "P13"), preset.unsupportedRules.map { it.specRef })
        assertEquals(listOf("FIRST_EVER_BUY", "ENTRY_SLIPPAGE_15_PERCENT", "EXIT_RETRY_ECONOMICS", "ONE_POSITION_INCLUDING_IN_FLIGHT"),
            preset.unsupportedRules.map { it.code })
    }

    @Test
    fun `the spec's post-trade price measure is the preset's price measure`() {
        val section = section("## 5\\. Price measure")
        assertTrue("**one measure: the post-trade price, in SOL per token**" in section)
        assertTrue("The average fill price of a trade is never used as a trigger." in section)
        assertEquals(PriceMeasure.POST_TRADE, preset.config.priceMeasure)
    }

    @Test
    fun `the agreed reference point is the wallet buy, so a slot-close run differs from the agreed preset`() {
        assertEquals(ReferencePoint.WALLET_BUY, preset.config.referencePoint)
        assertEquals(PresetField("referencePoint", PresetFieldStatus.AGREED, "P4", null), preset.fields.single { it.field == "referencePoint" })
    }

    @Test
    fun `the spec's rule on Decu's sells is the preset's wallet-sell rule, at entry and while holding`() {
        val window = section("## 6\\. Dip window and timing")
        assertTrue("A Decu sell in the same slot as the dip blocks the entry." in window)
        assertTrue("| Decu sells any amount of the token | `WALLET_SOLD` |" in section("## 8\\. Exits"))
        assertTrue(preset.config.followWalletSells)
    }

    private fun section(heading: String): String =
        requireNotNull(Regex("$heading\\s+(.*?)\\n## ", RegexOption.DOT_MATCHES_ALL).find(specText.replace("\r\n", "\n"))) {
            "spec section $heading not found"
        }.groupValues[1]

    private fun assertSameDecimal(expected: String, actual: BigDecimal) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected but was ${actual.toPlainString()}")

    /** The raw scalar text of each top-level key of the spec's engine config, so decimals are compared exactly. */
    private fun engineConfig(markdown: String): Map<String, String> {
        val block = requireNotNull(Regex("### Config \\(engine format\\)\\s+```yaml\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
            .find(markdown.replace("\r\n", "\n"))) { "engine config block not found in the spec" }.groupValues[1]
        val root = Yaml().compose(StringReader(block)) as MappingNode
        return root.value.mapNotNull { tuple ->
            val key = (tuple.keyNode as ScalarNode).value
            (tuple.valueNode as? ScalarNode)?.let { key to it.value }
        }.toMap()
    }
}
