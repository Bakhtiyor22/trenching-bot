package com.trenching.bot.console.automation.domain

import com.trenching.bot.strategy.domain.SimulationConfig
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

/** Versions plan Key Decisions 6 and 7 and Rules 5 to 7: what may be deactivated and activated, and the first reason for a refusal. */
class VariationEditRulesStateTest {
    private val agreed = SimulationConfig.agreed()
    private val capture = BigDecimal("1.5")
    private val other = SimulationConfig.of(
        BigDecimal("0.2"), 2, 2000, 5500, 4000, BigDecimal("10000"), 4500, 1, BigDecimal("0.001"), minSignalSol = BigDecimal("1.9"),
    )

    @Test
    fun `the baseline cannot be deactivated and any other label can`() {
        assertFailsWith<VariationBaselineException> { VariationEditRules.requireDeactivatable("V00") }
        VariationEditRules.requireDeactivatable("V05")
        VariationEditRules.requireDeactivatable("V03.3")
    }

    @Test
    fun `a passive variation with new settings and a big enough minimum signal is activatable`() {
        VariationEditRules.requireActivatable(passive(other), listOf(active("V00", agreed)), capture)
    }

    @Test
    fun `settings an active variation has are refused as a duplicate naming it, before the minimum signal is looked at`() {
        val mvp = SimulationConfig.mvp()
        val duplicate = assertFailsWith<VariationDuplicateException> {
            VariationEditRules.requireActivatable(passive(mvp), listOf(active("V00", agreed), active("V07", mvp)), capture)
        }

        assertEquals("V07", duplicate.label)
    }

    @Test
    fun `a missing minimum signal or one below the capture filter is not activatable, with a reason sentence naming the filter`() {
        val missing = assertFailsWith<VariationNotActivatableException> { VariationEditRules.requireActivatable(passive(SimulationConfig.mvp()), emptyList(), capture) }
        val below = assertFailsWith<VariationNotActivatableException> { VariationEditRules.requireActivatable(passive(agreed), emptyList(), BigDecimal("2.0")) }

        assertEquals("must be at least the capture filter, 1.5 SOL", missing.reason)
        assertEquals("must be at least the capture filter, 2.0 SOL", below.reason)
    }

    @Test
    fun `a minimum signal equal to the capture filter is activatable`() {
        VariationEditRules.requireActivatable(passive(agreed), emptyList(), BigDecimal("1.9"))
    }

    @Test
    fun `a passive variation is refused for an edit with its own code`() {
        val refused = assertFailsWith<VariationPassiveException> { VariationEditRules.requireEditable(passive(other), agreed, emptyList()) }

        assertEquals("A passive variation cannot be edited label=V05", refused.message)
    }

    @Test
    fun `a variation is passive exactly when it has a passive time, and an earlier span ends no earlier than it starts`() {
        assertFailsWith<IllegalArgumentException> { passive(other).copy(passiveSince = null) }
        assertFailsWith<IllegalArgumentException> { passive(other).copy(state = VariationState.ACTIVE) }
        assertFailsWith<IllegalArgumentException> { VariationSpan(Instant.parse("2026-11-12T00:00:00Z"), Instant.parse("2026-11-11T00:00:00Z")) }
        assertNull(VariationSpan(null, Instant.EPOCH).activeFrom)
    }

    private fun active(label: String, config: SimulationConfig) =
        Variation("p", label, label.drop(1).toInt(), VariationState.ACTIVE, config, null, null, null, null, Instant.EPOCH, emptyList())

    private fun passive(config: SimulationConfig) =
        Variation("p", "V05", 5, VariationState.PASSIVE, config, null, Instant.EPOCH, null, null, Instant.EPOCH, emptyList())
}
