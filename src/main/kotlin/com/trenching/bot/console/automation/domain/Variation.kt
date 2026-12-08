package com.trenching.bot.console.automation.domain

import com.trenching.bot.strategy.domain.SimulationConfig
import java.time.Instant

enum class VariationState { ACTIVE, PASSIVE }

/** An ended stretch of a variation's life: it was active from [activeFrom] (null: since the plan began) until [activeTo]. */
data class VariationSpan(val activeFrom: Instant?, val activeTo: Instant) {
    init {
        require(activeFrom == null || !activeTo.isBefore(activeFrom)) { "A span ends no earlier than it starts activeFrom=$activeFrom activeTo=$activeTo" }
    }
}

/**
 * One stored sweep entry (plan Key Decision 1): a [config] that never changes, replayed on every buy swept while the variation is
 * [VariationState.ACTIVE]. An edit makes it passive and creates its replacement under the next [seq]; [label]s are never reused.
 * The current span runs from [activeFrom] (null means "since the plan began", which is what a seeded variation has) to [passiveSince],
 * null while it is active; each span before it is in [earlierSpans], oldest first, which an activation appends to.
 */
data class Variation(
    val planId: String,
    val label: String,
    val seq: Int,
    val state: VariationState,
    val config: SimulationConfig,
    val activeFrom: Instant?,
    val passiveSince: Instant?,
    val replacesLabel: String?,
    val replacedByLabel: String?,
    val createdAt: Instant,
    val earlierSpans: List<VariationSpan>,
) {
    init {
        require((state == VariationState.PASSIVE) == (passiveSince != null)) {
            "A variation is passive exactly when it has a passive time planId=$planId label=$label state=$state passiveSince=$passiveSince"
        }
    }

    val life: VariationLife
        get() = VariationLife(earlierSpans.map { VariationLife.Span(it.activeFrom, it.activeTo) } + VariationLife.Span(activeFrom, passiveSince))

    companion object {
        /**
         * The seed of [plan]: its entries as active variations in plan order, numbered from zero so that the label `V` plus the number is the entry's own,
         * with no creation day. An entry with another label is refused: a variation's label is `V` and its sequence number.
         */
        fun seed(plan: SweepPlan, createdAt: Instant): List<Variation> = plan.entries.mapIndexed { index, entry ->
            require(entry.label == VariationEditRules.labelOf(index)) {
                "A code plan's labels must be V and the entry's index planId=${plan.id} label=${entry.label} expected=${VariationEditRules.labelOf(index)}"
            }
            Variation(plan.id, entry.label, index, VariationState.ACTIVE, entry.config, null, null, null, null, createdAt, emptyList())
        }
    }
}
