package com.trenching.bot.console.automation

import com.trenching.bot.console.automation.api.dto.AutomationVariationConfigRequest
import com.trenching.bot.console.automation.domain.SweepPlans
import com.trenching.bot.strategy.domain.SimulationConfig
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue

/** Variation requests as the console sends them, for the variation tests: a body of the decu plan's own configurations, with levels sent as percents. */
object AutomationVariationRequests {
    val json: JsonMapper = JsonMapper.builder().addModule(kotlinModule()).build()
    private val plan = SweepPlans.DECU_SWEEP_1

    fun request(requestId: String, config: String): AutomationVariationConfigRequest =
        json.readValue<AutomationVariationConfigRequest>("""{"requestId":"$requestId","config":$config}""")

    /** V04's configuration with the take profit and stop loss sent as percents, which is how the console sends a level. */
    fun config(takeProfitPercent: String, stopLossPercent: String) =
        body(plan.entries.single { it.label == "V04" }.config, takeProfitPercent, stopLossPercent)

    fun body(config: SimulationConfig, takeProfitPercent: String? = null, stopLossPercent: String? = null): String {
        val fields = linkedMapOf(
            "notional" to "\"${config.notional.toPlainString()}\"", "maxAgeSlots" to "${config.maxAgeSlots}", "dipBps" to "${config.dipBps}",
            "minMarketCapUsd" to "\"${config.minMarketCapUsd.toPlainString()}\"", "horizonSlots" to "${config.horizonSlots}",
            "latencySlots" to "${config.latencySlots}", "transactionCostSol" to "\"${config.transactionCostSol.toPlainString()}\"",
            "quoteMint" to "\"${config.quoteMint.value}\"", "dipWindowMs" to "${config.dipWindowMs}", "maxHoldMs" to "${config.maxHoldMs}",
            "hardExitStartMs" to "${config.hardExitStartMs}", "priceMeasure" to "\"${config.priceMeasure.name}\"",
            "followWalletSells" to "${config.followWalletSells}", "minSignalSol" to "\"${config.minSignalSol?.toPlainString()}\"",
        )
        if (takeProfitPercent != null) fields["takeProfitPercent"] = "\"$takeProfitPercent\"" else fields["takeProfitBps"] = "${config.takeProfitBps}"
        if (stopLossPercent != null) fields["stopLossPercent"] = "\"$stopLossPercent\"" else fields["stopLossBps"] = "${config.stopLossBps}"
        return fields.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }
    }
}
