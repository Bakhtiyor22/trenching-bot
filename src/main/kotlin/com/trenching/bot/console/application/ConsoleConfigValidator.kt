package com.trenching.bot.console.application

import com.trenching.bot.common.DecimalPolicy
import com.trenching.bot.common.MintAddress
import com.trenching.bot.console.api.dto.ConsoleConfigRequest
import com.trenching.bot.console.domain.ConfigErrorCode
import com.trenching.bot.console.domain.ConfigValidation
import com.trenching.bot.console.domain.NumberRange
import com.trenching.bot.console.domain.PercentConversion
import com.trenching.bot.console.domain.PercentToBps
import com.trenching.bot.console.domain.SimulationConfigLimits
import com.trenching.bot.strategy.domain.PriceMeasure
import com.trenching.bot.strategy.domain.ReferencePoint
import com.trenching.bot.strategy.domain.SimulationConfig
import java.math.BigDecimal
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/**
 * Checks every field of a run's configuration and reports each bad one; absent fields take the `mvp()` value (the timed
 * clocks: unset) and a property that is not a configuration field is reported rather than ignored. A level sent as a percent is converted to
 * exact basis points here, before the run starts, so the stored and hashed configuration never sees the percent. The price
 * measure is one of its names and the wallet-sell rule a JSON boolean, never a string or a number coerced into one. The minimum
 * signal size is optional: absent, it applies no minimum, which is the `mvp()` value.
 *
 * [validateVariation] is the same check for a stored variation, which has no defaults (editable-variations plan Key Decision 6):
 * every field must be sent, so none silently takes its `mvp()` value, except [REFERENCE_POINT]: a newer opt-in rule whose absence
 * means the agreed `WALLET_BUY`, as on a run, so older clients and stored variations keep working. A level may be sent as either of its two forms, an unset
 * timed clock must be sent as an explicit null, and the minimum signal size must be set and at or above the capture filter's.
 */
@Component
class ConsoleConfigValidator {
    private val limits = SimulationConfigLimits.CURRENT

    fun validate(request: ConsoleConfigRequest?): ConfigValidation =
        if (request == null) ConfigValidation.Valid(SimulationConfig.mvp()) else check(request, null)

    /** [minSignalSolFloor] is the smallest minimum signal size a variation may have: the capture filter's, below which a buy is never captured. */
    fun validateVariation(request: ConsoleConfigRequest?, minSignalSolFloor: BigDecimal): ConfigValidation =
        check(request ?: ConsoleConfigRequest(), minSignalSolFloor)

    /** [minSignalSolFloor] null is the run-start mode, where an absent field takes its default; set, it is the variation mode. */
    private fun check(request: ConsoleConfigRequest, minSignalSolFloor: BigDecimal?): ConfigValidation {
        val defaults = SimulationConfig.mvp()
        val errors = linkedMapOf<String, String>()
        val conflicts = mutableSetOf<String>()
        val notional = notional(request.notional, defaults.notional, errors)
        val maxAgeSlots = integer(MAX_AGE_SLOTS, request.maxAgeSlots, defaults.maxAgeSlots, limits.maxAgeSlots, errors)
        val dipBps = level(DIP_BPS, request.dipBps, DIP_PERCENT, request.dipPercent, defaults.dipBps, limits.dipBps, errors, conflicts)
        val takeProfitBps = level(TAKE_PROFIT_BPS, request.takeProfitBps, TAKE_PROFIT_PERCENT, request.takeProfitPercent,
            defaults.takeProfitBps, limits.takeProfitBps, errors, conflicts)
        val stopLossBps = level(STOP_LOSS_BPS, request.stopLossBps, STOP_LOSS_PERCENT, request.stopLossPercent, defaults.stopLossBps,
            limits.stopLossBps, errors, conflicts)
        val minMarketCapUsd = marketCap(request.minMarketCapUsd, defaults.minMarketCapUsd, errors)
        val horizonSlots = integer(HORIZON_SLOTS, request.horizonSlots, defaults.horizonSlots, limits.horizonSlots, errors)
        val latencySlots = integer(LATENCY_SLOTS, request.latencySlots, defaults.latencySlots, limits.latencySlots, errors)
        val transactionCostSol = transactionCost(request.transactionCostSol, defaults.transactionCostSol, errors)
        val quoteMint = quoteMint(request.quoteMint, defaults.quoteMint, errors)
        val dipWindowMs = integerOrNull(DIP_WINDOW_MS, request.dipWindowMs, limits.dipWindowMs, errors)
        val maxHoldMs = integerOrNull(MAX_HOLD_MS, request.maxHoldMs, limits.maxHoldMs, errors)
        val hardExitStartMs = integerOrNull(HARD_EXIT_START_MS, request.hardExitStartMs, limits.hardExitStartMs, errors)
        requirePair(MAX_HOLD_MS, maxHoldMs, HARD_EXIT_START_MS, request.hardExitStartMs, errors)
        requirePair(HARD_EXIT_START_MS, hardExitStartMs, MAX_HOLD_MS, request.maxHoldMs, errors)
        val priceMeasure = priceMeasure(request.priceMeasure, defaults.priceMeasure, errors)
        val followWalletSells = boolean(FOLLOW_WALLET_SELLS, request.followWalletSells, defaults.followWalletSells, errors)
        val referencePoint = referencePoint(request.referencePoint, defaults.referencePoint, errors)
        if (minSignalSolFloor == null || !isAbsent(request.priceMeasure)) requireSlotCloseOnPostTrade(referencePoint, priceMeasure, errors)
        val minSignalSol = minSignal(request.minSignalSol, errors)
        if (minSignalSolFloor != null) {
            requireEveryField(request, errors)
            requireVariationRules(minSignalSol, quoteMint, minSignalSolFloor, errors)
        }
        request.unknownFields.keys.forEach { errors[it] = UNKNOWN_FIELD_MESSAGE }
        if (errors.isNotEmpty()) return ConfigValidation.Invalid(errors, errorCode(errors.keys, conflicts))
        return ConfigValidation.Valid(SimulationConfig.of(notional, maxAgeSlots, dipBps, takeProfitBps, stopLossBps, minMarketCapUsd,
            horizonSlots, latencySlots, transactionCostSol, quoteMint = quoteMint, dipWindowMs = dipWindowMs, maxHoldMs = maxHoldMs,
            hardExitStartMs = hardExitStartMs, priceMeasure = priceMeasure, followWalletSells = followWalletSells,
            minSignalSol = minSignalSol, referencePoint = referencePoint))
    }

    /** A field that is absent, or null where null is no value, is reported unless it already has a reason; a level is missing when neither of its forms is sent. */
    private fun requireEveryField(request: ConsoleConfigRequest, errors: MutableMap<String, String>) {
        val needed = mapOf(NOTIONAL to request.notional, MAX_AGE_SLOTS to request.maxAgeSlots, MIN_MARKET_CAP_USD to request.minMarketCapUsd,
            HORIZON_SLOTS to request.horizonSlots, LATENCY_SLOTS to request.latencySlots, TRANSACTION_COST_SOL to request.transactionCostSol,
            QUOTE_MINT to request.quoteMint, PRICE_MEASURE to request.priceMeasure, FOLLOW_WALLET_SELLS to request.followWalletSells,
            MIN_SIGNAL_SOL to request.minSignalSol,
            DIP_BPS to sent(request.dipBps, request.dipPercent),
            TAKE_PROFIT_BPS to sent(request.takeProfitBps, request.takeProfitPercent),
            STOP_LOSS_BPS to sent(request.stopLossBps, request.stopLossPercent))
        needed.filterValues(::isAbsent).keys.forEach { errors.putIfAbsent(it, REQUIRED_MESSAGE) }
        val clocks = mapOf(DIP_WINDOW_MS to request.dipWindowMs, MAX_HOLD_MS to request.maxHoldMs, HARD_EXIT_START_MS to request.hardExitStartMs)
        clocks.filterValues { it == null }.keys.forEach { errors.putIfAbsent(it, REQUIRED_CLOCK_MESSAGE) }
    }

    /** A variation's own rules, beyond a run's: it is replayed on captured buys, which the capture filter bounds, and on SOL swaps only. */
    private fun requireVariationRules(minSignalSol: BigDecimal?, quoteMint: MintAddress, floor: BigDecimal, errors: MutableMap<String, String>) {
        if (MIN_SIGNAL_SOL !in errors && minSignalSol != null && minSignalSol < floor) {
            errors[MIN_SIGNAL_SOL] = "must be at least ${floor.toPlainString()} SOL, the smallest buy that is captured"
        }
        if (QUOTE_MINT !in errors && quoteMint != MintAddress.WRAPPED_SOL) errors[QUOTE_MINT] = "must be wrapped SOL, the only quote a variation replays"
    }

    /** A valid [field] whose pair was not sent reports the pair as missing; an invalid one is already reported on its own. */
    private fun requirePair(field: String, value: Long?, pairField: String, pairNode: JsonNode?, errors: MutableMap<String, String>) {
        if (value != null && isAbsent(pairNode)) errors[pairField] = "must be set together with $field"
    }

    private fun errorCode(fields: Set<String>, conflicts: Set<String>): ConfigErrorCode = when {
        conflicts.isNotEmpty() -> ConfigErrorCode.CONFLICTING_FIELDS
        fields.any { it in PERCENT_FIELDS } -> ConfigErrorCode.INVALID_PERCENT
        else -> ConfigErrorCode.CONFIG_INVALID
    }

    /** A level from its basis points or its percent twin; a conflict is only reported when both are valid on their own. */
    private fun level(bpsField: String, bpsNode: JsonNode?, percentField: String, percentNode: JsonNode?, default: Int,
                      range: NumberRange, errors: MutableMap<String, String>, conflicts: MutableSet<String>): Int {
        val bps = integerOrNull(bpsField, bpsNode, range, errors)?.toInt()
        val percent = percent(percentField, percentNode, range, errors)
        if (bps != null && percent != null && bps != percent) {
            errors[percentField] = "must equal $bpsField when both are sent: $bpsField $bps is ${PercentConversion.toPercent(bps.toLong())} percent"
            conflicts += percentField
        }
        return percent ?: bps ?: default
    }

    private fun percent(field: String, node: JsonNode?, range: NumberRange, errors: MutableMap<String, String>): Int? {
        if (isAbsent(node)) return null
        val text = node?.takeIf { it.isString }?.stringValue() ?: return reject(field, PERCENT_FORMAT_MESSAGE, errors)
        return when (val converted = PercentConversion.toBps(text, range)) {
            is PercentToBps.Converted -> converted.bps
            PercentToBps.Malformed -> reject(field, PERCENT_FORMAT_MESSAGE, errors)
            is PercentToBps.OutOfRange -> reject(field, percentRangeMessage(converted.range), errors)
        }
    }

    private fun percentRangeMessage(range: NumberRange): String {
        val min = PercentConversion.toPercent(range.min)
        return range.max?.let { "must be between $min and ${PercentConversion.toPercent(it)} percent" } ?: "must be at least $min percent"
    }

    private fun reject(field: String, message: String, errors: MutableMap<String, String>): Int? {
        errors[field] = message
        return null
    }

    private fun notional(node: JsonNode?, default: BigDecimal, errors: MutableMap<String, String>): BigDecimal {
        val value = decimal(NOTIONAL, node, errors) ?: return default
        when {
            value.stripTrailingZeros().scale() > limits.notionalScale ->
                errors[NOTIONAL] = "must be a whole number of lamports: at most ${limits.notionalScale} decimals"
            value.signum() <= 0 -> errors[NOTIONAL] = "must be at least one lamport"
            value.setScale(limits.notionalScale).precision() > limits.notionalPrecision ->
                errors[NOTIONAL] = "must have at most ${limits.notionalPrecision - limits.notionalScale} integer digits"
        }
        return value
    }

    private fun marketCap(node: JsonNode?, default: BigDecimal, errors: MutableMap<String, String>): BigDecimal {
        val scaled = decimal(MIN_MARKET_CAP_USD, node, errors)?.let(DecimalPolicy::scale) ?: return default
        val range = limits.minMarketCapUsd
        if (scaled < BigDecimal.valueOf(range.min) || scaled > BigDecimal.valueOf(requireNotNull(range.max))) {
            errors[MIN_MARKET_CAP_USD] = "must be between ${range.min} and ${range.max} US dollars"
        }
        return scaled
    }

    private fun transactionCost(node: JsonNode?, default: BigDecimal, errors: MutableMap<String, String>): BigDecimal {
        val scaled = decimal(TRANSACTION_COST_SOL, node, errors)?.let(DecimalPolicy::scale) ?: return default
        val range = limits.transactionCostSol
        if (scaled !in range) {
            errors[TRANSACTION_COST_SOL] = "must be between ${range.min.toPlainString()} and ${range.max.toPlainString()} SOL"
        }
        return scaled
    }

    private fun minSignal(node: JsonNode?, errors: MutableMap<String, String>): BigDecimal? {
        val value = decimal(MIN_SIGNAL_SOL, node, errors) ?: return null
        val range = limits.minSignalSol
        if (value.stripTrailingZeros().scale() > limits.minSignalSolScale || value !in range) {
            errors[MIN_SIGNAL_SOL] = "must be a whole number of lamports between ${range.min.toPlainString()} and " +
                "${range.max.toPlainString()} SOL"
        }
        return value
    }

    /** A plain decimal string, or null when absent or reported as malformed. */
    private fun decimal(field: String, node: JsonNode?, errors: MutableMap<String, String>): BigDecimal? {
        if (isAbsent(node)) return null
        val text = node?.takeIf { it.isString }?.stringValue()
        if (text == null || !PLAIN_DECIMAL.matches(text)) {
            errors[field] = DECIMAL_FORMAT_MESSAGE
            return null
        }
        return BigDecimal(text)
    }

    private fun integer(field: String, node: JsonNode?, default: Long, range: NumberRange,
                        errors: MutableMap<String, String>): Long = integerOrNull(field, node, range, errors) ?: default

    /** Null when absent or reported as invalid. */
    private fun integerOrNull(field: String, node: JsonNode?, range: NumberRange, errors: MutableMap<String, String>): Long? {
        if (isAbsent(node)) return null
        val value = node?.takeIf { it.isIntegralNumber && it.canConvertToLong() }?.longValue()
        if (value == null || value !in range) {
            errors[field] = range.max?.let { "must be an integer between ${range.min} and $it" }
                ?: "must be an integer of at least ${range.min}"
            return null
        }
        return value
    }

    private fun quoteMint(node: JsonNode?, default: MintAddress, errors: MutableMap<String, String>): MintAddress {
        if (isAbsent(node)) return default
        val mint = node?.takeIf { it.isString }?.stringValue()?.let(ConsoleAddresses::mintOrNull)
        if (mint == null) {
            errors[QUOTE_MINT] = "must be a 32-byte base58 address"
            return default
        }
        return mint
    }

    private fun priceMeasure(node: JsonNode?, default: PriceMeasure, errors: MutableMap<String, String>): PriceMeasure {
        if (isAbsent(node)) return default
        val name = node?.takeIf { it.isString }?.stringValue()
        val measure = limits.priceMeasure.firstOrNull { it.name == name }
        if (measure == null) {
            errors[PRICE_MEASURE] = "must be one of ${limits.priceMeasure.joinToString()}"
            return default
        }
        return measure
    }

    private fun referencePoint(node: JsonNode?, default: ReferencePoint, errors: MutableMap<String, String>): ReferencePoint {
        if (isAbsent(node)) return default
        val name = node?.takeIf { it.isString }?.stringValue()
        val point = limits.referencePoint.firstOrNull { it.name == name }
        if (point == null) {
            errors[REFERENCE_POINT] = "must be one of ${limits.referencePoint.joinToString()}"
            return default
        }
        return point
    }

    /**
     * Reported on the reference point, before [SimulationConfig.of] refuses it. A price measure that is itself invalid is already
     * reported, and one a variation left out is reported as missing, so neither is judged by the default taken in its place.
     */
    private fun requireSlotCloseOnPostTrade(referencePoint: ReferencePoint, priceMeasure: PriceMeasure, errors: MutableMap<String, String>) {
        if (PRICE_MEASURE in errors || REFERENCE_POINT in errors) return
        if (referencePoint == ReferencePoint.BUY_SLOT_CLOSE && priceMeasure != PriceMeasure.POST_TRADE) {
            errors[REFERENCE_POINT] = "$referencePoint needs $PRICE_MEASURE ${PriceMeasure.POST_TRADE}"
        }
    }

    private fun boolean(field: String, node: JsonNode?, default: Boolean, errors: MutableMap<String, String>): Boolean {
        if (isAbsent(node)) return default
        val value = node?.takeIf { it.isBoolean }?.booleanValue()
        if (value == null) {
            errors[field] = "must be true or false"
            return default
        }
        return value
    }

    private fun isAbsent(node: JsonNode?): Boolean = node == null || node.isNull || node.isMissingNode

    /** Whichever form of a level was sent, the first if both were. */
    private fun sent(basisPoints: JsonNode?, percent: JsonNode?): JsonNode? = if (isAbsent(basisPoints)) percent else basisPoints

    private companion object {
        const val NOTIONAL = "notional"
        const val MAX_AGE_SLOTS = "maxAgeSlots"
        const val DIP_BPS = "dipBps"
        const val TAKE_PROFIT_BPS = "takeProfitBps"
        const val STOP_LOSS_BPS = "stopLossBps"
        const val DIP_PERCENT = "dipPercent"
        const val TAKE_PROFIT_PERCENT = "takeProfitPercent"
        const val STOP_LOSS_PERCENT = "stopLossPercent"
        const val MIN_MARKET_CAP_USD = "minMarketCapUsd"
        const val HORIZON_SLOTS = "horizonSlots"
        const val LATENCY_SLOTS = "latencySlots"
        const val TRANSACTION_COST_SOL = "transactionCostSol"
        const val QUOTE_MINT = "quoteMint"
        const val DIP_WINDOW_MS = "dipWindowMs"
        const val MAX_HOLD_MS = "maxHoldMs"
        const val HARD_EXIT_START_MS = "hardExitStartMs"
        const val PRICE_MEASURE = "priceMeasure"
        const val FOLLOW_WALLET_SELLS = "followWalletSells"
        const val MIN_SIGNAL_SOL = "minSignalSol"
        const val REFERENCE_POINT = "referencePoint"
        const val DECIMAL_FORMAT_MESSAGE = "must be a plain decimal string such as \"100\" or \"0.5\""
        const val UNKNOWN_FIELD_MESSAGE = "is not a configuration field"
        const val REQUIRED_MESSAGE = "is required"
        const val REQUIRED_CLOCK_MESSAGE = "is required: send null for an untimed run"
        const val PERCENT_FORMAT_MESSAGE = "must be a percent string with at most 2 decimals, such as \"20\" or \"15.5\""
        val PERCENT_FIELDS = setOf(DIP_PERCENT, TAKE_PROFIT_PERCENT, STOP_LOSS_PERCENT)
        val PLAIN_DECIMAL = Regex("[0-9]{1,64}(\\.[0-9]{1,64})?")
    }
}
