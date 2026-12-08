package com.trenching.bot.console.automation.domain

import com.trenching.bot.strategy.domain.SimulationConfig
import java.math.BigDecimal

/** What may be edited, created, activated and deactivated, and the label a new one takes (plan Rules 1 and 2, Open Question 5; versions plan Rules 5 to 7 and 10). */
object VariationEditRules {
    /** The agreed configuration, which every other variation is compared with and so is never edited. */
    const val BASELINE_LABEL = "V00"

    /** The width of the stored request id. */
    const val MAX_REQUEST_ID_LENGTH = 64

    private const val REQUEST_ID = "requestId"
    private const val LABEL_PREFIX = "V"
    private const val LABEL_DIGITS = 2

    fun requireRequestId(requestId: String): String {
        if (requestId.isBlank()) throw InvalidAutomationRequestException(REQUEST_ID, "is required")
        if (requestId.length > MAX_REQUEST_ID_LENGTH) throw InvalidAutomationRequestException(REQUEST_ID, "must have at most $MAX_REQUEST_ID_LENGTH characters")
        return requestId
    }

    /** The label of the variation with sequence number [seq]: `V` and the number, two digits at least. Every variation stored by a create or an edit is labelled so; labels stored earlier (`V10`, `V03.3`) are never rewritten. */
    fun labelOf(seq: Int): String = LABEL_PREFIX + seq.toString().padStart(LABEL_DIGITS, '0')

    /** Refuses a variation numbered [seq]: a plan holds at most [AutomationLimits.MAX_VARIATIONS_PER_PLAN] of them, numbered from 0. */
    fun requireWithinLimit(planId: String, seq: Int) {
        if (seq >= AutomationLimits.MAX_VARIATIONS_PER_PLAN) throw VariationLimitReachedException(planId)
    }

    /** Refuses a new variation with [config] when one of the [active] variations has it, naming that one. */
    fun requireCreatable(config: SimulationConfig, active: List<Variation>) {
        active.firstOrNull { it.config == config }?.let { throw VariationDuplicateException(it.label) }
    }

    /** Refuses to deactivate the baseline. A passive variation is not refused: deactivating it again changes nothing. */
    fun requireDeactivatable(label: String) {
        if (label == BASELINE_LABEL) throw VariationBaselineException(label)
    }

    /**
     * Refuses to activate the passive [target], naming the first reason: an [active] variation has its configuration, or its minimum signal size
     * is missing or below [captureMinSignalSol], which the next startup would refuse. What was valid when it was stored may not be valid now.
     */
    fun requireActivatable(target: Variation, active: List<Variation>, captureMinSignalSol: BigDecimal) {
        active.firstOrNull { it.config == target.config }?.let { throw VariationDuplicateException(it.label) }
        val minSignalSol = target.config.minSignalSol
        if (minSignalSol == null || minSignalSol < captureMinSignalSol) {
            throw VariationNotActivatableException(target.label, "must be at least the capture filter, ${captureMinSignalSol.toPlainString()} SOL")
        }
    }

    /**
     * Refuses an edit of [target] to [config] unless it is allowed, naming the first reason: [target] is the baseline, is passive,
     * already has [config], or another of the [active] variations does.
     */
    fun requireEditable(target: Variation, config: SimulationConfig, active: List<Variation>) {
        if (target.label == BASELINE_LABEL) throw VariationBaselineException(target.label)
        if (target.state == VariationState.PASSIVE) throw VariationPassiveException(target.label)
        if (target.config == config) throw VariationUnchangedException(target.label)
        active.firstOrNull { it.config == config }?.let { throw VariationDuplicateException(it.label) }
    }
}
