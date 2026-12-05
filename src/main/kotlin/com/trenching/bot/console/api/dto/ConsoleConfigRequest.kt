package com.trenching.bot.console.api.dto

import com.fasterxml.jackson.annotation.JsonAnySetter
import tools.jackson.databind.JsonNode

/**
 * Raw JSON nodes so every field is checked for its JSON type: Jackson would otherwise coerce a
 * number into a String notional, or truncate 10.5 into an Int. [unknownFields] collects every other
 * property, such as the removed `feeBps` and `slippageBps`, so each is reported instead of ignored. Each level may be sent
 * as basis points or as a percent string; when both are sent they must agree. The timed clocks are whole milliseconds, absent
 * or null for an untimed run; `maxHoldMs` and `hardExitStartMs` are sent together. `priceMeasure` is a `PriceMeasure` name and
 * `followWalletSells` a JSON boolean; absent or null, each keeps its `mvp()` value. `minSignalSol` is a plain decimal string of
 * whole lamports; absent or null applies no minimum signal size. `referencePoint` is a `ReferencePoint` name; absent or null is
 * `WALLET_BUY`.
 */
data class ConsoleConfigRequest(
    val notional: JsonNode? = null,
    val maxAgeSlots: JsonNode? = null,
    val dipBps: JsonNode? = null,
    val dipPercent: JsonNode? = null,
    val takeProfitBps: JsonNode? = null,
    val takeProfitPercent: JsonNode? = null,
    val stopLossBps: JsonNode? = null,
    val stopLossPercent: JsonNode? = null,
    val minMarketCapUsd: JsonNode? = null,
    val horizonSlots: JsonNode? = null,
    val latencySlots: JsonNode? = null,
    val transactionCostSol: JsonNode? = null,
    val quoteMint: JsonNode? = null,
    val dipWindowMs: JsonNode? = null,
    val maxHoldMs: JsonNode? = null,
    val hardExitStartMs: JsonNode? = null,
    val priceMeasure: JsonNode? = null,
    val followWalletSells: JsonNode? = null,
    val minSignalSol: JsonNode? = null,
    val referencePoint: JsonNode? = null,
    @param:JsonAnySetter
    val unknownFields: Map<String, JsonNode> = emptyMap(),
)
